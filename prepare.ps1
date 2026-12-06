param([switch]$Build)
$ErrorActionPreference = 'Stop'
$projectRoot = $PSScriptRoot
$javaCandidates = @(
    "$env:ProgramFiles\Android\Android Studio\jbr",
    "$env:LOCALAPPDATA\Programs\Android Studio\jbr"
)
if ($env:JAVA_HOME) { $javaCandidates = @($env:JAVA_HOME) + $javaCandidates }
$javaRoot = $javaCandidates | Where-Object { Test-Path -LiteralPath (Join-Path $_ 'bin\java.exe') } | Select-Object -First 1
if (-not $javaRoot) { throw 'Install Android Studio or set JAVA_HOME to JDK 17/21, then run again.' }
$env:JAVA_HOME = $javaRoot
$env:PATH = (Join-Path $javaRoot 'bin') + ';' + $env:PATH
$sdkCandidates = @("$env:LOCALAPPDATA\Android\Sdk")
if ($env:ANDROID_HOME) { $sdkCandidates = @($env:ANDROID_HOME) + $sdkCandidates }
if ($env:ANDROID_SDK_ROOT) { $sdkCandidates = @($env:ANDROID_SDK_ROOT) + $sdkCandidates }
$sdkRoot = $sdkCandidates | Where-Object { Test-Path -LiteralPath (Join-Path $_ 'platform-tools\adb.exe') } | Select-Object -First 1
if (-not $sdkRoot) { throw 'Complete Android Studio Setup Wizard (Android SDK + Platform Tools), or set ANDROID_HOME.' }
$env:ANDROID_HOME = $sdkRoot
$sdkProperties = 'sdk.dir=' + $sdkRoot.Replace('\', '/')
[System.IO.File]::WriteAllText((Join-Path $projectRoot 'local.properties'), $sdkProperties + [Environment]::NewLine, [System.Text.UTF8Encoding]::new($false))
if (-not (Test-Path -LiteralPath (Join-Path $sdkRoot 'platforms\android-35\android.jar'))) {
    throw 'Install Android SDK Platform 35 in Android Studio > SDK Manager > SDK Platforms, then run again.'
}
$toolRoot = Join-Path $projectRoot '.tools'
New-Item -ItemType Directory -Force -Path $toolRoot | Out-Null
$gradleExe = Join-Path $toolRoot 'gradle-8.9\bin\gradle.bat'
if (-not (Test-Path -LiteralPath $gradleExe)) {
    $distribution = Join-Path $toolRoot 'gradle-8.9-bin.zip'
    $distributionUrl = 'https://services.gradle.org/distributions/gradle-8.9-bin.zip'
    Write-Host 'Downloading Gradle 8.9 from the official distribution service...'
    Invoke-WebRequest -UseBasicParsing -Uri $distributionUrl -OutFile $distribution
    $expectedHash = ((Invoke-WebRequest -UseBasicParsing -Uri ($distributionUrl + '.sha256')).Content).Trim()
    $actualHash = (Get-FileHash -LiteralPath $distribution -Algorithm SHA256).Hash
    if ($expectedHash -notmatch '^[a-fA-F0-9]{64}$' -or $actualHash -ne $expectedHash) { throw 'Gradle SHA-256 verification failed. Nothing was executed.' }
    Expand-Archive -LiteralPath $distribution -DestinationPath $toolRoot -Force
}
Push-Location -LiteralPath $projectRoot
try {
    & $gradleExe --no-daemon wrapper --gradle-version 8.9 --distribution-type bin
    if ($LASTEXITCODE -ne 0) { throw 'Gradle wrapper setup failed; see output above.' }
    if ($Build) {
        & $gradleExe --no-daemon assembleDebug testDebugUnitTest lintDebug
        if ($LASTEXITCODE -ne 0) { throw 'Build or checks failed; see output above.' }
        Write-Host 'APK: app\build\outputs\apk\debug\app-debug.apk'
    }
} finally { Pop-Location }
Write-Host 'Project prepared. Open this directory in Android Studio.'
