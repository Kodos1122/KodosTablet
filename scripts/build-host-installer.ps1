# Builds artifacts\KodosConnectHost-v0.3.0-Setup.exe: the self-contained host with the pinned Sunshine payload embedded.
param([string]$SunshineZip = "$env:USERPROFILE\kodos-connect-work\dl\Sunshine-Windows-AMD64-lite.zip")
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$expected = '233008e46f4c0e501a586cbfd6c4fd4a4c0d414a0b5fc7f13c070eb92ec3824b'
if (-not (Test-Path $SunshineZip)) {
    New-Item -ItemType Directory -Force (Split-Path $SunshineZip) | Out-Null
    gh release download v2026.914.233613 -R SunshineStream/Sunshine -p 'Sunshine-Windows-AMD64-lite.zip' -D (Split-Path $SunshineZip) --clobber
}
if ((Get-FileHash $SunshineZip -Algorithm SHA256).Hash.ToLower() -ne $expected) { throw 'Sunshine zip does not match the pinned SHA-256.' }
$out = Join-Path $env:TEMP 'kodos-host-publish'; Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
dotnet publish "$repo\host\KodosConnectHost\KodosConnectHost.csproj" -c Release -p:SunshineZip=$SunshineZip -o $out
if ($LASTEXITCODE -ne 0) { throw 'host build failed' }
New-Item -ItemType Directory -Force "$repo\artifacts" | Out-Null
Copy-Item "$out\KodosConnectHost.exe" "$repo\artifacts\KodosConnectHost-v0.3.0-Setup.exe" -Force
Get-Item "$repo\artifacts\KodosConnectHost-v0.3.0-Setup.exe" | Select-Object FullName, Length
