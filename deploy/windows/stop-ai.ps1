# Stop the Qingxiu AI scheduled task and its node process.
# Installed at <AppHome>\bin\stop-ai.ps1. Pass -AppHome when running it from the
# release package (deploy\windows\stop-ai.ps1).
[CmdletBinding()]
param(
    [string]$AppHome = '',
    [string]$TaskName = 'QingxiuAI',
    [int]$Port = 0,
    [switch]$Quiet
)

$ErrorActionPreference = 'Continue'
if (-not $AppHome) { $AppHome = Split-Path -Parent $PSScriptRoot }
$pidFile = Join-Path $AppHome '.runtime\ai.pid'

if ($Port -eq 0) {
    $envFile = Join-Path $AppHome 'config\ai.env'
    if (Test-Path -LiteralPath $envFile) {
        foreach ($line in (Get-Content -LiteralPath $envFile -Encoding UTF8)) {
            if ($line -match '^\s*AGENT_PORT\s*=\s*(\d+)\s*$') { $Port = [int]$matches[1]; break }
        }
    }
    if ($Port -eq 0) { $Port = 8787 }
}

$stopped = $false
if (Get-Command Get-ScheduledTask -ErrorAction SilentlyContinue) {
    $task = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    if ($task) {
        try { Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue } catch { }
        $stopped = $true
    }
}

function Stop-OwnNode([int]$ProcessIdValue) {
    $proc = Get-CimInstance Win32_Process -Filter "ProcessId = $ProcessIdValue" -ErrorAction SilentlyContinue
    if (-not $proc) { return $false }
    if ($proc.Name -notmatch '^node(\.exe)?$') { return $false }
    if (-not $proc.CommandLine -or $proc.CommandLine -notmatch 'server\.mjs') { return $false }
    Stop-Process -Id $ProcessIdValue -Force -ErrorAction SilentlyContinue
    return $true
}

if (Test-Path -LiteralPath $pidFile) {
    $stored = ''
    try { $stored = (Get-Content -LiteralPath $pidFile -Raw).Trim() } catch { }
    if ($stored -match '^\d+$') {
        if (Stop-OwnNode ([int]$stored)) { $stopped = $true }
    }
    Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
}

if (-not $stopped) {
    $listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($listener) {
        if (Stop-OwnNode ([int]$listener.OwningProcess)) { $stopped = $true }
    }
}

if (-not $Quiet) {
    if ($stopped) { Write-Output 'Stopped the Qingxiu AI service.' }
    else { Write-Output 'The Qingxiu AI service is not running.' }
}
exit 0
