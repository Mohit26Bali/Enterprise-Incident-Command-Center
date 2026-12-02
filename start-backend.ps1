# Starts the whole ICC backend: Eureka, the five services and the gateway, each in its own window.
#
#   .\start-backend.ps1                 normal start
#   .\start-backend.ps1 -Demo           also load the demo data (Incident, RCA)
#
# Run it from the folder it sits in. Do NOT run it while the same services are running from an IDE
# (Eclipse, IntelliJ): the ports would clash.
param(
    [string]$Root = $PSScriptRoot,
    [string]$EnvFile = "",
    [switch]$Demo,
    [switch]$Hidden   # no windows; used for testing
)

function Fail($message) { Write-Host $message -ForegroundColor Red; exit 1 }

if (-not (Test-Path (Join-Path $Root "pom.xml"))) { Fail "Cannot find the project at $Root" }
if ($EnvFile -eq "") { $EnvFile = Join-Path $Root ".env" }

# 0. The tools this needs.
if (-not (Get-Command java -ErrorAction SilentlyContinue)) { Fail "Java is not installed (or not on the PATH). Install JDK 17 and open a NEW PowerShell window." }
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) { Fail "Maven is not installed (or not on the PATH). Install Maven 3.9 or newer and open a NEW PowerShell window." }
$javaVersion = (& java -version 2>&1 | Select-Object -First 1).ToString()
if ($javaVersion -notmatch '"(17|18|19|2\d)\.') { Fail "Java 17 or newer is needed. Found: $javaVersion" }

# 1. The settings file.
if (-not (Test-Path $EnvFile)) {
    $example = Join-Path $Root ".env.example"
    if (Test-Path $example) { Copy-Item $example $EnvFile }
    Fail ("The file .env did not exist, so I created it from .env.example:`n  $EnvFile`n" +
          "Open it, put the MySQL password in DB_PASSWORD and a long secret (32+ letters/digits) in JWT_SECRET, save it, then run this script again.")
}
$settings = @{}
Get-Content $EnvFile | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)=(.*)$') { $settings[$matches[1]] = $matches[2].Trim() }
}
if ($settings["DB_PASSWORD"] -eq "change-me" -or -not $settings["DB_PASSWORD"]) { Fail "Open .env and set DB_PASSWORD to the MySQL password of the user 'icc'." }
if ($settings["JWT_SECRET"] -like "change-me*" -or -not $settings["JWT_SECRET"] -or $settings["JWT_SECRET"].Length -lt 32) { Fail "Open .env and set JWT_SECRET to a secret of at least 32 letters or digits." }
# Load the settings into THIS window. The windows started below inherit them. Nothing is printed.
foreach ($key in $settings.Keys) { Set-Item -Path ("env:" + $key) -Value $settings[$key] }

# 2. Build the jars once (1 to 3 minutes). Skipped when they already exist.
$modules = @(
    @{ Name = "eureka";         Path = "infra\eureka-server";             Jar = "eureka-server" },
    @{ Name = "assignment";     Path = "services\assignment-service";     Jar = "assignment-service" },
    @{ Name = "incident";       Path = "services\incident-service";       Jar = "incident-service";       Demo = $true },
    @{ Name = "major-incident"; Path = "services\major-incident-service"; Jar = "major-incident-service" },
    @{ Name = "rca";            Path = "services\rca-service";            Jar = "rca-service";            Demo = $true },
    @{ Name = "dashboard";      Path = "services\dashboard-service";      Jar = "dashboard-service" },
    @{ Name = "gateway";        Path = "infra\api-gateway";               Jar = "api-gateway" }
)
function JarOf($m) { Join-Path $Root ($m.Path + "\target\" + $m.Jar + "-0.0.1-SNAPSHOT.jar") }
if ($modules | Where-Object { -not (Test-Path (JarOf $_)) }) {
    Write-Host "Building the jars (first time only, 1 to 3 minutes)..." -ForegroundColor Yellow
    Push-Location $Root
    mvn -q -DskipTests package
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { Fail "The build failed. Check that Java 17 and Maven 3.9+ are installed and that there is internet access." }
}

# 3. Is anything already using the ports?
$busy = Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue | Where-Object { $_.LocalPort -in 8080, 8761, 8082, 8083, 8084, 8085, 8086 }
if ($busy) { Fail ("These ports are already in use: " + (($busy | Select-Object -ExpandProperty LocalPort | Sort-Object -Unique) -join ", ") + ". Run .\stop-backend.ps1 (or stop the IDE) first.") }

# 4. Start in the right order.
function Start-One($m) {
    $jarArgs = "'-jar','" + (JarOf $m) + "'"
    if ($Demo -and $m.Demo) { $jarArgs += ",'--spring.profiles.active=demo'" }
    if ($Hidden) {
        # No window: java is started directly and writes to a log (a wrapper window did not survive when the caller was not a console).
        $logs = Join-Path $env:TEMP "icc-logs"
        New-Item -ItemType Directory -Force $logs | Out-Null
        $javaArgs = @('-jar', ('"' + (JarOf $m) + '"'))   # quoted: the folder name has spaces
        if ($Demo -and $m.Demo) { $javaArgs += '--spring.profiles.active=demo' }
        Start-Process java -ArgumentList $javaArgs -WindowStyle Hidden -RedirectStandardOutput (Join-Path $logs ($m.Name + ".log")) -RedirectStandardError (Join-Path $logs ($m.Name + ".err.log"))
        Write-Host ("started " + $m.Name + "  (log: " + (Join-Path $logs ($m.Name + ".log")) + ")")
        return
    }
    $cmd = "`$host.UI.RawUI.WindowTitle = 'ICC " + $m.Name + "'; java " + (($jarArgs -replace "'", '"') -replace ',', ' ')
    Start-Process powershell -WindowStyle Normal -ArgumentList "-NoExit", "-Command", $cmd
    Write-Host ("started " + $m.Name)
}

Start-One ($modules | Where-Object { $_.Name -eq "eureka" })
Write-Host "waiting for Eureka (20 seconds)..."
Start-Sleep 20
foreach ($m in $modules | Where-Object { $_.Name -notin "eureka", "gateway" }) { Start-One $m }
Write-Host "waiting for the services (15 seconds)..."
Start-Sleep 15
Start-One ($modules | Where-Object { $_.Name -eq "gateway" })

Write-Host ""
Write-Host "Started. Wait about ONE MINUTE before logging in: the gateway and the dashboard need that long to find the services." -ForegroundColor Green
Write-Host "Check: http://localhost:8761 should list ASSIGNMENT-SERVICE, INCIDENT-SERVICE, MAJOR-INCIDENT-SERVICE, RCA-SERVICE, DASHBOARD-SERVICE and API-GATEWAY."
