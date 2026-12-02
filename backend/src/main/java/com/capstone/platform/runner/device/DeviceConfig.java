package com.capstone.platform.runner.device;

import com.capstone.platform.runner.RunnerProperties;
import com.capstone.platform.runner.execution.AppiumProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires adb, the Appium probe and the {@link DeviceManager}. */
@Configuration
@EnableConfigurationProperties(DeviceProperties.class)
public class DeviceConfig {

    @Bean
    @ConditionalOnMissingBean
    public AdbClient adbClient(DeviceProperties props) {
        return AdbClient.create(props);
    }

    @Bean
    @ConditionalOnMissingBean
    public AppiumProbe appiumProbe() {
        return AppiumProbe.http();
    }

    @Bean
    @ConditionalOnMissingBean
    public DeviceManager deviceManager(AdbClient adb, AppiumProbe probe, DeviceProperties props,
                                       AppiumProperties appiumProps, RunnerProperties runnerProps) {
        return new DeviceManager(adb, probe, props, appiumProps, runnerProps);
    }
}
