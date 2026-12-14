# Wait for Haval H6 to come online at the locally configured address, then deploy both:
# 1. haval-h6-3d (com.havalh6.viewer)
# 2. Haval Impulse (br.com.redesurftank.havalshisuku)
param(
  [int]$TimeoutMinutes = 180,
  [int]$IntervalSeconds = 8
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'car-adb-common.ps1')

$ViewerApk = Join-Path $CarRoot 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $ViewerApk)) { throw "Viewer APK missing: $ViewerApk" }

# Checkout of the sibling Impulse repository (set IMPULSE_DIR to override).
$ImpulseRoot = if ($env:IMPULSE_DIR) { $env:IMPULSE_DIR } else { Join-Path $CarRoot '..\haval-app-tool-multimidia' }
$ImpulseScript = Join-Path $ImpulseRoot 'scripts\Deploy-To-Car.ps1'
$ImpulseApk = Join-Path $ImpulseRoot 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $ImpulseApk)) { throw "Impulse APK missing: $ImpulseApk" }

$Adb = Get-Adb

$timeoutTotalSec = [math]::Max(60, $TimeoutMinutes * 60)
$serial = Wait-ForCar -Adb $Adb -TimeoutSec $timeoutTotalSec -PollSec $IntervalSeconds

Write-Host "==========================================================" -ForegroundColor Green
Write-Host "Car found at $serial! Proceeding with dual deployment..." -ForegroundColor Green
Write-Host "==========================================================" -ForegroundColor Green

# 1. Deploy Haval H6 3D
Write-Host "Deploying Haval H6 3D ($ViewerApk) to $serial ..." -ForegroundColor Cyan
Install-CarApk $Adb $serial $ViewerApk
Grant-CarMediaAccess $Adb $serial
Grant-CarHitAccessibility $Adb $serial

# 2. Deploy Haval Impulse
if (Test-Path $ImpulseScript) {
  Write-Host "Deploying Haval Impulse to $serial ..." -ForegroundColor Cyan
  $hostOnly = ($serial -replace ':\d+$', '')
  & powershell -NoProfile -ExecutionPolicy Bypass -File $ImpulseScript -Target $hostOnly -SkipBuild
} else {
  Write-Host "Deploying Haval Impulse APK directly ..." -ForegroundColor Cyan
  & $Adb -s $serial install -r $ImpulseApk
}

# 3. Launch Viewer
Write-Host 'Launching Haval H6 3D viewer ...' -ForegroundColor Cyan
& $Adb -s $serial shell am start -n $CarActivity

# 4. Verification screenshot
Write-Host "Capturing verification screenshot ..." -ForegroundColor Cyan
Start-Sleep -Seconds 5
$screenLocal = Join-Path $CarRoot 'car-deployed-live.png'
& $Adb -s $serial shell screencap -p /sdcard/screen.png
& $Adb -s $serial pull /sdcard/screen.png $screenLocal

Write-Host "==========================================================" -ForegroundColor Green
Write-Host "SUCCESS: Both apps deployed to $serial at $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')" -ForegroundColor Green
Write-Host "==========================================================" -ForegroundColor Green
