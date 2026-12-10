# Negative test: require_relay_tls must refuse a cleartext relay client address
# before any socket is opened or REG is sent. No certificate setup is needed:
# the daemon under test is intentionally CLEARTEXT.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$daemon = Join-Path $PSScriptRoot 'ussd-relayd.exe'
$appExe = Join-Path $root 'Csharp\UssdApp.exe'
foreach ($p in @($daemon, $appExe)) { if (-not (Test-Path -LiteralPath $p)) { throw "missing $p" } }

$base = Join-Path $env:TEMP ('require-relay-tls-' + [Guid]::NewGuid().ToString('N'))
$homeDir = Join-Path $base 'relayhome'
$appHome = Join-Path $base 'apphome'
$relayLog = Join-Path $base 'relay_err.txt'
$appOut = Join-Path $base 'app_out.txt'
$appErr = Join-Path $base 'app_err.txt'
$port = Get-Random -Minimum 46000 -Maximum 49000
$number = '7000000095'
$server = $null

function Read-Text([string]$p) {
  if (-not (Test-Path -LiteralPath $p)) { return '' }
  try {
    $fs = [IO.File]::Open($p, 'Open', 'Read', 'ReadWrite')
    try { $sr = New-Object IO.StreamReader($fs); return $sr.ReadToEnd() } finally { $fs.Close() }
  } catch { return '' }
}

try {
  New-Item -ItemType Directory -Force -Path $homeDir, $appHome | Out-Null

  $server = Start-Process -FilePath $daemon -ArgumentList @(
      "--port=$port", "--home=$homeDir",
      '--relay-policy=everyone', '--serve-timeout=30') `
    -WorkingDirectory $base -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $base 'relay_out.txt') -RedirectStandardError $relayLog

  # Give the daemon a moment to bind. The negative app path must not depend on
  # the daemon answering, but a real cleartext server makes "no registration"
  # meaningful.
  $deadline = (Get-Date).AddSeconds(10)
  $ready = $false
  while ((Get-Date) -lt $deadline -and -not $server.HasExited) {
    if ((Read-Text $relayLog) -match 'RELAY UP .*transport=tcp') { $ready = $true; break }
    Start-Sleep -Milliseconds 150
  }
  'cleartext daemon up: ' + $ready
  if (-not $ready) { throw 'cleartext daemon did not start: ' + (Read-Text $relayLog) }

  $client = Start-Process -FilePath $appExe -ArgumentList @(
      "--home=$appHome", "--number=$number", "--relay=localhost:$port",
      '--require-relay-tls', '--watch=8') `
    -PassThru -WindowStyle Hidden `
    -RedirectStandardOutput $appOut -RedirectStandardError $appErr -Wait
  $appExit = $client.ExitCode

  $appLog = Read-Text $appOut
  $appErrText = Read-Text $appErr
  $relayText = Read-Text $relayLog
  $appSaysTlsRequired = ($appLog -match 'TLS is required|--require-relay-tls needs tls://') -or
                        ($appErrText -match 'TLS is required|--require-relay-tls needs tls://')
  $noRegistration = $relayText -notmatch ('Registered ' + $number)

  'app exited with clear refusal: ' + ($appExit -eq 2)
  'app says TLS is required: ' + $appSaysTlsRequired
  'relay did not register the number: ' + $noRegistration

  $ok = $ready -and ($appExit -eq 2) -and $appSaysTlsRequired -and $noRegistration
  if ($ok) { 'REQUIRE RELAY TLS PASS' } else {
    'REQUIRE RELAY TLS FAIL'
    Get-Content $appOut, $appErr, $relayLog -ErrorAction SilentlyContinue
  }
  if ($ok) { exit 0 } else { exit 1 }
}
finally {
  if ($server -ne $null -and -not $server.HasExited) { try { Stop-Process -Id $server.Id -Force; $server.WaitForExit(3000) | Out-Null } catch {} }
  if (Test-Path -LiteralPath $base) { Remove-Item -LiteralPath $base -Recurse -Force -ErrorAction SilentlyContinue }
}
