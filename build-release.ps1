param(
    [string]$Changelog = "性能优化与体验改进",
    [string]$DownloadBaseUrl = "https://github.com/jjzz118/LiteSchedule/releases/download"
)

$ErrorActionPreference = "Stop"

$projectDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $projectDir

# Auto-detect JAVA_HOME if not already configured in the environment
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $jbrCandidates = @()
    $regKeys = @(
        "HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*",
        "HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*",
        "HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*"
    )
    $asUninstall = Get-ItemProperty $regKeys -ErrorAction SilentlyContinue |
        Where-Object { $_.DisplayName -like "*Android Studio*" } |
        Select-Object -First 1
    if ($asUninstall -and $asUninstall.UninstallString) {
        $asDir = Split-Path -Parent ($asUninstall.UninstallString.Trim('"'))
        $jbrCandidates += (Join-Path $asDir "jbr")
    }
    $jbrCandidates += @(
        "C:\Program Files\Android\Android Studio\jbr",
        "D:\Android Studio\jbr",
        "E:\Android Studio\jbr"
    )
    foreach ($candidate in $jbrCandidates) {
        if ($candidate -and (Test-Path (Join-Path $candidate "bin\java.exe"))) {
            $env:JAVA_HOME = $candidate
            break
        }
    }
}

# Resolve Gradle executable: gradlew.bat -> gradle in PATH -> cached wrapper distribution
$gradleCmd = $null
if (Test-Path (Join-Path $projectDir "gradlew.bat")) {
    $gradleCmd = Join-Path $projectDir "gradlew.bat"
} elseif (Get-Command gradle -ErrorAction SilentlyContinue) {
    $gradleCmd = (Get-Command gradle).Source
} else {
    $gradleHome = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $env:USERPROFILE ".gradle" }
    $distHit = Get-ChildItem (Join-Path $gradleHome "wrapper\dists") -Recurse -Depth 4 -Filter "gradle.bat" -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending |
        Select-Object -First 1
    if ($distHit) {
        $gradleCmd = $distHit.FullName
    }
}

if (-not $gradleCmd) {
    throw "Gradle executable not found. Please install Gradle or set GRADLE_USER_HOME."
}

Write-Host "==> Running unit tests and building signed Release APK..." -ForegroundColor Cyan
& $gradleCmd testDebugUnitTest assembleRelease --no-daemon --console=plain
if ($LASTEXITCODE -ne 0) {
    throw "Gradle build failed with exit code $LASTEXITCODE"
}

$gradleFile = Get-Content (Join-Path $projectDir "app\build.gradle.kts") -Raw
$versionCode = [int]([regex]::Match($gradleFile, 'versionCode\s*=\s*(\d+)').Groups[1].Value)
$versionName = [regex]::Match($gradleFile, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value

$outDir = Join-Path $projectDir "releases"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

$apkSrc = Join-Path $projectDir "app\build\outputs\apk\release\app-release.apk"
$apkName = "LiteSchedule-v$versionName-release.apk"
$apkDst = Join-Path $outDir $apkName
Copy-Item $apkSrc $apkDst -Force

$sha256 = (Get-FileHash -Path $apkDst -Algorithm SHA256).Hash.ToLowerInvariant()
$apkSize = (Get-Item $apkDst).Length

$manifestObj = [ordered]@{
    versionCode = $versionCode
    versionName = $versionName
    apkUrl      = "$DownloadBaseUrl/v$versionName/$apkName"
    changelog   = $Changelog
    sha256      = $sha256
    size        = $apkSize
    publishedAt = (Get-Date).ToString("yyyy-MM-ddTHH:mm:ssK")
}
$manifestPath = Join-Path $outDir "version.json"
$manifestObj | ConvertTo-Json -Depth 4 | Set-Content -Path $manifestPath -Encoding UTF8

Write-Host ""
Write-Host "Build complete!" -ForegroundColor Green
Write-Host "  Release APK : $apkDst ($apkSize bytes)"
Write-Host "  APK SHA-256 : $sha256"
Write-Host "  Version JSON: $manifestPath"
