# Qingxiu AI service launcher for Windows (Windows PowerShell 5.1+).
# Loads config\ai.env, starts node src\server.mjs, records .runtime\ai.pid and waits.
# It is installed at <AppHome>\ai-service\run-ai.ps1 and normally started by the
# "QingxiuAI" scheduled task created by install.ps1.
[CmdletBinding()]
param(
    [string]$EnvFile = '',
    [string]$NodePath = '',
    [string]$PidFile = ''
)

$ErrorActionPreference = 'Stop'
$AiDir = $PSScriptRoot
$AppHome = Split-Path -Parent $AiDir
if (-not $EnvFile) { $EnvFile = Join-Path $AppHome 'config\ai.env' }
if (-not (Test-Path -LiteralPath $EnvFile)) { throw "AI env file not found: $EnvFile" }

function Read-EnvFile([string]$Path) {
    $map = @{}
    foreach ($line in (Get-Content -LiteralPath $Path -Encoding UTF8)) {
        if ($line -match '^\s*#') { continue }
        $m = [regex]::Match($line, '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$')
        if (-not $m.Success) { continue }
        $key = $m.Groups[1].Value.ToUpperInvariant()
        $value = $m.Groups[2].Value.Trim()
        if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        $map[$key] = $value
    }
    return $map
}

$settings = Read-EnvFile $EnvFile
foreach ($key in $settings.Keys) {
    if ($settings[$key] -like '*REPLACE_WITH*') { throw "AI env still contains a placeholder: $key" }
}
if (-not $NodePath) {
    if ($env:QINGXIU_NODE) { $NodePath = $env:QINGXIU_NODE }
    else {
        $cmd = Get-Command node -ErrorAction SilentlyContinue
        if ($cmd) { $NodePath = $cmd.Source }
    }
}
if (-not $NodePath -or -not (Test-Path -LiteralPath $NodePath)) { throw 'node.exe not found; pass -NodePath or install Node.js 22.19+.' }
if (-not (Test-Path -LiteralPath (Join-Path $AiDir 'src\server.mjs'))) { throw "AI service entry is missing: $AiDir\src\server.mjs" }
if (-not (Test-Path -LiteralPath (Join-Path $AiDir 'node_modules'))) { throw "AI dependencies are missing; run npm ci in $AiDir." }

foreach ($key in $settings.Keys) {
    [Environment]::SetEnvironmentVariable($key, [string]$settings[$key], 'Process')
}
Set-Location -LiteralPath $AiDir

if (-not $PidFile) { $PidFile = Join-Path $AppHome '.runtime\ai.pid' }
$runtime = Split-Path -Parent $PidFile
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
$outLog = Join-Path $runtime 'ai.out.log'
$errLog = Join-Path $runtime 'ai.err.log'

$process = Start-Process -FilePath $NodePath -ArgumentList @('src/server.mjs') -WorkingDirectory $AiDir -WindowStyle Hidden -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
[System.IO.File]::WriteAllText($PidFile, $process.Id.ToString(), (New-Object System.Text.UTF8Encoding($false)))
try {
    $process.WaitForExit()
    $exitCode = $process.ExitCode
} finally {
    try {
        if (Test-Path -LiteralPath $PidFile) {
            $stored = (Get-Content -LiteralPath $PidFile -Raw).Trim()
            if ($stored -eq [string]$process.Id) { Remove-Item -LiteralPath $PidFile -Force -ErrorAction SilentlyContinue }
        }
    } catch { }
}
exit $exitCode
