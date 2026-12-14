# Run the real install helpers against an in-process substitute for adb.
$ErrorActionPreference = 'Stop'
$originalLocal = $env:LOCALAPPDATA
if (-not $originalLocal) { $env:LOCALAPPDATA = [IO.Path]::GetTempPath() }
. (Join-Path $PSScriptRoot 'car-adb-common.ps1')
$env:LOCALAPPDATA = $originalLocal

function Invoke-TestBridge {
  $bridge.calls += ($args -join ' ')
  $global:LASTEXITCODE = 1
  if ($args[0] -eq 'connect') { $global:LASTEXITCODE = 0; return 'connected' }
  switch ($args[2]) {
    'install' {
      if (-not $bridge.installed) { return 'Failure [replacement failed]' }
      if ($bridge.outcome -eq 'success') { $bridge.version++; $global:LASTEXITCODE = 0; return 'Success' }
      if ($bridge.outcome -eq 'mismatch') { return 'Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]' }
      if ($bridge.outcome -eq 'mismatch-zero') {
        $global:LASTEXITCODE = 0
        return 'adb: INSTALL_FAILED_UPDATE_INCOMPATIBLE'
      }
      return 'Failure [transfer failed]'
    }
    'uninstall' {
      $bridge.installed = $false
      $global:LASTEXITCODE = 0
      return 'Success'
    }
    'push' {
      if ($bridge.outcome -eq 'failed') { return 'transfer failed' }
      $global:LASTEXITCODE = 0
      return 'pushed'
    }
    'shell' {
      if ($bridge.outcome -eq 'failed') { return 'unavailable' }
      if ($args[3] -eq 'ls') { $global:LASTEXITCODE = 0; return '6 bytes' }
      if ($args[3] -notmatch '^pm install -r -g -i com\.autolink\.installer ') { return 'unexpected command' }
      $bridge.attempts++
      if ($bridge.outcome -like 'retry-*' -and $bridge.attempts -eq 1) { return 'device offline' }
      if ($bridge.outcome -like '*-mismatch') { return 'Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]' }
      if ($bridge.outcome -like '*-success') { $bridge.version++; $global:LASTEXITCODE = 0; return 'Success' }
      return 'Failure [update failed]'
    }
    default { return 'unavailable' }
  }
}

$apk = [IO.Path]::GetTempFileName()
try {
  [IO.File]::WriteAllText($apk, 'sample')
  $failures = @()
  $cases = 0
  $random = [Random]::new(4127)
  foreach ($target in 'Car', 'Emulator') {
    $outcomes = @('success', 'mismatch', 'mismatch-zero', 'failed')
    if ($target -eq 'Car') {
      $outcomes += 'pm-mismatch', 'pm-success', 'pm-failed', 'retry-mismatch', 'retry-success'
    }
    # Exercise every branch, then mix outcomes on the same simulated installation.
    $version = 1
    $bridge = @{ installed = $true; version = $version }
    $sequence = 1..32 | ForEach-Object { $outcomes[$random.Next($outcomes.Count)] }
    foreach ($outcome in ($outcomes + $sequence)) {
      $cases++
      $bridge.outcome = $outcome
      $bridge.attempts = 0
      $bridge.calls = @()
      $errorMessage = ''
      try { & "Install-$($target)Apk" Invoke-TestBridge test-device $apk }
      catch { $errorMessage = $_.Exception.Message }
      $calls = $bridge.calls
      $ok = $bridge.installed -and ($calls.Count -gt 0) -and ($calls[0] -match ' install -r ')
      if ($target -eq 'Car') { $ok = $ok -and ($calls[0] -match ' -i com.autolink.installer ') }
      if ($outcome -like 'retry-*') {
        $ok = $ok -and ($bridge.attempts -eq 2) -and ($calls.Count -eq 6)
      } elseif ($outcome -like 'pm-*') {
        $ok = $ok -and ($bridge.attempts -eq 1) -and ($calls.Count -eq 4)
      } elseif ($outcome -ne 'failed') {
        $ok = $ok -and ($calls.Count -eq 1)
      }
      if ($outcome -like '*mismatch*') {
        $ok = $ok -and ($errorMessage -match 'signature') -and ($errorMessage -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE')
      } elseif ($outcome -like '*success') {
        $version++
        $ok = $ok -and (-not $errorMessage)
      } else {
        $ok = $ok -and ($errorMessage -match 'failed')
      }
      if (-not $ok -or $bridge.version -ne $version) {
        $failures += "$target $outcome at step $cases ($errorMessage) $($calls -join ', ')"
        break
      }
    }
  }
  # Keep the real polling loop and installer. Replace discovery and the sleep
  # so a permanent error cannot be hidden behind another poll.
  $watch = New-Item -ItemType Directory -Path "$apk.watch"
  try {
    Copy-Item (Join-Path $PSScriptRoot 'watch-and-deploy.ps1') $watch.FullName
    $null = New-Item -ItemType File -Force -Path (Join-Path $watch.FullName 'app\build\outputs\apk\debug\app-debug.apk')
    Set-Content -LiteralPath (Join-Path $watch.FullName 'car-adb-common.ps1') -Value @'
$CarRoot = $PSScriptRoot
function Get-Adb { 'Invoke-TestBridge' }
function Find-Car { 'test-device' }
function Save-CarSerial {}
function Start-Sleep { throw 'Unexpected polling after signature mismatch' }
'@
    $bridge = @{ installed = $true; version = 1; attempts = 0; calls = @(); outcome = 'mismatch' }
    $errorMessage = ''
    try { & (Join-Path $watch.FullName 'watch-and-deploy.ps1') }
    catch { $errorMessage = $_.Exception.Message }
    if (-not $bridge.installed -or $bridge.calls.Count -ne 1 -or $errorMessage -notmatch 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
      $failures += "Watcher did not stop at first mismatch ($errorMessage) $($bridge.calls -join ', ')"
    }
  } finally {
    Remove-Item -Recurse -Force -LiteralPath $watch.FullName
  }
  # The waiting scripts must never switch to another connected unit.
  $CarHintFile = "$apk.serial"
  function Get-AdbRows { [pscustomobject]@{Serial='other.example:5555'; Status='device'} }
  function Test-Mmi { $true }
  function Get-CarLan { throw 'Unexpected discovery' }
  function Test-TcpPort { $true }
  function Connect-Adb([string]$Adb, [string]$Target) {
    if ($Target -ne 'chosen.example:5555') { throw 'Unexpected target' }
  }
  function Wait-AdbDevice([string]$Adb, [string]$Serial) { $Serial -eq 'chosen.example:5555' }
  try {
    foreach ($bad in $null, '', 'emulator-5554', 'other.example:1234', 'one.example:5555 two.example:5555') {
      if ($null -ne $bad) { Set-Content -LiteralPath $CarHintFile -Value $bad }
      $errorMessage = ''
      try { $null = Wait-ForCar Invoke-TestBridge -TimeoutSec 1 }
      catch { $errorMessage = $_.Exception.Message }
      if ($errorMessage -notmatch '\.car-adb-serial') { $failures += 'Missing or invalid local destination accepted' }
    }
    Set-Content -LiteralPath $CarHintFile -Value 'chosen.example:5555'
    $target = Wait-ForCar Invoke-TestBridge -TimeoutSec 1
    if ($target -ne 'chosen.example:5555') { $failures += 'Switched to another device' }
  } finally {
    Remove-Item -LiteralPath $CarHintFile -ErrorAction SilentlyContinue
  }
  if ($failures) { throw ($failures -join [Environment]::NewLine) }
  Write-Host "$cases installer cases, one watcher case and six destination cases passed."
} finally {
  Remove-Item -LiteralPath $apk
}
