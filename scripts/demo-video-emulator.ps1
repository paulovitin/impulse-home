# Debug builds on the emulator: a video of your own becomes the demo trips' sample video.
# A minute from its middle is cut here at 640 px wide with Windows' own encoder (a few MB, no
# audio), pushed, and the app re-encodes it as a recorder clip and deletes the copy
# (DemoVideo.java). The video never enters the repository. Emulator only, never the car.
param(
  [Parameter(Mandatory = $true)][string]$Source,
  [string]$Serial,
  [int]$Seconds = 60
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'car-adb-common.ps1')

if (-not (Test-Path -LiteralPath $Source)) { throw "No such file: $Source" }
$Adb = Get-Adb
$serial = Find-Emulator $Adb $Serial

# ── Cut on the PC (Windows.Media.Transcoding) ────────────────────────────────
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.Storage.StorageFolder, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.Media.Transcoding.MediaTranscoder, Windows.Media.Transcoding, ContentType = WindowsRuntime]
$null = [Windows.Media.MediaProperties.MediaEncodingProfile, Windows.Media.MediaProperties, ContentType = WindowsRuntime]

$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
  $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
  $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
function Wait-Op($op, [Type]$type) {
  $t = $asTask.MakeGenericMethod($type).Invoke($null, @($op))
  $t.Wait() | Out-Null
  $t.Result
}
$asTaskProgress = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
  $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
  $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncActionWithProgress`1' } | Select-Object -First 1

$work = Join-Path (Split-Path $PSScriptRoot) '.tmp'
New-Item -ItemType Directory -Force $work | Out-Null
$outPath = Join-Path $work 'demo-source.mp4'

$in = Wait-Op ([Windows.Storage.StorageFile]::GetFileFromPathAsync((Resolve-Path -LiteralPath $Source).ProviderPath)) ([Windows.Storage.StorageFile])
$props = Wait-Op ($in.Properties.GetVideoPropertiesAsync()) ([Windows.Storage.FileProperties.VideoProperties])
$dir = Wait-Op ([Windows.Storage.StorageFolder]::GetFolderFromPathAsync((Resolve-Path -LiteralPath $work).ProviderPath)) ([Windows.Storage.StorageFolder])
$out = Wait-Op ($dir.CreateFileAsync('demo-source.mp4', [Windows.Storage.CreationCollisionOption]::ReplaceExisting)) ([Windows.Storage.StorageFile])

$enc = [Windows.Media.MediaProperties.MediaEncodingProfile]::CreateMp4([Windows.Media.MediaProperties.VideoEncodingQuality]::Vga)
$w = 640
$h = if ($props.Width -gt 0) { [int]([Math]::Round($w * $props.Height / $props.Width / 2) * 2) } else { 360 }
$enc.Video.Width = $w
$enc.Video.Height = $h
$enc.Video.Bitrate = 600000
$enc.Audio = $null

$total = $props.Duration.TotalSeconds
$from = [Math]::Max(0, $total / 2 - $Seconds / 2)
$tc = New-Object Windows.Media.Transcoding.MediaTranscoder
$tc.TrimStartTime = [TimeSpan]::FromSeconds($from)
# Measured: the stop is where to stop, not how much to drop from the end.
$tc.TrimStopTime = [TimeSpan]::FromSeconds([Math]::Min($total, $from + $Seconds))
Write-Host ("Cutting {0} s from {1} of {2} ({3}x{4}) to {5}x{6} ..." -f $Seconds,
  [TimeSpan]::FromSeconds([int]$from), [TimeSpan]::FromSeconds([int]$total), $props.Width, $props.Height, $w, $h)
$prep = Wait-Op ($tc.PrepareFileTranscodeAsync($in, $out, $enc)) ([Windows.Media.Transcoding.PrepareTranscodeResult])
if (-not $prep.CanTranscode) { throw "Windows cannot transcode this file: $($prep.FailureReason)" }
$task = $asTaskProgress.MakeGenericMethod([double]).Invoke($null, @($prep.TranscodeAsync()))
$task.Wait() | Out-Null
Write-Host ("Cut: {0:N1} MB" -f ((Get-Item -LiteralPath $outPath).Length / 1MB))

# ── Into the app ─────────────────────────────────────────────────────────────
# The app's external folder: adb can write it and the app reads it without a permission.
$dest = "/sdcard/Android/data/$CarPackage/files/demo-source.mp4"
& $Adb -s $serial shell "mkdir -p /sdcard/Android/data/$CarPackage/files"
& $Adb -s $serial push $outPath $dest
if ($LASTEXITCODE -ne 0) { throw "adb push failed ($LASTEXITCODE)" }
Remove-Item -LiteralPath $outPath -Force

Write-Host 'Restarting the viewer; the sample is made the next time a demo trip asks for video ...'
& $Adb -s $serial shell am start -S -n $CarActivity | Out-Null
Write-Host 'Done. Open Viagens; the first time takes a moment (logcat tag H6DemoVideo).'
