# TLS handshake test for ussd-relayd, using the same pinned-check method as
# diagnostics\relay_tls_e2e.ps1. Proves the daemon's TLS path carries the
# app's wire verbs and refuses cleartext / wrong-hostname clients.
$ErrorActionPreference = 'Stop'
$exe = Join-Path $PSScriptRoot 'ussd-relayd.exe'
if (-not (Test-Path -LiteralPath $exe)) { throw 'Build relayd first.' }

$base = Join-Path $env:TEMP ('relayd-tls-' + [Guid]::NewGuid().ToString('N'))
$homeDir = Join-Path $base 'home'
$pfx = Join-Path $homeDir 'relay_tls.pfx'
$log = Join-Path $base 'relay.log'
$port = Get-Random -Minimum 46000 -Maximum 49000
$password = [Guid]::NewGuid().ToString('N')
$securePassword = ConvertTo-SecureString $password -AsPlainText -Force
$oldPassword = $env:USSD_RELAY_TLS_PFX_PASSWORD
$certificate = $null
$server = $null

try {
  New-Item -ItemType Directory -Path $homeDir -Force | Out-Null
  $certificate = New-SelfSignedCertificate -DnsName 'localhost' `
    -CertStoreLocation 'Cert:\CurrentUser\My' -KeyAlgorithm RSA -KeyLength 2048 `
    -NotAfter (Get-Date).AddDays(2)
  Export-PfxCertificate -Cert $certificate -FilePath $pfx -Password $securePassword | Out-Null
  $env:USSD_RELAY_TLS_PFX_PASSWORD = $password

  $server = Start-Process -FilePath $exe -ArgumentList @(
      "--relay-tls", "--port=$port", "--home=$homeDir",
      '--relay-policy=everyone', '--serve-timeout=60') `
    -RedirectStandardError $log -RedirectStandardOutput (Join-Path $base 'out.log') `
    -PassThru -WindowStyle Hidden

  $ready = $false; $deadline = (Get-Date).AddSeconds(20)
  while ((Get-Date) -lt $deadline -and -not $server.HasExited) {
    if (Test-Path -LiteralPath $log) {
      $content = Get-Content -LiteralPath $log -Raw
      if ($content -match 'RELAY UP .*transport=tls12') { $ready = $true; break }
      if ($content -match 'RELAY FAIL') { throw "TLS relay failed to start: $content" }
    }
    Start-Sleep -Milliseconds 150
  }
  if (-not $ready) {
    $content = if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Raw } else { '' }
    throw "TLS relay did not become ready: $content"
  }
  'daemon started with TLS 1.2: True'

  $client = New-Object Net.Sockets.TcpClient
  $client.Connect('localhost', $port)
  $client.ReceiveTimeout = 5000
  $thumb = $certificate.Thumbprint
  $pin = [Net.Security.RemoteCertificateValidationCallback] {
    param($sender, $cert, $chain, $errors)
    return $cert -ne $null -and $cert.GetCertHashString() -eq $thumb -and
      (($errors -band [Net.Security.SslPolicyErrors]::RemoteCertificateNameMismatch) -eq 0)
  }
  $ssl = New-Object Net.Security.SslStream -ArgumentList @($client.GetStream(), $false, $pin)
  try {
    $ssl.AuthenticateAsClient('localhost')
    $w = New-Object IO.StreamWriter -ArgumentList @($ssl, [Text.Encoding]::UTF8)
    $r = New-Object IO.StreamReader -ArgumentList @($ssl, [Text.Encoding]::UTF8)
    $w.AutoFlush = $true
    $w.WriteLine('WHOAMI|')
    $identity = $r.ReadLine()
    $w.WriteLine('REG|7000000093|tls-daemon-token|tls-e2e')
    $registered = $r.ReadLine()
  } finally {
    $ssl.Dispose(); $client.Close()
  }
  'pinned TLS handshake + relay identity: ' + ($identity -match '^RPUB\|')
  'registration over TLS: ' + ($registered -eq 'OK|7000000093')

  $mismatch = New-Object Net.Sockets.TcpClient
  $mismatch.Connect('127.0.0.1', $port)
  $script:tlsErrors = [Net.Security.SslPolicyErrors]::None
  $reject = [Net.Security.RemoteCertificateValidationCallback] {
    param($sender, $cert, $chain, $errors)
    $script:tlsErrors = $errors
    return $false
  }
  $ms = New-Object Net.Security.SslStream -ArgumentList @($mismatch.GetStream(), $false, $reject)
  $mismatchRejected = $false
  try { $ms.AuthenticateAsClient('127.0.0.1') }
  catch [Security.Authentication.AuthenticationException] { $mismatchRejected = $true }
  finally { $ms.Dispose(); $mismatch.Close() }
  'wrong hostname rejected: ' + $mismatchRejected

  $plain = New-Object Net.Sockets.TcpClient
  $plain.Connect('localhost', $port)
  $plain.ReceiveTimeout = 5000
  $ps = $plain.GetStream()
  $bytes = [Text.Encoding]::ASCII.GetBytes("WHOAMI|`n")
  $ps.Write($bytes, 0, $bytes.Length); $ps.Flush()
  $plainRejected = $false
  try { $plainRejected = ($ps.ReadByte() -eq -1) }
  catch [IO.IOException] { $plainRejected = $true }
  $plain.Close()
  'cleartext protocol rejected: ' + $plainRejected

  $ok = $ready -and ($identity -match '^RPUB\|') -and ($registered -eq 'OK|7000000093') -and
        $mismatchRejected -and $plainRejected
  if ($ok) { 'TLS PASS' } else { 'TLS FAIL'; Get-Content $log -ErrorAction SilentlyContinue }
  if ($ok) { exit 0 } else { exit 1 }
}
finally {
  if ($server -ne $null -and -not $server.HasExited) { Stop-Process -Id $server.Id -Force; $server.WaitForExit() }
  if ($certificate -ne $null) { Remove-Item -LiteralPath ('Cert:\CurrentUser\My\' + $certificate.Thumbprint) -ErrorAction SilentlyContinue }
  if ($null -eq $oldPassword) { Remove-Item Env:\USSD_RELAY_TLS_PFX_PASSWORD -ErrorAction SilentlyContinue }
  else { $env:USSD_RELAY_TLS_PFX_PASSWORD = $oldPassword }
  if (Test-Path -LiteralPath $base) { Remove-Item -LiteralPath $base -Recurse -Force -ErrorAction SilentlyContinue }
}
