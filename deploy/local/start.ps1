# Qingxiu DNA local launcher for the packaged runtime (Windows PowerShell 5.1+).
# Runs the prebuilt WAR through the embedded Tomcat jars shipped in runtime\lib;
# no Maven, Python, external Tomcat or source compilation is required.
[CmdletBinding()]
param(
    [ValidateRange(1024, 65535)][int]$Port = 8080,
    [ValidateRange(256, 4096)][int]$HeapMb = 512,
    [switch]$NoBrowser,
    [switch]$Foreground,
    [switch]$NoAI
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $root = $PSScriptRoot
    $war = Join-Path $root 'app/qingxiu.war'
    $runtimeLib = Join-Path $root 'runtime/lib'
    $stateFile = Join-Path $root '.runtime/app.json'
    $configPath = Join-Path $root 'config/local.properties'
    $localConfig = @{}
    if (Test-Path -LiteralPath $configPath) {
        Get-Content -LiteralPath $configPath | ForEach-Object {
            if ($_ -match '^([A-Z0-9_]+)=(.*)$') { $localConfig[$matches[1]] = $matches[2].Trim() }
        }
    }
    function Get-LocalSetting([string]$Name) {
        $fromEnv = [Environment]::GetEnvironmentVariable($Name)
        if ($fromEnv) { return $fromEnv }
        if ($localConfig.ContainsKey($Name)) { return [string]$localConfig[$Name] }
        return ''
    }
    function Ensure-MySql {
        $dbUrl = Get-LocalSetting 'DB_URL'
        if (-not $dbUrl) {
            Write-Warning 'DB_URL is empty: running in DEMO mode. Account and database features are unavailable; copy config/local.properties.example to config/local.properties and configure MySQL.'
            return
        }
        if ($dbUrl -notmatch '^jdbc:mysql://(127\.0\.0\.1|localhost)(?::(\d+))?') { return }
        $mysqlPort = if ($matches[2]) { [int]$matches[2] } else { 3306 }
        if (Get-NetTCPConnection -LocalPort $mysqlPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1) { return }
        $service = Get-Service -Name 'MySQL*', 'MariaDB*' -ErrorAction SilentlyContinue | Where-Object { $_.Status -ne 'Running' } | Select-Object -First 1
        if ($service) {
            try {
                Start-Service -Name $service.Name
                $service.WaitForStatus('Running', [TimeSpan]::FromSeconds(30))
                Write-Output "Started MySQL service: $($service.Name)"
            } catch {
                Write-Warning "Could not start MySQL service $($service.Name): $($_.Exception.Message)"
            }
        }
        for ($attempt = 0; $attempt -lt 60; $attempt++) {
            if (Get-NetTCPConnection -LocalPort $mysqlPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1) { return }
            Start-Sleep -Milliseconds 500
        }
        Write-Warning "MySQL is not listening on 127.0.0.1:$mysqlPort; account features may be unavailable."
    }
    if (-not (Test-Path -LiteralPath $war)) { throw "Packaged WAR not found: $war" }
    if (-not (Test-Path -LiteralPath $runtimeLib)) { throw "Runtime libraries not found: $runtimeLib" }
    if (-not (Get-Command java -ErrorAction SilentlyContinue)) { throw 'Missing dependency: java (install JDK 17+).' }
    if (-not (Get-Command jar -ErrorAction SilentlyContinue)) { throw 'Missing dependency: jar (install a full JDK 17+).' }

    $java = (Get-Command java).Source
    $jar = (Get-Command jar).Source
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $versionText = (& $java -version 2>&1 | Out-String) } finally { $ErrorActionPreference = $oldPreference }
    if ($versionText -notmatch 'version "(\d+)') { throw 'Could not determine the Java version.' }
    if ([int]$matches[1] -lt 17) { throw 'Java 17+ is required for the packaged runtime.' }

    # Reuse an existing packaged instance started by this launcher.
    if (-not $Foreground -and (Test-Path -LiteralPath $stateFile)) {
        $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
        $existing = Get-Process -Id $state.pid -ErrorAction SilentlyContinue
        if ($existing -and $state.processStartedTicks -and $existing.StartTime.ToUniversalTime().Ticks.ToString() -eq $state.processStartedTicks -and $existing.ProcessName -in @('java', 'javaw')) {
            Write-Output "Qingxiu is already running: $($state.url)"
            if (-not $NoBrowser) { Start-Process $state.url }
            return
        }
        Remove-Item -LiteralPath $stateFile -ErrorAction SilentlyContinue
    }

    $probe = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $Port)
    try { $probe.Start() }
    catch { throw "Port $Port is already in use or reserved by Windows. Run .\start.ps1 -Port 18080 or close the existing application." }
    finally { $probe.Stop() }

    # Extract the WAR once per content hash. The directory is then passed to Bootstrap
    # through QINGXIU_WEBAPP; runtime\lib supplies the embedded Tomcat/Jasper jars.
    $appDir = Join-Path $root 'runtime/app'
    $marker = Join-Path $appDir '.war.sha256'
    $warHash = (Get-FileHash -LiteralPath $war -Algorithm SHA256).Hash.ToLowerInvariant()
    $needsExtract = $true
    if ((Test-Path -LiteralPath $marker) -and (Test-Path -LiteralPath (Join-Path $appDir 'WEB-INF/web.xml'))) {
        if (((Get-Content -LiteralPath $marker -Raw).Trim()) -eq $warHash) { $needsExtract = $false }
    }
    if ($needsExtract) {
        if (Test-Path -LiteralPath $appDir) { Remove-Item -LiteralPath $appDir -Recurse -Force }
        New-Item -ItemType Directory -Path $appDir -Force | Out-Null
        Push-Location $appDir
        try {
            $oldPreference = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try { & $jar xf $war } finally { $ErrorActionPreference = $oldPreference }
            if ($LASTEXITCODE -ne 0) { throw 'Failed to extract app/qingxiu.war.' }
        } finally { Pop-Location }
        [IO.File]::WriteAllText($marker, $warHash, (New-Object System.Text.UTF8Encoding($false)))
    }

    # Relative entries avoid spaces in the (possibly space-containing) package path;
    # the JVM working directory is the package root.
    $classPath = 'runtime/app/WEB-INF/classes;runtime/app/WEB-INF/lib/*;runtime/lib/*'
    $env:QINGXIU_WEBAPP = $appDir
    $env:PORT = "$Port"
    Ensure-MySql

    $nativeArgs = @()
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $java --enable-native-access=ALL-UNNAMED -version *> $null } finally { $ErrorActionPreference = $oldPreference }
    if ($LASTEXITCODE -eq 0) { $nativeArgs = @('--enable-native-access=ALL-UNNAMED') }

    New-Item -ItemType Directory -Path (Join-Path $root '.runtime') -Force | Out-Null
    $launchArgs = @('-Xms128m', "-Xmx${HeapMb}m") + $nativeArgs + @('-cp', $classPath, 'cn.qingxiu.Bootstrap')
    [IO.File]::WriteAllLines((Join-Path $root '.runtime/launch.args'), $launchArgs, [Text.UTF8Encoding]::new($false))
    $instanceId = [Guid]::NewGuid().ToString()

    if ($Foreground) {
        $oldPreference = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try { & $java "-Dqingxiu.instance=$instanceId" '@.runtime/launch.args' } finally { $ErrorActionPreference = $oldPreference }
        return
    }

    $url = "http://localhost:$Port/"
    $appProcess = Start-Process -FilePath $java -ArgumentList @("-Dqingxiu.instance=$instanceId", '@.runtime/launch.args') -WorkingDirectory $root -WindowStyle Hidden -RedirectStandardOutput '.runtime/app.out.log' -RedirectStandardError '.runtime/app.err.log' -PassThru
    $state = @{ pid = $appProcess.Id; instanceId = $instanceId; port = $Port; url = $url; processStartedTicks = $appProcess.StartTime.ToUniversalTime().Ticks.ToString(); startedAt = [DateTime]::UtcNow.ToString('o') }
    $state | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8

    $ready = $false
    for ($attempt = 0; $attempt -lt 80; $attempt++) {
        if ($appProcess.HasExited) { break }
        try {
            $response = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/api/health" -TimeoutSec 1 -Proxy $null
            if ($response.instanceId -eq $instanceId) { $ready = $true; break }
        } catch { }
        Start-Sleep -Milliseconds 250
        $appProcess.Refresh()
    }
    if (-not $ready) {
        try { if (-not $appProcess.HasExited) { Stop-Process -Id $appProcess.Id -Force } } catch { }
        Remove-Item -LiteralPath $stateFile -ErrorAction SilentlyContinue
        throw 'Startup timed out. Check .runtime/app.err.log.'
    }

    Write-Output "Qingxiu DNA is ready: $url"
    if (-not $NoAI) {
        if ((Get-LocalSetting 'AGENT_ENABLED') -eq 'true') {
            if (-not (Get-LocalSetting 'DEEPSEEK_API_KEY') -or -not (Get-LocalSetting 'AGENT_INTERNAL_TOKEN')) {
                Write-Warning 'AGENT_ENABLED=true but DEEPSEEK_API_KEY or AGENT_INTERNAL_TOKEN is empty.'
            } elseif (-not (Test-Path -LiteralPath (Join-Path $root 'ai-service/node_modules'))) {
                Write-Warning 'AI is enabled but ai-service/node_modules is missing. Run: cd ai-service; npm ci'
            } else {
                try { & (Join-Path $root 'ai-service/start.ps1') } catch { Write-Warning "AI service did not start: $($_.Exception.Message)" }
            }
        }
    }

    Write-Output 'Stop with stop.ps1; check status with status.ps1.'
    if (-not $NoBrowser) { Start-Process $url }
} finally {
    Pop-Location
}
