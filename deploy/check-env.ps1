# Qingxiu DNA read-only environment check for Windows PowerShell 5.1+ / PowerShell 7+.
# Never installs anything, never touches the network and never prints secret values.
#
# Usage:
#   .\deploy\check-env.ps1            # local development prerequisites
#   .\deploy\check-env.ps1 -Deploy    # remote-deploy client prerequisites + deploy\deploy.env
#   .\deploy\check-env.ps1 -Strict    # treat warnings as failures
#
# Exit codes: 0 all required checks pass (warnings allowed unless -Strict), 1 a check failed.

[CmdletBinding()]
param(
  [switch]$Deploy,
  [switch]$Local,
  [switch]$Strict,
  [switch]$Help
)

$ErrorActionPreference = 'Continue'
$Root = Split-Path -Parent $PSScriptRoot
$Mode = if ($Deploy) { 'deploy' } else { 'local' }
$script:Pass = 0
$script:Warn = 0
$script:Fail = 0
$script:Hints = New-Object System.Collections.ArrayList

function Write-Usage {
  @'
Usage: deploy\check-env.ps1 [-Local | -Deploy] [-Strict] [-Help]

  -Local     Check local development prerequisites (default).
  -Deploy    Check remote deployment client prerequisites and deploy\deploy.env keys.
  -Strict    Treat WARN results as failures (exit 1).
  -Help      Show this help.

Read-only: installs nothing, makes no network requests and never echoes secret values
(only whether a key is configured). Exit code 0 = no failures.
'@ | Write-Output
}

function Add-Pass([string]$m) { $script:Pass++; Write-Output "[PASS] $m" }
function Add-Warn([string]$m) { $script:Warn++; Write-Output "[WARN] $m" }
function Add-Fail([string]$m) { $script:Fail++; Write-Output "[FAIL] $m" }
function Add-Info([string]$m) { Write-Output "[INFO] $m" }
function Add-Hint([string]$m) { [void]$script:Hints.Add($m) }

if ($Help) { Write-Usage; exit 0 }
if ($Local -and $Deploy) { [Console]::Error.WriteLine('[FAIL] -Local and -Deploy cannot be combined'); exit 2 }

function Invoke-Text([string]$Exe, [string[]]$Arguments) {
  try {
    $all = & $Exe @Arguments 2>&1 | ForEach-Object { "$_" }
    return (($all | Out-String).Trim())
  } catch {
    return ''
  }
}

function Convert-ToVersion([string]$Text) {
  if (-not $Text) { return $null }
  $m = [regex]::Match($Text, '(\d+(?:[._]\d+)*)')
  if (-not $m.Success) { return $null }
  $v = $m.Groups[1].Value -replace '_', '.'
  try { return [version]$v } catch { return $null }
}

function Test-VersionAtLeast([string]$Text, [string]$Required) {
  $v = Convert-ToVersion $Text
  $r = [version]$Required
  if ($null -eq $v) { return $false }
  return ($v -ge $r)
}

function Test-Java {
  $cmd = Get-Command java -ErrorAction SilentlyContinue
  if (-not $cmd) {
    Add-Fail 'java not found (need JDK 17+; install Temurin/OpenJDK 17 or newer)'
    Add-Hint 'Install JDK 17+: winget install EclipseAdoptium.Temurin.17.JDK (or use your package manager).'
    return
  }
  $text = Invoke-Text 'java' @('-version')
  $line = ($text -split "`r?`n" | Select-Object -First 1)
  $m = [regex]::Match($text, 'version "([^"]+)"')
  if (-not $m.Success) { Add-Warn "java found but version could not be parsed: $line"; return }
  $ver = $m.Groups[1].Value
  if (Test-VersionAtLeast $ver '17.0') { Add-Pass "java $ver (>= 17)" }
  else {
    Add-Fail "java $ver is too old; JDK 17+ is required"
    Add-Hint 'Install JDK 17+ and set JAVA_HOME / PATH to it.'
  }
}

function Test-Javac {
  $cmd = Get-Command javac -ErrorAction SilentlyContinue
  if (-not $cmd) {
    Add-Fail 'javac not found (need a full JDK 17+, not just a JRE)'
    Add-Hint 'Install a JDK (not JRE): winget install EclipseAdoptium.Temurin.17.JDK'
    return
  }
  $text = Invoke-Text 'javac' @('-version')
  $m = [regex]::Match($text, 'javac\s+([0-9._]+)')
  if ($m.Success) {
    $ver = $m.Groups[1].Value
    if (Test-VersionAtLeast $ver '17.0') { Add-Pass "javac $ver (>= 17)" }
    else { Add-Fail "javac $ver is too old; JDK 17+ is required"; Add-Hint 'Install JDK 17+; bootstrap.py compiles with --release 17.' }
  } else {
    Add-Warn "javac found but version could not be parsed: $text"
  }
}

function Test-Python {
  foreach ($name in @('python', 'python3')) {
    $cmd = Get-Command $name -ErrorAction SilentlyContinue
    if (-not $cmd) { continue }
    $major = Invoke-Text $name @('-c', 'import sys; print(sys.version_info[0])')
    if ($major.Trim() -ne '3') { continue }
    # Avoid double quotes: Windows PowerShell 5.1 strips them when forwarding args to native exes.
    $ver = Invoke-Text $name @('-c', 'import sys; print(sys.version.split()[0])')
    if (Test-VersionAtLeast $ver '3.8') { Add-Pass "python ($name) $ver" }
    else { Add-Warn "python ($name) $ver is older than 3.8; 3.8+ is recommended" }
    return
  }
  Add-Fail 'Python 3 not found (needed for scripts/bootstrap.py and deploy/build helpers)'
  Add-Hint 'Install Python 3.8+: winget install Python.Python.3.12 (or use the py launcher).'
}

function Get-NodeRequired {
  $required = '22.19.0'
  $pkg = Join-Path $Root 'ai-service\package.json'
  if (Test-Path -LiteralPath $pkg) {
    try {
      $json = Get-Content -LiteralPath $pkg -Raw -Encoding UTF8 | ConvertFrom-Json
      if ($json.engines -and $json.engines.node) {
        $m = [regex]::Match([string]$json.engines.node, '[0-9]+(\.[0-9]+){0,2}')
        if ($m.Success) { $required = $m.Value }
      }
    } catch { }
  }
  return $required
}

function Test-Node {
  $required = Get-NodeRequired
  $cmd = Get-Command node -ErrorAction SilentlyContinue
  if (-not $cmd) {
    Add-Warn "node not found; the AI service (ai-service\) will not start (required: node >= $required)"
    Add-Hint "Install Node.js >= $required (only needed when AGENT_ENABLED=true): https://nodejs.org/"
    return
  }
  $ver = (Invoke-Text 'node' @('-v')) -replace '^v', ''
  if (Test-VersionAtLeast $ver $required) { Add-Pass "node v$ver (>= $required for ai-service)" }
  else {
    Add-Warn "node v$ver is older than $required required by ai-service\package.json; AI service may fail"
    Add-Hint "Upgrade Node.js to >= $required"
  }
}

function Test-Npm {
  $cmd = Get-Command npm -ErrorAction SilentlyContinue
  $modules = Join-Path $Root 'ai-service\node_modules'
  if ($cmd) {
    $v = Invoke-Text 'npm' @('-v')
    Add-Pass "npm $v"
    if (-not (Test-Path -LiteralPath $modules)) {
      Add-Warn 'ai-service\node_modules is missing; run "npm ci" in ai-service before enabling AI'
      Add-Hint 'cd ai-service; npm ci'
    }
  } elseif (Test-Path -LiteralPath $modules) {
    Add-Pass 'npm not found, but ai-service\node_modules is already installed'
  } else {
    Add-Warn 'npm not found and ai-service\node_modules is missing; AI service dependencies are not installed'
    Add-Hint 'Install Node.js (includes npm), then run: cd ai-service; npm ci'
  }
}

function Test-Command([string]$Name, [string]$Level, [string]$HintText) {
  $cmd = Get-Command $Name -ErrorAction SilentlyContinue
  if ($cmd) {
    Add-Pass "$Name found"
  } elseif ($Level -eq 'required') {
    Add-Fail "$Name not found; $HintText"
    Add-Hint "Install $Name`: $HintText"
  } elseif ($Level -eq 'warn') {
    Add-Warn "$Name not found; $HintText"
    Add-Hint "Install $Name`: $HintText"
  } else {
    Add-Info "$Name not found (optional)"
  }
}

function Test-Jar([string]$Level) {
  $cmd = Get-Command jar -ErrorAction SilentlyContinue
  if ($cmd) { Add-Pass "jar found" }
  elseif ($Level -eq 'required') {
    Add-Fail 'jar not found (needed to package the WAR); install a JDK 17+'
    Add-Hint 'Install a full JDK 17+ (jar ships with the JDK).'
  } else {
    Add-Warn "jar not found; deploy build needs 'jar' to package the WAR (start.ps1 does not)"
    Add-Hint 'Install a full JDK 17+; jar is included with the JDK.'
  }
}

function Test-Ssh([string]$Level) {
  $ssh = Get-Command ssh -ErrorAction SilentlyContinue
  $scp = Get-Command scp -ErrorAction SilentlyContinue
  if ($ssh -and $scp) { Add-Pass 'ssh and scp found' }
  elseif ($Level -eq 'required') {
    Add-Fail 'ssh/scp not found (required to upload a remote deployment)'
    Add-Hint 'Install the Windows OpenSSH Client optional feature (Settings > Apps > Optional features) or use Git for Windows OpenSSH.'
  } else {
    Add-Warn 'ssh/scp not found; remote deployment from this machine is unavailable'
    Add-Hint 'Install the Windows OpenSSH Client.'
  }
}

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

function Get-EffectiveConfig([hashtable]$LocalMap, [string]$Key) {
  $envVal = [Environment]::GetEnvironmentVariable($Key)
  if ($envVal) { return $envVal }
  if ($LocalMap.ContainsKey($Key)) { return [string]$LocalMap[$Key] }
  return ''
}

function Test-LocalConfig {
  $example = Join-Path $Root 'config\application.example.properties'
  $localFile = Join-Path $Root 'config\local.properties'
  if (Test-Path -LiteralPath $example) { Add-Pass 'config\application.example.properties found' } else { Add-Warn 'config\application.example.properties missing' }
  $map = @{}
  if (Test-Path -LiteralPath $localFile) {
    Add-Pass 'config\local.properties found (git-ignored; environment variables take precedence)'
    $map = Read-EnvFile $localFile
  } else {
    Add-Warn 'config\local.properties not found; the app can still run in curated DEMO mode (no MySQL, browser-local works)'
    Add-Hint 'Copy config\application.example.properties to config\local.properties and fill in the values you need.'
  }

  $dbUrl = Get-EffectiveConfig $map 'DB_URL'
  if ($dbUrl) {
    Add-Pass "DB_URL is configured (MySQL mode; DB_USER=$(Get-EffectiveConfig $map 'DB_USER'))"
    if (Get-EffectiveConfig $map 'DB_PASSWORD') { Add-Pass 'DB_PASSWORD is set (value not printed)' }
    else { Add-Warn 'DB_PASSWORD is empty (OK for passwordless local accounts only)' }
  } else {
    Add-Info 'DB_URL is empty: curated DEMO mode (no MySQL; logged-in works are browser-local). Configure DB_URL for MySQL.'
  }

  if (Get-EffectiveConfig $map 'DEEPSEEK_API_KEY') { Add-Pass 'DEEPSEEK_API_KEY is set (value not printed)' }
  else { Add-Warn 'DEEPSEEK_API_KEY is not set: AI answers are unavailable'; Add-Hint 'Set DEEPSEEK_API_KEY in config\local.properties or the environment.' }

  $pi = Get-EffectiveConfig $map 'PI_SERVICE_URL'
  if ($pi) { Add-Pass "PI_SERVICE_URL=$pi" } else { Add-Warn 'PI_SERVICE_URL is empty: Java agent endpoints will be disabled' }
  $aiPort = Get-EffectiveConfig $map 'AI_PORT'
  if ($aiPort) { Add-Info "AI_PORT=$aiPort (must match PI_SERVICE_URL port)" }

  $enabled = (Get-EffectiveConfig $map 'AGENT_ENABLED')
  if ($enabled -ieq 'true') {
    Add-Pass 'AGENT_ENABLED=true'
    if (Get-EffectiveConfig $map 'AGENT_INTERNAL_TOKEN') { Add-Pass 'AGENT_INTERNAL_TOKEN is set (value not printed)' }
    else {
      Add-Fail 'AGENT_ENABLED=true but AGENT_INTERNAL_TOKEN is empty'
      Add-Hint 'Generate a random 64-hex token and store the same value for the Java app and ai-service.'
    }
  } else {
    Add-Info 'AGENT_ENABLED is not true: /api/agent/* is disabled (normal when AI is not configured yet)'
    if (-not (Get-EffectiveConfig $map 'AGENT_INTERNAL_TOKEN')) { Add-Info 'AGENT_INTERNAL_TOKEN is not set (required only when enabling AI)' }
  }
  if (Get-EffectiveConfig $map 'CHAT_ENCRYPTION_KEY') { Add-Pass 'CHAT_ENCRYPTION_KEY is set (value not printed)' }
  else {
    Add-Warn 'CHAT_ENCRYPTION_KEY is not set: logged-in AI conversation persistence is unavailable'
    Add-Hint 'Generate a 32-byte Base64 key and store it as CHAT_ENCRYPTION_KEY.'
  }
}

function Test-DeployConfig {
  $envFile = $env:QINGXIU_DEPLOY_ENV
  if (-not $envFile) { $envFile = Join-Path $Root 'deploy\deploy.env' }
  if (-not (Test-Path -LiteralPath $envFile)) {
    Add-Fail "deploy env file not found: $envFile"
    Add-Hint 'Copy deploy\deploy.env.example to deploy\deploy.env (git-ignored) and fill in DEPLOY_HOST / DEPLOY_USER and remote paths.'
    return
  }
  Add-Pass "deploy env file found: $envFile (values not printed)"
  $map = Read-EnvFile $envFile
  $missing = @()
  foreach ($key in @('DEPLOY_HOST', 'DEPLOY_USER')) {
    if (-not $map.ContainsKey($key) -or -not $map[$key]) { $missing += $key }
  }
  if ($missing.Count -gt 0) {
    Add-Fail "required deploy.env keys missing: $($missing -join ', ')"
    Add-Hint 'Set DEPLOY_HOST and DEPLOY_USER in deploy\deploy.env.'
  } else {
    Add-Pass 'DEPLOY_HOST and DEPLOY_USER are set'
  }
  $port = if ($map.ContainsKey('DEPLOY_PORT') -and $map['DEPLOY_PORT']) { $map['DEPLOY_PORT'] } else { '22' }
  $staging = if ($map.ContainsKey('DEPLOY_REMOTE_STAGING')) { $map['DEPLOY_REMOTE_STAGING'] } else { '' }
  Add-Info "deploy target: $($map['DEPLOY_USER'])@$($map['DEPLOY_HOST']):$port (staging: $staging)"
  $keyFile = if ($map.ContainsKey('DEPLOY_SSH_KEY')) { [string]$map['DEPLOY_SSH_KEY'] } else { '' }
  if ($keyFile) {
    if ($keyFile.StartsWith('~')) { $keyFile = Join-Path $HOME $keyFile.Substring(1).TrimStart('\', '/') }
    if (Test-Path -LiteralPath $keyFile) {
      Add-Pass "DEPLOY_SSH_KEY file exists: $keyFile"
      try {
        [void][System.IO.File]::OpenRead($keyFile).Close()
        Add-Pass 'DEPLOY_SSH_KEY is readable'
      } catch { Add-Fail "DEPLOY_SSH_KEY is not readable: $keyFile" }
    } else {
      Add-Fail "DEPLOY_SSH_KEY file not found: $keyFile"
      Add-Hint 'Set DEPLOY_SSH_KEY to an existing private key path (or leave empty to use ssh-agent/default keys).'
    }
  } else {
    Add-Info 'DEPLOY_SSH_KEY is empty: ssh will use ssh-agent or default keys'
  }
  $dbPass = if ($map.ContainsKey('QINGXIU_DB_MIGRATE_PASSWORD')) { $map['QINGXIU_DB_MIGRATE_PASSWORD'] } else { $map['QINGXIU_DB_PASSWORD'] }
  if ($dbPass) { Add-Pass 'remote DB migration credentials are present in deploy.env (values not printed)' }
  else { Add-Info 'No DB migration password in deploy.env; use a server-side env file or run with -SkipDb' }
  if ($map.ContainsKey('QINGXIU_DB_BASELINE') -and $map['QINGXIU_DB_BASELINE'] -eq '1') { Add-Info 'QINGXIU_DB_BASELINE=1: remote migrations will baseline without executing existing files. Use only on a current production schema.' }
  if ($map.ContainsKey('QINGXIU_SYNC_ASSETS_CMD') -and $map['QINGXIU_SYNC_ASSETS_CMD']) { Add-Pass 'QINGXIU_SYNC_ASSETS_CMD is configured' }
  else { Add-Info 'QINGXIU_SYNC_ASSETS_CMD is not configured: static asset sync will be skipped by remote-install' }
  $raw = Get-Content -LiteralPath $envFile -Raw -Encoding UTF8
  if ($raw -match '(?m)^\s*(DEPLOY_SSH_KEY|QINGXIU_DB_PASSWORD|QINGXIU_DB_MIGRATE_PASSWORD)=.*(BEGIN|PRIVATE KEY)') {
    Add-Fail 'deploy.env appears to contain a private key; reference a key file path instead'
  }
}

Write-Output "== Qingxiu environment check (mode: $Mode, strict: $Strict) =="
Write-Output "== OS: $([System.Environment]::OSVersion.VersionString) / PowerShell $($PSVersionTable.PSVersion) =="

Add-Pass "PowerShell $($PSVersionTable.PSVersion)"
Test-Java
Test-Javac
Test-Python

if ($Mode -eq 'local') {
  Test-Node
  Test-Npm
  Test-Jar 'optional'
  Test-Command 'mysql' 'warn' 'needed for MySQL mode, SQL migrations and backups (DEMO mode works without it)'
  Test-Command 'mysqldump' 'warn' 'needed for database backups (migrate.ps1 -BackupDir) and remote snapshots'
  Test-Command 'curl' 'warn' 'used by health checks and manual verification'
  Test-Command 'tar' 'warn' 'used by deploy packaging'
  Test-Command 'gzip' 'warn' 'used by remote DB dumps and backups'
  Test-Command 'git' 'optional' 'optional'
  Test-Ssh 'optional'
  Test-LocalConfig
} else {
  Test-Ssh 'required'
  Test-Command 'tar' 'required' 'needed to create the deployment package'
  Test-Command 'curl' 'required' 'helps verify deployment endpoints after release'
  Test-Command 'rsync' 'optional' 'optional alternative for manual asset sync (deploy uses scp)'
  Test-Command 'gzip' 'optional' 'optional'
  Test-Command 'git' 'optional' 'optional'
  Test-Command 'gh' 'optional' 'optional (only for open-source publishing; not used by deploy)'
  Test-DeployConfig
  Add-Info 'Remote server prerequisites (checked on the server by remote-install): JDK 17+, Node >= 22.19 + npm ci, MySQL client, systemd, curl, tar, gzip.'
}

Write-Output ''
Write-Output "== Summary: $($script:Pass) pass, $($script:Warn) warn, $($script:Fail) fail =="
if ($script:Hints.Count -gt 0) {
  Write-Output 'Suggested actions:'
  foreach ($h in $script:Hints) { Write-Output "  - $h" }
}
if ($script:Fail -gt 0) {
  Write-Output "Result: FAIL (fix the $($script:Fail) failed check(s) above)"
  exit 1
}
if ($Strict -and $script:Warn -gt 0) {
  Write-Output "Result: FAIL (-Strict: $($script:Warn) warning(s) treated as failures)"
  exit 1
}
Write-Output 'Result: OK'
exit 0
