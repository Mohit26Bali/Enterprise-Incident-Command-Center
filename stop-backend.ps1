# Stops the ICC backend started by start-backend.ps1 (every java process running an ICC jar).
#   cd D:\ICC-for-friends
#   .\stop-backend.ps1
$found = Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'java.exe' -and $_.CommandLine -match '(eureka-server|api-gateway|assignment-service|incident-service|major-incident-service|rca-service|dashboard-service)-0\.0\.1-SNAPSHOT\.jar' }
if (-not $found) { Write-Host "No ICC backend is running."; exit 0 }
foreach ($p in $found) {
    Stop-Process -Id $p.ProcessId -Force
    Write-Host ("stopped process " + $p.ProcessId)
}
Write-Host "Done. Close the leftover PowerShell windows if you like."
