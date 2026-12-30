# Qingxiu DNA one-click Docker launcher: MySQL + web (optional AI).
# First run creates .env with random secrets; delete .env to regenerate.
[CmdletBinding()]
param(
    [ValidateRange(1024, 65535)][int]$Port = 0,
    [switch]$WithAI,
    [switch]$NoBrowser
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    function Get-DotEnv([string]$Name) {
        $path = Join-Path $PSScriptRoot '.env'
        if (-not (Test-Path -LiteralPath $path)) { return '' }
        foreach ($line in Get-Content -LiteralPath $path) {
            if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)\s*$' -and $matches[1] -eq $Name) {
                return $matches[2].Trim()
            }
        }
        return ''
    }

    function Get-Setting([string]$Name, [string]$Default = '') {
        $value = [Environment]::GetEnvironmentVariable($Name)
        if ($value) { return $value }
        $fromFile = Get-DotEnv $Name
        if ($fromFile) { return $fromFile }
        return $Default
    }

    function New-SecretHex {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        return ([BitConverter]::ToString($bytes) -replace '-', '').ToLowerInvariant()
    }

    function New-SecretBase64 {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        return [Convert]::ToBase64String($bytes)
    }

    function Test-DockerEngine {
        $oldPreference = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try { & docker info *> $null } finally { $ErrorActionPreference = $oldPreference }
        return $LASTEXITCODE -eq 0
    }

    function Wait-DockerEngine([int]$Seconds) {
        $deadline = (Get-Date).AddSeconds($Seconds)
        while ((Get-Date) -lt $deadline) {
            if (Test-DockerEngine) { return $true }
            Start-Sleep -Seconds 2
        }
        return (Test-DockerEngine)
    }

    function Ensure-Docker {
        if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
            throw 'Docker CLI not found. Install Docker Desktop (Windows/macOS) or Docker Engine (Linux) first.'
        }
        if (Test-DockerEngine) { return }

        Write-Output 'Docker engine is not running; trying to start Docker Desktop...'
        $oldPreference = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try { & docker desktop start *> $null } finally { $ErrorActionPreference = $oldPreference }

        $candidates = @()
        if ($env:ProgramFiles) { $candidates += (Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe') }
        if (${env:ProgramFiles(x86)}) { $candidates += (Join-Path ${env:ProgramFiles(x86)} 'Docker\Docker\Docker Desktop.exe') }
        if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA 'Programs\DockerDesktop\Docker Desktop.exe') }
        foreach ($candidate in $candidates) {
            if (Test-Path -LiteralPath $candidate) {
                try { Start-Process -FilePath $candidate | Out-Null } catch { }
                break
            }
        }

        if (-not (Wait-DockerEngine 180)) {
            throw 'Docker engine is still not available. Start Docker Desktop, then run this script again.'
        }
    }

    Ensure-Docker

    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & docker compose version *> $null } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -ne 0) {
        throw 'Docker Compose v2 is required (the "docker compose" command).'
    }

    $envPath = Join-Path $PSScriptRoot '.env'
    if (-not (Test-Path -LiteralPath $envPath)) {
        $content = @(
            "MYSQL_ROOT_PASSWORD=$(New-SecretHex)"
            "MIGRATE_PASSWORD=$(New-SecretHex)"
            "DB_PASSWORD=$(New-SecretHex)"
            'WEB_PORT=8080'
            "AGENT_INTERNAL_TOKEN=$(New-SecretHex)"
            "CHAT_ENCRYPTION_KEY=$(New-SecretBase64)"
            'DEEPSEEK_API_KEY='
        ) -join "`n"
        [IO.File]::WriteAllText($envPath, $content + "`n", (New-Object System.Text.UTF8Encoding($false)))
        Write-Output 'Created .env with random secrets (ignored by git; keep it safe).'
    }

    foreach ($name in @('MYSQL_ROOT_PASSWORD', 'MIGRATE_PASSWORD', 'DB_PASSWORD')) {
        if (-not (Get-Setting $name)) {
            throw ".env is missing $name. Delete .env to regenerate it, or restore it from backup."
        }
    }
    if ($WithAI) {
        foreach ($name in @('AGENT_INTERNAL_TOKEN', 'CHAT_ENCRYPTION_KEY', 'DEEPSEEK_API_KEY')) {
            if (-not (Get-Setting $name)) {
                throw "AI is enabled but $name is empty. Set it in .env and run this script again."
            }
        }
    }

    $webPort = 8080
    if ($Port -gt 0) {
        $env:WEB_PORT = "$Port"
        $webPort = $Port
    } else {
        $configuredPort = Get-Setting 'WEB_PORT' '8080'
        $parsedPort = 0
        if (-not [int]::TryParse($configuredPort, [ref]$parsedPort) -or $parsedPort -lt 1024 -or $parsedPort -gt 65535) {
            throw "Invalid WEB_PORT in .env: $configuredPort"
        }
        $webPort = $parsedPort
    }

    $dockerArgs = @('compose', '-f', 'compose.yaml')
    if ($WithAI) { $dockerArgs += @('-f', 'compose.ai.yaml') }
    $dockerArgs += @('up', '-d', '--build', '--wait')

    Write-Output 'Starting MySQL and web with Docker Compose (first run may take a few minutes)...'
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & docker @dockerArgs } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -ne 0) {
        Write-Output 'Docker Compose failed. Check: docker compose logs db migrate web ai'
        throw 'Docker Compose startup failed.'
    }

    $url = "http://127.0.0.1:$webPort/"
    Write-Output "Qingxiu is ready: $url"
    Write-Output 'First registered account becomes ADMIN.'
    Write-Output 'Stop with .\stop-docker.ps1; data volumes are kept.'
    if (-not $NoBrowser) { Start-Process $url }
} finally {
    Pop-Location
}
