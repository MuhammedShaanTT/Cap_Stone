package com.capstone.platform.runner.device;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Thin wrapper around the {@code adb} command line tool. Works on Windows, macOS and Linux.
 */
public class AdbClient {

    /** Result of one adb invocation. {@code exitCode} is -1 when adb could not be started. */
    public record Result(int exitCode, String output) {
        public boolean ok() { return exitCode == 0; }
    }

    /** One line of {@code adb devices}: a serial and its state (device, offline, unauthorized...). */
    public record AdbDevice(String serial, String state) {
        public boolean online() { return "device".equals(state); }
        public boolean emulator() { return serial.startsWith("emulator-"); }
    }

    /** Runs a command and returns its exit code and combined output; seam for tests. */
    public interface CommandRunner {
        Result run(List<String> command, long timeoutSeconds);
    }

    private final String adb;
    private final long timeoutSeconds;
    private final CommandRunner runner;

    public AdbClient(String adb, long timeoutSeconds, CommandRunner runner) {
        this.adb = adb;
        this.timeoutSeconds = timeoutSeconds;
        this.runner = runner;
    }

    public static AdbClient create(DeviceProperties props) {
        return new AdbClient(locateAdb(props.getAdbPath(), System.getenv(), System.getProperty("os.name", "")),
                props.getAdbTimeoutSeconds(), AdbClient::exec);
    }

    public String adbPath() {
        return adb;
    }

    public Result run(String... args) {
        List<String> cmd = new ArrayList<>(args.length + 1);
        cmd.add(adb);
        cmd.addAll(List.of(args));
        return runner.run(cmd, timeoutSeconds);
    }

    /** Runs an adb command against one device ({@code adb -s serial ...}). */
    public Result onDevice(String serial, String... args) {
        String[] full = new String[args.length + 2];
        full[0] = "-s";
        full[1] = serial;
        System.arraycopy(args, 0, full, 2, args.length);
        return run(full);
    }

    public List<AdbDevice> devices() {
        Result r = run("devices");
        if (!r.ok()) {
            throw new AdbUnavailableException(r.output());
        }
        return parseDevices(r.output());
    }

    static List<AdbDevice> parseDevices(String output) {
        List<AdbDevice> devices = new ArrayList<>();
        for (String raw : output.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("List of devices") || line.startsWith("*")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length >= 2) {
                devices.add(new AdbDevice(parts[0], parts[1]));
            }
        }
        return devices;
    }

    /**
     * Finds adb: explicit setting, then ANDROID_HOME / ANDROID_SDK_ROOT, then the folder
     * Android Studio installs the SDK into by default, then plain "adb" from PATH.
     */
    static String locateAdb(String configured, Map<String, String> env, String osName) {
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        boolean windows = osName.toLowerCase(Locale.ROOT).contains("win");
        String exe = windows ? "adb.exe" : "adb";
        List<Path> sdkRoots = new ArrayList<>();
        for (String var : List.of("ANDROID_HOME", "ANDROID_SDK_ROOT")) {
            String v = env.get(var);
            if (v != null && !v.isBlank()) sdkRoots.add(Path.of(v.trim()));
        }
        if (windows && env.get("LOCALAPPDATA") != null) {
            sdkRoots.add(Path.of(env.get("LOCALAPPDATA"), "Android", "Sdk"));
        }
        String home = env.getOrDefault("HOME", env.get("USERPROFILE"));
        if (home != null) {
            sdkRoots.add(Path.of(home, "Library", "Android", "sdk"));
            sdkRoots.add(Path.of(home, "Android", "Sdk"));
        }
        for (Path root : sdkRoots) {
            Path candidate = root.resolve("platform-tools").resolve(exe);
            if (Files.isRegularFile(candidate)) {
                return candidate.toString();
            }
        }
        return exe;
    }

    static Result exec(List<String> command, long timeoutSeconds) {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
        } catch (IOException e) {
            return new Result(-1, "Could not start " + command.get(0) + ": " + e.getMessage());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread pump = new Thread(() -> {
            try (InputStream in = process.getInputStream()) {
                in.transferTo(out);
            } catch (IOException ignored) {
                // process ended
            }
        }, "adb-output");
        pump.setDaemon(true);
        pump.start();
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Result(-1, String.join(" ", command) + " timed out after " + timeoutSeconds + "s");
            }
            pump.join(2000);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return new Result(-1, "Interrupted while running adb");
        }
        return new Result(process.exitValue(), out.toString(StandardCharsets.UTF_8).trim());
    }

    /** adb is missing or its server would not start. */
    public static class AdbUnavailableException extends RuntimeException {
        public AdbUnavailableException(String message) {
            super(message);
        }
    }
}
