param(
    [int]$Port = 13306,
    [string]$MySQLBase = '',
    [switch]$KeepData
)
# Starts an isolated, throw-away MySQL server under %TEMP%, applies every managed
# migration (002 demo seed excluded), then runs the real-database Java tests.
# The user's own MySQL instance and qingxiu_dna database are never touched.
$ErrorActionPreference = 'Stop'
if (Get-Variable PSNativeCommandUseErrorActionPreference -ErrorAction SilentlyContinue) {
    $PSNativeCommandUseErrorActionPreference = $false
}
$root = Split-Path -Parent $PSScriptRoot
$script:exitCode = 1
$dir = Join-Path $env:TEMP 'qingxiu-mysql-test'
$proc = $null
$mysql = $null
$mysqladmin = $null
$verified = $false
try {
    if (-not $MySQLBase) {
        $MySQLBase = (& scoop prefix mysql 2>$null | Select-Object -First 1)
        if ($MySQLBase) { $MySQLBase = $MySQLBase.Trim() }
    }
    if (-not $MySQLBase -or -not (Test-Path (Join-Path $MySQLBase 'bin\mysqld.exe'))) {
        throw 'Cannot locate MySQL bin directory. Pass -MySQLBase or install MySQL via Scoop.'
    }
    $mysqld = Join-Path $MySQLBase 'bin\mysqld.exe'
    $mysql = Join-Path $MySQLBase 'bin\mysql.exe'
    $mysqladmin = Join-Path $MySQLBase 'bin\mysqladmin.exe'
    if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }
    $data = Join-Path $dir 'data'
    New-Item -ItemType Directory -Force -Path $data | Out-Null
    & $mysqld --initialize-insecure "--basedir=$MySQLBase" "--datadir=$data" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'mysqld --initialize-insecure failed' }
    $fwd = $dir.Replace('\', '/')
    $ini = Join-Path $dir 'my.ini'
    @"
[mysqld]
basedir=$($MySQLBase.Replace('\','/'))
datadir=$fwd/data
port=$Port
bind-address=127.0.0.1
mysqlx=OFF
skip-log-bin
log-error=$fwd/mysqld.err
pid-file=$fwd/mysqld.pid
"@ | Set-Content -Encoding ASCII $ini
    $proc = Start-Process -FilePath $mysqld -ArgumentList @("--defaults-file=$ini") -WindowStyle Hidden -PassThru
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
        Start-Sleep -Milliseconds 500
        if ($proc.HasExited) { throw 'Temporary mysqld exited during startup (port may be in use)' }
        & $mysql -h 127.0.0.1 -P $Port -u root --connect-timeout=1 -e "SELECT 1" 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    }
    if (-not $ready) {
        Write-Host '--- mysqld.err ---'
        Get-Content (Join-Path $dir 'mysqld.err') -Tail 30 -ErrorAction SilentlyContinue
        throw 'Temporary MySQL server did not start'
    }
    $reported = (& $mysql -h 127.0.0.1 -P $Port -u root -N -B -e "SELECT @@datadir" 2>$null | Select-Object -First 1)
    $expectedData = ($data.Replace('\', '/').TrimEnd('/').ToLowerInvariant())
    $actualData = (($reported + '').Trim() -replace '[\\/]+', '/').Trim('/').ToLowerInvariant()
    if ($actualData -ne $expectedData) {
        throw "Port $Port is served by a different MySQL instance (datadir mismatch); refusing to modify it."
    }
    $verified = $true
    & $mysql -h 127.0.0.1 -P $Port -u root -e "CREATE DATABASE qingxiu_test CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci; CREATE USER 'qingxiu_it'@'127.0.0.1' IDENTIFIED BY 'itest-pass'; GRANT ALL PRIVILEGES ON qingxiu_test.* TO 'qingxiu_it'@'127.0.0.1'; FLUSH PRIVILEGES;"
    if ($LASTEXITCODE -ne 0) { throw 'Could not create test database/user' }

    $migrations = Get-ChildItem (Join-Path $root 'database') -Filter '*.sql' | Where-Object { $_.Name -ne '002_demo_seed.sql' } | Sort-Object Name
    foreach ($file in $migrations) {
        $line = "`"$mysql`" -h 127.0.0.1 -P $Port -u root --default-character-set=utf8mb4 qingxiu_test < `"$($file.FullName)`""
        $output = cmd /c $line 2>&1
        if ($LASTEXITCODE -ne 0) {
            Write-Host "Migration failed: $($file.Name)"
            $output | Select-Object -First 12
            throw 'Migration failed'
        }
    }
    Write-Host "Prepared isolated MySQL on 127.0.0.1:$Port with $($migrations.Count) migrations."

    $env:DB_URL = "jdbc:mysql://127.0.0.1:$Port/qingxiu_test?connectionTimeZone=UTC&characterEncoding=UTF-8&useSSL=false&allowPublicKeyRetrieval=true"
    $env:DB_USER = 'qingxiu_it'
    $env:DB_PASSWORD = 'itest-pass'
    Push-Location $root
    try {
        & python -S scripts/run_java_tests.py --with-db
        $script:exitCode = $LASTEXITCODE
    } finally {
        Pop-Location
    }
} catch {
    Write-Host "DB test harness error: $($_.Exception.Message)"
    $script:exitCode = 1
} finally {
    if ($verified -and $mysqladmin -and (Test-Path $mysqladmin)) {
        & $mysqladmin -h 127.0.0.1 -P $Port -u root shutdown 2>$null | Out-Null
    }
    if ($proc -and -not $proc.HasExited) {
        try { $proc.WaitForExit(5000) | Out-Null } catch { }
        if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue }
    }
    Start-Sleep -Milliseconds 500
    if (-not $KeepData -and (Test-Path $dir)) {
        Remove-Item -Recurse -Force $dir -ErrorAction SilentlyContinue
    }
}
exit $script:exitCode
