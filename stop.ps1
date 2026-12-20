$ErrorActionPreference = 'Stop'
$stateFile = Join-Path $PSScriptRoot '.runtime/app.json'
$aiStop = Join-Path $PSScriptRoot 'ai-service/stop.ps1'
if (Test-Path -LiteralPath $aiStop) { try { & $aiStop } catch { Write-Warning "AI service did not stop: $($_.Exception.Message)" } }
if (-not (Test-Path -LiteralPath $stateFile)) { Write-Output 'Qingxiu is not running under this launcher.'; return }
$state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
if (-not $state.pid -or -not $state.instanceId) { throw 'Invalid application state. No process was stopped.' }
$appProcess = Get-Process -Id $state.pid -ErrorAction SilentlyContinue
if ($appProcess) {
    if (-not $state.processStartedTicks -or $appProcess.ProcessName -notin @('java','javaw') -or $appProcess.StartTime.ToUniversalTime().Ticks.ToString() -ne $state.processStartedTicks) {
        throw 'Process identity does not match this project. No process was stopped.'
    }
    Stop-Process -Id $state.pid
    Write-Output "Stopped Qingxiu instance on port $($state.port)."
} else { Write-Output 'The recorded Qingxiu process has already exited.' }
Remove-Item -LiteralPath $stateFile
