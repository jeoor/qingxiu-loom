$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $statePath = Join-Path $PSScriptRoot '.runtime/app.json'
    if (-not (Test-Path -LiteralPath $statePath)) { Write-Output 'Preview: stopped or not managed. Start: .\start.ps1 -NoBrowser'; return }
    $state = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
    $running = Get-Process -Id $state.pid -ErrorAction SilentlyContinue
    if ($running -and $state.processStartedTicks -and $running.StartTime.ToUniversalTime().Ticks.ToString() -eq $state.processStartedTicks) {
        Write-Output "Preview: running at $($state.url) (PID $($state.pid))"
    } else { Write-Output 'Preview: recorded process is no longer running. Use start.ps1.' }
    Write-Output 'Resume: AGENTS.md -> TASKS.md -> docs/handoff.md'
} finally { Pop-Location }
