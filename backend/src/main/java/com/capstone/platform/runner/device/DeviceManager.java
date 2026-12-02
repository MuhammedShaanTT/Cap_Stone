package com.capstone.platform.runner.device;

import com.capstone.platform.runner.RunnerProperties;
import com.capstone.platform.runner.execution.AppiumProperties;
import com.capstone.platform.runner.execution.ErrorTypes;
import com.capstone.platform.runner.execution.RunLog;
import com.capstone.platform.runner.execution.StepFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Finds the Android device the runner should use (normally the Android Studio emulator on this
 * machine), checks that Appium is up, and gets the device ready for each run.
 *
 * <p>Users never touch the emulator: they upload an APK on the web page, and each queued test run
 * installs that APK fresh onto whichever emulator is running here.
 */
public class DeviceManager {

    private static final Logger log = LoggerFactory.getLogger(DeviceManager.class);

    private final AdbClient adb;
    private final AppiumProbe appium;
    private final DeviceProperties props;
    private final AppiumProperties appiumProps;
    private final RunnerProperties runnerProps;

    /** One emulator: test runs and app explorations take turns on it. */
    private final ReentrantLock deviceLock = new ReentrantLock(true);

    private volatile DeviceStatus cached;
    private volatile long cachedAtMs;
    private volatile String lastLoggedProblem;

    public DeviceManager(AdbClient adb, AppiumProbe appium, DeviceProperties props,
                         AppiumProperties appiumProps, RunnerProperties runnerProps) {
        this.adb = adb;
        this.appium = appium;
        this.props = props;
        this.appiumProps = appiumProps;
        this.runnerProps = runnerProps;
    }

    /** True when the runner talks to a real device (not the dry-run executor). */
    public boolean usesDevice() {
        String ex = runnerProps.getExecutor() == null ? "" : runnerProps.getExecutor().trim().toLowerCase();
        return ex.equals("appium");
    }

    /**
     * Runs {@code work} while holding the device, so a test run and an exploration never drive the
     * emulator at the same time.
     */
    public <T> T withDevice(Supplier<T> work) {
        deviceLock.lock();
        try {
            return work.get();
        } finally {
            deviceLock.unlock();
        }
    }

    /** True while a test run or an exploration is using the device. */
    public boolean isBusy() {
        return deviceLock.isLocked();
    }

    /** Status for the web page and the worker; re-checked at most every {@code statusCacheMs}. */
    public DeviceStatus status() {
        DeviceStatus s = cached;
        if (s == null || System.currentTimeMillis() - cachedAtMs > props.getStatusCacheMs()) {
            s = checkNow();
        }
        return s;
    }

    /**
     * Whether the worker should claim queued runs now. While the emulator or Appium is down the
     * runs stay QUEUED (and the page says why) instead of all failing at once.
     */
    public boolean canStartRuns() {
        if (!usesDevice() || !props.isWaitForDevice()) {
            return true;
        }
        DeviceStatus s = status();
        if (!s.ready() && !Objects.equals(s.problem(), lastLoggedProblem)) {
            log.warn("Queued test runs are waiting: {} {}", s.problem(), s.fix());
        } else if (s.ready() && lastLoggedProblem != null) {
            log.info("Device {} and Appium are ready; starting queued test runs", s.serial());
        }
        lastLoggedProblem = s.ready() ? null : s.problem();
        return s.ready();
    }

    /**
     * Called right before an Appium session: picks the device, makes sure Appium is up and removes
     * any earlier install of the app so the run starts clean.
     *
     * @return the adb serial of the device to use
     * @throws StepFailure (ENVIRONMENT) with a message the user can act on
     */
    public String prepareForRun(String packageName, RunLog runLog) {
        DeviceStatus s = checkNow();
        if (!s.ready()) {
            throw new StepFailure(ErrorTypes.ENVIRONMENT, s.problem() + " " + s.fix());
        }
        runLog.info("Using device " + s.serial() + " via Appium " + s.appiumUrl()
                + (s.appiumVersion() != null && !s.appiumVersion().isBlank() ? " (v" + s.appiumVersion() + ")" : ""));
        if (props.isUninstallBeforeRun() && packageName != null && !packageName.isBlank()) {
            AdbClient.Result r = adb.onDevice(s.serial(), "uninstall", packageName);
            if (r.ok()) {
                runLog.info("Removed previous install of " + packageName + " for a clean run");
            } else {
                runLog.info(packageName + " was not installed yet");
            }
        }
        return s.serial();
    }

    /** Runs every check now, ignoring the cache. */
    public synchronized DeviceStatus checkNow() {
        DeviceStatus s = probe();
        cached = s;
        cachedAtMs = System.currentTimeMillis();
        return s;
    }

    private DeviceStatus probe() {
        String executor = runnerProps.getExecutor();
        String appiumUrl = appiumProps.getServerUrl();
        boolean waiting = usesDevice() && props.isWaitForDevice();

        List<AdbClient.AdbDevice> found;
        try {
            found = adb.devices();
        } catch (RuntimeException e) {
            String fix = "Install Android Studio (it includes adb), or set ANDROID_HOME to your Android SDK folder"
                    + " (on Windows usually %LOCALAPPDATA%\\Android\\Sdk), or set ADB_PATH to adb.exe.";
            return notReady(executor, "adb was not found or would not start (" + adb.adbPath() + ").", fix,
                    false, List.of(), null, appiumUrl, waiting);
        }

        List<DeviceStatus.Device> devices = new ArrayList<>();
        for (AdbClient.AdbDevice d : found) {
            boolean booted = d.online() && booted(d.serial());
            devices.add(new DeviceStatus.Device(d.serial(), d.state(), d.emulator(), booted));
        }

        String wanted = appiumProps.getUdid();
        DeviceStatus.Device chosen = null;
        if (wanted != null && !wanted.isBlank()) {
            chosen = devices.stream().filter(d -> d.serial().equals(wanted.trim())).findFirst().orElse(null);
            if (chosen == null) {
                return notReady(executor, "Device " + wanted + " (APPIUM_UDID) is not connected.",
                        "Start that emulator, or clear APPIUM_UDID so any running emulator is used.",
                        true, devices, null, appiumUrl, waiting);
            }
        } else {
            chosen = devices.stream().filter(d -> d.emulator() && d.bootCompleted()).findFirst()
                    .or(() -> devices.stream().filter(DeviceStatus.Device::bootCompleted).findFirst())
                    .or(() -> devices.stream().filter(DeviceStatus.Device::emulator).findFirst())
                    .or(() -> devices.stream().findFirst())
                    .orElse(null);
        }

        if (chosen == null) {
            return notReady(executor, "No Android emulator is running.",
                    "Open Android Studio, go to Device Manager and press the play button on a virtual device."
                            + " Queued tests start once it has booted.",
                    true, devices, null, appiumUrl, waiting);
        }
        if ("unauthorized".equals(chosen.state())) {
            return notReady(executor, "Device " + chosen.serial() + " has not allowed USB debugging.",
                    "Accept the \"Allow USB debugging\" prompt on the device screen.",
                    true, devices, chosen.serial(), appiumUrl, waiting);
        }
        if (!chosen.bootCompleted()) {
            return notReady(executor, "Emulator " + chosen.serial() + " is still starting up.",
                    "Wait until the Android home screen shows. Queued tests start on their own.",
                    true, devices, chosen.serial(), appiumUrl, waiting);
        }

        String version = appium.version(appiumUrl).orElse(null);
        if (version == null) {
            return new DeviceStatus(false, executor, "Appium is not running at " + appiumUrl + ".",
                    "Open a new terminal and run: appium   (install it once with: npm i -g appium"
                            + " && appium driver install uiautomator2).",
                    adb.adbPath(), true, devices, chosen.serial(), appiumUrl, false, null, waiting, Instant.now());
        }
        return new DeviceStatus(true, executor, null, null, adb.adbPath(), true, devices, chosen.serial(),
                appiumUrl, true, version, waiting, Instant.now());
    }

    private boolean booted(String serial) {
        AdbClient.Result r = adb.onDevice(serial, "shell", "getprop", "sys.boot_completed");
        return r.ok() && r.output().trim().equals("1");
    }

    private DeviceStatus notReady(String executor, String problem, String fix, boolean adbFound,
                                  List<DeviceStatus.Device> devices, String serial, String appiumUrl,
                                  boolean waiting) {
        return new DeviceStatus(false, executor, problem, fix, adb.adbPath(), adbFound, devices, serial,
                appiumUrl, false, null, waiting, Instant.now());
    }
}
