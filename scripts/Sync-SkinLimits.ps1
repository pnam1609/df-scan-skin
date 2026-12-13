[CmdletBinding()]
param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot '..\skin_limits.json'),
    [string]$Serial = 'bd0f2bac',
    [string]$AdbPath = '',
    [switch]$ValidateOnly
)

$ErrorActionPreference = 'Stop'
$configFile = (Resolve-Path -LiteralPath $ConfigPath).Path
$document = Get-Content -LiteralPath $configFile -Raw | ConvertFrom-Json

function Assert-Amount {
    param($Amount, [string]$Label)
    if (($Amount -isnot [int] -and $Amount -isnot [long]) -or $Amount -le 0 -or $Amount -gt [int]::MaxValue) {
        throw "$Label must be a positive integer, for example 3500 (not 3k5)."
    }
}

function Assert-Limits {
    param($Values, [string]$Label)
    if ($Values -isnot [pscustomobject]) { throw "$Label must contain alert and report." }
    Assert-Amount $Values.report "$Label.report"
    if ($document.version -eq 1) {
        Assert-Amount $Values.alert "$Label.alert"
    } else {
        if ($Values.alert -isnot [pscustomobject]) { throw "$Label.alert must contain S/A/B/C." }
        $grades = @('S', 'A', 'B', 'C')
        $actual = @($Values.alert.PSObject.Properties.Name)
        foreach ($grade in $grades) {
            if ($actual -cnotcontains $grade) { throw "$Label.alert.$grade is required." }
            Assert-Amount $Values.alert.$grade "$Label.alert.$grade"
        }
        if (@($actual | Where-Object { $grades -cnotcontains $_ }).Count -gt 0) { throw "$Label.alert only supports S/A/B/C." }
    }
}

function Assert-TierIvLimits {
    param($Values, [string]$Label)
    if ($Values -isnot [pscustomobject]) { throw "$Label must contain alert and report objects." }
    $grades = @('S', 'A', 'B', 'C')
    if ($Values.alert -isnot [pscustomobject]) { throw "$Label.alert must be an object keyed by S/A/B/C." }
    foreach ($grade in $Values.alert.PSObject.Properties) {
        if ($grades -cnotcontains $grade.Name) { throw "$Label.alert only supports S/A/B/C." }
        Assert-Amount $grade.Value "$Label.alert.$($grade.Name)"
    }
    if ($Values.report -isnot [pscustomobject]) { throw "$Label.report must contain S/A/B/C." }
    $actual = @($Values.report.PSObject.Properties.Name)
    foreach ($grade in $grades) {
        if ($actual -cnotcontains $grade) { throw "$Label.report.$grade is required." }
        Assert-Amount $Values.report.$grade "$Label.report.$grade"
    }
    if (@($actual | Where-Object { $grades -cnotcontains $_ }).Count -gt 0) { throw "$Label.report only supports S/A/B/C." }
}

if (($document.version -isnot [int] -and $document.version -isnot [long]) -or $document.version -notin @(1, 2)) {
    throw 'skin_limits.json version must be 1 or 2.'
}
Assert-Limits $document.defaults 'defaults'
if ($document.skins -isnot [pscustomobject]) { throw 'skins must be an object keyed by weapon code.' }
$skinProperties = @($document.skins.PSObject.Properties)
if ($skinProperties.Count -eq 0) { throw 'skins must not be empty.' }
$codes = @{}
foreach ($skin in $skinProperties) {
    $code = $skin.Name.Trim().ToUpperInvariant().Replace(' ', '').Replace('-', '')
    if ($code -eq 'QBZ' -or $code -eq 'QBZ951') { $code = 'QBZ95' }
    if (-not $code -or $codes.ContainsKey($code)) { throw "Empty or duplicate weapon code: $($skin.Name)" }
    $codes[$code] = $true
    Assert-Limits $skin.Value "skins.$($skin.Name)"
}

# Android treats absent optional objects as defaults; validate every object it actually parses.
if ($document.tierIV -is [pscustomobject]) {
    if ($document.tierIV.defaults -is [pscustomobject]) {
        Assert-TierIvLimits $document.tierIV.defaults 'tierIV.defaults'
    }
    if ($document.tierIV.skins -is [pscustomobject]) {
        $tierIvCodes = @{}
        foreach ($skin in $document.tierIV.skins.PSObject.Properties) {
            $code = $skin.Name.Trim().ToLowerInvariant()
            if ($code -cnotmatch '^[a-z0-9_]+$' -or $tierIvCodes.ContainsKey($code)) {
                throw "Invalid or duplicate Tier IV skin identity: $($skin.Name)"
            }
            $tierIvCodes[$code] = $true
            Assert-TierIvLimits $skin.Value "tierIV.skins.$($skin.Name)"
        }
    }
}

if ($ValidateOnly) {
    Write-Output "Valid version $($document.version): $($skinProperties.Count) weapon limits."
    return
}

if (-not $AdbPath) {
    $command = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command) { $AdbPath = $command.Source }
}
if (-not $AdbPath) {
    $workspaceRoot = Split-Path -Parent $PSScriptRoot
    $candidates = @((Join-Path $workspaceRoot '.devtools\sdk\platform-tools\adb.exe'))
    if ($env:ANDROID_HOME) { $candidates += Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' }
    if ($env:LOCALAPPDATA) {
        $packages = Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages'
        if (Test-Path -LiteralPath $packages) {
            foreach ($package in Get-ChildItem -LiteralPath $packages -Directory -Filter 'Google.PlatformTools_*') {
                $candidates += Join-Path $package.FullName 'platform-tools\adb.exe'
            }
        }
    }
    $AdbPath = $candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
}
if (-not $AdbPath) { throw 'ADB not found. Supply -AdbPath with the full path to adb.exe.' }

$deviceDirectory = '/sdcard/Android/data/com.dfscan.fbotbridge/files'
$deviceFile = "$deviceDirectory/skin_limits.json"
$stagedFile = "$deviceFile.upload"
& $AdbPath -s $Serial shell mkdir -p $deviceDirectory
if ($LASTEXITCODE -ne 0) { throw 'Could not access the device config directory.' }
& $AdbPath -s $Serial push $configFile $stagedFile
if ($LASTEXITCODE -ne 0) { throw 'Could not upload skin_limits.json.' }
& $AdbPath -s $Serial shell mv $stagedFile $deviceFile
if ($LASTEXITCODE -ne 0) { throw 'Could not replace the device config file.' }

Write-Output "Synced $($skinProperties.Count) weapon limits to $Serial at $deviceFile"
Write-Output 'No app was started, no scan was run, and no APK rebuild was performed.'
