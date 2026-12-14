<#
.SYNOPSIS
    Restart the adb server and reconnect the wireless-debugging device found over mDNS.

.DESCRIPTION
    Windows machines with many virtual adapters (WSL, VPN, TAP) and software
    sharing UDP 5353 often lose adb's mDNS discovery, so `adb devices` stays
    empty even though wireless debugging is enabled on the phone.

    This script:
      1. restarts the adb server (clears stale mDNS transports),
      2. reads `adb mdns services`,
      3. tries every `_adb-tls-connect._tcp` endpoint until one answers.

.PARAMETER Adb
    Path to adb.exe. Defaults to `adb` on PATH.

.PARAMETER Address
    Manual device IP, used together with -Port to skip mDNS discovery.

.PARAMETER Port
    Manual connect port, used together with -Address.

.PARAMETER KeepServer
    Do not restart the adb server before probing.

.PARAMETER KeepStale
    Keep stale mDNS entries instead of disconnecting them.

.EXAMPLE
    .\adb-connect.ps1

.EXAMPLE
    .\adb-connect.ps1 -Address 192.168.16.19 -Port 40687
#>
[CmdletBinding()]
param(
    [string]$Adb = 'adb',
    [string]$Address,
    [int]$Port = 0,
    [switch]$KeepServer,
    [switch]$KeepStale
)

$ErrorActionPreference = 'Continue'

if (-not (Get-Command $Adb -ErrorAction SilentlyContinue)) {
    Write-Error "adb not found: '$Adb'. Add platform-tools to PATH or pass -Adb 'E:\Android\Sdk\platform-tools\adb.exe'."
    exit 1
}

function Get-AdbDevices {
    & $Adb devices
}

function Test-DevicePresent {
    param([string]$Pattern)
    [bool]((Get-AdbDevices) -match $Pattern)
}

function Get-ConnectEndpoints {
    $result = @()
    $lines = & $Adb mdns services 2>$null
    foreach ($line in $lines) {
        if ($line -notmatch '_adb-tls-connect\._tcp') { continue }
        $parts = $line -split "`t"
        if ($parts.Count -lt 3) { continue }
        if ($parts[1].Trim() -ne '_adb-tls-connect._tcp') { continue }
        $target = $parts[2].Trim()
        $index = $target.LastIndexOf(':')
        if ($index -le 0) { continue }
        $ip = $target.Substring(0, $index).Trim('[', ']')
        $portNumber = 0
        if (-not [int]::TryParse($target.Substring($index + 1), [ref]$portNumber)) { continue }
        $result += [PSCustomObject]@{
            Name    = $parts[0].Trim()
            Address = "${ip}:${portNumber}"
            IP      = $ip
            Port    = $portNumber
        }
    }
    return $result
}

function Test-TcpPort {
    param([string]$Target)
    $index = $Target.LastIndexOf(':')
    if ($index -le 0) { return $false }
    $ip = $Target.Substring(0, $index).Trim('[', ']')
    $portNumber = 0
    if (-not [int]::TryParse($Target.Substring($index + 1), [ref]$portNumber)) { return $false }
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $task = $client.ConnectAsync($ip, $portNumber)
        if (-not $task.Wait(500)) { return $false }
        return $client.Connected
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

Write-Host '[1/3] Restarting adb server...'
if (-not $KeepServer) {
    & $Adb kill-server 2>$null | Out-Null
    Start-Sleep -Seconds 2
    & $Adb start-server 2>$null | Out-Null
    Start-Sleep -Seconds 8
}

Write-Host '[2/3] Discovering endpoints...'
$targets = @()
$manual = $Address -and $Port -gt 0
if ($manual) {
    $targets += [PSCustomObject]@{ Name = ''; Address = "${Address}:${Port}" }
} else {
    $targets = @(Get-ConnectEndpoints)
}

$live = @()
if ($manual -or $KeepStale) {
    $live = $targets
} else {
    foreach ($target in $targets) {
        if (Test-TcpPort $target.Address) {
            $live += $target
        } else {
            Write-Host "  stale: $($target.Name) -> $($target.Address)"
            & $Adb disconnect "$($target.Name)._adb-tls-connect._tcp" 2>$null | Out-Null
            & $Adb disconnect $target.Address 2>$null | Out-Null
        }
    }
}

Write-Host '[3/3] Current devices:'
& $Adb devices

if (Test-DevicePresent '\tdevice\s*$') {
    Write-Host 'Device already online, nothing to do.'
    exit 0
}

if ($live.Count -eq 0) {
    Write-Warning 'No reachable _adb-tls-connect._tcp endpoint. Copy "adb connect ip:port" from QuickSettings, or toggle Wi-Fi / wireless debugging on the phone, then retry.'
    exit 1
}

foreach ($target in $live) {
    Write-Host "  connect $($target.Address)"
    & $Adb connect $target.Address 2>&1 | ForEach-Object { Write-Host "    $_" }
    Start-Sleep -Seconds 2
    if (Test-DevicePresent ([regex]::Escape($target.Address) + '\s+device')) {
        Write-Host "Connected: $($target.Address)"
        & $Adb devices
        exit 0
    }
}

Write-Warning 'Could not connect to any endpoint. Check that phone and PC are on the same subnet, and turn off unused VPN adapters.'
exit 1
