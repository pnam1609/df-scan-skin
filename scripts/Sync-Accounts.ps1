[CmdletBinding()]
param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot '..\forge-bot\accounts.json'),
    [string]$Serial = 'bd0f2bac',
    [string]$AdbPath = (Join-Path $PSScriptRoot '..\.devtools\sdk\platform-tools\adb.exe'),
    [int]$Port = 61083
)

$ErrorActionPreference = 'Stop'
$document = Get-Content -LiteralPath (Resolve-Path -LiteralPath $ConfigPath).Path -Raw | ConvertFrom-Json
if ($document -is [array]) {
    $accounts = @($document)
} elseif ($null -ne $document.PSObject.Properties['accounts'] -and $document.accounts -is [array]) {
    $accounts = @($document.accounts)
} else {
    throw 'Expected an accounts array.'
}
$labels = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
foreach ($account in $accounts) {
    if ([string]::IsNullOrWhiteSpace($account.label) -or $account.label.Contains('|') -or -not $labels.Add($account.label)) {
        throw 'Each account must have a nonempty, unique label without |.'
    }
}

& $AdbPath -s $Serial forward "tcp:$Port" "tcp:$Port"
if ($LASTEXITCODE -ne 0) { throw 'Could not forward the device bridge port.' }
$request = @{ id = 1; cmd = 'set_accounts'; accounts = @($accounts) } | ConvertTo-Json -Depth 8 -Compress
$client = [System.Net.Sockets.TcpClient]::new()
try {
    $client.Connect('127.0.0.1', $Port)
    $client.ReceiveTimeout = 15000
    $client.SendTimeout = 15000
    $stream = $client.GetStream()
    $writer = [System.IO.StreamWriter]::new($stream, [System.Text.UTF8Encoding]::new($false), 1024, $true)
    $writer.WriteLine($request)
    $writer.Flush()
    $reader = [System.IO.StreamReader]::new($stream, [System.Text.Encoding]::UTF8, $false, 1024, $true)
    $response = $reader.ReadLine() | ConvertFrom-Json
    if (-not $response.ok) { throw 'The app did not accept the account configuration.' }
    Write-Output "Synced $($accounts.Count) accounts, including display names, to $Serial."
} finally {
    $client.Dispose()
}
