package com.capstone.platform.runner.device;

import java.time.Instant;
import java.util.List;

/**
 * What the test runner can see right now: adb, the connected emulators/phones, and Appium.
 * Shown on the web page so a user knows why queued tests are not starting.
 *
 * @param ready    true when a test run can start now
 * @param problem  short reason when not ready, e.g. "No Android emulator is running"
 * @param fix      what to do about it, in one or two sentences
 * @param serial   the device runs will use, e.g. "emulator-5554"
 */
public record DeviceStatus(
        boolean ready,
        String executor,
        String problem,
        String fix,
        String adbPath,
        boolean adbFound,
        List<Device> devices,
        String serial,
        String appiumUrl,
        boolean appiumReachable,
        String appiumVersion,
        boolean waitingForDevice,
        Instant checkedAt
) {
    public record Device(String serial, String state, boolean emulator, boolean bootCompleted) {}
}
