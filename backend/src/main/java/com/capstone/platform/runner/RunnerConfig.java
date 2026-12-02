package com.capstone.platform.runner;

import com.capstone.platform.runner.device.DeviceManager;
import com.capstone.platform.runner.execution.AppiumDriverFactory;
import com.capstone.platform.runner.execution.AppiumProperties;
import com.capstone.platform.runner.execution.AppiumTestExecutor;
import com.capstone.platform.runner.execution.DryRunTestExecutor;
import com.capstone.platform.runner.execution.TestExecutor;
import com.capstone.platform.runner.healing.HealingProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Wires the job runner. {@code app.runner.executor} picks the test backend
 * ("appium" by default, or "dry-run"); {@code app.runner.enabled=false} turns the worker off.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties({RunnerProperties.class, AppiumProperties.class, HealingProperties.class})
public class RunnerConfig {

    @Bean
    @ConditionalOnMissingBean
    public AppiumDriverFactory appiumDriverFactory(AppiumProperties appiumProperties, DeviceManager deviceManager) {
        return AppiumDriverFactory.remote(appiumProperties, deviceManager);
    }

    @Bean
    @ConditionalOnMissingBean(TestExecutor.class)
    public TestExecutor testExecutor(RunnerProperties runnerProperties,
                                     AppiumDriverFactory driverFactory,
                                     AppiumProperties appiumProperties,
                                     HealingProperties healingProperties) {
        return switch (runnerProperties.getExecutor().trim().toLowerCase()) {
            case "dry-run", "dryrun" -> new DryRunTestExecutor();
            case "appium" -> new AppiumTestExecutor(driverFactory, appiumProperties, healingProperties);
            default -> throw new IllegalStateException("Unknown app.runner.executor '"
                    + runnerProperties.getExecutor() + "' (use 'appium' or 'dry-run')");
        };
    }

    @Bean
    @ConditionalOnProperty(prefix = "app.runner", name = "enabled", havingValue = "true", matchIfMissing = true)
    public TestRunWorker testRunWorker(TestRunQueue queue, TestRunProcessor processor,
                                       PipelineRunAggregator pipelineAggregator, RunnerProperties props,
                                       DeviceManager deviceManager) {
        return new TestRunWorker(queue, processor, pipelineAggregator, props, deviceManager);
    }
}
