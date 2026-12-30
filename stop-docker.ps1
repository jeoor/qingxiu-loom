# Stop the Docker Compose stack started by start-docker.ps1.
# MySQL and avatar volumes are kept; remove them manually only if you mean to delete data.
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

    # Compose interpolation needs these names even for "down"; placeholders are
    # only used when no real value is present in the process environment.
    foreach ($name in @('MYSQL_ROOT_PASSWORD', 'MIGRATE_PASSWORD', 'DB_PASSWORD', 'AGENT_INTERNAL_TOKEN', 'CHAT_ENCRYPTION_KEY', 'DEEPSEEK_API_KEY')) {
        if (-not [Environment]::GetEnvironmentVariable($name)) {
            [Environment]::SetEnvironmentVariable($name, 'stop-only-placeholder', 'Process')
        }
    }

    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & docker compose -f compose.yaml -f compose.ai.yaml down } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -ne 0) { throw 'docker compose down failed.' }
    Write-Output 'Stopped. MySQL and avatar volumes are kept.'
} finally {
    Pop-Location
}
