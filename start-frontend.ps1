# Starts the ICC web page on http://localhost:5173 (the backend must be running: start-backend.ps1).
#   .\start-frontend.ps1
param(
    [string]$Root = $PSScriptRoot
)

function Fail($message) { Write-Host $message -ForegroundColor Red; exit 1 }

$frontend = Join-Path $Root "frontend"
if (-not (Test-Path (Join-Path $frontend "package.json"))) { Fail "Cannot find the frontend at $frontend" }
if (-not (Get-Command node -ErrorAction SilentlyContinue)) { Fail "Node.js is not installed (or not on the PATH). Install Node.js 20 or newer and open a NEW PowerShell window." }
if (-not (Get-Command npm -ErrorAction SilentlyContinue)) { Fail "npm is not installed. Install Node.js 20 or newer." }
if (Get-NetTCPConnection -LocalPort 5173 -State Listen -ErrorAction SilentlyContinue) { Fail "Port 5173 is already in use. Close the other window that runs the frontend (Ctrl+C) and try again." }

Set-Location $frontend
if (-not (Test-Path (Join-Path $frontend "node_modules"))) {
    Write-Host "Installing the packages (first time only, 1 to 3 minutes, needs internet)..." -ForegroundColor Yellow
    npm install
    if ($LASTEXITCODE -ne 0) { Fail "npm install failed. Check the internet connection and try again." }
}
Write-Host "Starting the web page. Open http://localhost:5173 in the browser. Press Ctrl+C here to stop it." -ForegroundColor Green
npm run dev
