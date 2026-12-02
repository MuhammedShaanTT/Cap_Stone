package com.capstone.platform.controller;

import com.capstone.platform.runner.device.DeviceManager;
import com.capstone.platform.runner.device.DeviceStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tells the web page whether uploaded APKs can be tested right now: is an emulator running,
 * has it booted, and is Appium up.
 */
@RestController
@Tag(name = "Test Device", description = "Emulator and Appium status for the test runner")
@SecurityRequirement(name = "bearerAuth")
public class DeviceController {

    private final DeviceManager deviceManager;

    public DeviceController(DeviceManager deviceManager) {
        this.deviceManager = deviceManager;
    }

    @GetMapping("/api/v1/runner/device")
    @Operation(summary = "Emulator / Appium status used by the test runner")
    public ResponseEntity<DeviceStatus> status(@RequestParam(defaultValue = "false") boolean refresh) {
        return ResponseEntity.ok(refresh ? deviceManager.checkNow() : deviceManager.status());
    }
}
