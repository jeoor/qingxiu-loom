param([ValidateRange(1024,65535)][int]$Port = 8080, [ValidateRange(256,4096)][int]$HeapMb = 512, [switch]$CompileOnly, [switch]$NoBrowser, [switch]$Foreground)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $stateFile = Join-Path $PSScriptRoot '.runtime/app.json'
    if (-not $CompileOnly -and (Test-Path -LiteralPath $stateFile)) {
        $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
        $existing = Get-Process -Id $state.pid -ErrorAction SilentlyContinue
        if ($existing -and $state.processStartedTicks -and $existing.StartTime.ToUniversalTime().Ticks.ToString() -eq $state.processStartedTicks -and $existing.ProcessName -in @('java','javaw')) {
            Write-Output "Qingxiu is already running: $($state.url)"
            if (-not $NoBrowser) { Start-Process $state.url }
            return
        }
        Remove-Item -LiteralPath $stateFile
    }
    foreach ($name in @('java','javac','python')) {
        if (-not (Get-Command $name -ErrorAction SilentlyContinue)) { throw "Missing dependency: $name. Install JDK 17+ and Python 3 first." }
    }
    if (-not $CompileOnly) {
        $probe = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $Port)
        try { $probe.Start() }
        catch { throw "Port $Port is already in use or reserved by Windows. Run .\start.ps1 -Port 18080 or close the existing application." }
        finally { $probe.Stop() }
    }
    python -S scripts/bootstrap.py
    if ($LASTEXITCODE -ne 0) { throw 'Dependency preparation or Java compilation failed.' }
    if ($CompileOnly) { return }
    $env:PORT = "$Port"
    if ($Foreground) {
        java '-Xms128m' "-Xmx${HeapMb}m" --enable-native-access=ALL-UNNAMED -cp 'target/classes;.tools/lib/*' cn.qingxiu.Bootstrap
        return
    }
    New-Item -ItemType Directory -Path '.runtime' -Force | Out-Null
    $instanceId = [Guid]::NewGuid().ToString()
    $url = "http://localhost:$Port/"
    $launchArgs = @('-Xms128m',"-Xmx${HeapMb}m",'--enable-native-access=ALL-UNNAMED','-cp','"target/classes;.tools/lib/*"','cn.qingxiu.Bootstrap')
    [IO.File]::WriteAllLines((Join-Path $PSScriptRoot '.runtime/launch.args'), $launchArgs, [Text.UTF8Encoding]::new($false))
    $javaPath = (Get-Command java).Source
    $appProcess = Start-Process -FilePath $javaPath -ArgumentList @("-Dqingxiu.instance=$instanceId",'@.runtime/launch.args') -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -RedirectStandardOutput '.runtime/app.out.log' -RedirectStandardError '.runtime/app.err.log' -PassThru
    $state = @{pid=$appProcess.Id;instanceId=$instanceId;port=$Port;url=$url;processStartedTicks=$appProcess.StartTime.ToUniversalTime().Ticks.ToString();startedAt=[DateTime]::UtcNow.ToString('o')}
    $state | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8
    $ready = $false
    for ($attempt = 0; $attempt -lt 40; $attempt++) {
        if ($appProcess.HasExited) { throw 'Tomcat exited during startup. Check .runtime/app.err.log.' }
        try {
            $response = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/api/health" -TimeoutSec 1 -Proxy $null
            if ($response.instanceId -eq $instanceId) { $ready = $true; break }
        } catch { }
        Start-Sleep -Milliseconds 250
        $appProcess.Refresh()
    }
    if (-not $ready) { throw 'Startup timed out. Check .runtime/app.err.log; use stop.ps1 before restarting.' }
    Write-Output "Qingxiu DNA is ready: $url"
    $aiStart = Join-Path $PSScriptRoot 'ai-service/start.ps1'
    if (Test-Path -LiteralPath $aiStart) {
        try { & $aiStart } catch { Write-Warning "AI service did not start: $($_.Exception.Message)" }
    }
    Write-Output 'Stop this project with stop.ps1.'
    if (-not $NoBrowser) { Start-Process $url }
} finally { Pop-Location }
