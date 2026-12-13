# Set process-local Android build variables for the extracted project-local .devtools tree.
# Dot-source this file from PowerShell; no user or machine environment settings are changed.
param([string]$ToolchainRoot = (Join-Path (Split-Path -Parent $PSScriptRoot) '.devtools'))
$jdk = Get-ChildItem -LiteralPath (Join-Path $ToolchainRoot 'jdk17') -Directory -ErrorAction Stop | Select-Object -First 1
$sdk = Join-Path $ToolchainRoot 'sdk'
$gradle = Join-Path $ToolchainRoot 'gradle\gradle-8.13\bin'
if (-not (Test-Path -LiteralPath (Join-Path $jdk.FullName 'bin\javac.exe'))) { throw "JDK compiler not found under $($jdk.FullName)" }
if (-not (Test-Path -LiteralPath (Join-Path $sdk 'cmdline-tools\latest\bin\sdkmanager.bat'))) { throw "Android command-line tools not found under $sdk" }
if (-not (Test-Path -LiteralPath (Join-Path $gradle 'gradle.bat'))) { throw "Gradle 8.13 not found under $gradle" }
$env:JAVA_HOME = $jdk.FullName
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:Path = "$($jdk.FullName)\bin;$gradle;$sdk\cmdline-tools\latest\bin;$sdk\platform-tools;$env:Path"
Write-Host "Process-local toolchain selected: JDK $(& (Join-Path $jdk.FullName 'bin\java.exe') -version 2>&1 | Select-Object -First 1), Gradle 8.13, SDK $sdk"