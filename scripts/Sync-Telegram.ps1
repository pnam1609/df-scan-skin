[CmdletBinding()]
param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot '..\telegram.json'),
    [string]$Serial = '',
    [string]$AdbPath = '',
    [int]$Port = 0,
    [switch]$ValidateOnly,
    [switch]$SendTest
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
    throw "Telegram config file not found: $ConfigPath. Copy telegram.example.json to telegram.json and fill in bot_token + chat_id."
}
$configFile = (Resolve-Path -LiteralPath $ConfigPath).Path
$doc = Get-Content -LiteralPath $configFile -Raw -Encoding UTF8 | ConvertFrom-Json

$token = ''
if ($null -ne $doc.PSObject.Properties['bot_token']) { $token = [string]$doc.bot_token }
elseif ($null -ne $doc.PSObject.Properties['token']) { $token = [string]$doc.token }
$token = $token.Trim()
if ($token.StartsWith('bot')) { $token = $token.Substring(3).Trim() }

$chatId = ''
if ($null -ne $doc.PSObject.Properties['chat_id']) { $chatId = [string]$doc.chat_id }
elseif ($null -ne $doc.PSObject.Properties['chat']) { $chatId = [string]$doc.chat }
$chatId = $chatId.Trim()

$threadId = 0L
if ($null -ne $doc.PSObject.Properties['message_thread_id'] -and $null -ne $doc.message_thread_id -and -not [string]::IsNullOrWhiteSpace([string]$doc.message_thread_id)) {
    if (-not [long]::TryParse([string]$doc.message_thread_id, [ref]$threadId) -or $threadId -le 0) {
        throw 'message_thread_id must be a positive integer or null.'
    }
}

if (-not $token -or $token -notmatch '^\d+:[A-Za-z0-9_-]{20,}$' -or $token -match 'ExampleBotToken|YOUR_BOT_TOKEN') {
    throw 'bot_token is missing, invalid, or still uses a placeholder value.'
}
if (-not $chatId -or $chatId -notmatch '^-?\d+$' -or $chatId -eq '-1001234567890') {
    throw 'chat_id must be a real numeric Telegram user/group ID (e.g. -100xxxxxxxxxx) and not the example placeholder.'
}

$maskedChat = if ($chatId.Length -gt 5) { ('*' * ($chatId.Length - 4)) + $chatId.Substring($chatId.Length - 4) } else { $chatId }
$groupNote = if ($null -ne $doc.PSObject.Properties['group_name'] -and $doc.group_name) { " ($($doc.group_name))" } else { '' }
$threadNote = if ($threadId -gt 0) { ", topic=$threadId" } else { '' }

if ($ValidateOnly) {
    Write-Output "Valid Telegram config: chat=$maskedChat$threadNote$groupNote"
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
        $client.ReceiveTimeout = 20000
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

$req = @{ id = 1; cmd = 'tg_set'; token = $token; chat = $chatId; message_thread_id = $threadId }
$resp = Invoke-Bridge $req
if (-not $resp.ok) { throw 'Fbot Bridge rejected Telegram configuration.' }
Write-Output "Synced Telegram config to $Serial (chat=$maskedChat$threadNote$groupNote)."

if ($SendTest) {
    $testResp = Invoke-Bridge @{ id = 2; cmd = 'tg_test' }
    if (-not $testResp.ok) {
        throw "Telegram test message failed: $($testResp.detail)"
    }
    Write-Output "Telegram test message sent successfully to $maskedChat$threadNote."
}
