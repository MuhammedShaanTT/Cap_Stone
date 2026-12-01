# Test Data & Artifacts for Prototype Testing

This directory contains test assets to verify the working of the **Mobile AI Quality Platform (MAQP)**.

The `.apk` files are **not committed** (`*.apk` is gitignored). Create them with `./scripts/generate-sample-apks.sh` (macOS / Linux) or `.\scripts\generate-sample-apks.ps1` (Windows). They are placeholder ZIPs with no code, safe to upload, and not installable on a device.

| File | Purpose | Description |
|------|---------|-------------|
| `sample-app-v1.0.0.apk` *(generated)* | Dummy Android APK (v1.0.0) | Dummy application package used to test APK upload, SHA-256 calculation, and artifact storage. |
| `sample-app-v2.0.0.apk` *(generated)* | Dummy Android APK (v2.0.0) | Updated version for testing multi-version regression diffs and upgrade verification. |
| `defect-test-app.apk` *(generated)* | Dummy Android APK (defect demo) | Upload target for the defect and vulnerability scan demo. |
| `defect-test-log.txt` | Appium & Crash Log | Sample execution log for root cause analysis. |
| `sample-test-cases.json` | Sample Test Suite | 5 structured test cases (Login, Addition, Division by zero, Navigation, Rotation) with actions and expectations. |
| `sample-security-report.json` | Security Scan Results | Sample MobSF scan findings (CWE-319 cleartext traffic, CWE-489 debuggable, CWE-798 hardcoded secret). |
