<#
=============================================================================
 Generates the placeholder APKs used by the demo and test-api scripts.

 APKs are gitignored on purpose (*.apk), so they are built locally instead of
 being committed. Each file is a tiny ZIP (APKs are ZIP archives) holding a
 text manifest. It contains no code and cannot be installed on a device; the
 backend only stores it and computes its SHA-256, which is all the demo needs.

 Usage: .\scripts\generate-sample-apks.ps1 [-Force]
=============================================================================
#>
param([switch]$Force)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$out  = Join-Path $root "test-data"
New-Item -ItemType Directory -Force -Path $out | Out-Null

function New-SampleApk([string]$Name, [string]$Version, [int]$Code) {
    $target = Join-Path $out $Name
    if ((Test-Path $target) -and -not $Force) {
        Write-Host "  = $Name already exists (use -Force to rebuild)"
        return
    }
    $work = Join-Path ([System.IO.Path]::GetTempPath()) ("maqp-" + [guid]::NewGuid())
    New-Item -ItemType Directory -Force -Path (Join-Path $work "META-INF") | Out-Null
    @"
<?xml version="1.0" encoding="utf-8"?>
<!-- MAQP placeholder APK: not a real Android app. -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="com.example.calculator"
    android:versionCode="$Code"
    android:versionName="$Version">
  <application android:label="Calculator (MAQP sample)" />
</manifest>
"@ | Set-Content -Path (Join-Path $work "AndroidManifest.xml") -Encoding UTF8
    "Manifest-Version: 1.0`nCreated-By: MAQP generate-sample-apks`n" |
        Set-Content -Path (Join-Path $work "META-INF\MANIFEST.MF") -Encoding ASCII

    $zip = "$target.zip"
    if (Test-Path $zip) { Remove-Item $zip -Force }
    if (Test-Path $target) { Remove-Item $target -Force }
    Compress-Archive -Path (Join-Path $work "*") -DestinationPath $zip
    Move-Item $zip $target
    Remove-Item $work -Recurse -Force
    Write-Host "  + $Name ($((Get-Item $target).Length) bytes)"
}

Write-Host "Generating placeholder APKs in test-data\ ..."
New-SampleApk "sample-app-v1.0.0.apk" "1.0.0" 1
New-SampleApk "sample-app-v2.0.0.apk" "2.0.0" 2
New-SampleApk "defect-test-app.apk"   "1.0.0-defect" 100
Write-Host "Done."
