# Wait for Haval H6 to come online at the locally configured address, then deploy the latest APK.
param(
  [switch]$SkipBuild,
  [switch]$NoLaunch,
  [int]$TimeoutMinutes = 120,
  [int]$IntervalSeconds = 8
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'car-adb-common.ps1')

$Apk = Join-Path $CarRoot 'app\build\outputs\apk\debug\app-debug.apk'

$Adb = Get-Adb
if (-not $SkipBuild) {
  Write-Host 'Building debug APK from local main ...'
  Push-Location $CarRoot
  try {
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "gradle assembleDebug failed ($LASTEXITCODE)" }
  } finally {
    Pop-Location
  }
}
if (-not (Test-Path $Apk)) { throw "APK missing: $Apk" }

$timeoutTotalSec = [math]::Max(60, $TimeoutMinutes * 60)
$serial = Wait-ForCar -Adb $Adb -TimeoutSec $timeoutTotalSec -PollSec $IntervalSeconds

Write-Host "Car found! Installing APK on $serial ..."
Install-CarApk $Adb $serial $Apk
Grant-CarMediaAccess $Adb $serial
Grant-CarHitAccessibility $Adb $serial

if (-not $NoLaunch) {
  Write-Host 'Launching viewer ...'
  & $Adb -s $serial shell am start -n $CarActivity
}

Write-Host "Capturing verification screenshot ..."
Start-Sleep -Seconds 4
$screenLocal = Join-Path $CarRoot 'car-deployed-live.png'
& $Adb -s $serial shell screencap -p /sdcard/screen.png
& $Adb -s $serial pull /sdcard/screen.png $screenLocal

Write-Host "SUCCESS: Deployed to $serial"
