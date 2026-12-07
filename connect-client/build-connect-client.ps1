# Rebuilds the KODOS Connect Android client: Moonlight Android v12.2 (GPL-3.0) + kodos-connect-client.patch.
# Needs: JDK 17+, Android SDK (Gradle downloads platform 37 / NDK 29 if licenses are accepted), git.
param([string]$Work = "$env:USERPROFILE\kodos-connect-work")
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Work | Out-Null
$src = Join-Path $Work 'moonlight-android'
if (-not (Test-Path $src)) { git clone --depth 1 --branch v12.2 --recurse-submodules --shallow-submodules https://github.com/moonlight-stream/moonlight-android.git $src }
Push-Location $src
git apply --check "$PSScriptRoot\kodos-connect-client.patch" 2>$null; if ($LASTEXITCODE -eq 0) { git apply "$PSScriptRoot\kodos-connect-client.patch" }
"sdk.dir=$($env:LOCALAPPDATA -replace '\','/')/Android/Sdk" | Set-Content local.properties
.\gradlew.bat --no-daemon :app:assembleNonRootRelease
Pop-Location
Copy-Item "$src\app\build\outputs\apk\nonRoot\release\app-nonRoot-release.apk" "$PSScriptRoot\..\artifacts\KodosConnect-v0.3.0.apk" -Force
