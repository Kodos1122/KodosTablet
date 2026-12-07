# Automated diagnostic for KODOS Connect Host: ports, hardware encoders, authentication behaviour. Prints no secrets.
$root = Join-Path $env:LOCALAPPDATA 'KodosConnect'
$ok = $true
function Check($name, $pass, $detail = '') { if (-not $pass) { $script:ok = $false }; '{0,-46} {1}  {2}' -f $name, $(if ($pass) { 'PASS' } else { 'FAIL' }), $detail }
Check 'Host installed' (Test-Path "$root\bin\KodosConnectHost.exe")
Check 'Host + Sunshine running' ((Get-Process KodosConnectHost, sunshine -ErrorAction SilentlyContinue | Measure-Object).Count -ge 2)
$si = curl.exe -s -m 8 http://localhost:47989/serverinfo
Check 'serverinfo reachable (HTTP 47989)' ($si -match 'SUNSHINE_SERVER')
Check 'Codec support advertised' ($si -match 'ServerCodecModeSupport') ([regex]::Match($si, 'ServerCodecModeSupport>(\d+)').Groups[1].Value)
Check 'Web UI rejects anonymous (401)' ((curl.exe -sk -m 8 -o NUL -w '%{http_code}' https://localhost:47990/api/clients/list) -eq '401')
Add-Type -AssemblyName System.Security
$line = Get-Content "$root\config\webui.cred" -ErrorAction SilentlyContinue
if ($line) {
    $pw = [Text.Encoding]::UTF8.GetString([Security.Cryptography.ProtectedData]::Unprotect([Convert]::FromBase64String($line.Split(':')[1]), $null, 'CurrentUser'))
    Check 'Web UI rejects wrong password (401)' ((curl.exe -sk -m 8 -o NUL -w '%{http_code}' -u 'kodos:wrong' https://localhost:47990/api/clients/list) -eq '401')
    Check 'Web UI accepts stored credentials (200)' ((curl.exe -sk -m 8 -o NUL -w '%{http_code}' -u "kodos:$pw" https://localhost:47990/api/clients/list) -eq '200')
    $pw = $null
}
Check 'Encryption mandatory on LAN' ((Get-Content "$root\config\sunshine.conf") -match '^lan_encryption_mode = 2')
& "$root\bin\KodosConnectHost.exe" --diagnose
if ($ok) { 'ALL CHECKS PASSED' } else { 'SOME CHECKS FAILED'; exit 1 }
