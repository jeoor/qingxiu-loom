$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$configPath = Join-Path $root 'config/local.properties'
if (-not (Test-Path -LiteralPath $configPath)) { throw 'Missing config/local.properties.' }
$config = @{}
Get-Content -LiteralPath $configPath | ForEach-Object {
    if ($_ -match '^([A-Z0-9_]+)=(.*)$') { $config[$matches[1]] = $matches[2] }
}
foreach ($key in @('DEEPSEEK_API_KEY','AGENT_INTERNAL_TOKEN')) {
    if (-not $config[$key]) { throw "Missing $key in config/local.properties." }
}
if (-not (Get-Command node -ErrorAction SilentlyContinue)) { throw 'Node.js is required for the AI service.' }
$agentPort = if ($env:AGENT_PORT) { $env:AGENT_PORT } elseif ($config['AI_PORT']) { $config['AI_PORT'] } else { '8787' }
$aiHealthUrl = "http://127.0.0.1:$agentPort/health"

try {
    $health = Invoke-RestMethod -Uri 'http://127.0.0.1:8787/health' -TimeoutSec 1 -Proxy $null
    if ($health.ok) { Write-Output 'AI service is already running on http://127.0.0.1:8787.'; return }
} catch { }

$env:DEEPSEEK_API_KEY = $config['DEEPSEEK_API_KEY']
$env:AGENT_INTERNAL_TOKEN = $config['AGENT_INTERNAL_TOKEN']
$env:DEEPSEEK_MODEL = if ($config['DEEPSEEK_MODEL']) { $config['DEEPSEEK_MODEL'] } else { 'deepseek-flash' }
$env:AGENT_PORT = $agentPort
$port = if ($config['PORT']) { $config['PORT'] } else { '8080' }
$env:AGENT_JAVA_URL = "http://127.0.0.1:$port"

$runtime = Join-Path $root '.runtime'
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
$outLog = Join-Path $runtime 'ai.out.log'
$errLog = Join-Path $runtime 'ai.err.log'
$node = (Get-Command node).Source
$process = Start-Process -FilePath $node -ArgumentList @('src/server.mjs') -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
Set-Content -LiteralPath (Join-Path $runtime 'ai.pid') -Value $process.Id -Encoding ASCII

$ready = $false
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    if ($process.HasExited) { break }
    try {
        $health = Invoke-RestMethod -Uri $aiHealthUrl -TimeoutSec 1 -Proxy $null
        if ($health.ok) { $ready = $true; break }
    } catch { }
    Start-Sleep -Milliseconds 250
}
if (-not $ready) {
    $tail = if (Test-Path -LiteralPath $errLog) { Get-Content -LiteralPath $errLog -Tail 8 | Out-String } else { '' }
    throw "AI service failed to start. Check .runtime/ai.err.log. $tail"
}
Write-Output "AI service is ready on http://127.0.0.1:$agentPort."
