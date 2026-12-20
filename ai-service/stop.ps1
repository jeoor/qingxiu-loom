$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$pidPath = Join-Path $root '.runtime/ai.pid'
$agentPort = '8787'
$configPath = Join-Path $root 'config/local.properties'
if (Test-Path -LiteralPath $configPath) {
    Get-Content -LiteralPath $configPath | ForEach-Object {
        if ($_ -match '^AI_PORT=(\d+)$') { $agentPort = $matches[1] }
    }
}
if ($env:AGENT_PORT) { $agentPort = $env:AGENT_PORT }
$stopped = $false
if (Test-Path -LiteralPath $pidPath) {
    $nodePid = (Get-Content -LiteralPath $pidPath -Raw).Trim()
    $process = Get-Process -Id $nodePid -ErrorAction SilentlyContinue
    if ($process -and $process.ProcessName -eq 'node') {
        Stop-Process -Id $process.Id -Force
        $stopped = $true
    }
    Remove-Item -LiteralPath $pidPath -Force -ErrorAction SilentlyContinue
}
if (-not $stopped) {
    $listener = Get-NetTCPConnection -LocalPort $agentPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($listener) {
        $process = Get-Process -Id $listener.OwningProcess -ErrorAction SilentlyContinue
        if ($process -and $process.ProcessName -eq 'node') {
            Stop-Process -Id $process.Id -Force
            $stopped = $true
        }
    }
}
if ($stopped) { Write-Output 'Stopped the AI service.' } else { Write-Output 'AI service is not running.' }
