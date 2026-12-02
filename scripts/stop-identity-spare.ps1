# Stops the spare Assignment service started by start-identity-spare.ps1 (the java process that was started with
# --eureka.client.register-with-eureka=false and runs the assignment-service jar). The normal stack is not touched.
$found = Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'java.exe' -and $_.CommandLine -match 'register-with-eureka=false' -and $_.CommandLine -match 'assignment-service' }
if (-not $found) { Write-Host "No spare Assignment service is running."; exit 0 }
foreach ($p in $found) { Stop-Process -Id $p.ProcessId -Force; Write-Host ("stopped process " + $p.ProcessId) }
