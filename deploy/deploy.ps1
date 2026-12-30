# Qingxiu DNA release builder + remote deployer (Windows PowerShell 5.1+ / PowerShell 7+).
#
# Quick start (no WSL required; uses native PowerShell + OpenSSH + tar + JDK + Python):
#   Copy-Item deploy\deploy.env.example deploy\deploy.env   # edit host/user/key
#   .\deploy\deploy.ps1 -DryRun                            # preview
#   .\deploy\deploy.ps1                                    # build + upload + install
#
# Options:
#   -DryRun            Print the plan; no build, upload, or remote change.
#   -SkipBuild         Reuse the latest local release (or -Package FILE) instead of building.
#   -BuildOnly         Build/select the package locally and exit; no remote access needed.
#   -Package FILE      Use an existing release tarball (implies -SkipBuild).
#   -SkipDb            Forward --skip-db to remote-install (no DB backup/migration).
#   -SkipAi            Forward --skip-ai (do not touch the AI service).
#   -SkipSync          Forward --skip-sync (do not run static asset sync).
#   -Rollback TARGET   Restore files from a backup dir (pre-<timestamp> or absolute path).
#   -EnvFile FILE      Config file (default: deploy\deploy.env; env QINGXIU_DEPLOY_ENV).
#   -Help              Show help.
#
# Exit codes: 0 success, 1 failure, 2 usage error. Secrets are never echoed.
# Requires: Windows 10+ (ssh, scp, tar), JDK 17+ (java, javac, jar), Python 3.
# The generated package has the same layout as deploy.sh (app/qingxiu.war, runtime/lib/,
# local start/stop/status scripts, config/local.properties.example, ai-service/,
# database/, deploy/, VERSION, SHA256SUMS).

[CmdletBinding()]
param(
  [switch]$DryRun,
  [switch]$SkipBuild,
  [switch]$BuildOnly,
  [string]$Package = '',
  [switch]$SkipDb,
  [switch]$SkipAi,
  [switch]$SkipSync,
  [string]$Rollback = '',
  [string]$EnvFile = '',
  [switch]$Help
)

$ErrorActionPreference = 'Continue'
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$Root = Split-Path -Parent $ScriptDir
if (-not $EnvFile) {
  if ($env:QINGXIU_DEPLOY_ENV) { $EnvFile = $env:QINGXIU_DEPLOY_ENV } else { $EnvFile = Join-Path $Root 'deploy\deploy.env' }
}
if ($Package) { $SkipBuild = $true }
if ($Rollback) { $SkipBuild = $true }

$script:ReleaseId = ''
$script:PackagePath = ''
$script:TmpDir = ''
$script:DeployTarget = ''
$script:SshArgs = @()
$script:ScpArgs = @()
$script:Config = @{}

function Write-Log([string]$m) { Write-Output "[deploy] $m" }
function Write-Step([string]$m) { Write-Output ''; Write-Output "== $m ==" }
function Write-Warn2([string]$m) { [Console]::Error.WriteLine("[deploy][WARN] $m") }
function Fail([string]$m) { [Console]::Error.WriteLine("[deploy][ERROR] $m"); Cleanup-Temp; exit 1 }
function Usage-Fail([string]$m) { [Console]::Error.WriteLine("[deploy][ERROR] $m (try -Help)"); exit 2 }

function Show-Usage {
  @'
Usage: deploy\deploy.ps1 [options]

  -DryRun            Print the plan; no build, upload, or remote change.
  -SkipBuild         Reuse the latest local release (or -Package FILE) instead of building.
  -BuildOnly         Build/select the package locally and exit (no remote access needed).
  -Package FILE      Use an existing release tarball (implies -SkipBuild).
  -SkipDb            Forward --skip-db to remote-install (no DB backup/migration).
  -SkipAi            Forward --skip-ai (do not touch the AI service).
  -SkipSync          Forward --skip-sync (do not run static asset sync).
  -Rollback TARGET   Restore files from a backup dir (pre-<timestamp> or absolute path).
  -EnvFile FILE      Config file (default: deploy\deploy.env; env QINGXIU_DEPLOY_ENV).
  -Help              Show help.

Quick start:
  Copy-Item deploy\deploy.env.example deploy\deploy.env   # set DEPLOY_HOST, DEPLOY_USER, DEPLOY_SSH_KEY
  .\deploy\deploy.ps1 -DryRun
  .\deploy\deploy.ps1

The package is written to .runtime\deploy\releases\qingxiu-<timestamp>-<sha>.tar.gz.
Remote installs back up WAR/server.mjs/DB into /opt/qingxiu/backups/pre-<timestamp>/ and
roll back files automatically if restart, health checks or asset sync fail.
'@ | Write-Output
}

function Cleanup-Temp {
  if ($script:TmpDir -and (Test-Path -LiteralPath $script:TmpDir)) {
    Remove-Item -LiteralPath $script:TmpDir -Recurse -Force -ErrorAction SilentlyContinue
  }
  $script:TmpDir = ''
}

if ($Help) { Show-Usage; exit 0 }
if ($DryRun -and $BuildOnly) { Usage-Fail '-DryRun and -BuildOnly cannot be combined' }

function Read-EnvFile([string]$Path) {
  $map = @{}
  if (-not (Test-Path -LiteralPath $Path)) { return $map }
  foreach ($line in (Get-Content -LiteralPath $Path -Encoding UTF8)) {
    if ($line -match '^\s*#') { continue }
    $m = [regex]::Match($line, '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$')
    if (-not $m.Success) { continue }
    $v = $m.Groups[2].Value.Trim()
    if ($v.Length -ge 2 -and (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'")))) {
      $v = $v.Substring(1, $v.Length - 2)
    }
    $map[$m.Groups[1].Value] = $v
  }
  return $map
}

function Get-Cfg([string]$Key, [string]$Default = '') {
  if ($script:Config.ContainsKey($Key) -and $script:Config[$Key]) { return [string]$script:Config[$Key] }
  return $Default
}

function Expand-Home([string]$Path) {
  if (-not $Path) { return '' }
  if ($Path -eq '~') { return $HOME }
  if ($Path.StartsWith('~/') -or $Path.StartsWith('~\')) { return (Join-Path $HOME $Path.Substring(2)) }
  return $Path
}

function Load-Config([bool]$RequireSsh = $true) {
  if (-not (Test-Path -LiteralPath $EnvFile)) {
    Fail "deploy env file not found: $EnvFile (copy deploy\deploy.env.example to deploy\deploy.env and fill in DEPLOY_HOST / DEPLOY_USER / DEPLOY_SSH_KEY)"
  }
  $script:Config = Read-EnvFile $EnvFile
  $hostName = Get-Cfg 'DEPLOY_HOST'
  $userName = Get-Cfg 'DEPLOY_USER'
  if (-not $hostName) { Fail "DEPLOY_HOST is empty in $EnvFile" }
  if (-not $userName) { Fail "DEPLOY_USER is empty in $EnvFile" }
  if ($hostName -notmatch '^[A-Za-z0-9._:-]+$') { Fail "DEPLOY_HOST contains unsupported characters: $hostName" }
  if ($userName -notmatch '^[A-Za-z0-9._-]+$') { Fail "DEPLOY_USER contains unsupported characters: $userName" }
  $port = Get-Cfg 'DEPLOY_PORT' '22'
  if ($port -notmatch '^[0-9]+$') { Fail "DEPLOY_PORT must be a number: $port" }
  $staging = Get-Cfg 'DEPLOY_REMOTE_STAGING' '/tmp/qingxiu-deploy'
  if ($staging -notmatch '^[A-Za-z0-9._/-]+$') { Fail "DEPLOY_REMOTE_STAGING must contain only letters, digits and / . _ -: $staging" }
  $script:Config['DEPLOY_PORT'] = $port
  $script:Config['DEPLOY_REMOTE_STAGING'] = $staging
  $script:Config['DEPLOY_USE_SUDO'] = Get-Cfg 'DEPLOY_USE_SUDO' '1'
  $strict = Get-Cfg 'DEPLOY_SSH_STRICT_HOST_KEY_CHECKING' 'accept-new'
  $keyFile = Expand-Home (Get-Cfg 'DEPLOY_SSH_KEY')
  $ssh = @('-p', $port, '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=15', '-o', "StrictHostKeyChecking=$strict")
  $scp = @('-P', $port, '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=15', '-o', "StrictHostKeyChecking=$strict")
  if ($keyFile) {
    if (-not (Test-Path -LiteralPath $keyFile)) { Fail "DEPLOY_SSH_KEY file not found: $keyFile" }
    $ssh += @('-i', $keyFile, '-o', 'IdentitiesOnly=yes')
    $scp += @('-i', $keyFile, '-o', 'IdentitiesOnly=yes')
  }
  $script:SshArgs = $ssh
  $script:ScpArgs = $scp
  $script:DeployTarget = "$userName@$hostName"
  if ($RequireSsh) {
    foreach ($tool in @('ssh', 'scp')) {
      if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { Fail "required command not found: $tool (install the Windows OpenSSH Client)" }
    }
  }
}

function Get-Sha256([string]$Path) {
  return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Sh-Quote([string]$Value) {
  return "'" + ($Value -replace "'", "'\''") + "'"
}

function Get-GitRevision {
  if (Get-Command git -ErrorAction SilentlyContinue) {
    $rev = & git -C $Root rev-parse --short HEAD 2>$null
    if ($LASTEXITCODE -eq 0 -and $rev) { return ("$rev").Trim() }
  }
  return ''
}

function Copy-Tree([string]$Source, [string]$Dest) {
  if (-not (Test-Path -LiteralPath $Dest)) { New-Item -ItemType Directory -Path $Dest -Force | Out-Null }
  Get-ChildItem -LiteralPath $Source -Force | Copy-Item -Destination $Dest -Recurse -Force
}

function Find-Python {
  foreach ($name in @('python', 'python3')) {
    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if (-not $cmd) { continue }
    $major = & $name -c 'import sys; print(sys.version_info[0])' 2>$null
    if ($LASTEXITCODE -eq 0 -and (("$major").Trim() -eq '3')) { return $name }
  }
  return ''
}

function Prune-LocalReleases([string]$Dir, [int]$Keep) {
  if ($Keep -lt 1) { $Keep = 1 }
  $files = Get-ChildItem -LiteralPath $Dir -Filter 'qingxiu-*.tar.gz' -File -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '^qingxiu-\d{8}-\d{6}(-[0-9a-f]+)?\.tar\.gz$' } |
    Sort-Object LastWriteTime -Descending
  $n = 0
  foreach ($f in $files) {
    $n++
    if ($n -gt $Keep) {
      Remove-Item -LiteralPath $f.FullName -Force -ErrorAction SilentlyContinue
      Remove-Item -LiteralPath ($f.FullName + '.sha256') -Force -ErrorAction SilentlyContinue
      Write-Log "Pruned old local release: $($f.Name)"
    }
  }
}

function Build-Release {
  $py = Find-Python
  if (-not $py) { Fail 'Python 3 not found (needed to run scripts\bootstrap.py)' }
  foreach ($tool in @('java', 'javac', 'jar', 'tar')) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { Fail "$tool not found; install JDK 17+ (java/javac/jar) and ensure Windows tar is available" }
  }
  $jarBin = (Get-Command jar).Source
  $rev = Get-GitRevision
  $ts = [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')
  $script:ReleaseId = if ($rev) { "qingxiu-$ts-$rev" } else { "qingxiu-$ts" }
  $localBase = Join-Path $Root '.runtime\deploy'
  $releasesDir = Join-Path $localBase 'releases'
  $buildDir = Join-Path $localBase ("build\" + $script:ReleaseId)
  if (-not (Test-Path -LiteralPath $releasesDir)) { New-Item -ItemType Directory -Path $releasesDir -Force | Out-Null }
  if (Test-Path -LiteralPath $buildDir) { Remove-Item -LiteralPath $buildDir -Recurse -Force }
  foreach ($d in @('app', 'ai-service\src', 'database', 'deploy', 'runtime\lib', 'config')) { New-Item -ItemType Directory -Path (Join-Path $buildDir $d) -Force | Out-Null }

  Write-Step "Building WAR ($($script:ReleaseId))"
  Write-Log "1/4 Compiling Java: $py -S scripts/bootstrap.py"
  Push-Location $Root
  try {
    & $py -S scripts/bootstrap.py
    if ($LASTEXITCODE -ne 0) { Fail 'bootstrap/compile failed; no package was created' }
  } finally { Pop-Location }
  $classesDir = Join-Path $Root 'target\classes'
  $libDir = Join-Path $Root '.tools\lib'
  $webappDir = Join-Path $Root 'src\main\webapp'
  if (-not (Test-Path -LiteralPath $classesDir)) { Fail 'target\classes missing after bootstrap' }
  if (-not (Test-Path -LiteralPath (Join-Path $webappDir 'WEB-INF\web.xml'))) { Fail 'src\main\webapp\WEB-INF\web.xml missing' }
  if (-not (Test-Path -LiteralPath $libDir)) { Fail '.tools\lib missing after bootstrap' }

  Write-Log '2/4 Staging webapp + WEB-INF/classes + WEB-INF/lib'
  $warStage = Join-Path $buildDir 'war'
  New-Item -ItemType Directory -Path (Join-Path $warStage 'WEB-INF\classes') -Force | Out-Null
  New-Item -ItemType Directory -Path (Join-Path $warStage 'WEB-INF\lib') -Force | Out-Null
  Copy-Tree $webappDir $warStage
  Copy-Tree $classesDir (Join-Path $warStage 'WEB-INF\classes')
  $jars = Get-ChildItem -LiteralPath $libDir -Filter '*.jar' -File
  if (-not $jars -or $jars.Count -eq 0) { Fail 'no dependency jars found in .tools\lib' }
  foreach ($j in $jars) {
    if ($j.Name -match '^(tomcat-embed-|ecj-|jakarta\.annotation-api-)') {
      # Provided by the external Tomcat container; mirror pom.xml packagingExcludes.
      continue
    }
    Copy-Item -LiteralPath $j.FullName -Destination (Join-Path $warStage 'WEB-INF\lib') -Force
  }
  $warFile = Join-Path $buildDir 'app\qingxiu.war'
  Push-Location $warStage
  try {
    & $jarBin cf $warFile '.'
    if ($LASTEXITCODE -ne 0) { Fail "jar failed to create $warFile" }
  } finally { Pop-Location }
  if (-not (Test-Path -LiteralPath $warFile) -or (Get-Item -LiteralPath $warFile).Length -eq 0) { Fail 'WAR was not created' }
  Remove-Item -LiteralPath $warStage -Recurse -Force

  Write-Log '3/4 Packaging AI entry, SQL migrations and remote scripts'
  Copy-Item -LiteralPath (Join-Path $Root 'ai-service\src\server.mjs') -Destination (Join-Path $buildDir 'ai-service\src\server.mjs') -Force
  Copy-Item -LiteralPath (Join-Path $Root 'ai-service\package.json') -Destination (Join-Path $buildDir 'ai-service\package.json') -Force
  $lock = Join-Path $Root 'ai-service\package-lock.json'
  if (Test-Path -LiteralPath $lock) { Copy-Item -LiteralPath $lock -Destination (Join-Path $buildDir 'ai-service\package-lock.json') -Force }
  foreach ($f in (Get-ChildItem -LiteralPath (Join-Path $Root 'database') -Filter '*.sql' -File)) {
    Copy-Item -LiteralPath $f.FullName -Destination (Join-Path $buildDir 'database') -Force
  }
  Copy-Item -LiteralPath (Join-Path $Root 'database\migrate.sh') -Destination (Join-Path $buildDir 'database\migrate.sh') -Force
  Copy-Item -LiteralPath (Join-Path $Root 'database\migrate.ps1') -Destination (Join-Path $buildDir 'database\migrate.ps1') -Force
  foreach ($name in @('remote-install.sh', 'remote-rollback.sh')) {
    Copy-Item -LiteralPath (Join-Path $Root "deploy\$name") -Destination (Join-Path $buildDir 'deploy') -Force
  }
  $installSh = Join-Path $Root 'deploy\install.sh'
  if (Test-Path -LiteralPath $installSh) { Copy-Item -LiteralPath $installSh -Destination (Join-Path $buildDir 'install.sh') -Force }
  $pkgReadme = Join-Path $Root 'deploy\package-README.md'
  if (Test-Path -LiteralPath $pkgReadme) { Copy-Item -LiteralPath $pkgReadme -Destination (Join-Path $buildDir 'README.md') -Force }
  foreach ($dir in @('env', 'systemd', 'nginx')) {
    $src = Join-Path $Root "deploy\$dir"
    if (Test-Path -LiteralPath $src) { Copy-Item -LiteralPath $src -Destination (Join-Path $buildDir "deploy\$dir") -Recurse -Force }
  }

  Write-Log 'Packaging local launchers and embedded Tomcat runtime'
  foreach ($name in @('start.ps1', 'start.sh')) {
    Copy-Item -LiteralPath (Join-Path $Root "deploy\local\$name") -Destination (Join-Path $buildDir $name) -Force
  }
  foreach ($name in @('stop.ps1', 'status.ps1', 'stop.sh', 'status.sh')) {
    Copy-Item -LiteralPath (Join-Path $Root $name) -Destination (Join-Path $buildDir $name) -Force
  }
  foreach ($name in @('start.ps1', 'start.sh', 'stop.ps1')) {
    Copy-Item -LiteralPath (Join-Path $Root "ai-service\$name") -Destination (Join-Path $buildDir "ai-service\$name") -Force
  }
  Copy-Item -LiteralPath (Join-Path $Root 'config\local.properties.example') -Destination (Join-Path $buildDir 'config\local.properties.example') -Force
  foreach ($jar in (Get-ChildItem -LiteralPath $libDir -Filter '*.jar' -File | Where-Object { $_.Name -match '^(tomcat-embed-|ecj-|jakarta\.annotation-api-)' })) {
    Copy-Item -LiteralPath $jar.FullName -Destination (Join-Path $buildDir 'runtime\lib') -Force
  }

  $versionText = "release=$($script:ReleaseId)`nbuilt_at=$([DateTime]::UtcNow.ToString('yyyy-MM-ddTHH:mm:ssZ'))`ngit_commit=$(if ($rev) { $rev } else { 'unknown' })`n"
  [System.IO.File]::WriteAllText((Join-Path $buildDir 'VERSION'), $versionText, (New-Object System.Text.UTF8Encoding($false)))
  $sums = @(
    ("{0}  {1}" -f (Get-Sha256 $warFile), 'app/qingxiu.war'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'ai-service\src\server.mjs')), 'ai-service/src/server.mjs'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'database\migrate.sh')), 'database/migrate.sh'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'database\migrate.ps1')), 'database/migrate.ps1'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'install.sh')), 'install.sh'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'start.sh')), 'start.sh'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'start.ps1')), 'start.ps1'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'stop.sh')), 'stop.sh'),
    ("{0}  {1}" -f (Get-Sha256 (Join-Path $buildDir 'stop.ps1')), 'stop.ps1')
  ) -join "`n"
  [System.IO.File]::WriteAllText((Join-Path $buildDir 'SHA256SUMS'), $sums + "`n", (New-Object System.Text.UTF8Encoding($false)))

  Write-Log '4/4 Creating release tarball'
  $script:PackagePath = Join-Path $releasesDir ($script:ReleaseId + '.tar.gz')
  & tar -czf $script:PackagePath -C $buildDir '.'
  if ($LASTEXITCODE -ne 0) { Fail "tar failed to create $($script:PackagePath)" }
  $sum = Get-Sha256 $script:PackagePath
  $shaName = Split-Path -Leaf $script:PackagePath
  [System.IO.File]::WriteAllText($script:PackagePath + '.sha256', "$sum  $shaName`n", (New-Object System.Text.UTF8Encoding($false)))
  Remove-Item -LiteralPath $buildDir -Recurse -Force
  $keep = 5
  $keepText = Get-Cfg 'QINGXIU_LOCAL_KEEP' '5'
  if ($keepText -match '^[0-9]+$') { $keep = [int]$keepText }
  Prune-LocalReleases $releasesDir $keep
  Write-Log "Release package: $($script:PackagePath)"
  Write-Log "SHA-256:         $sum"
}

function Select-Package {
  if ($Package) {
    if (-not (Test-Path -LiteralPath $Package)) { Fail "package not found: $Package" }
    $script:PackagePath = (Resolve-Path -LiteralPath $Package).Path
    $base = Split-Path -Leaf $script:PackagePath
    if ($base -match '\.tar\.gz$') { $script:ReleaseId = $base -replace '\.tar\.gz$', '' } else { $script:ReleaseId = 'release-' + [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss') }
    return
  }
  $releasesDir = Join-Path $Root '.runtime\deploy\releases'
  $latest = $null
  if (Test-Path -LiteralPath $releasesDir) {
    $latest = Get-ChildItem -LiteralPath $releasesDir -Filter 'qingxiu-*.tar.gz' -File | Sort-Object LastWriteTime -Descending | Select-Object -First 1
  }
  if (-not $latest) { Fail '-SkipBuild requested but no local release found under .runtime\deploy\releases (run without -SkipBuild first)' }
  $script:PackagePath = $latest.FullName
  $script:ReleaseId = $latest.Name -replace '\.tar\.gz$', ''
}

function Write-RemoteEnv([string]$OutPath) {
  $lines = New-Object System.Collections.ArrayList
  [void]$lines.Add("# Generated by deploy.ps1 from $(Split-Path -Leaf $EnvFile); deleted after upload.")
  [void]$lines.Add("QINGXIU_DEPLOY_RELEASE=$(Sh-Quote $script:ReleaseId)")
  $skip = @('QINGXIU_LOCAL_KEEP', 'QINGXIU_DEPLOY_RELEASE', 'QINGXIU_DEPLOY_ENV')
  foreach ($key in ($script:Config.Keys | Sort-Object)) {
    if ($key -notlike 'QINGXIU_*') { continue }
    if ($skip -contains $key) { continue }
    [void]$lines.Add("$key=$(Sh-Quote ([string]$script:Config[$key]))")
  }
  [System.IO.File]::WriteAllLines($OutPath, [string[]]$lines, (New-Object System.Text.UTF8Encoding($false)))
}

function Get-RemoteKeySummary {
  $keys = @()
  foreach ($key in ($script:Config.Keys | Sort-Object)) {
    if ($key -like 'QINGXIU_*' -and $key -notin @('QINGXIU_LOCAL_KEEP', 'QINGXIU_DEPLOY_ENV')) { $keys += $key }
  }
  return ($keys -join ', ')
}

function Ssh-Run([string]$Command) {
  & ssh @script:SshArgs $script:DeployTarget $Command | Out-Host
  return $LASTEXITCODE
}

function Scp-Put([string]$LocalPath, [string]$RemotePath) {
  & scp @script:ScpArgs $LocalPath ("$($script:DeployTarget):$RemotePath") | Out-Host
  return $LASTEXITCODE
}

function Cleanup-RemoteEnv([string]$StageRemote) {
  $cmd = "rm -f $(Sh-Quote ($StageRemote + '/remote.env'))"
  [void](Ssh-Run $cmd | Out-Null)
}

function DryRun-Plan {
  Load-Config $false
  $staging = Get-Cfg 'DEPLOY_REMOTE_STAGING' '/tmp/qingxiu-deploy'
  $port = Get-Cfg 'DEPLOY_PORT' '22'
  $key = Expand-Home (Get-Cfg 'DEPLOY_SSH_KEY')
  if (-not $key) { $key = 'ssh-agent/default' }
  Write-Step 'Dry run: no build, upload or remote change will be performed'
  if ($Rollback) {
    Write-Log 'Mode     : rollback files only (database is never restored automatically)'
    Write-Log "Rollback : $Rollback"
    Write-Log "Target   : $($script:DeployTarget):$port"
    Write-Log "Staging  : $staging/rollback-<timestamp>"
    Write-Log 'Steps    : upload remote-rollback.sh + env -> sudo bash remote-rollback.sh --backup <resolved> --env remote.env'
    Write-Log "Remote env keys (values hidden): $(Get-RemoteKeySummary)"
    Write-Log 'Dry run complete. No files, packages or remote state were changed.'
    exit 0
  }
  $dbNote = 'disabled (-SkipDb)'
  if (-not $SkipDb) {
    $dbUser = Get-Cfg 'QINGXIU_DB_USER'
    if ($dbUser) { $dbNote = "enabled (QINGXIU_DB_USER=$dbUser, QINGXIU_DB_NAME=$(Get-Cfg 'QINGXIU_DB_NAME'))" }
    else { $dbNote = 'enabled; no QINGXIU_DB_USER in deploy.env (server /etc/qingxiu/db-migrate.env will be used, otherwise pass -SkipDb)' }
  }
  if ($SkipBuild) {
    if ($Package) { Write-Log "Package  : $Package (-Package; not built in dry-run)" }
    else { Write-Log 'Package  : latest local release under .runtime\deploy\releases (if any)' }
  } else {
    Write-Log 'Package  : will be built into .runtime\deploy\releases\qingxiu-<timestamp>-<sha>.tar.gz'
    Write-Log 'Build    : python -S scripts/bootstrap.py -> WAR (src\main\webapp + target\classes + .tools\lib\*.jar)'
    Write-Log '           -> package WAR + ai-service entry + database\*.sql + deploy scripts'
  }
  Write-Log "Target   : $($script:DeployTarget):$port (key: $key)"
  Write-Log "Staging  : $staging/<release>"
  Write-Log "DB step  : $dbNote"
  if ($SkipAi) { Write-Log 'AI step  : skipped (-SkipAi)' } else { Write-Log 'AI step  : install ai-service/src/server.mjs and restart the AI service' }
  if ($SkipSync) { Write-Log 'Sync     : skipped (-SkipSync)' } else { Write-Log 'Sync     : QINGXIU_SYNC_ASSETS_CMD if configured, otherwise skipped' }
  $flags = ''
  if ($SkipDb) { $flags += ' --skip-db' }
  if ($SkipAi) { $flags += ' --skip-ai' }
  if ($SkipSync) { $flags += ' --skip-sync' }
  Write-Log "Remote command: sudo -n bash remote-install.sh --package <pkg> --env remote.env$flags"
  Write-Log "Remote env keys (values hidden): $(Get-RemoteKeySummary)"
  Write-Log 'Dry run complete. No files, packages or remote state were changed.'
  exit 0
}

function Invoke-Rollback {
  Load-Config $true
  $backupDir = Get-Cfg 'QINGXIU_BACKUP_DIR' '/opt/qingxiu/backups'
  if ($Rollback.StartsWith('/')) { $targetPath = $Rollback }
  elseif ($Rollback -like 'pre-*') { $targetPath = ($backupDir.TrimEnd('/') + '/' + $Rollback) }
  else { Fail '-Rollback expects a backup directory path (e.g. /opt/qingxiu/backups/pre-20261220-051500) or a pre-<timestamp> name' }
  $stagingRoot = Get-Cfg 'DEPLOY_REMOTE_STAGING' '/tmp/qingxiu-deploy'
  $stageRemote = "$stagingRoot/rollback-$([DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss'))"
  $script:TmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ('qingxiu-deploy-' + [Guid]::NewGuid().ToString('N'))
  New-Item -ItemType Directory -Path $script:TmpDir -Force | Out-Null
  $remoteEnvLocal = Join-Path $script:TmpDir 'remote.env'
  Write-RemoteEnv $remoteEnvLocal
  Write-Step "Rolling back files on $($script:DeployTarget)"
  Write-Log "Backup: $targetPath"
  if ((Ssh-Run "mkdir -p $(Sh-Quote $stageRemote)") -ne 0) { Fail "cannot create remote staging directory $stageRemote" }
  if ((Scp-Put (Join-Path $Root 'deploy\remote-rollback.sh') "$stageRemote/remote-rollback.sh") -ne 0) { Fail 'upload of remote-rollback.sh failed' }
  if ((Scp-Put $remoteEnvLocal "$stageRemote/remote.env") -ne 0) { Fail 'upload of remote env failed' }
  $sudo = Get-Cfg 'DEPLOY_USE_SUDO' '1'
  $runner = if ($sudo -eq '0') { 'bash remote-rollback.sh' } else { 'sudo -n bash remote-rollback.sh' }
  $cmd = "cd $(Sh-Quote $stageRemote) && chmod 600 remote.env && $runner --backup $(Sh-Quote $targetPath) --env remote.env"
  if ($SkipAi) { $cmd += ' --skip-ai' }
  if ($SkipSync) { $cmd += ' --skip-sync' }
  $rc = Ssh-Run $cmd
  Cleanup-RemoteEnv $stageRemote
  $keepStaging = Get-Cfg 'DEPLOY_KEEP_STAGING' '0'
  if ($rc -eq 0 -and $keepStaging -ne '1') { [void](Ssh-Run "rm -rf $(Sh-Quote $stageRemote)") } else { Write-Warn2 "Remote staging kept for review: $stageRemote" }
  if ($rc -ne 0) { Fail "remote rollback failed (exit $rc)" }
  Write-Log 'Rollback finished successfully.'
  exit 0
}

function Invoke-Deploy {
  Load-Config $true
  if ($SkipBuild) { Select-Package } else { Build-Release }
  if (-not $script:PackagePath -or -not (Test-Path -LiteralPath $script:PackagePath)) { Fail 'package missing' }
  $pkgBase = Split-Path -Leaf $script:PackagePath
  $stagingRoot = Get-Cfg 'DEPLOY_REMOTE_STAGING' '/tmp/qingxiu-deploy'
  $stageRemote = "$stagingRoot/$($script:ReleaseId)"
  $script:TmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ('qingxiu-deploy-' + [Guid]::NewGuid().ToString('N'))
  New-Item -ItemType Directory -Path $script:TmpDir -Force | Out-Null
  $remoteEnvLocal = Join-Path $script:TmpDir 'remote.env'
  Write-RemoteEnv $remoteEnvLocal

  Write-Step "Uploading $($script:ReleaseId) to $($script:DeployTarget)"
  Write-Log "Package: $($script:PackagePath)"
  if ((Ssh-Run "mkdir -p $(Sh-Quote $stageRemote)") -ne 0) { Fail "cannot create remote staging directory $stageRemote (check SSH access and DEPLOY_REMOTE_STAGING)" }
  if ((Scp-Put $script:PackagePath "$stageRemote/$pkgBase") -ne 0) { Fail 'upload of package failed' }
  if ((Scp-Put (Join-Path $Root 'deploy\remote-install.sh') "$stageRemote/remote-install.sh") -ne 0) { Fail 'upload of remote-install.sh failed' }
  if ((Scp-Put $remoteEnvLocal "$stageRemote/remote.env") -ne 0) { Fail 'upload of remote env failed' }
  Write-Log 'Uploaded package + remote scripts (remote env mode 600 after chmod).'

  $sudo = Get-Cfg 'DEPLOY_USE_SUDO' '1'
  $runner = if ($sudo -eq '0') { 'bash remote-install.sh' } else { 'sudo -n bash remote-install.sh' }
  $cmd = "cd $(Sh-Quote $stageRemote) && chmod 600 remote.env && $runner --package $(Sh-Quote $pkgBase) --env remote.env"
  if ($SkipDb) { $cmd += ' --skip-db' }
  if ($SkipAi) { $cmd += ' --skip-ai' }
  if ($SkipSync) { $cmd += ' --skip-sync' }

  Write-Step 'Running remote install'
  $rc = Ssh-Run $cmd
  Cleanup-RemoteEnv $stageRemote
  $keepStaging = Get-Cfg 'DEPLOY_KEEP_STAGING' '0'
  if ($rc -eq 0 -and $keepStaging -ne '1') { [void](Ssh-Run "rm -rf $(Sh-Quote $stageRemote)") } else { Write-Warn2 "Remote staging kept for review: $stageRemote" }
  if ($rc -ne 0) { Fail "remote install failed (exit $rc); see output above, backups remain under the server backup directory" }
  Write-Step 'Deploy finished'
  Write-Log "Release: $($script:ReleaseId)"
  Write-Log "Target : $($script:DeployTarget)"
  Write-Log 'Next   : verify the public URL and check server logs/backups if anything looks wrong.'
  exit 0
}

try {
  if ($BuildOnly) {
    if ($SkipBuild) { Select-Package } else { Build-Release }
    Write-Output $script:PackagePath
    exit 0
  }
  if ($DryRun) { DryRun-Plan }
  if ($Rollback) { Invoke-Rollback }
  Invoke-Deploy
} catch {
  Fail $_.Exception.Message
} finally {
  Cleanup-Temp
}
