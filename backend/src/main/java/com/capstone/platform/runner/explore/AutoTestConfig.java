package com.capstone.platform.runner.explore;

import com.capstone.platform.repository.AppExplorationRepository;
import com.capstone.platform.repository.ProjectRepository;
import com.capstone.platform.repository.TestCaseRepository;
import com.capstone.platform.runner.RunArtifactStore;
import com.capstone.platform.runner.device.DeviceManager;
import com.capstone.platform.runner.execution.AppiumDriverFactory;
import com.capstone.platform.runner.execution.AppiumProperties;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.ExecutionRequest;
import com.capstone.platform.runner.execution.StepFailure;
import com.capstone.platform.service.GeminiAiService;
import com.capstone.platform.service.PipelineRunService;
import io.appium.java_client.android.AndroidDriver;
import org.openqa.selenium.SessionNotCreatedException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;

/**
 * Wires automatic testing after upload ({@code app.autotest.*}). The worker only runs where the
 * test runner runs ({@code app.runner.enabled}) and can be turned off with
 * {@code app.autotest.enabled=false}.
 */
@Configuration
@EnableConfigurationProperties(AutoTestProperties.class)
public class AutoTestConfig {

    @Bean
    public AppExplorer appExplorer(AppiumDriverFactory driverFactory, AppiumProperties appiumProps,
                                   DeviceManager devices, AppExplorationRepository repository,
                                   RunArtifactStore artifacts, AutoTestProperties props) {
        AppExplorer.SessionOpener opener = (version, apkPath, log) ->
                new AppiumExploreSession(openDriver(driverFactory, appiumProps, new ExecutionRequest(null, null, version, apkPath, log)));
        return new AppExplorer(opener, devices, repository, artifacts, props, AppExplorer.Ticker.SYSTEM);
    }

    @Bean
    public ExplorationTestGenerator explorationTestGenerator(GeminiAiService gemini, AppiumProperties appiumProps) {
        return new ExplorationTestGenerator(gemini::generateJson, gemini.getModelId(),
                appiumProps.getElementTimeoutSeconds() * 1000);
    }

    @Bean
    public AutoTestService autoTestService(MongoTemplate mongo, AppExplorer explorer, ExplorationTestGenerator generator,
                                           TestCaseRepository testCases, PipelineRunService pipelines,
                                           RunArtifactStore artifacts, ProjectRepository projects,
                                           AutoTestProperties props) {
        return new AutoTestService(mongo, explorer, generator, testCases, pipelines, artifacts, projects, props);
    }

    @Bean
    @ConditionalOnExpression("${app.runner.enabled:true} and ${app.autotest.enabled:true}")
    public AutoTestWorker autoTestWorker(MongoTemplate mongo, AutoTestService service, DeviceManager devices) {
        return new AutoTestWorker(mongo, service, devices);
    }

    /** Opens an Appium session with the APK installed fresh, turning connection problems into clear errors. */
    static AndroidDriver openDriver(AppiumDriverFactory factory, AppiumProperties props, ExecutionRequest request) {
        try {
            return factory.create(request);
        } catch (StepFailure f) {
            throw f;
        } catch (SessionNotCreatedException e) {
            throw new StepFailure(ErrorTypes.ENVIRONMENT, connectionRefused(e)
                    ? "Appium is not running at " + props.getServerUrl() + " (start it with: appium)"
                    : "Appium could not install or start the app: " + firstLine(e.getMessage()));
        } catch (RuntimeException e) {
            throw new StepFailure(ErrorTypes.ENVIRONMENT, "Appium is not reachable at " + props.getServerUrl()
                    + ": " + firstLine(e.getMessage()));
        }
    }

    private static boolean connectionRefused(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException) return true;
        }
        return false;
    }

    private static String firstLine(String s) {
        if (s == null) return "(no message)";
        int nl = s.indexOf('\n');
        return nl > 0 ? s.substring(0, nl) : s;
    }
}
