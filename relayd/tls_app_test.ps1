# Close the last TLS gap: the SHIPPED UssdApp.exe connects to the daemon over
# tls:// using the OS trust chain (no pinned test callback). The self-signed
# test certificate is installed in CurrentUser\Root only for this run and is
# always removed in finally.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$daemon = Join-Path $PSScriptRoot 'ussd-relayd.exe'
$appExe = Join-Path $root 'Csharp\UssdApp.exe'
foreach ($p in @($daemon, $appExe)) { if (-not (Test-Path -LiteralPath $p)) { throw "missing $p" } }

$base = Join-Path $env:TEMP ('relayd-tls-app-' + [Guid]::NewGuid().ToString('N'))
$homeDir = Join-Path $base 'relayhome'
$appHome = Join-Path $base 'apphome'
$pfx = Join-Path $homeDir 'relay_tls.pfx'
$der = Join-Path $base 'relay.cer'
$relayLog = Join-Path $base 'relay_err.txt'
$appOut = Join-Path $base 'app_out.txt'
$appErr = Join-Path $base 'app_err.txt'
$port = Get-Random -Minimum 46000 -Maximum 49000
$number = '7000000094'
$password = [Guid]::NewGuid().ToString('N')
$secure = ConvertTo-SecureString $password -AsPlainText -Force
$oldPassword = $env:USSD_RELAY_TLS_PFX_PASSWORD
$cert = $null
$server = $null
$client = $null

function Read-Text([string]$p) {
  if (-not (Test-Path -LiteralPath $p)) { return '' }
  try {
    $fs = [IO.File]::Open($p, 'Open', 'Read', 'ReadWrite')
    try { $sr = New-Object IO.StreamReader($fs); return $sr.ReadToEnd() } finally { $fs.Close() }
  } catch { return '' }
}

try {
  New-Item -ItemType Directory -Force -Path $homeDir, $appHome | Out-Null
  $cert = New-SelfSignedCertificate -DnsName 'localhost' -CertStoreLocation 'Cert:\CurrentUser\My' `
    -KeyAlgorithm RSA -KeyLength 2048 -NotAfter (Get-Date).AddDays(2)
  Export-PfxCertificate -Cert $cert -FilePath $pfx -Password $secure | Out-Null
  Export-Certificate -Cert $cert -FilePath $der -Type CERT | Out-Null
  Import-Certificate -FilePath $der -CertStoreLocation 'Cert:\CurrentUser\Root' | Out-Null
  $env:USSD_RELAY_TLS_PFX_PASSWORD = $password

  $server = Start-Process -FilePath $daemon -ArgumentList @(
      "--relay-tls", "--port=$port", "--home=$homeDir",
      '--relay-policy=everyone', '--serve-timeout=70') `
    -WorkingDirectory $base -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $base 'relay_out.txt') -RedirectStandardError $relayLog

  $ready = $false; $deadline = (Get-Date).AddSeconds(20)
  while ((Get-Date) -lt $deadline -and -not $server.HasExited) {
    if ((Read-Text $relayLog) -match 'RELAY UP .*transport=tls12') { $ready = $true; break }
    Start-Sleep -Milliseconds 150
  }
  'daemon TLS up: ' + $ready
  if (-not $ready) { throw 'daemon did not start with TLS: ' + (Read-Text $relayLog) }

  $client = Start-Process -FilePath $appExe -ArgumentList @(
      "--home=$appHome", "--number=$number", "--relay=tls://localhost:$port", '--watch=30') `
    -WorkingDirectory $appHome -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput $appOut -RedirectStandardError $appErr

  $connected = $false; $deadline = (Get-Date).AddSeconds(30)
  while ((Get-Date) -lt $deadline) {
    if ((Read-Text $appOut) -match 'connected=True') { $connected = $true; break }
    if ($client.HasExited) { break }
    Start-Sleep -Milliseconds 300
  }
  'shipped app connected over tls://: ' + $connected

  $appLog = Read-Text $appOut
  $relayText = Read-Text $relayLog
  $appErrText = Read-Text $appErr
  'app requested a TLS relay: ' + ($appLog -match 'tls://' -or $appErrText -match 'tls://')
  'relay logged registration: ' + ($relayText -match ('Registered ' + $number))
  'no TLS failure in relay log: ' + ($relayText -notmatch 'AuthenticationException|RemoteCertificate|handshake failed')

  $ok = $ready -and $connected -and ($relayText -match ('Registered ' + $number)) -and
        ($relayText -notmatch 'AuthenticationException|RemoteCertificate|handshake failed')
  if ($ok) { 'TLS APP PASS' } else { 'TLS APP FAIL'; Get-Content $appOut, $appErr, $relayLog -ErrorAction SilentlyContinue }
  if ($ok) { exit 0 } else { exit 1 }
}
finally {
  foreach ($p in @($client, $server)) {
    if ($p -ne $null -and -not $p.HasExited) { try { Stop-Process -Id $p.Id -Force; $p.WaitForExit(3000) | Out-Null } catch {} }
  }
  if ($cert -ne $null) {
    Remove-Item -LiteralPath ('Cert:\CurrentUser\My\' + $cert.Thumbprint) -ErrorAction SilentlyContinue
    # Remove-Item and X509Store.Remove both trigger a confirmation prompt on
    # CurrentUser\Root in a non-interactive run. certutil does not.
    try { certutil -user -delstore Root $cert.Thumbprint 2>&1 | Out-Null } catch { }
  }
  if ($null -eq $oldPassword) { Remove-Item Env:\USSD_RELAY_TLS_PFX_PASSWORD -ErrorAction SilentlyContinue }
  else { $env:USSD_RELAY_TLS_PFX_PASSWORD = $oldPassword }
  if (Test-Path -LiteralPath $base) { Remove-Item -LiteralPath $base -Recurse -Force -ErrorAction SilentlyContinue }
}
