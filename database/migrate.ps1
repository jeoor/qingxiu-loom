# Qingxiu DNA SQL migration runner for Windows PowerShell (5.1+) / PowerShell 7+.
#
# Applies database\NNN_*.sql in filename order and records them in the metadata table
# `schema_migrations` (filename, sha256 checksum, UTC applied_at). 002_demo_seed.sql is a
# manual DEMO fixture and is never applied here. Checksums are SHA-256 over the file bytes
# with CR (0x0D) removed, so Windows CRLF and Unix LF checkouts agree.
#
# Password: set MYSQL_PWD in the environment, use -DefaultsFile, or run interactively and
# enter it at the prompt. Passwords are never accepted as command-line arguments and never
# logged. Requires mysql.exe (MySQL 8.0.16+ client); mysqldump.exe only for -BackupDir.
#
# Examples:
#   .\database\migrate.ps1 -DryRun -Database qingxiu_dna -User root
#   $env:MYSQL_PWD='***'; .\database\migrate.ps1 -Database qingxiu_dna -User root -CreateDatabase
#   $env:MYSQL_PWD='***'; .\database\migrate.ps1 -Database qingxiu_dna -User root -Baseline -Yes
#
# Exit codes: 0 success / clean dry-run, 1 error / validation failure / drift.

[CmdletBinding()]
param(
  [switch]$DryRun,
  [switch]$Baseline,
  [string]$Through = '',
  [switch]$Yes,
  [switch]$CreateDatabase,
  [string]$Database = $(if ($env:MIGRATE_DATABASE) { $env:MIGRATE_DATABASE } else { 'qingxiu_dna' }),
  [string]$DbHost = $(if ($env:MIGRATE_HOST) { $env:MIGRATE_HOST } else { '127.0.0.1' }),
  [int]$Port = $(if ($env:MIGRATE_PORT) { [int]$env:MIGRATE_PORT } else { 3306 }),
  [string]$User = $(if ($env:MIGRATE_USER) { $env:MIGRATE_USER } else { 'root' }),
  [string]$Socket = '',
  [string]$DefaultsFile = $(if ($env:MIGRATE_DEFAULTS_FILE) { $env:MIGRATE_DEFAULTS_FILE } else { '' }),
  [string]$BackupDir = $(if ($env:MIGRATE_BACKUP_DIR) { $env:MIGRATE_BACKUP_DIR } else { '' }),
  [switch]$AllowChecksumMismatch,
  [switch]$List,
  [switch]$Help
)

$ErrorActionPreference = 'Continue'
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$MysqlBin = if ($env:MYSQL_BIN) { $env:MYSQL_BIN } else { 'mysql' }
$MysqldumpBin = if ($env:MYSQLDUMP_BIN) { $env:MYSQLDUMP_BIN } else { 'mysqldump' }
$script:TempDir = $null
$script:PasswordPrompted = $false
$script:Files = @()
$script:TargetFiles = @()
$script:SeedSkipped = $false

function Write-Log([string]$Message) { Write-Output $Message }
function Write-Note([string]$Message) { Write-Output "[NOTE] $Message" }
function Write-Warn([string]$Message) { [Console]::Error.WriteLine("[WARN] $Message") }

function Clear-Temp {
  if ($script:TempDir -and (Test-Path -LiteralPath $script:TempDir)) {
    Remove-Item -LiteralPath $script:TempDir -Recurse -Force -ErrorAction SilentlyContinue
  }
  $script:TempDir = $null
  if ($script:PasswordPrompted) {
    Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    $script:PasswordPrompted = $false
  }
}

function Fail([string]$Message) {
  [Console]::Error.WriteLine("[ERROR] $Message")
  Clear-Temp
  exit 1
}

function Show-Usage {
  @'
Usage: .\database\migrate.ps1 [options]

Applies managed SQL migrations in order and records them in `schema_migrations`.
002_demo_seed.sql is excluded on purpose (manual DEMO fixture only).

Options:
  -DryRun                    Show the plan; make no writes (no schema_migrations, no backup).
  -Baseline                  Record existing migration files as applied WITHOUT executing them.
  -Through FILE              With -Baseline: only record files up to and including FILE.
  -Yes                       Skip the interactive confirmation for -Baseline.
  -CreateDatabase            Create the target database (utf8mb4 / utf8mb4_0900_ai_ci) if missing.
  -Database NAME             Database name (default: qingxiu_dna; env MIGRATE_DATABASE).
  -DbHost HOST               MySQL host (default: 127.0.0.1; env MIGRATE_HOST).
  -Port PORT                 MySQL port (default: 3306; env MIGRATE_PORT).
  -User USER                 MySQL user (default: root; env MIGRATE_USER).
  -Socket PATH               Unix socket path (overrides -DbHost/-Port).
  -DefaultsFile FILE         Extra MySQL option file (passed as --defaults-extra-file).
  -BackupDir DIR             Dump the database with mysqldump before applying pending migrations.
  -AllowChecksumMismatch     Continue when an already-applied file changed; accept its new checksum.
  -List                      List managed migration files and checksums; no database connection.
  -Help                      Show this help.

Password:
  Set MYSQL_PWD in the environment, use -DefaultsFile, or run interactively and enter it at
  the prompt. Passwords are never accepted as command-line arguments and are never logged.
'@ | Write-Output
}

function Quote-Arg([string]$Value) {
  if ($null -eq $Value) { return '""' }
  if ($Value.Length -gt 0 -and $Value -notmatch '[\s"]') { return $Value }
  $escaped = $Value -replace '(\\*)"', '$1$1\"'
  $escaped = $escaped -replace '(\\+)$', '$1$1'
  return '"' + $escaped + '"'
}

function Join-Args([string[]]$Arguments) {
  return (($Arguments | ForEach-Object { Quote-Arg $_ }) -join ' ')
}

function Get-FileChecksum([string]$Path) {
  $bytes = [System.IO.File]::ReadAllBytes($Path)
  $ms = New-Object System.IO.MemoryStream
  try {
    foreach ($b in $bytes) {
      if ($b -ne 13) { $ms.WriteByte($b) }
    }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $hash = $sha.ComputeHash($ms.ToArray()) } finally { $sha.Dispose() }
  } finally {
    $ms.Dispose()
  }
  return (($hash | ForEach-Object { $_.ToString('x2') }) -join '')
}

function Build-FileList {
  $names = @()
  $found = Get-ChildItem -LiteralPath $ScriptDir -Filter '*.sql' -File | Sort-Object Name
  foreach ($item in $found) {
    $base = $item.Name
    if ($base -eq '002_demo_seed.sql') { $script:SeedSkipped = $true; continue }
    if ($base -notmatch '^[0-9]{3}_[a-z0-9_]+\.sql$') {
      Fail "unexpected migration filename: $base (expected NNN_lower_snake.sql)"
    }
    $names += $base
  }
  if ($names.Count -eq 0) { Fail "no migration files found in $ScriptDir" }
  $script:Files = $names
  if ($Through -ne '') {
    $selected = @()
    $hit = $false
    foreach ($n in $names) {
      $selected += $n
      if ($n -eq $Through) { $hit = $true; break }
    }
    if (-not $hit) { Fail "-Through must name a managed migration file (for example 018_site_command_plan.sql): $Through" }
    $script:TargetFiles = $selected
  } else {
    $script:TargetFiles = $names
  }
}

function Show-List {
  Write-Log "Managed migrations in $ScriptDir (002_demo_seed.sql is manual and excluded):"
  foreach ($f in $script:Files) {
    $sum = Get-FileChecksum (Join-Path $ScriptDir $f)
    Write-Log ("  {0,-40} sha256 {1}" -f $f, $sum)
  }
  if ($script:SeedSkipped) {
    Write-Log "  (skipped) 002_demo_seed.sql - manual DEMO seed, never applied by this tool"
  }
}

function Get-MysqlBaseArgs {
  $a = @()
  if ($DefaultsFile -ne '') { $a += "--defaults-extra-file=$DefaultsFile" }
  if ($Socket -ne '') { $a += "--socket=$Socket" } else { $a += @('-h', $DbHost, '-P', "$Port") }
  $a += @('-u', $User, '--default-character-set=utf8mb4')
  return $a
}

function Invoke-Capture([string]$Exe, [string[]]$ArgList, [string]$StdInFile, [string]$StdOutFile = '') {
  # Uses System.Diagnostics.Process directly: Start-Process -Wait -PassThru can throw
  # "Cannot process request because the process has exited" in Windows PowerShell 5.1.
  $psi = New-Object System.Diagnostics.ProcessStartInfo
  $psi.FileName = $Exe
  $psi.Arguments = Join-Args $ArgList
  $psi.UseShellExecute = $false
  $psi.CreateNoWindow = $true
  $psi.RedirectStandardOutput = $true
  $psi.RedirectStandardError = $true
  if ($StdInFile) { $psi.RedirectStandardInput = $true }
  $psi.StandardOutputEncoding = [System.Text.Encoding]::UTF8
  $psi.StandardErrorEncoding = [System.Text.Encoding]::UTF8
  $proc = New-Object System.Diagnostics.Process
  $proc.StartInfo = $psi
  try { [void]$proc.Start() } catch {
    return @{ ExitCode = 127; Out = ''; Err = "$($_.Exception.Message)" }
  }
  $errTask = $proc.StandardError.ReadToEndAsync()
  $outTask = $null
  $fs = $null
  if ($StdOutFile) {
    try {
      $fs = [System.IO.File]::Create($StdOutFile)
      $outTask = $proc.StandardOutput.BaseStream.CopyToAsync($fs)
    } catch {
      try { [void]$proc.Kill() } catch { }
      return @{ ExitCode = 127; Out = ''; Err = "$($_.Exception.Message)" }
    }
  } else {
    $outTask = $proc.StandardOutput.ReadToEndAsync()
  }
  if ($StdInFile) {
    try {
      $inFs = [System.IO.File]::OpenRead($StdInFile)
      try { $inFs.CopyTo($proc.StandardInput.BaseStream) } finally { $inFs.Dispose() }
    } catch { }
    try { $proc.StandardInput.Close() } catch { }
  }
  $proc.WaitForExit()
  try { $outTask.Wait() } catch { }
  if ($fs) { $fs.Dispose() }
  $out = ''
  if (-not $StdOutFile -and $outTask) {
    try { $out = $outTask.Result } catch { $out = '' }
  }
  return @{ ExitCode = $proc.ExitCode; Out = $out; Err = $errTask.Result }
}

function Read-ErrText([string]$Err) {
  if (-not $Err) { return '' }
  return (($Err -replace '\r?\n', ' ').Trim())
}

function Invoke-Query([string]$Sql, [switch]$UseDb) {
  $a = Get-MysqlBaseArgs
  $a += @('--batch', '--skip-column-names', '-e', $Sql)
  if ($UseDb) { $a += $Database }
  $r = Invoke-Capture $MysqlBin $a ''
  if ($r.ExitCode -ne 0) {
    $m = Read-ErrText $r.Err
    Fail "MySQL query failed (host=$DbHost port=$Port user=$User database=$Database): $m"
  }
  return $r.Out.Trim()
}

function Invoke-QueryDb([string]$Sql) { return Invoke-Query $Sql -UseDb }

function Ensure-MigrationsTable {
  $sql = @'
CREATE TABLE IF NOT EXISTS schema_migrations (
  filename VARCHAR(255) NOT NULL,
  checksum CHAR(64) CHARACTER SET ascii NOT NULL,
  applied_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (filename)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
'@
  Invoke-QueryDb $sql | Out-Null
}

function Get-AppliedRecord([string]$Name) {
  $q = "SELECT CONCAT(checksum,'|',DATE_FORMAT(applied_at,'%Y-%m-%dT%H:%i:%sZ')) FROM schema_migrations WHERE filename='$Name'"
  return (Invoke-QueryDb $q).Trim()
}

function Record-Migration([string]$Name, [string]$Sum) {
  if ($Name -notmatch '^[0-9]{3}_[a-z0-9_]+\.sql$') { Fail "refusing to record unexpected filename: $Name" }
  if ($Sum -notmatch '^[0-9a-f]{64}$') { Fail "refusing to record invalid checksum for $Name" }
  Invoke-QueryDb "INSERT INTO schema_migrations (filename, checksum, applied_at) VALUES ('$Name', '$Sum', UTC_TIMESTAMP(3))" | Out-Null
}

function Invoke-SqlFile([string]$Name, [string]$Path) {
  $a = Get-MysqlBaseArgs
  $a += $Database
  $r = Invoke-Capture $MysqlBin $a $Path
  if ($r.ExitCode -ne 0) {
    [Console]::Error.WriteLine('')
    [Console]::Error.WriteLine("[ERROR] migration failed: $Name")
    if ($r.Err) {
      [Console]::Error.WriteLine('--- mysql stderr ---')
      $lines = $r.Err -split "`r?`n"
      $lines | Select-Object -Last 20 | ForEach-Object { [Console]::Error.WriteLine($_) }
    }
    if ($r.Out) {
      [Console]::Error.WriteLine('--- mysql stdout (tail) ---')
      $lines = $r.Out -split "`r?`n"
      $lines | Select-Object -Last 10 | ForEach-Object { [Console]::Error.WriteLine($_) }
    }
    [Console]::Error.WriteLine('The file is NOT recorded in schema_migrations. MySQL DDL is not transactional;')
    [Console]::Error.WriteLine('restore the backup if needed, fix the cause, then re-run. See database/README.md.')
    return $false
  }
  return $true
}

function Test-MysqldumpNoTablespaces {
  $r = Invoke-Capture $MysqldumpBin @('--help') ''
  return ($r.Out + $r.Err) -match '--no-tablespaces'
}

function Backup-Database([string]$Dir) {
  $cmd = Get-Command $MysqldumpBin -ErrorAction SilentlyContinue
  if (-not $cmd) { Fail "mysqldump not found: $MysqldumpBin (install the MySQL client or omit -BackupDir)" }
  if (-not (Test-Path -LiteralPath $Dir)) {
    New-Item -ItemType Directory -Path $Dir -Force | Out-Null
  }
  $dirFull = (Resolve-Path -LiteralPath $Dir).Path
  $stamp = [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')
  $target = Join-Path $dirFull ("{0}-before-migrate-{1}.sql" -f $Database, $stamp)
  $a = @()
  if ($DefaultsFile -ne '') { $a += "--defaults-extra-file=$DefaultsFile" }
  if ($Socket -ne '') { $a += "--socket=$Socket" } else { $a += @('-h', $DbHost, '-P', "$Port") }
  $a += @('-u', $User, '--default-character-set=utf8mb4', '--single-transaction', '--quick', '--set-gtid-purged=OFF')
  if (Test-MysqldumpNoTablespaces) { $a += '--no-tablespaces' }
  $a += $Database
  $r = Invoke-Capture $MysqldumpBin $a '' $target
  if ($r.ExitCode -ne 0) {
    $errText = Read-ErrText $r.Err
    Remove-Item -LiteralPath $target -ErrorAction SilentlyContinue
    Fail "database backup failed: $errText"
  }
  if (-not (Test-Path -LiteralPath $target) -or (Get-Item -LiteralPath $target).Length -eq 0) {
    Remove-Item -LiteralPath $target -ErrorAction SilentlyContinue
    Fail 'database backup produced an empty file; aborting before any migration'
  }
  Write-Log "[BACKUP]  $target"
}

function Prepare-Password {
  if ($DefaultsFile -ne '') { return }
  if ($null -ne [Environment]::GetEnvironmentVariable('MYSQL_PWD')) { return }
  if (-not [Console]::IsInputRedirected) {
    $secure = Read-Host -AsSecureString "MySQL password for $User@$DbHost (leave empty to rely on socket / option file)"
    if ($secure.Length -gt 0) {
      $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
      try { $plain = [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) } finally { [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
      $env:MYSQL_PWD = $plain
      $script:PasswordPrompted = $true
      $plain = $null
    }
  }
}

function Test-Connection {
  $a = Get-MysqlBaseArgs
  $a += @('--batch', '--skip-column-names', '-e', 'SELECT 1')
  $r = Invoke-Capture $MysqlBin $a ''
  if ($r.ExitCode -ne 0) {
    Fail "cannot connect to MySQL at ${DbHost}:${Port} as ${User}: $(Read-ErrText $r.Err). Check -DbHost/-Port/-User and set MYSQL_PWD or -DefaultsFile."
  }
}

function Get-DbState {
  Test-Connection
  $dbExists = Invoke-Query "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$Database'"
  if ($dbExists -notin @('0', '1')) { Fail "unexpected schema lookup result: $dbExists" }
  $migExists = '0'
  if ($dbExists -eq '1') {
    $migExists = Invoke-Query "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$Database' AND TABLE_NAME='schema_migrations'"
    if ($migExists -notin @('0', '1')) { Fail "unexpected table lookup result: $migExists" }
  }
  return @{ DbExists = [int]$dbExists; MigExists = [int]$migExists }
}

function Invoke-Baseline {
  $state = Get-DbState
  if ($state.DbExists -ne 1) {
    Fail "database '$Database' does not exist; -Baseline needs an existing database (use -CreateDatabase with a normal run for a fresh install)"
  }
  if (-not $Yes) {
    if ([Console]::IsInputRedirected) { Fail '-Baseline needs confirmation; re-run with -Yes in non-interactive shells' }
    $answer = Read-Host ("This will mark {0} migration file(s) as applied WITHOUT executing them in database '{1}'. Type baseline to continue" -f $script:TargetFiles.Count, $Database)
    if ($answer -ne 'baseline') { Fail 'baseline cancelled' }
  }
  if ($state.MigExists -ne 1) { Ensure-MigrationsTable }
  $recorded = 0; $skipped = 0; $accepted = 0
  foreach ($f in $script:TargetFiles) {
    $sum = Get-FileChecksum (Join-Path $ScriptDir $f)
    $rec = Get-AppliedRecord $f
    if ($rec -ne '') {
      $stored = ($rec -split '\|', 2)[0]
      if ($stored -eq $sum) {
        $skipped++
        Write-Log "[SKIP]     $f (already recorded)"
      } elseif ($AllowChecksumMismatch) {
        Invoke-QueryDb "UPDATE schema_migrations SET checksum='$sum' WHERE filename='$f'" | Out-Null
        $accepted++
        Write-Log ("[ACCEPT]   {0} (checksum updated to {1})" -f $f, $sum.Substring(0, 12))
      } else {
        Fail "already recorded migration differs from the file on disk: $f (recorded $($stored.Substring(0,12)), current $($sum.Substring(0,12))); pass -AllowChecksumMismatch after review"
      }
    } else {
      Record-Migration $f $sum
      $recorded++
      Write-Log ("[BASELINE] {0} (sha256 {1})" -f $f, $sum.Substring(0, 12))
    }
  }
  Write-Log "Baseline complete: $recorded recorded, $skipped already present, $accepted checksum update(s). No SQL was executed."
}

function Invoke-DryRun {
  $state = Get-DbState
  $dbExists = $state.DbExists
  $migExists = $state.MigExists
  if ($dbExists -eq 0) {
    if (-not $CreateDatabase) { Fail "database '$Database' does not exist; a real run needs -CreateDatabase (or create it manually)" }
    Write-Log "[CREATE]   database '$Database' would be created (utf8mb4 / utf8mb4_0900_ai_ci)"
  }
  $pending = 0; $applied = 0; $drift = 0
  foreach ($f in $script:TargetFiles) {
    $sum = Get-FileChecksum (Join-Path $ScriptDir $f)
    $rec = ''
    if ($dbExists -eq 1 -and $migExists -eq 1) { $rec = Get-AppliedRecord $f }
    if ($rec -ne '') {
      $parts = $rec -split '\|', 2
      $stored = $parts[0]; $when = $parts[1]
      if ($stored -eq $sum) {
        $applied++
        Write-Log "[SKIP]     $f (applied $when)"
      } else {
        $drift++
        Write-Log ("[DRIFT]    {0} (recorded {1}, current {2})" -f $f, $stored.Substring(0, 12), $sum.Substring(0, 12))
      }
    } else {
      $pending++
      Write-Log ("[APPLY]    {0} (sha256 {1})" -f $f, $sum.Substring(0, 12))
    }
  }
  if ($script:SeedSkipped) { Write-Note '002_demo_seed.sql is manual (isolated SIMULATED demo fixture) and is never applied by migrate.' }
  if ($drift -gt 0) {
    if ($AllowChecksumMismatch) {
      Write-Note 'Checksum drift accepted with -AllowChecksumMismatch; a real run would update the recorded checksum(s).'
    } else {
      Fail "dry run found $drift checksum drift(s). Applied migration files must not be edited; restore the original file or review and pass -AllowChecksumMismatch."
    }
  }
  Write-Log "Dry run complete: $pending pending, $applied already applied, $drift drift(s), no changes written."
}

function Invoke-Apply {
  $state = Get-DbState
  $dbExists = $state.DbExists
  $migExists = $state.MigExists
  $pending = @(); $pendingSums = @(); $driftFiles = @(); $driftSums = @()
  $applied = 0; $drift = 0
  foreach ($f in $script:TargetFiles) {
    $sum = Get-FileChecksum (Join-Path $ScriptDir $f)
    $rec = ''
    if ($dbExists -eq 1 -and $migExists -eq 1) { $rec = Get-AppliedRecord $f }
    if ($rec -ne '') {
      $stored = ($rec -split '\|', 2)[0]
      if ($stored -eq $sum) {
        $applied++
      } else {
        $drift++
        $driftFiles += $f; $driftSums += $sum
        if (-not $AllowChecksumMismatch) {
          Fail "already-applied migration differs from the file on disk: $f (recorded $($stored.Substring(0,12)), current $($sum.Substring(0,12))). Applied migrations must not be edited; restore the original file, or review and re-run with -AllowChecksumMismatch."
        }
      }
    } else {
      $pending += $f; $pendingSums += $sum
    }
  }
  $createdDb = $false
  if ($dbExists -eq 0) {
    if (-not $CreateDatabase) { Fail "database '$Database' does not exist; pass -CreateDatabase to create it, or create it manually (utf8mb4)" }
    Invoke-Query "CREATE DATABASE ``$Database`` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci" | Out-Null
    Write-Log "[CREATE]   database '$Database' created (utf8mb4 / utf8mb4_0900_ai_ci)"
    $createdDb = $true
    $dbExists = 1
  }
  Ensure-MigrationsTable
  if ($drift -gt 0) {
    for ($i = 0; $i -lt $driftFiles.Count; $i++) {
      $df = $driftFiles[$i]; $ds = $driftSums[$i]
      Invoke-QueryDb "UPDATE schema_migrations SET checksum='$ds' WHERE filename='$df'" | Out-Null
      Write-Log ("[ACCEPT]   {0} (recorded checksum updated to {1})" -f $df, $ds.Substring(0, 12))
    }
  }
  if ($pending.Count -eq 0) {
    Write-Log "Database '$Database' is up to date: $applied migration(s) already applied, 0 pending."
    return
  }
  if ($BackupDir -ne '') {
    if ($createdDb) { Write-Note 'Database was just created; skipping pre-migration backup.' }
    else { Backup-Database $BackupDir }
  } else {
    Write-Warn "No -BackupDir given; consider backing up before applying $($pending.Count) pending migration(s) (mysqldump)."
  }
  Write-Log "Applying $($pending.Count) pending migration(s) to database '$Database':"
  for ($i = 0; $i -lt $pending.Count; $i++) {
    $f = $pending[$i]; $sum = $pendingSums[$i]
    Write-Log "==> $f"
    if (-not (Invoke-SqlFile $f (Join-Path $ScriptDir $f))) {
      Clear-Temp
      exit 1
    }
    try {
      Record-Migration $f $sum
    } catch {
      Fail "$f was executed but could not be recorded in schema_migrations. Inspect the database and schema_migrations manually before re-running."
    }
    Write-Log "[OK]       $f"
  }
  Write-Log "Migration complete: applied $($pending.Count), already applied $applied. Database '$Database'."
}

# ------------------------------ main ------------------------------
if ($Help) { Show-Usage; exit 0 }
if ($Database -notmatch '^[A-Za-z0-9_]+$') { Fail "-Database must contain only letters, digits and underscores: $Database" }
if ($Port -lt 1 -or $Port -gt 65535) { Fail "-Port must be between 1 and 65535: $Port" }
if ($Through -ne '' -and -not $Baseline) { Fail '-Through is only valid together with -Baseline' }
if ($Baseline -and $DryRun) { Fail '-Baseline and -DryRun cannot be combined' }
if ($DefaultsFile -ne '' -and -not (Test-Path -LiteralPath $DefaultsFile)) { Fail "defaults file not found: $DefaultsFile" }

Build-FileList
if ($List) { Show-List; exit 0 }

if (-not (Get-Command $MysqlBin -ErrorAction SilentlyContinue)) {
  Fail "mysql client not found: $MysqlBin (install MySQL client or set MYSQL_BIN)"
}
Prepare-Password
$script:TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ('qingxiu-migrate-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $script:TempDir -Force | Out-Null

try {
  if ($Baseline) { Invoke-Baseline }
  elseif ($DryRun) { Invoke-DryRun }
  else { Invoke-Apply }
} catch {
  Fail "$($_.Exception.Message)"
}
Clear-Temp
exit 0
