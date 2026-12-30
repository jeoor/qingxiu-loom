# Stop the package Docker stack (MySQL + website). Data volumes are kept.
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        Write-Output 'Docker CLI not found; nothing to stop.'
        return
    }
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & docker info *> $null } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -ne 0) {
        Write-Output 'Docker engine is not running; nothing to stop.'
        return
    }

    foreach ($name in @('MYSQL_ROOT_PASSWORD', 'DB_PASSWORD')) {
        if (-not [Environment]::GetEnvironmentVariable($name)) {
            [Environment]::SetEnvironmentVariable($name, 'stop-only-placeholder', 'Process')
        }
    }

    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & docker compose down } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -ne 0) { throw 'docker compose down failed.' }
    Write-Output 'Stopped. MySQL and avatar volumes are kept.'
} finally {
    Pop-Location
}
