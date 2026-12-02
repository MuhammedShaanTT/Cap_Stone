package com.capstone.platform.runner.device;

import com.capstone.platform.runner.RunnerProperties;
import com.capstone.platform.runner.execution.AppiumProperties;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.RunLog;
import com.capstone.platform.runner.execution.StepFailure;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeviceManagerTest {

    /** Fake adb: answers by joined argument string. */
    private final Map<String, AdbClient.Result> answers = new HashMap<>();
    private final List<String> calls = new ArrayList<>();
    private String appiumVersion = "2.11.0";

    private DeviceProperties props;
    private AppiumProperties appiumProps;
    private RunnerProperties runnerProps;

    @BeforeEach
    void setUp() {
        props = new DeviceProperties();
        appiumProps = new AppiumProperties();
        runnerProps = new RunnerProperties();
        runnerProps.setExecutor("appium");
    }

    private DeviceManager manager() {
        AdbClient adb = new AdbClient("adb", 5, (cmd, timeout) -> {
            String key = String.join(" ", cmd.subList(1, cmd.size()));
            calls.add(key);
            return answers.getOrDefault(key, new AdbClient.Result(1, "error: unknown"));
        });
        AppiumProbe probe = url -> Optional.ofNullable(appiumVersion);
        return new DeviceManager(adb, probe, props, appiumProps, runnerProps);
    }

    private void devices(String output) {
        answers.put("devices", new AdbClient.Result(0, "List of devices attached\n" + output));
    }

    private void booted(String serial) {
        answers.put("-s " + serial + " shell getprop sys.boot_completed", new AdbClient.Result(0, "1\n"));
    }

    @Test
    void picksBootedEmulatorWhenAppiumIsUp() {
        devices("emulator-5554\tdevice\n");
        booted("emulator-5554");

        DeviceStatus s = manager().checkNow();

        assertThat(s.ready()).isTrue();
        assertThat(s.serial()).isEqualTo("emulator-5554");
        assertThat(s.appiumVersion()).isEqualTo("2.11.0");
        assertThat(s.problem()).isNull();
    }

    @Test
    void prefersEmulatorOverPhysicalPhone() {
        devices("R58M12ABC\tdevice\nemulator-5556\tdevice\n");
        booted("R58M12ABC");
        booted("emulator-5556");

        assertThat(manager().checkNow().serial()).isEqualTo("emulator-5556");
    }

    @Test
    void noEmulatorGivesClearMessage() {
        devices("");

        DeviceStatus s = manager().checkNow();

        assertThat(s.ready()).isFalse();
        assertThat(s.adbFound()).isTrue();
        assertThat(s.problem()).isEqualTo("No Android emulator is running.");
        assertThat(s.fix()).contains("Device Manager");
    }

    @Test
    void bootingEmulatorIsNotReady() {
        devices("emulator-5554\toffline\n");

        DeviceStatus s = manager().checkNow();

        assertThat(s.ready()).isFalse();
        assertThat(s.problem()).contains("still starting");
    }

    @Test
    void appiumDownGivesClearMessage() {
        devices("emulator-5554\tdevice\n");
        booted("emulator-5554");
        appiumVersion = null;

        DeviceStatus s = manager().checkNow();

        assertThat(s.ready()).isFalse();
        assertThat(s.appiumReachable()).isFalse();
        assertThat(s.problem()).contains("Appium is not running at http://localhost:4723");
        assertThat(s.fix()).contains("appium");
    }

    @Test
    void missingAdbGivesClearMessage() {
        answers.put("devices", new AdbClient.Result(-1, "Could not start adb"));

        DeviceStatus s = manager().checkNow();

        assertThat(s.ready()).isFalse();
        assertThat(s.adbFound()).isFalse();
        assertThat(s.problem()).startsWith("adb was not found");
        assertThat(s.fix()).contains("ANDROID_HOME");
    }

    @Test
    void pinnedUdidMustBeConnected() {
        appiumProps.setUdid("emulator-5560");
        devices("emulator-5554\tdevice\n");
        booted("emulator-5554");

        DeviceStatus s = manager().checkNow();

        assertThat(s.ready()).isFalse();
        assertThat(s.problem()).contains("emulator-5560");
    }

    @Test
    void prepareUninstallsPreviousBuildAndReturnsSerial() {
        devices("emulator-5554\tdevice\n");
        booted("emulator-5554");
        answers.put("-s emulator-5554 uninstall com.example.calculator", new AdbClient.Result(0, "Success"));
        RunLog log = new RunLog();

        String serial = manager().prepareForRun("com.example.calculator", log);

        assertThat(serial).isEqualTo("emulator-5554");
        assertThat(calls).contains("-s emulator-5554 uninstall com.example.calculator");
        assertThat(log.toString()).contains("Removed previous install of com.example.calculator");
    }

    @Test
    void prepareFailsWithEnvironmentErrorWhenNothingIsRunning() {
        devices("");

        assertThatThrownBy(() -> manager().prepareForRun("com.example.calculator", new RunLog()))
                .isInstanceOf(StepFailure.class)
                .hasMessageContaining("No Android emulator is running")
                .satisfies(e -> assertThat(((StepFailure) e).getErrorType()).isEqualTo(ErrorTypes.ENVIRONMENT));
        assertThat(calls).noneMatch(c -> c.contains("uninstall"));
    }

    @Test
    void workerWaitsWhileDeviceIsMissingButNotInDryRun() {
        devices("");
        assertThat(manager().canStartRuns()).isFalse();

        runnerProps.setExecutor("dry-run");
        assertThat(manager().canStartRuns()).isTrue();

        runnerProps.setExecutor("appium");
        props.setWaitForDevice(false);
        assertThat(manager().canStartRuns()).isTrue();
    }

    @Test
    void parsesAdbDevicesOutput() {
        List<AdbClient.AdbDevice> list = AdbClient.parseDevices("""
                * daemon not running; starting now at tcp:5037
                * daemon started successfully
                List of devices attached
                emulator-5554	device
                R58M12ABC	unauthorized

                """);
        assertThat(list).containsExactly(
                new AdbClient.AdbDevice("emulator-5554", "device"),
                new AdbClient.AdbDevice("R58M12ABC", "unauthorized"));
    }

    @Test
    void locatesAdbInAndroidStudioDefaultSdkOnWindows(@TempDir Path tmp) throws Exception {
        Path adb = tmp.resolve("Android/Sdk/platform-tools/adb.exe");
        Files.createDirectories(adb.getParent());
        Files.createFile(adb);

        String found = AdbClient.locateAdb(null, Map.of("LOCALAPPDATA", tmp.toString()), "Windows 11");

        assertThat(found).isEqualTo(adb.toString());
        assertThat(AdbClient.locateAdb(" C:\\sdk\\adb.exe ", Map.of(), "Windows 11")).isEqualTo("C:\\sdk\\adb.exe");
        assertThat(AdbClient.locateAdb(null, Map.of(), "Windows 11")).isEqualTo("adb.exe");
        assertThat(AdbClient.locateAdb(null, Map.of(), "Linux")).isEqualTo("adb");
    }
}
