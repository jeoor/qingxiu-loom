# Package Docker launcher: MySQL + website.
# Put the matching qingxiu-loom-<version>-database.sql in the package directory first.
[CmdletBinding()]
param(
    [ValidateRange(1024, 65535)][int]$Port = 0,
    [switch]$NoBrowser,
    [string]$DbFile = ''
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
            throw 'Docker CLI not found. Install Docker Desktop or Docker Engine first.'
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

    $sqlFile = $DbFile
    if ($sqlFile) {
        if (-not (Test-Path -LiteralPath $sqlFile)) { throw "Database snapshot not found: $sqlFile" }
        $sqlFile = (Resolve-Path -LiteralPath $sqlFile).Path
    } else {
        $candidates = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter 'qingxiu-loom-*-database.sql' -File)
        if ($candidates.Count -eq 0) {
            throw 'Database snapshot not found. Download the matching qingxiu-loom-<version>-database.sql into the package directory first.'
        }
        if ($candidates.Count -gt 1) {
            throw 'Multiple qingxiu-loom-*-database.sql files found. Keep one or pass -DbFile.'
        }
        $sqlFile = $candidates[0].FullName
    }

    $envPath = Join-Path $PSScriptRoot '.env'
    if (-not (Test-Path -LiteralPath $envPath)) {
        $content = @(
            "MYSQL_ROOT_PASSWORD=$(New-SecretHex)"
            "DB_PASSWORD=$(New-SecretHex)"
            'WEB_PORT=8080'
        ) -join "`n"
        [IO.File]::WriteAllText($envPath, $content + "`n", (New-Object System.Text.UTF8Encoding($false)))
        Write-Output 'Created .env with random database secrets (keep it safe).'
    }

    if (-not (Get-Setting 'MYSQL_ROOT_PASSWORD')) {
        throw '.env is missing MYSQL_ROOT_PASSWORD. Fix it or delete .env to regenerate.'
    }
    $dbPassword = Get-Setting 'DB_PASSWORD'
    if ($dbPassword -notmatch '^[0-9a-fA-F]{64}$') {
        throw '.env DB_PASSWORD must be a 64-character hex string. Fix it or delete .env to regenerate.'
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

    New-Item -ItemType Directory -Path (Join-Path $PSScriptRoot '.runtime') -Force | Out-Null
    Copy-Item -LiteralPath $sqlFile -Destination (Join-Path $PSScriptRoot '.runtime/init-database.sql') -Force

    Write-Output 'Starting MySQL and website with Docker Compose (first run may take a few minutes)...'
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & docker compose up -d --build --wait } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -ne 0) {
        Write-Output 'Docker Compose failed. Check: docker compose logs db web'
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
