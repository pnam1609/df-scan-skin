[CmdletBinding()]
param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot '..\cloud.json'),
    [string]$Serial = '',
    [string]$AdbPath = '',
    [int]$Port = 0,
    [switch]$ValidateOnly,
    [switch]$SyncNow
)

$ErrorActionPreference = 'Stop'

function Read-DotEnv {
    param([string]$Path)
    $map = @{}
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $map }
    foreach ($line in Get-Content -LiteralPath $Path) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
        $idx = $trimmed.IndexOf('=')
        if ($idx -le 0) { continue }
        $k = $trimmed.Substring(0, $idx).Trim()
        $v = $trimmed.Substring($idx + 1).Trim().Trim('"').Trim("'")
        $map[$k] = $v
    }
    return $map
}

$workspaceRoot = Split-Path -Parent $PSScriptRoot
$dotenv = Read-DotEnv (Join-Path $workspaceRoot '.env')

if (-not $Serial) {
    if ($env:ADB_SERIAL) { $Serial = $env:ADB_SERIAL }
    elseif ($dotenv['ADB_SERIAL']) { $Serial = $dotenv['ADB_SERIAL'] }
    else { $Serial = 'bd0f2bac' }
}
if ($Port -le 0) {
    if ($env:FBOT_PORT -and [int]::TryParse($env:FBOT_PORT, [ref]$Port)) { }
    elseif ($dotenv['FBOT_PORT'] -and [int]::TryParse($dotenv['FBOT_PORT'], [ref]$Port)) { }
    else { $Port = 64749 }
}

if (-not (Test-Path -LiteralPath $ConfigPath -PathType Leaf)) {
    throw "Cloud config file not found: $ConfigPath. Copy cloud.example.json to cloud.json and fill in cloud_url + device_token."
}
$configFile = (Resolve-Path -LiteralPath $ConfigPath).Path
$doc = Get-Content -LiteralPath $configFile -Raw -Encoding UTF8 | ConvertFrom-Json

$cloudUrl = ''
if ($null -ne $doc.PSObject.Properties['cloud_url']) { $cloudUrl = [string]$doc.cloud_url }
elseif ($null -ne $doc.PSObject.Properties['url']) { $cloudUrl = [string]$doc.url }
$cloudUrl = $cloudUrl.Trim().TrimEnd('/')

$deviceToken = ''
if ($null -ne $doc.PSObject.Properties['device_token']) { $deviceToken = [string]$doc.device_token }
elseif ($null -ne $doc.PSObject.Properties['token']) { $deviceToken = [string]$doc.token }
$deviceToken = $deviceToken.Trim()

$enabled = $true
if ($null -ne $doc.PSObject.Properties['enabled'] -and $null -ne $doc.enabled) {
    $enabled = [bool]$doc.enabled
}

if (-not $cloudUrl -or $cloudUrl -notmatch '^https?://[^\s/]+' -or $cloudUrl -match 'YOUR-SUBDOMAIN|example\.com') {
    throw 'cloud_url is missing, invalid, or still uses a placeholder value.'
}
if (-not $deviceToken -or $deviceToken.Length -lt 16 -or $deviceToken -match 'REPLACE_WITH_TOKEN|EXAMPLE') {
    throw 'device_token is missing, too short, or still uses a placeholder value.'
}

$maskedToken = if ($deviceToken.Length -gt 8) { '***' + $deviceToken.Substring($deviceToken.Length - 6) } else { '****' }

if ($ValidateOnly) {
    Write-Output "Valid Cloud config: url=$cloudUrl, token=$maskedToken, enabled=$enabled"
    return
}

if (-not $AdbPath) {
    $candidates = @((Join-Path $workspaceRoot '.devtools\sdk\platform-tools\adb.exe'))
    $cmd = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { $candidates += $cmd.Source }
    if ($env:ANDROID_HOME) { $candidates += Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' }
    $AdbPath = $candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
}
if (-not $AdbPath) { throw 'ADB not found. Supply -AdbPath or add adb to PATH.' }

& $AdbPath -s $Serial forward "tcp:$Port" 'tcp:61083' | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Could not forward local port $Port to device $Serial bridge port 61083." }

function Invoke-Bridge {
    param([hashtable]$Payload)
    $json = $Payload | ConvertTo-Json -Depth 6 -Compress
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $client.Connect('127.0.0.1', $Port)
        $client.ReceiveTimeout = 25000
        $client.SendTimeout = 15000
        $stream = $client.GetStream()
        $writer = [System.IO.StreamWriter]::new($stream, [System.Text.UTF8Encoding]::new($false), 1024, $true)
        $writer.WriteLine($json)
        $writer.Flush()
        $reader = [System.IO.StreamReader]::new($stream, [System.Text.UTF8Encoding]::new($false), $false, 1024, $true)
        $line = $reader.ReadLine()
        if (-not $line) { throw 'Empty response from Fbot Bridge.' }
        return ($line | ConvertFrom-Json)
    } finally {
        $client.Dispose()
    }
}

$req = @{
    id = 1
    cmd = 'cloud_set'
    url = $cloudUrl
    token = $deviceToken
    enabled = $enabled
    sync = [bool]$SyncNow
    local_override = $true
}
$resp = Invoke-Bridge $req
if (-not $resp.ok) {
    throw "Fbot Bridge rejected Cloud configuration: $($resp.detail)"
}
Write-Output "Synced Cloud config to $Serial (url=$cloudUrl, token=$maskedToken, enabled=$enabled, detail=$($resp.detail))."
