# Qingxiu DNA - native Windows installer for the release package.
#
# Run from an elevated PowerShell in the extracted package:
#   .\install.ps1 -TomcatHome C:\tomcat -AppEnvFile .\deploy\env\windows-app.env `
#       -AiEnvFile .\deploy\env\windows-ai.env -DbEnvFile .\deploy\env\windows-db.env
#
# Requires: Windows 10/11 or Server 2016+, PowerShell 5.1+, JDK 17+,
# Tomcat 10.1 (registered Windows service recommended), MySQL 8.0.16+ and,
# unless -SkipAi is used, Node.js 22.19+ with npm.
#
# The script:
#   1. validates the package, JDK, Tomcat, Node/npm, config files and database
#      credentials (unless -DryRun or -SkipDb);
#   2. optionally applies the managed SQL migrations;
#   3. copies app.env / ai.env / db.env under <AppHome>\config and applies the
#      Java application keys to the machine environment (Tomcat service reads
#      Windows service environment, so machine scope is required);
#   4. installs the AI service under <AppHome>\ai-service, runs npm ci, registers
#      the "QingxiuAI" scheduled task at startup (SYSTEM) and starts it;
#   5. backs up and replaces <TomcatHome>\webapps\ROOT.war, restarts Tomcat and
#      checks /api/health.
#
# Database migrations are not rolled back automatically. File changes made by
# this script are backed up under <AppHome>\backups\pre-<UTC timestamp>.
# It does not install system packages, configure TLS, or change Windows Firewall.
[CmdletBinding()]
param(
    [string]$TomcatHome = '',
    [string]$TomcatService = '',
    [string]$AppHome = '',
    [string]$WarPath = '',
    [string]$AppEnvFile = '',
    [string]$AiEnvFile = '',
    [string]$DbEnvFile = '',
    [string]$DbName = '',
    [string]$DbHost = '',
    [int]$DbPort = 0,
    [string]$DbUser = '',
    [string]$DbDefaultsFile = '',
    [int]$HttpPort = 8080,
    [int]$AiPort = 0,
    [string]$AiTaskName = 'QingxiuAI',
    [string]$NodePath = '',
    [string]$AvatarDir = '',
    [switch]$SkipDb,
    [switch]$SkipAi,
    [switch]$SkipNpm,
    [switch]$SkipHealthCheck,
    [switch]$Baseline,
    [switch]$DryRun,
    [switch]$NoRestart,
    [switch]$RequireMysql,
    [switch]$Help
)

$ErrorActionPreference = 'Stop'
trap {
    [Console]::Error.WriteLine("[ERROR] $($_.Exception.Message)")
    exit 1
}
$script:PackageRoot = $PSScriptRoot
$script:ShutdownAcknowledged = $false

function Write-Info([string]$Message) { Write-Output "[qingxiu] $Message" }
function Write-Warn2([string]$Message) { [Console]::Error.WriteLine("[WARN] $Message") }
function Write-Err([string]$Message) { [Console]::Error.WriteLine("[ERROR] $Message") }

function Show-Usage {
    @'
Usage: .\install.ps1 [options]

Environment:
  -TomcatHome DIR        Tomcat 10.1 directory. Defaults to CATALINA_HOME, QINGXIU_TOMCAT_HOME,
                         a matching Windows service, or common install paths.
  -TomcatService NAME    Windows service name. Auto-detected if omitted. A service is
                         recommended; without one Tomcat is started with startup.bat and
                         will not start automatically at boot.
  -AppHome DIR           Application data directory (default C:\Qingxiu).
  -WarPath FILE          Use a specific WAR (default app\qingxiu.war in this package).

Configuration (all paths relative to the package are accepted):
  -AppEnvFile FILE       Java application env file; copied to <AppHome>\config\app.env.
  -AiEnvFile FILE        AI service env file; copied to <AppHome>\config\ai.env.
  -DbEnvFile FILE        Migration credentials (MYSQL_PWD, QINGXIU_DB_*); copied to
                         <AppHome>\config\db.env.
  -DbName NAME           Default qingxiu_dna (or QINGXIU_DB_NAME / DB_URL database).
  -DbHost HOST           Default 127.0.0.1 (or QINGXIU_DB_HOST).
  -DbPort PORT           Default 3306 (or QINGXIU_DB_PORT).
  -DbUser USER           Default QINGXIU_DB_USER in db.env, else root (dedicated migration
                         account recommended); password is read from MYSQL_PWD,
                         -DbDefaultsFile, or prompted by migrate.ps1.
  -DbDefaultsFile FILE   MySQL option file passed to migrate.ps1 (no password argument).

Runtime:
  -HttpPort PORT         Tomcat HTTP port for startup/stop detection and health checks
                         (default 8080; must match server.xml).
  -AiPort PORT           AI port (default from ai.env, else 8787).
  -AiTaskName NAME       Scheduled task name (default QingxiuAI).
  -NodePath FILE         Absolute node.exe path for the SYSTEM task.
  -AvatarDir DIR         Upload directory (default from app.env, else <AppHome>\avatars).

Options:
  -SkipDb                Do not create/migrate MySQL (for DEMO or DB already managed).
  -SkipAi                Do not install or start the Node AI service.
  -SkipNpm               Do not run npm ci (node_modules must already exist).
  -SkipHealthCheck       Install files but skip HTTP health checks.
  -Baseline              Record an existing schema as migrated without executing SQL.
  -DryRun                Validate and print the plan; make no changes. No admin required.
  -NoRestart             Copy files but do not stop/start Tomcat or start the AI task.
  -RequireMysql          Health check must report storage=MYSQL (implies DB is configured).
  -Help                  Show this help.

Examples:
  .\install.ps1 -DryRun
  .\install.ps1 -TomcatHome C:\tomcat -AppEnvFile .\deploy\env\windows-app.env `
      -AiEnvFile .\deploy\env\windows-ai.env -DbEnvFile .\deploy\env\windows-db.env
  .\install.ps1 -SkipDb -SkipAi
'@ | Write-Output
}

function Fail([string]$Message) { throw $Message }

function Test-IsAdministrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Resolve-InputPath([string]$Path) {
    if (-not $Path) { return '' }
    $expanded = [Environment]::ExpandEnvironmentVariables($Path)
    if ([IO.Path]::IsPathRooted($expanded)) { return [IO.Path]::GetFullPath($expanded) }
    $packageCandidate = [IO.Path]::GetFullPath((Join-Path $script:PackageRoot $expanded))
    if (Test-Path -LiteralPath $packageCandidate) { return $packageCandidate }
    return [IO.Path]::GetFullPath((Join-Path (Get-Location).Path $expanded))
}

function First-ExistingPath([string[]]$Candidates) {
    foreach ($candidate in $Candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) { return (Resolve-Path -LiteralPath $candidate).Path }
    }
    return ''
}

function Get-Sha256([string]$Path) {
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Read-EnvFile([string]$Path) {
    $map = @{}
    if (-not $Path) { return $map }
    foreach ($line in (Get-Content -LiteralPath $Path -Encoding UTF8)) {
        if ($line -match '^\s*#') { continue }
        $match = [regex]::Match($line, '^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$')
        if (-not $match.Success) { continue }
        $key = $match.Groups[1].Value.ToUpperInvariant()
        $value = $match.Groups[2].Value.Trim()
        if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        $map[$key] = $value
    }
    return $map
}

function Assert-NoPlaceholders([hashtable]$Settings, [string]$Label) {
    foreach ($key in $Settings.Keys) {
        if ([string]$Settings[$key] -like '*REPLACE_WITH*') {
            Fail "$Label still contains a placeholder value for $key; edit the file before installing."
        }
    }
}

function Update-EnvFileValue([string]$Path, [string]$Key, [string]$Value) {
    $lines = New-Object System.Collections.Generic.List[string]
    foreach ($line in (Get-Content -LiteralPath $Path -Encoding UTF8)) { [void]$lines.Add($line) }
    $pattern = '^\s*' + [regex]::Escape($Key) + '\s*='
    $found = $false
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match $pattern) {
            $lines[$i] = "$Key=$Value"
            $found = $true
        }
    }
    if (-not $found) { [void]$lines.Add("$Key=$Value") }
    [IO.File]::WriteAllLines($Path, $lines, (New-Object System.Text.UTF8Encoding($false)))
}

function Set-PrivateFileAcl([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return }
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    & icacls.exe $Path /inheritance:r /grant:r "*S-1-5-18:(F)" "*S-1-5-32-544:(F)" "*${sid}:(F)" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "icacls failed for $Path" }
}

function Get-JavaMajor([string]$JavaPath) {
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $text = (& $JavaPath -version 2>&1 | Out-String) } finally { $ErrorActionPreference = $old }
    $match = [regex]::Match($text, 'version\s+"(\d+)')
    if ($match.Success) { return [int]$match.Groups[1].Value }
    return 0
}

function Get-NodeVersion([string]$NodeExeValue) {
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $text = (& $NodeExeValue --version 2>&1 | Out-String).Trim() } finally { $ErrorActionPreference = $old }
    if ($text -match '^v(\d+\.\d+\.\d+)') { return [version]$matches[1] }
    return [version]'0.0.0'
}

function Get-TomcatVersion([string]$TomcatDir) {
    $notes = Join-Path $TomcatDir 'RELEASE-NOTES'
    if (-not (Test-Path -LiteralPath $notes)) { return '' }
    $text = (Get-Content -LiteralPath $notes -TotalCount 20 -Encoding UTF8) -join "`n"
    $match = [regex]::Match($text, 'Apache Tomcat Version\s+([0-9][^\s]*)')
    if ($match.Success) { return $match.Groups[1].Value.Trim() }
    return ''
}

function Get-TomcatServices {
    return @(Get-CimInstance Win32_Service -ErrorAction SilentlyContinue | Where-Object {
        ($_.Name -match '(?i)tomcat') -or ($_.DisplayName -match '(?i)tomcat')
    })
}

function Get-TomcatHomeFromService($Service) {
    if (-not $Service -or -not $Service.PathName) { return '' }
    $path = [string]$Service.PathName
    $exe = ''
    if ($path.StartsWith('"')) {
        $end = $path.IndexOf('"', 1)
        if ($end -gt 1) { $exe = $path.Substring(1, $end - 1) }
    } elseif ($path -match '^(\S+)') {
        $exe = $matches[1]
    }
    if ($exe -and ($exe -match '(?i)\\bin\\[^\\]+\.exe$')) {
        return (Split-Path (Split-Path $exe -Parent) -Parent)
    }
    return ''
}

function Find-TomcatService([string]$Name, [string]$TomcatDir) {
    $services = @(Get-TomcatServices)
    if ($Name) {
        $match = $services | Where-Object { $_.Name -eq $Name } | Select-Object -First 1
        if (-not $match) { Fail "Windows service '$Name' was not found." }
        return $match
    }
    if ($TomcatDir) {
        $lower = $TomcatDir.ToLowerInvariant()
        $match = $services | Where-Object { $_.PathName -and ([string]$_.PathName).ToLowerInvariant().Contains($lower) } | Select-Object -First 1
        if ($match) { return $match }
    }
    if ($services.Count -eq 1) { return $services[0] }
    return $null
}

function Test-UrlJson([string]$Url) {
    try {
        $response = Invoke-WebRequest -Uri $Url -TimeoutSec 3 -UseBasicParsing -Proxy $null
        if ($response.StatusCode -ne 200) { return $null }
        return ($response.Content | ConvertFrom-Json)
    } catch {
        return $null
    }
}

function Wait-AppHealth([string]$Url, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $health = Test-UrlJson $Url
        if ($health -and $health.app) { return $health }
        Start-Sleep -Milliseconds 500
    }
    return $null
}

function Wait-AiHealth([string]$Url, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $health = Test-UrlJson $Url
        if ($health -and $health.ok -eq $true) { return $health }
        Start-Sleep -Milliseconds 500
    }
    return $null
}

function Get-AppUrl([int]$Port) { return "http://127.0.0.1:$Port/" }
function Get-AiHealthUrl([int]$Port) { return "http://127.0.0.1:$Port/health" }

function Read-ManagedKeys([string]$Path) {
    $keys = New-Object System.Collections.Generic.List[string]
    if (-not (Test-Path -LiteralPath $Path)) { return $keys }
    foreach ($line in (Get-Content -LiteralPath $Path -Encoding UTF8)) {
        $key = $line.Trim()
        if ($key -match '^[A-Za-z_][A-Za-z0-9_]*$') { [void]$keys.Add($key.ToUpperInvariant()) }
    }
    return $keys
}

function Write-ManagedKeys([string]$Path, [string[]]$Keys) {
    $sorted = $Keys | Sort-Object -Unique
    [IO.File]::WriteAllLines($Path, [string[]]$sorted, (New-Object System.Text.UTF8Encoding($false)))
}

function Wait-ForPortClosed([int]$Port, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
        if (-not $listener) { return $true }
        Start-Sleep -Milliseconds 300
    }
    return $false
}

function Test-TomcatRunning {
    if ($script:TomcatServiceName) {
        $svc = Get-Service -Name $script:TomcatServiceName -ErrorAction SilentlyContinue
        return ($svc -and $svc.Status -eq 'Running')
    }
    $listener = Get-NetTCPConnection -LocalPort $HttpPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    return [bool]$listener
}

function Stop-Tomcat {
    if ($script:TomcatServiceName) {
        $svc = Get-Service -Name $script:TomcatServiceName -ErrorAction SilentlyContinue
        if ($svc -and $svc.Status -ne 'Stopped') {
            Write-Info "Stopping Tomcat service $($script:TomcatServiceName)"
            Stop-Service -Name $script:TomcatServiceName -Force
            $svc.WaitForStatus('Stopped', [TimeSpan]::FromSeconds(60))
        }
        return
    }
    if (-not (Test-TomcatRunning)) { return }
    $shutdown = Join-Path $script:TomcatHomePath 'bin\shutdown.bat'
    if (-not (Test-Path -LiteralPath $shutdown)) { throw "Tomcat shutdown.bat not found: $shutdown" }
    Write-Info 'Stopping Tomcat (not registered as a Windows service)'
    & cmd.exe /c "`"$shutdown`"" | Out-Null
    if (-not (Wait-ForPortClosed $HttpPort 45)) { throw "Tomcat did not stop within 45 seconds on port $HttpPort." }
}

function Start-Tomcat {
    if ($script:TomcatServiceName) {
        Write-Info "Starting Tomcat service $($script:TomcatServiceName)"
        Start-Service -Name $script:TomcatServiceName
        (Get-Service -Name $script:TomcatServiceName).WaitForStatus('Running', [TimeSpan]::FromSeconds(60))
        return
    }
    $startup = Join-Path $script:TomcatHomePath 'bin\startup.bat'
    if (-not (Test-Path -LiteralPath $startup)) { throw "Tomcat startup.bat not found: $startup" }
    if ($env:JAVA_HOME) { } else { throw 'JAVA_HOME is not set; Tomcat startup.bat needs JAVA_HOME.' }
    $env:CATALINA_HOME = $script:TomcatHomePath
    $env:CATALINA_BASE = $script:TomcatHomePath
    Write-Info 'Starting Tomcat with startup.bat (not registered as a Windows service)'
    Start-Process -FilePath (Join-Path $script:TomcatHomePath 'bin\startup.bat') -WorkingDirectory $script:TomcatHomePath -WindowStyle Hidden
}

function Deploy-War {
    param([string]$SourceWar, [string]$BackupDir)
    $webapps = Join-Path $script:TomcatHomePath 'webapps'
    $rootWar = Join-Path $webapps 'ROOT.war'
    $rootDir = Join-Path $webapps 'ROOT'
    if (-not (Test-Path -LiteralPath $webapps)) { throw "Tomcat webapps directory not found: $webapps" }
    if (Test-Path -LiteralPath $rootWar) {
        Copy-Item -LiteralPath $rootWar -Destination (Join-Path $BackupDir 'ROOT.war') -Force
        $script:BackupWar = Join-Path $BackupDir 'ROOT.war'
    }
    if (Test-Path -LiteralPath $rootDir) {
        $target = Join-Path $BackupDir 'ROOT'
        if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Recurse -Force }
        Move-Item -LiteralPath $rootDir -Destination $target
        $script:BackupExploded = $target
    }
    if (Test-Path -LiteralPath $rootWar) { Remove-Item -LiteralPath $rootWar -Force }
    if (Test-Path -LiteralPath $rootDir) { Remove-Item -LiteralPath $rootDir -Recurse -Force }
    Copy-Item -LiteralPath $SourceWar -Destination $rootWar -Force
    Write-Info "Installed WAR: $rootWar"
}

function Restore-War {
    if (-not $script:WarChanged) { return }
    $webapps = Join-Path $script:TomcatHomePath 'webapps'
    $rootWar = Join-Path $webapps 'ROOT.war'
    $rootDir = Join-Path $webapps 'ROOT'
    if (Test-Path -LiteralPath $rootWar) { Remove-Item -LiteralPath $rootWar -Force }
    if (Test-Path -LiteralPath $rootDir) { Remove-Item -LiteralPath $rootDir -Recurse -Force }
    if ($script:BackupWar -and (Test-Path -LiteralPath $script:BackupWar)) {
        Copy-Item -LiteralPath $script:BackupWar -Destination $rootWar -Force
    }
    if ($script:BackupExploded -and (Test-Path -LiteralPath $script:BackupExploded)) {
        Move-Item -LiteralPath $script:BackupExploded -Destination $rootDir
    }
}

function Copy-AiFiles([string]$SourceDir, [string]$DestDir) {
    if (-not (Test-Path -LiteralPath $DestDir)) { New-Item -ItemType Directory -Path $DestDir -Force | Out-Null }
    foreach ($item in (Get-ChildItem -LiteralPath $SourceDir -Force)) {
        if ($item.Name -eq 'node_modules') { continue }
        Copy-Item -LiteralPath $item.FullName -Destination $DestDir -Recurse -Force
    }
}

function Save-ConfigFile([string]$Path, [string]$BackupPath) {
    if (Test-Path -LiteralPath $Path) {
        New-Item -ItemType Directory -Path (Split-Path -Parent $BackupPath) -Force | Out-Null
        Copy-Item -LiteralPath $Path -Destination $BackupPath -Force
        return $true
    }
    return $false
}

function Restore-ConfigFile([string]$Path, [string]$BackupPath, [bool]$Existed) {
    if ($Existed -and (Test-Path -LiteralPath $BackupPath)) {
        Copy-Item -LiteralPath $BackupPath -Destination $Path -Force
    } elseif (-not $Existed -and (Test-Path -LiteralPath $Path)) {
        Remove-Item -LiteralPath $Path -Force -ErrorAction SilentlyContinue
    }
}

function Apply-MachineEnvironment([hashtable]$Settings) {
    $skip = @('PORT', 'HTTP_MAX_THREADS', 'HTTP_MAX_CONNECTIONS', 'HTTP_ACCEPT_COUNT')
    $desired = @{}
    foreach ($key in $Settings.Keys) {
        if ($skip -contains $key) { continue }
        $desired[$key] = [string]$Settings[$key]
    }
    $managedFile = $script:ManagedEnvFile
    $oldKeys = @()
    if ($script:ManagedEnvExisted) { $oldKeys = @(Read-ManagedKeys $managedFile) }
    foreach ($key in $oldKeys) {
        if (-not $desired.ContainsKey($key)) {
            if (-not $script:OldMachineEnv.ContainsKey($key)) {
                $script:OldMachineEnv[$key] = [Environment]::GetEnvironmentVariable($key, 'Machine')
            }
            [Environment]::SetEnvironmentVariable($key, $null, 'Machine')
            [Environment]::SetEnvironmentVariable($key, $null, 'Process')
        }
    }
    foreach ($key in $desired.Keys) {
        if (-not $script:OldMachineEnv.ContainsKey($key)) {
            $script:OldMachineEnv[$key] = [Environment]::GetEnvironmentVariable($key, 'Machine')
        }
        $value = [string]$desired[$key]
        [Environment]::SetEnvironmentVariable($key, $value, 'Machine')
        [Environment]::SetEnvironmentVariable($key, $value, 'Process')
    }
    Write-ManagedKeys $managedFile ([string[]]$desired.Keys)
    Write-Info "Applied application environment keys at machine scope: $((($desired.Keys | Sort-Object) -join ', '))"
}

function Restore-MachineEnvironment {
    foreach ($key in $script:OldMachineEnv.Keys) {
        $oldValue = $script:OldMachineEnv[$key]
        [Environment]::SetEnvironmentVariable($key, $oldValue, 'Machine')
        [Environment]::SetEnvironmentVariable($key, $oldValue, 'Process')
    }
}

function Register-AiTask([string]$TaskName, [string]$RunScript, [string]$AiEnv, [string]$NodeExe, [string]$WorkingDir) {
    $arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$RunScript`" -EnvFile `"$AiEnv`" -NodePath `"$NodeExe`""
    $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument $arguments -WorkingDirectory $WorkingDir
    $trigger = New-ScheduledTaskTrigger -AtStartup
    $principal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
    $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -RestartCount 5 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit (New-TimeSpan -Seconds 0)
    Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Principal $principal -Settings $settings -Force | Out-Null
}

function Stop-AiTask([string]$TaskName, [int]$Port, [string]$AppHomeValue) {
    $stopScript = Join-Path $script:PackageRoot 'deploy\windows\stop-ai.ps1'
    if (Test-Path -LiteralPath $stopScript) {
        $shell = (Get-Process -Id $PID).Path
        & $shell -NoProfile -ExecutionPolicy Bypass -File $stopScript -AppHome $AppHomeValue -TaskName $TaskName -Port $Port -Quiet | Out-Null
    }
}

# ---------------------------------------------------------------- parse ----
if ($Help) { Show-Usage; exit 0 }
if ($HttpPort -lt 1 -or $HttpPort -gt 65535) { Fail '-HttpPort must be between 1 and 65535.' }
if ($AiPort -ne 0 -and ($AiPort -lt 1 -or $AiPort -gt 65535)) { Fail '-AiPort must be between 1 and 65535.' }
if ($DbPort -ne 0 -and ($DbPort -lt 1 -or $DbPort -gt 65535)) { Fail '-DbPort must be between 1 and 65535.' }
if (-not $AppHome) {
    if ($env:QINGXIU_APP_HOME) { $AppHome = $env:QINGXIU_APP_HOME } else { $AppHome = 'C:\Qingxiu' }
}
$AppHome = Resolve-InputPath $AppHome
if (-not $AppHome) { Fail 'AppHome is empty.' }
$script:AppHome = $AppHome
$script:HttpPort = $HttpPort

$warSource = if ($WarPath) { Resolve-InputPath $WarPath } else { Join-Path $script:PackageRoot 'app\qingxiu.war' }
if (-not (Test-Path -LiteralPath $warSource)) { Fail "WAR not found: $warSource. Use -WarPath or extract the full release package." }
if ((Get-Item -LiteralPath $warSource).Length -eq 0) { Fail "WAR is empty: $warSource" }

$migrateScript = Join-Path $script:PackageRoot 'database\migrate.ps1'
if (-not $SkipDb -and -not (Test-Path -LiteralPath $migrateScript)) { Fail "Database migration script not found: $migrateScript" }

$runAiSource = Join-Path $script:PackageRoot 'deploy\windows\run-ai.ps1'
$stopAiSource = Join-Path $script:PackageRoot 'deploy\windows\stop-ai.ps1'
if (-not $SkipAi) {
    if (-not (Test-Path -LiteralPath (Join-Path $script:PackageRoot 'ai-service\src\server.mjs'))) { Fail 'ai-service/src/server.mjs is missing from the package.' }
    if (-not (Test-Path -LiteralPath $runAiSource)) { Fail "AI launcher not found: $runAiSource" }
    if (-not (Test-Path -LiteralPath $stopAiSource)) { Fail "AI stop script not found: $stopAiSource" }
}

# ------------------------------------------------------------- prechecks ----
$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $javaCmd) { Fail 'Java not found on PATH. Install JDK 17+ and open a new elevated PowerShell.' }
$javaMajor = Get-JavaMajor $javaCmd.Source
if ($javaMajor -lt 17) { Fail "Java 17+ is required; found Java major version $javaMajor." }
if (-not $env:JAVA_HOME) {
    $candidateJavaHome = Split-Path -Parent (Split-Path -Parent $javaCmd.Source)
    if (Test-Path -LiteralPath (Join-Path $candidateJavaHome 'bin\java.exe')) { $env:JAVA_HOME = $candidateJavaHome }
}

$nodeExe = ''
$npmCmd = $null
$nodeVersion = $null
if (-not $SkipAi) {
    if ($NodePath) {
        $nodeExe = Resolve-InputPath $NodePath
        if (-not (Test-Path -LiteralPath $nodeExe)) { Fail "node.exe not found: $nodeExe" }
    } else {
        $nodeCmd = Get-Command node -ErrorAction SilentlyContinue
        if (-not $nodeCmd) { Fail 'Node.js not found on PATH. Install Node.js 22.19+ or pass -NodePath.' }
        $nodeExe = $nodeCmd.Source
    }
    $nodeVersion = Get-NodeVersion $nodeExe
    if ($nodeVersion -lt [version]'22.19.0') { Fail "Node.js 22.19+ is required; found $nodeVersion." }
    $npmCmd = Get-Command npm.cmd -ErrorAction SilentlyContinue
    if (-not $npmCmd) {
        $npmCmd = Get-Command npm -ErrorAction SilentlyContinue
    }
    if (-not $npmCmd) { Fail 'npm not found on PATH; install Node.js 22.19+ with npm.' }
}

if (-not $DryRun -and -not (Test-IsAdministrator)) {
    Fail 'Run install.ps1 from an elevated PowerShell (Administrator), or use -DryRun to validate without changes.'
}

# Resolve Tomcat home/service.
$serviceObject = $null
if ($TomcatService) { $serviceObject = Find-TomcatService $TomcatService '' }
$tomcatHomeInput = $TomcatHome
if (-not $tomcatHomeInput) {
    if ($env:QINGXIU_TOMCAT_HOME) { $tomcatHomeInput = $env:QINGXIU_TOMCAT_HOME }
    elseif ($env:CATALINA_HOME) { $tomcatHomeInput = $env:CATALINA_HOME }
    elseif ($serviceObject) { $tomcatHomeInput = Get-TomcatHomeFromService $serviceObject }
}
if (-not $tomcatHomeInput) {
    $candidates = @(
        'C:\tomcat', 'C:\Tomcat', 'C:\Program Files\Apache Software Foundation\Tomcat 10.1',
        'C:\Program Files\Apache Software Foundation\Tomcat 10.1.0'
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath (Join-Path $candidate 'webapps')) { $tomcatHomeInput = $candidate; break }
    }
}
if (-not $tomcatHomeInput -and -not $serviceObject) {
    $services = @(Get-TomcatServices)
    if ($services.Count -eq 1) {
        $serviceObject = $services[0]
        $tomcatHomeInput = Get-TomcatHomeFromService $serviceObject
    } elseif ($services.Count -gt 1) {
        Fail 'Multiple Tomcat services were found. Pass -TomcatService NAME (and optionally -TomcatHome DIR).'
    }
}
if (-not $tomcatHomeInput) {
    Fail 'Tomcat 10.1 not found. Install it or pass -TomcatHome C:\path\to\tomcat.'
}
$script:TomcatHomePath = Resolve-InputPath $tomcatHomeInput
if (-not (Test-Path -LiteralPath (Join-Path $script:TomcatHomePath 'webapps'))) {
    Fail "Tomcat webapps directory not found under $($script:TomcatHomePath)."
}
if (-not $serviceObject) { $serviceObject = Find-TomcatService '' $script:TomcatHomePath }
$script:TomcatServiceName = if ($serviceObject) { $serviceObject.Name } else { '' }
$tomcatVersion = Get-TomcatVersion $script:TomcatHomePath
if ($tomcatVersion -and ($tomcatVersion -notmatch '^10\.1(\.|$)')) {
    Fail "Tomcat 10.1.x is required; found $tomcatVersion at $($script:TomcatHomePath)."
}
if (-not $tomcatVersion) { Write-Warn2 "Could not read the Tomcat version from $($script:TomcatHomePath)\RELEASE-NOTES." }

# Resolve env files and ports.
if (-not $AppEnvFile) {
    $AppEnvFile = First-ExistingPath @(
        (Join-Path $script:PackageRoot 'deploy\env\windows-app.env'),
        (Join-Path $script:PackageRoot 'deploy\env\app.env'),
        (Join-Path $AppHome 'config\app.env')
    )
}
$appEnvPath = if ($AppEnvFile) { Resolve-InputPath $AppEnvFile } else { '' }
if ($appEnvPath -and -not (Test-Path -LiteralPath $appEnvPath)) { Fail "App env file not found: $appEnvPath" }
$appSettings = @{}
if ($appEnvPath) {
    $appSettings = Read-EnvFile $appEnvPath
    Assert-NoPlaceholders $appSettings 'App env'
}
$avatarValue = ''
if ($AvatarDir) {
    $avatarValue = Resolve-InputPath $AvatarDir
} elseif ($appSettings.ContainsKey('AVATAR_DIR') -and $appSettings['AVATAR_DIR'] -and -not ([string]$appSettings['AVATAR_DIR']).StartsWith('/')) {
    $avatarValue = [string]$appSettings['AVATAR_DIR']
    if (-not [IO.Path]::IsPathRooted($avatarValue)) { $avatarValue = [IO.Path]::GetFullPath((Join-Path $AppHome $avatarValue)) }
} else {
    $avatarValue = Join-Path $AppHome 'avatars'
}
$avatarValue = [IO.Path]::GetFullPath($avatarValue)
if ($appSettings.Count -gt 0) { $appSettings['AVATAR_DIR'] = $avatarValue }
$script:ResolvedAvatarDir = $avatarValue
if ($SkipAi -and $appSettings.Count -gt 0 -and $appSettings['AGENT_ENABLED'] -ieq 'true') {
    Write-Warn2 'AGENT_ENABLED=true but -SkipAi is set; the AI endpoints will not have a local service.'
}

$aiEnvPath = ''
$aiSettings = @{}
if (-not $SkipAi) {
    if (-not $AiEnvFile) {
        $AiEnvFile = First-ExistingPath @(
            (Join-Path $script:PackageRoot 'deploy\env\windows-ai.env'),
            (Join-Path $script:PackageRoot 'deploy\env\ai.env'),
            (Join-Path $AppHome 'config\ai.env')
        )
    }
    $aiEnvPath = if ($AiEnvFile) { Resolve-InputPath $AiEnvFile } else { '' }
    if (-not $aiEnvPath) { Fail 'AI env file not found. Pass -AiEnvFile FILE (see deploy\env\windows-ai.env.example) or use -SkipAi.' }
    if (-not (Test-Path -LiteralPath $aiEnvPath)) { Fail "AI env file not found: $aiEnvPath" }
    $aiSettings = Read-EnvFile $aiEnvPath
    Assert-NoPlaceholders $aiSettings 'AI env'
    if (-not $aiSettings['DEEPSEEK_API_KEY']) { Write-Warn2 'AI env has no DEEPSEEK_API_KEY; the service will start but model calls will fail.' }
    if ($PSBoundParameters.ContainsKey('AiPort') -and $AiPort -gt 0) {
        $script:ResolvedAiPort = $AiPort
    } elseif ($aiSettings.ContainsKey('AGENT_PORT') -and $aiSettings['AGENT_PORT'] -match '^\d+$') {
        $script:ResolvedAiPort = [int]$aiSettings['AGENT_PORT']
    } else {
        $script:ResolvedAiPort = 8787
    }
    if ($script:ResolvedAiPort -lt 1 -or $script:ResolvedAiPort -gt 65535) { Fail "Invalid AI port: $($script:ResolvedAiPort)" }
    $aiSettings['AGENT_PORT'] = [string]$script:ResolvedAiPort
    $aiSettings['AGENT_JAVA_URL'] = "http://127.0.0.1:$HttpPort"
    if ($appSettings.Count -gt 0) {
        $appSettings['PI_SERVICE_URL'] = "http://127.0.0.1:$($script:ResolvedAiPort)"
        if ($appSettings['AGENT_ENABLED'] -ieq 'true') {
            if (-not $appSettings['AGENT_INTERNAL_TOKEN'] -or -not $aiSettings['AGENT_INTERNAL_TOKEN']) {
                Fail 'AGENT_ENABLED=true requires AGENT_INTERNAL_TOKEN in both app.env and ai.env.'
            }
            if ([string]$appSettings['AGENT_INTERNAL_TOKEN'] -ne [string]$aiSettings['AGENT_INTERNAL_TOKEN']) {
                Fail 'AGENT_INTERNAL_TOKEN differs between app.env and ai.env.'
            }
        }
    }
} else {
    $script:ResolvedAiPort = if ($AiPort -gt 0) { $AiPort } else { 8787 }
}

$dbSettings = @{}
$dbEnvPath = ''
if (-not $SkipDb) {
    if (-not $DbEnvFile) {
        $DbEnvFile = First-ExistingPath @(
            (Join-Path $script:PackageRoot 'deploy\env\windows-db.env'),
            (Join-Path $script:PackageRoot 'deploy\env\db.env'),
            (Join-Path $AppHome 'config\db.env')
        )
    }
    $dbEnvPath = if ($DbEnvFile) { Resolve-InputPath $DbEnvFile } else { '' }
    if ($dbEnvPath) {
        if (-not (Test-Path -LiteralPath $dbEnvPath)) { Fail "DB env file not found: $dbEnvPath" }
        $dbSettings = Read-EnvFile $dbEnvPath
        Assert-NoPlaceholders $dbSettings 'DB env'
        if ($dbSettings.ContainsKey('MYSQL_PWD') -and $dbSettings['MYSQL_PWD']) {
            $env:MYSQL_PWD = [string]$dbSettings['MYSQL_PWD']
        } elseif ($dbSettings.ContainsKey('QINGXIU_DB_PASSWORD') -and $dbSettings['QINGXIU_DB_PASSWORD']) {
            $env:MYSQL_PWD = [string]$dbSettings['QINGXIU_DB_PASSWORD']
        }
    }
    $finalDbName = $DbName
    if (-not $finalDbName) {
        if ($dbSettings.ContainsKey('QINGXIU_DB_NAME') -and $dbSettings['QINGXIU_DB_NAME']) { $finalDbName = [string]$dbSettings['QINGXIU_DB_NAME'] }
        elseif ($appSettings.ContainsKey('DB_URL') -and $appSettings['DB_URL'] -match 'jdbc:mysql://[^/]+/([^?;]+)') { $finalDbName = $matches[1] }
        else { $finalDbName = 'qingxiu_dna' }
    }
    $finalDbHost = $DbHost
    if (-not $finalDbHost) { if ($dbSettings.ContainsKey('QINGXIU_DB_HOST') -and $dbSettings['QINGXIU_DB_HOST']) { $finalDbHost = [string]$dbSettings['QINGXIU_DB_HOST'] } else { $finalDbHost = '127.0.0.1' } }
    $finalDbPort = $DbPort
    if ($finalDbPort -eq 0) { if ($dbSettings.ContainsKey('QINGXIU_DB_PORT') -and $dbSettings['QINGXIU_DB_PORT'] -match '^\d+$') { $finalDbPort = [int]$dbSettings['QINGXIU_DB_PORT'] } else { $finalDbPort = 3306 } }
    $finalDbUser = $DbUser
    if (-not $finalDbUser) { if ($dbSettings.ContainsKey('QINGXIU_DB_USER') -and $dbSettings['QINGXIU_DB_USER']) { $finalDbUser = [string]$dbSettings['QINGXIU_DB_USER'] } else { $finalDbUser = 'root' } }
    $script:DbName = $finalDbName
    $script:DbHost = $finalDbHost
    $script:DbPort = $finalDbPort
    $script:DbUser = $finalDbUser
    $script:DbDefaultsFile = if ($DbDefaultsFile) { Resolve-InputPath $DbDefaultsFile } else { '' }
    if ($script:DbDefaultsFile -and -not (Test-Path -LiteralPath $script:DbDefaultsFile)) { Fail "DB defaults file not found: $($script:DbDefaultsFile)" }
    if ($finalDbName -notmatch '^[A-Za-z0-9_]+$') { Fail '-DbName must contain only letters, digits and underscores.' }
    if (-not $env:MYSQL_PWD -and -not $script:DbDefaultsFile -and [Console]::IsInputRedirected) {
        Fail 'No DB password. Pass -DbEnvFile FILE, set MYSQL_PWD in the environment, or use -DbDefaultsFile. Use -SkipDb for DEMO mode.'
    }
}

$script:ManagedEnvFile = Join-Path $AppHome 'config\managed-env.txt'
$script:ManagedEnvExisted = Test-Path -LiteralPath $script:ManagedEnvFile
$script:OldMachineEnv = @{}
$script:EnvBackups = New-Object System.Collections.ArrayList

if ($DryRun) {
    Write-Info 'Dry run: no files, services, database or environment will be changed.'
    Write-Info "Package     : $($script:PackageRoot)"
    Write-Info "WAR         : $warSource"
    Write-Info "Tomcat      : $($script:TomcatHomePath) (service: $(if ($script:TomcatServiceName) { $script:TomcatServiceName } else { 'none; startup.bat fallback' }))"
    Write-Info "Tomcat ver  : $(if ($tomcatVersion) { $tomcatVersion } else { 'unknown' })"
    Write-Info "Java        : $($javaCmd.Source) (major $javaMajor)"
    Write-Info "AppHome     : $AppHome"
    Write-Info "App env     : $(if ($appEnvPath) { $appEnvPath } else { 'none (DEMO / existing machine env)' })"
    Write-Info "AI env      : $(if ($aiEnvPath) { $aiEnvPath } else { 'none (-SkipAi)' })"
    Write-Info "AI port     : $($script:ResolvedAiPort)"
    Write-Info "DB env      : $(if ($dbEnvPath) { $dbEnvPath } else { 'none' })"
    if (-not $SkipDb) { Write-Info "DB target   : $($script:DbName) at $($script:DbHost):$($script:DbPort) as $($script:DbUser)" } else { Write-Info 'DB          : skipped' }
    if (-not $SkipAi) { Write-Info "Node        : $nodeExe ($nodeVersion), npm $($npmCmd.Source)" }
    Write-Info "HTTP health : http://127.0.0.1:$HttpPort/api/health"
    Write-Info 'Dry run complete. No changes were made.'
    exit 0
}

# --------------------------------------------------------------- deploy ----
$timestamp = [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')
$backupDir = Join-Path $AppHome "backups\pre-$timestamp"
$script:BackupDir = $backupDir
$script:AiDir = Join-Path $AppHome 'ai-service'
$script:ConfigDir = Join-Path $AppHome 'config'
$script:RuntimeDir = Join-Path $AppHome '.runtime'
$script:ChangesStarted = $false
$script:MachineEnvChanged = $false
$script:WarChanged = $false
$script:TomcatStoppedByUs = $false
$script:TomcatWasRunning = $false
$script:AiTaskExisted = $false
$script:AiTaskRegistered = $false
$script:AiWasRunning = $false
$script:AiChangesStarted = $false

function Backup-TargetFile([string]$Path, [string]$Name) {
    $backup = Join-Path $backupDir ("config\" + $Name)
    $existed = Save-ConfigFile $Path $backup
    [void]$script:EnvBackups.Add([pscustomobject]@{ Path = $Path; Backup = $backup; Existed = $existed; Name = $Name })
}

function Restore-TargetFiles {
    foreach ($entry in $script:EnvBackups) {
        Restore-ConfigFile $entry.Path $entry.Backup ([bool]$entry.Existed)
    }
}

function Backup-AiSource {
    $backup = Join-Path $backupDir 'ai-service'
    if (-not (Test-Path -LiteralPath $script:AiDir)) { return }
    New-Item -ItemType Directory -Path $backup -Force | Out-Null
    foreach ($relative in @('src\server.mjs', 'package.json', 'package-lock.json', 'run-ai.ps1')) {
        $source = Join-Path $script:AiDir $relative
        if (Test-Path -LiteralPath $source) {
            $destination = Join-Path $backup $relative
            New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
            Copy-Item -LiteralPath $source -Destination $destination -Force
        }
    }
}

function Restore-AiSource {
    $backup = Join-Path $backupDir 'ai-service'
    if (-not (Test-Path -LiteralPath $backup)) { return }
    foreach ($relative in @('src\server.mjs', 'package.json', 'package-lock.json', 'run-ai.ps1')) {
        $source = Join-Path $backup $relative
        $destination = Join-Path $script:AiDir $relative
        if (Test-Path -LiteralPath $source) {
            New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
            Copy-Item -LiteralPath $source -Destination $destination -Force
        }
    }
}

function Remove-NewAiTask {
    if ($script:AiTaskRegistered -and -not $script:AiTaskExisted) {
        try { Unregister-ScheduledTask -TaskName $AiTaskName -Confirm:$false -ErrorAction SilentlyContinue } catch { }
    }
}

$exitCode = 0
try {
    if (-not $DryRun -and -not (Test-IsAdministrator)) { Fail 'Administrator rights are required for installation.' }

    New-Item -ItemType Directory -Path $AppHome, $script:ConfigDir, $script:RuntimeDir, (Join-Path $AppHome 'backups'), $script:ResolvedAvatarDir, $backupDir -Force | Out-Null
    $script:ChangesStarted = $true

    # Database first: migrations are not rolled back, but this avoids touching app files on bad credentials.
    if (-not $SkipDb) {
        Write-Info "Applying managed SQL migrations to $($script:DbName) at $($script:DbHost):$($script:DbPort)"
        $shell = (Get-Process -Id $PID).Path
        $migrateArgs = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $migrateScript, '-Database', $script:DbName, '-DbHost', $script:DbHost, '-Port', [string]$script:DbPort, '-User', $script:DbUser, '-BackupDir', (Join-Path $AppHome 'backups\db'))
        if ($Baseline) {
            $migrateArgs += @('-Baseline', '-Yes')
        } else {
            $migrateArgs += '-CreateDatabase'
        }
        if ($script:DbDefaultsFile) { $migrateArgs += @('-DefaultsFile', $script:DbDefaultsFile) }
        & $shell @migrateArgs
        if ($LASTEXITCODE -ne 0) { Fail "Database migration failed (exit $LASTEXITCODE). No files were installed." }
    }

    # Config files: back up, copy, patch, restrict ACL, then apply machine env.
    if ($appEnvPath) {
        $appTarget = Join-Path $script:ConfigDir 'app.env'
        Backup-TargetFile $appTarget 'app.env'
        if ([IO.Path]::GetFullPath($appEnvPath) -ne [IO.Path]::GetFullPath($appTarget)) {
            Copy-Item -LiteralPath $appEnvPath -Destination $appTarget -Force
        }
        Update-EnvFileValue $appTarget 'AVATAR_DIR' $avatarValue
        if ($appSettings.ContainsKey('PI_SERVICE_URL')) {
            Update-EnvFileValue $appTarget 'PI_SERVICE_URL' ([string]$appSettings['PI_SERVICE_URL'])
        }
        Set-PrivateFileAcl $appTarget
    }
    if ($aiEnvPath) {
        $aiTarget = Join-Path $script:ConfigDir 'ai.env'
        Backup-TargetFile $aiTarget 'ai.env'
        if ([IO.Path]::GetFullPath($aiEnvPath) -ne [IO.Path]::GetFullPath($aiTarget)) {
            Copy-Item -LiteralPath $aiEnvPath -Destination $aiTarget -Force
        }
        Update-EnvFileValue $aiTarget 'AGENT_PORT' ([string]$script:ResolvedAiPort)
        Update-EnvFileValue $aiTarget 'AGENT_JAVA_URL' "http://127.0.0.1:$HttpPort"
        Set-PrivateFileAcl $aiTarget
    }
    if ($dbEnvPath) {
        $dbTarget = Join-Path $script:ConfigDir 'db.env'
        Backup-TargetFile $dbTarget 'db.env'
        if ([IO.Path]::GetFullPath($dbEnvPath) -ne [IO.Path]::GetFullPath($dbTarget)) {
            Copy-Item -LiteralPath $dbEnvPath -Destination $dbTarget -Force
        }
        Set-PrivateFileAcl $dbTarget
    }
    if ($appSettings.Count -gt 0) {
        Backup-TargetFile $script:ManagedEnvFile 'managed-env.txt'
        $script:MachineEnvChanged = $true
        Apply-MachineEnvironment $appSettings
    }

    # AI files and scheduled task definition.
    if (-not $SkipAi) {
        $script:AiTaskExisted = [bool](Get-ScheduledTask -TaskName $AiTaskName -ErrorAction SilentlyContinue)
        $script:AiWasRunning = [bool](Test-UrlJson (Get-AiHealthUrl $script:ResolvedAiPort))
        $script:AiChangesStarted = $true
        if (-not $NoRestart) {
            Stop-AiTask $AiTaskName $script:ResolvedAiPort $AppHome
        }
        Backup-AiSource
        Copy-AiFiles (Join-Path $script:PackageRoot 'ai-service') $script:AiDir
        Copy-Item -LiteralPath $runAiSource -Destination (Join-Path $script:AiDir 'run-ai.ps1') -Force
        $binDir = Join-Path $AppHome 'bin'
        New-Item -ItemType Directory -Path $binDir -Force | Out-Null
        Copy-Item -LiteralPath $stopAiSource -Destination (Join-Path $binDir 'stop-ai.ps1') -Force
        if (-not $SkipNpm) {
            Write-Info "Installing AI dependencies with npm ci in $($script:AiDir)"
            Push-Location $script:AiDir
            try {
                & $npmCmd.Source 'ci' '--omit=dev'
                if ($LASTEXITCODE -ne 0) { Fail "npm ci failed (exit $LASTEXITCODE)." }
            } finally { Pop-Location }
        }
        if (-not (Test-Path -LiteralPath (Join-Path $script:AiDir 'node_modules'))) { Fail 'AI node_modules is missing. Run without -SkipNpm or run npm ci manually.' }
        Register-AiTask $AiTaskName (Join-Path $script:AiDir 'run-ai.ps1') (Join-Path $script:ConfigDir 'ai.env') $nodeExe $script:AiDir
        $script:AiTaskRegistered = $true
    }

    # Tomcat WAR deployment.
    $script:TomcatWasRunning = Test-TomcatRunning
    if (-not $NoRestart) {
        if ($script:TomcatWasRunning) { $script:TomcatStoppedByUs = $true }
        Stop-Tomcat
        $script:WarChanged = $true
        Deploy-War $warSource $backupDir
        Start-Tomcat
    } else {
        Write-Warn2 'NoRestart is set: Tomcat will not be stopped; if ROOT.war is locked the copy may fail.'
        $script:WarChanged = $true
        Deploy-War $warSource $backupDir
    }

    if (-not $NoRestart) {
        if (-not $SkipHealthCheck) {
            Write-Info "Waiting for application health at http://127.0.0.1:$HttpPort/api/health"
            $health = Wait-AppHealth "http://127.0.0.1:$HttpPort/api/health" 60
            if (-not $health) { Fail 'Application health check failed after 60 seconds. Check Tomcat logs and the database settings.' }
            Write-Info "Application healthy: storage=$($health.storage), agentEnabled=$($health.agentEnabled)"
            if ($RequireMysql -and $health.storage -ne 'MYSQL') { Fail "Health check requires MySQL, but storage is $($health.storage)." }
            if ($health.storage -eq 'MYSQL_UNAVAILABLE') { Write-Warn2 'Application is up but reports MYSQL_UNAVAILABLE; check DB_URL/DB_USER/DB_PASSWORD.' }
        } else {
            Write-Info 'Application health check skipped (-SkipHealthCheck).'
        }

        if (-not $SkipAi) {
            Write-Info "Starting AI scheduled task $AiTaskName"
            Start-ScheduledTask -TaskName $AiTaskName
            if (-not $SkipHealthCheck) {
                $aiHealth = Wait-AiHealth (Get-AiHealthUrl $script:ResolvedAiPort) 60
                if (-not $aiHealth) { Fail "AI health check failed after 60 seconds. Check $AppHome\.runtime\ai.err.log." }
                Write-Info "AI service healthy: http://127.0.0.1:$($script:ResolvedAiPort)/health"
            } else {
                Write-Info 'AI health check skipped (-SkipHealthCheck).'
            }
        }
    } else {
        Write-Info 'Health checks skipped because -NoRestart is set.'
    }

    Write-Info 'Deployment complete.'
    Write-Info "Application : http://localhost:$HttpPort/"
    if ($script:TomcatServiceName) { Write-Info "Tomcat      : service $($script:TomcatServiceName)" }
    else { Write-Warn2 'Tomcat is not a registered Windows service; use Tomcat service setup for automatic startup at boot.' }
    if (-not $SkipAi) { Write-Info "AI          : scheduled task $AiTaskName, http://127.0.0.1:$($script:ResolvedAiPort)/health" }
    if (-not $SkipDb) { Write-Info "Database    : migration backup under $AppHome\backups\db (migrations are not rolled back automatically)" }
    Write-Info "File backup : $backupDir"
    Write-Info "Config      : $script:ConfigDir"
    Write-Info 'Environment values are machine-scoped; restart Tomcat after changing them.'
} catch {
    Write-Err $_.Exception.Message
    if ($script:ChangesStarted) {
        Write-Err "Installation failed. File backup: $backupDir"
        try {
            if (-not $SkipAi -and $script:AiChangesStarted) {
                Stop-AiTask $AiTaskName $script:ResolvedAiPort $AppHome
                Remove-NewAiTask
                Restore-AiSource
            }
            if ($script:TomcatStoppedByUs -or $script:WarChanged) {
                try { Stop-Tomcat } catch { }
                Restore-War
            }
            if ($script:MachineEnvChanged) { Restore-MachineEnvironment }
            Restore-TargetFiles
            if (-not $SkipAi -and $script:AiChangesStarted -and $script:AiWasRunning -and $script:AiTaskExisted) {
                try { Start-ScheduledTask -TaskName $AiTaskName } catch { Write-Warn2 'Could not restart the previous AI task after rollback.' }
            }
            if ($script:TomcatWasRunning) { try { Start-Tomcat } catch { Write-Warn2 'Could not restart Tomcat after rollback.' } }
        } catch {
            Write-Warn2 "Rollback also encountered an error: $($_.Exception.Message)"
        }
        Write-Err 'Rollback restored the previous WAR/config where available. Database migrations, if any, are not rolled back.'
    }
    $exitCode = 1
}

exit $exitCode
