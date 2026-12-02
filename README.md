# Mobile AI Quality Platform (MAQP)
### AI-Driven Autonomous Mobile Application Testing, Vulnerability Assessment, and Self-Healing CI/CD Platform

---

## 🚀 Quick Start Guide (Exact Steps to Run)

### Zero-Friction Setup
The platform is equipped with an **autonomous in-memory MongoDB engine**. If no local or Docker MongoDB instance is running on port `27017`, the platform will **automatically initialize an embedded in-memory MongoDB instance on port 27017**. No installation or external services required!

### Prerequisites
1. **Java 17+** (for example Temurin 17)
2. **Maven 3.9+**
3. **curl** (built into Windows 10+, macOS and most Linux distros)
4. *(Optional)* **Node.js 18+**, only if you want to run or rebuild the React frontend.
5. *(Optional)* Docker Desktop or external MongoDB if you want persistent disk database storage.
6. *(macOS / Linux, optional)* `jq` or `python3`, used by `test-api.sh` to read JSON responses (macOS ships `python3` with the Xcode command line tools).
7. **MobSF** for the quality analysis security scan (see below). Docker is the easiest way to run it.

The project runs on Windows, macOS and Linux. Every helper script has a Windows version (`.ps1` / `.bat`) and a macOS / Linux version (`.sh`).

### Security scanning with MobSF
`POST /api/v1/projects/{id}/run-quality-analysis` runs a real [MobSF](https://github.com/MobSF/Mobile-Security-Framework-MobSF) static scan of the APK uploaded for the project, so upload an APK first. Start MobSF with:
```powershell
docker compose up -d mobsf
```
It listens on `http://localhost:8001` with the API key `maqp-local-mobsf-key`, which the backend uses by default. To use another MobSF instance, set `MOBSF_URL` and `MOBSF_API_KEY` for the backend. If MobSF is not reachable the endpoint returns `502` and the scan is stored as `FAILED`; it never falls back to sample findings.

Gemini (`GEMINI_API_KEY`) is optional and is only used to write fix suggestions for the most severe MobSF findings (`GEMINI_MAX_REMEDIATIONS`, default 8). It does not create findings.

---

### Step 1: Start the Platform
You can start the platform with a single command:

#### Option A: One-Click Startup Script (Recommended)
**Windows** (PowerShell or Command Prompt):
```powershell
# PowerShell:
.\start.ps1

# Or in Windows CMD:
start.bat
```

**macOS / Linux** (Terminal):
```bash
./start.sh
```
If you get `permission denied`, run `chmod +x start.sh test-api.sh scripts/*.sh` once.

The scripts run the fat JAR if it has been built, otherwise they fall back to `mvn spring-boot:run`.

#### Option B: Run Executable Fat JAR Directly
`backend/target/` is gitignored, so build the JAR once after cloning, then run it (same commands on every OS):
```bash
cd backend
mvn -DskipTests package
cd ..
java -jar backend/target/platform-0.1.0-SNAPSHOT.jar
```

#### Option C: Run via Maven
```powershell
cd backend
mvn spring-boot:run
```

Once running, the application pre-seeds:
- **Admin Account**: `admin@example.com` / `password123`
- **Developer Account**: `developer@example.com` / `password123`
- **Pre-loaded Demo Project**: "Calculator Android App"
- **App Versions**: v1.0.0 and v2.0.0
- **Pre-configured Test Cases & Execution History**

---

### Step 2: Open the Website in Your Browser

1. **Aura Quality Cloud Enterprise Website (Sauce Labs Inspired)**:
   👉 **[http://localhost:8080](http://localhost:8080)**
   - **Enterprise SaaS Aesthetic**: Inspired by **Sauce Labs** (`https://saucelabs.com/`) featuring deep slate charcoal (`#0f172a`), vibrant red accents (`#eb144c`), clean typography, mega-menus, customer credibility stats, alternating feature showcases, 5-stage architecture pipeline, and developer integrations.
   - **Interactive Live Control Plane**: Click **"⚡ Launch Live Platform"** or **"🔍 Run Automated Defect Scan"** in the top navigation or hero section to open the live console connected directly to the running backend.
   - **1-Click Authentication**: Instant sign-in as Demo Admin or Demo Developer.
   - **Automated Defect & Vulnerability Scanner**: 1-click trigger to inspect 5 mobile vulnerabilities (CWE-798, CWE-319, CWE-489, CWE-328, CWE-926) and generate AI self-healing locator patch diffs.
   - **Direct APK Upload**: Visual drag-and-drop or file selector to upload mobile APK binaries.

2. **Interactive Swagger / OpenAPI 3.0 UI**:
   👉 **[http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html)**
   - Test all 16+ REST endpoints with interactive JWT authorization.

3. **Actuator Health Endpoint**:
   👉 **[http://localhost:8080/actuator/health](http://localhost:8080/actuator/health)**
   - Returns `{"status":"UP"}` confirming all components are healthy.

---

## 🎨 Modular Frontend (`frontend/`)

The frontend is organized into its own dedicated [`frontend`](frontend) directory, broken down **module-by-module** with a component-based React architecture:

- **`frontend/src/components/Navbar/`**: Sticky enterprise header, mega-menus, mobile navigation drawer.
- **`frontend/src/components/Hero/`**: Hero section with live preview tab switcher and telemetry mockups.
- **`frontend/src/components/Trust/`**: Customer trust bar, performance metrics, compliance badges.
- **`frontend/src/components/Features/`**: Alternating feature rows with unified patch diffs and CWE cards.
- **`frontend/src/components/Architecture/`**: 5-phase connected pipeline diagram.
- **`frontend/src/components/Integrations/`**: Testing frameworks, CI/CD, issue trackers, observability tools.
- **`frontend/src/components/Benefits/`**: Quantified enterprise outcomes and ROI cards.
- **`frontend/src/components/Stories/`**: Detailed enterprise customer case studies.
- **`frontend/src/components/CTA/`**: High-conversion dark banner with Sauce Red radial glow.
- **`frontend/src/components/Footer/`**: Comprehensive multi-column SaaS sitemap.
- **`frontend/src/components/Console/`**: Interactive Live Control Plane modal with 1-click auth, automated defect scan, and APK upload.
- **`frontend/src/services/`**: Modular API client (`api.js`), auth (`authService.js`), projects (`projectService.js`), and defect analysis (`qualityService.js`).
- **`frontend/src/styles/`**: Sauce Labs design tokens (`tokens.css`) and global base styles (`base.css`).

### Running the Frontend in Dev Mode (Hot Reloading)
```bash
cd frontend
npm install        # first time only
npm run dev        # on Windows PowerShell, use npm.cmd if script execution blocks npm
```
Starts Vite on **`http://localhost:3000`** with automatic API reverse-proxy to `http://localhost:8080`.

### Syncing Builds to Spring Boot
```bash
cd frontend
npm run sync-backend   # npm.cmd on Windows PowerShell if needed
```

---

## 🧪 Testing the Program with Dummy Files

The [`test-data`](test-data) directory holds the sample files used by the demo.

> **Sample APKs are generated, not committed.** `.gitignore` excludes every `*.apk`, so a fresh clone has no APK files. Generate safe placeholder APKs with:
>
> ```bash
> ./scripts/generate-sample-apks.sh          # macOS / Linux
> .\scripts\generate-sample-apks.ps1         # Windows PowerShell
> ```
>
> Each one is a tiny ZIP with a text `AndroidManifest.xml` and no code, so it cannot be installed or run. The backend only stores the upload and computes its SHA-256, which is all the demo needs. `test-api.*` creates them automatically if they are missing. To test with a real app, use any APK you built or trust yourself.

| File | Purpose | What It Tests |
|---|---|---|
| `test-data/defect-test-app.apk` *(generated)* | Target Mobile App Binary | APK binary upload, SHA-256 integrity calculation, SAST security vulnerability scan |
| `test-data/defect-test-log.txt` | Appium & Crash Execution Log | AI root cause analysis, stack trace parsing, failure classification |
| `test-data/sample-app-v1.0.0.apk` *(generated)* | Baseline App Version | Version registration and artifact linking |
| `test-data/sample-app-v2.0.0.apk` *(generated)* | Upgraded App Version | Locator change detection and AI self-healing proposal |
| `test-data/sample-test-cases.json` | 5 Mobile Test Cases | Structured test authoring (preconditions, steps, expected results) |
| `test-data/sample-security-report.json` | MobSF Static Audit | CWE vulnerability categorization and risk scoring |

### Automated Test Execution
With the platform running, run the automated prototype verification script:

```powershell
# Windows PowerShell:
.\test-api.ps1

# Windows Command Prompt:
test-api.bat
```

```bash
# macOS / Linux:
./test-api.sh                         # or ./test-api.sh http://other-host:8080
```

This runs 11 end-to-end API checks (health, auth, project, app version, APK upload, test case, test run, pipeline run, security scan, dashboard) and stops at the first failure.

### VS Code REST Client / IntelliJ HTTP Client
You can also use [`test-api.http`](test-api.http) to click-and-run individual API requests directly in your IDE. Generate the sample APKs first, because the upload request reads `test-data/sample-app-v1.0.0.apk`.

---

## ⚙️ Test Run Worker (Android Studio emulator + Appium)

Users only upload an APK on the web page. Queued test runs are picked up by a background worker
inside the backend and run on the **Android Studio emulator running on the same machine as the
backend**, through Appium (UiAutomator2). The backend finds the emulator by itself through `adb`,
and before every run it uninstalls the previous build and has Appium install the uploaded APK
fresh, so each run starts from a clean app. Runs go **one at a time** because they share the one
emulator.

The **App Versions** and **Test Runs** pages show a status bar: green when the emulator and
Appium are ready, amber with the exact fix when something is missing (no emulator, emulator still
booting, Appium not running, adb not found). While it is amber, queued runs stay `QUEUED` and start
on their own once everything is up. The same check is available at `GET /api/v1/runner/device`
(`?refresh=true` to re-check now).

### One-time setup on Windows

1. **Install Android Studio** from <https://developer.android.com/studio> and open it once so it
   downloads the Android SDK (it goes to `%LOCALAPPDATA%\Android\Sdk`).
2. **Create a virtual phone:** Android Studio → **More Actions / Tools → Device Manager** →
   **Create Virtual Device** → pick e.g. *Pixel 7* → a system image with **Google APIs**
   (API 34 is a good choice) → Finish.
3. **Set `ANDROID_HOME` and put adb on PATH** (Appium needs both). In PowerShell, then open a new
   terminal so they take effect:
   ```powershell
   $sdk = "$env:LOCALAPPDATA\Android\Sdk"
   [Environment]::SetEnvironmentVariable("ANDROID_HOME", $sdk, "User")
   $userPath = [Environment]::GetEnvironmentVariable("Path", "User")
   [Environment]::SetEnvironmentVariable("Path", "$userPath;$sdk\platform-tools", "User")
   ```
   Java 17 must also be installed with `JAVA_HOME` set (the backend already needs it).
4. **Install Node.js 18+** from <https://nodejs.org>, then Appium and its Android driver:
   ```powershell
   npm install -g appium
   appium driver install uiautomator2
   ```

### Every time you test

1. **Start the emulator:** Android Studio → Device Manager → press ▶ next to your virtual phone,
   and wait for the Android home screen. (Without opening Android Studio:
   `& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -list-avds`, then
   `& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd <name>`.)
2. **Check adb sees it:** `adb devices` should list `emulator-5554   device`.
3. **Start Appium** in its own terminal and leave it open: `appium`
4. **Start the platform** (`.\start.ps1` or `start.bat`) and open the web page. The status bar on
   the Test Runs page should be green.
5. Upload the APK on **App Versions**, then trigger a pipeline run or a test run. Watch the
   emulator: the app is installed, the steps run, and results come back on the page.

macOS / Linux work the same way; the SDK is in `~/Library/Android/sdk` or `~/Android/Sdk`.

### Results

Each run records per-step results, the device it ran on, a `run.log` artifact and, on failure,
a `failure.png` screenshot. `FAILED` means the app misbehaved (`LOCATOR_NOT_FOUND`,
`ASSERTION_FAILED`, `TIMEOUT`, `CRASH`); `ERROR` means the run could not be carried out
(`ENVIRONMENT`, e.g. Appium not running, or `INVALID_STEP`). Runs linked to a pipeline run update
its status and pass counts.

Supported step actions: `CLICK`, `TYPE`, `ASSERT` (optional expected text in `value`), `WAIT`
(target, or milliseconds in `value`), `SWIPE` (`UP`/`DOWN`/`LEFT`/`RIGHT`) and `BACK`. Targets are
resource ids by default; `xpath=…` or `//…`, `~label` / `accessibilityId=…`, `text=…`, `class=…`
and `uiautomator=…` are also accepted.

| Variable | Default | Meaning |
|----------|---------|---------|
| `APPIUM_URL` | `http://localhost:4723` | Appium server |
| `APPIUM_UDID` | _(auto)_ | adb serial to pin one device; blank picks the running emulator |
| `ADB_PATH` | _(auto)_ | Full path to `adb.exe` if it is not under `ANDROID_HOME` or the default SDK folder |
| `DEVICE_WAIT_FOR_DEVICE` | `true` | Keep runs `QUEUED` until emulator + Appium are up (`false` = fail them with `ENVIRONMENT`) |
| `DEVICE_UNINSTALL_BEFORE_RUN` | `true` | Uninstall the app before each run for a clean install |
| `RUNNER_EXECUTOR` | `appium` | `dry-run` validates steps without a device |
| `RUNNER_ENABLED` | `true` | Turn the worker off |
| `RUNNER_MAX_CONCURRENT_RUNS` | `1` | Forced to 1 with `appium` (one emulator, one test at a time) |
| `RUNNER_MAX_RUN_DURATION_SECONDS` | `900` | Runs stuck longer are marked `ERROR` |

### Troubleshooting

| Status bar says | Fix |
|-----------------|-----|
| *No Android emulator is running* | Start a virtual device in Android Studio's Device Manager |
| *Emulator … is still starting up* | Wait for the home screen; runs start on their own |
| *Appium is not running at http://localhost:4723* | Run `appium` in a terminal and keep it open |
| *adb was not found* | Install Android Studio, or set `ANDROID_HOME` / `ADB_PATH` |
| Run fails with *Could not find adb* / *ANDROID_HOME* in `run.log` | Appium was started before `ANDROID_HOME` was set: close it and run `appium` in a new terminal |

## 📐 REST API Endpoints Overview

| Method | Endpoint | Description |
|--------|----------|-------------|
| `POST` | `/api/v1/auth/register` | Register new user account |
| `POST` | `/api/v1/auth/login` | Authenticate and get JWT Bearer token |
| `GET`  | `/api/v1/projects` | List projects accessible to current user |
| `POST` | `/api/v1/projects` | Create a new project |
| `GET`  | `/api/v1/projects/{id}` | Get project details |
| `GET`  | `/api/v1/projects/{id}/app-versions` | List app versions for a project |
| `POST` | `/api/v1/projects/{id}/app-versions` | Register new Android app version |
| `POST` | `/api/v1/projects/{id}/app-versions/{vId}/upload` | **Upload APK binary file** |
| `GET`  | `/api/v1/projects/{id}/test-cases` | List all test cases for a project |
| `POST` | `/api/v1/projects/{id}/test-cases` | Create a structured test case |
| `GET`  | `/api/v1/test-cases/{id}` | Get test case by ID |
| `POST` | `/api/v1/test-cases/{id}/test-runs` | Queue a test execution run |
| `GET`  | `/api/v1/test-cases/{id}/test-runs` | List execution history for test case |
| `GET`  | `/api/v1/test-runs/{id}` | Get detailed test run status |
| `POST` | `/api/v1/test-runs/{id}/cancel` | Cancel a test run that is still queued |
| `POST` | `/api/v1/projects/{id}/pipeline-runs` | Trigger CI/CD automated pipeline run |
| `GET`  | `/api/v1/projects/{id}/pipeline-runs` | List CI/CD pipeline runs |
| `POST` | `/api/v1/projects/{id}/security-scans` | Queue security vulnerability scan |
| `GET`  | `/api/v1/projects/{id}/security-scans` | List security scans |
| `POST` | `/api/v1/projects/{id}/run-quality-analysis` | **Automated Defect Analysis** (MobSF static scan of the uploaded APK, Gemini fix suggestions, latest real test results and healing proposal for the version) |
| `GET`  | `/api/v1/projects/{id}/healing-proposals` | Self-healing proposals with ranked candidates, confidence and audit trail ([docs/self-healing.md](docs/self-healing.md)) |
| `POST` | `/api/v1/healing-proposals/{id}/approve` | Apply a verified locator repair to the test case |
| `POST` | `/api/v1/healing-proposals/{id}/reject` | Reject a repair; the test case stays unchanged |
| `GET`  | `/api/v1/projects/{id}/dashboard` | Aggregated metrics & quality analytics |
| `GET`  | `/swagger-ui.html` | Swagger UI documentation |
| `GET`  | `/actuator/health` | Spring Boot Actuator Health Check |
