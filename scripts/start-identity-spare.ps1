# Starts a SPARE Assignment service on port 18082 with the login checked in ServiceNow (D43), to test it without touching the
# running stack:
#
#   powershell -File scripts\start-identity-spare.ps1
#   node scripts\check-servicenow-login.mjs
#   powershell -File scripts\stop-identity-spare.ps1
#
# The normal stack keeps checking the login in its own table. The spare does NOT register with Eureka, so the gateway never
# sends a browser to it. It reads .env (database, JWT secret, ServiceNow connection) and prints none of it.
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root ".env"
if (-not (Test-Path $envFile)) { Write-Host "No .env file in $root" -ForegroundColor Red; exit 1 }
Get-Content $envFile | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)=(.*)$') { Set-Item -Path ("env:" + $matches[1]) -Value $matches[2].Trim() }
}
foreach ($key in 'SERVICENOW_URL', 'SERVICENOW_USER', 'SERVICENOW_PASSWORD') {
    if (-not (Get-Item -Path ("env:" + $key) -ErrorAction SilentlyContinue).Value) { Write-Host "$key is missing in .env" -ForegroundColor Red; exit 1 }
}
$jar = Join-Path $root "services\assignment-service\target\assignment-service-0.0.1-SNAPSHOT.jar"
if (-not (Test-Path $jar)) { Write-Host "Build first: mvn -q -DskipTests package" -ForegroundColor Red; exit 1 }
if (Get-NetTCPConnection -State Listen -LocalPort 18082 -ErrorAction SilentlyContinue) { Write-Host "Port 18082 is already in use. Run stop-identity-spare.ps1 first." -ForegroundColor Red; exit 1 }

$env:ICC_IDENTITY_MODE = 'servicenow'
$env:SERVER_PORT = '18082'
Start-Process java -ArgumentList '-jar', "`"$jar`"", '--eureka.client.register-with-eureka=false' -WindowStyle Hidden
Write-Host "Starting the spare Assignment service (login in ServiceNow) on port 18082 ..."
for ($i = 0; $i -lt 40; $i++) {
    Start-Sleep 3
    if (Get-NetTCPConnection -State Listen -LocalPort 18082 -ErrorAction SilentlyContinue) {
        Write-Host "Ready. Now run: node scripts\check-servicenow-login.mjs" -ForegroundColor Green
        exit 0
    }
}
Write-Host "It did not start within two minutes." -ForegroundColor Red
exit 1
