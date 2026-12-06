param([string]$Serial)
$ErrorActionPreference = 'Stop'
$sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$adb = Join-Path $sdkRoot 'platform-tools\adb.exe'
if (-not (Test-Path -LiteralPath $adb)) { throw 'ADB not found. Complete Android Studio setup or set ANDROID_HOME.' }
& $adb devices -l
if ($LASTEXITCODE -ne 0) { throw 'ADB failed.' }
$deviceLines = @(& $adb devices)
$connected = @($deviceLines | Where-Object { $_ -match '^\S+\s+device$' } | ForEach-Object { ($_ -split '\s+')[0] })
if (-not $Serial) {
    if ($connected.Count -ne 1) { throw 'Connect and authorize one device, or pass -Serial for a specific authorized device.' }
    $Serial = $connected[0]
}
if ($Serial -notin $connected) { throw 'Selected device is not connected/authorized.' }
foreach ($property in @('ro.product.model', 'ro.build.version.release', 'ro.build.version.sdk', 'ro.soc.model', 'ro.product.cpu.abilist')) {
    Write-Host $property
    & $adb -s $Serial shell getprop $property
}
Write-Host 'Connection verified. No APK was installed by this script.'
