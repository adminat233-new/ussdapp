# Wire-level smoke test for ussd-relayd: real process, real TCP, real verbs.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $PSScriptRoot 'ussd-relayd.exe'
if (-not (Test-Path $exe)) { "FAIL: build relayd first"; exit 2 }

$base = Join-Path $env:TEMP 'opencode\relayd-smoke'
$relayHome = Join-Path $base 'home'
try { Remove-Item -Path $base -Recurse -Force -ErrorAction SilentlyContinue } catch { }
New-Item -ItemType Directory -Force -Path $relayHome | Out-Null
$errLog = Join-Path $base 'relay_err.txt'
$port = 45901

$proc = Start-Process -FilePath $exe `
  -ArgumentList @("--port=$port", "--home=$relayHome", '--relay-policy=everyone', '--serve-timeout=20') `
  -WorkingDirectory $base -PassThru -WindowStyle Hidden `
  -RedirectStandardError $errLog -RedirectStandardOutput (Join-Path $base 'relay_out.txt')

function Read-Log {
  if (-not (Test-Path $errLog)) { return '' }
  try {
    $fs = [IO.File]::Open($errLog, 'Open', 'Read', 'ReadWrite')
    try { $sr = New-Object IO.StreamReader($fs); return $sr.ReadToEnd() } finally { $fs.Close() }
  } catch { return '' }
}

$up = $false
$deadline = (Get-Date).AddSeconds(15)
while ((Get-Date) -lt $deadline) {
  if ((Read-Log) -match 'RELAY UP') { $up = $true; break }
  if ($proc.HasExited) { break }
  Start-Sleep -Milliseconds 200
}
'daemon started: ' + $up
if (-not $up) { Get-Content $errLog -ErrorAction SilentlyContinue; try { $proc.Kill() } catch {}; exit 1 }

function Talk([string]$num, [string]$tok) {
  $c = New-Object Net.Sockets.TcpClient
  $c.Connect('127.0.0.1', $port)
  $s = $c.GetStream()
  $w = New-Object IO.StreamWriter($s)
  $r = New-Object IO.StreamReader($s)
  $w.AutoFlush = $true
  $w.WriteLine("REG|$num|$tok|smokebox")
  $ok = $r.ReadLine()
  $w.WriteLine("KA")
  $w.WriteLine("WHO|$num")
  $s.ReadTimeout = 2000
  # The notifier pushes PEERS asynchronously; read past it to the WHO answer.
  $who = ''
  for ($i = 0; $i -lt 12; $i++) {
    try { $line = $r.ReadLine() } catch { break }
    if ($null -eq $line) { break }
    if ($line.StartsWith('WHO|')) { $who = $line; break }
  }
  $w.WriteLine("QUIT")
  $w.Close(); $c.Close()
  return @{ Reg = $ok; Who = $who }
}

$a = Talk '7999000001' 'smoketoken1'
$b = Talk '7999000002' 'smoketoken2'
'client A REG: ' + $a.Reg
'client A WHO: ' + $a.Who
'client B REG: ' + $b.Reg
'client B WHO: ' + $b.Who

$log = Read-Log
$registered = ([regex]::Matches($log, 'Registered 7999000')).Count
'relay logged registrations: ' + $registered
'seed line present: ' + ($log -match 'SEED LINE ')
'failures in log: ' + ($log -match 'RELAY FAIL|Unhandled Exception')

try { if (-not $proc.HasExited) { $proc.Kill(); $proc.WaitForExit(3000) | Out-Null } } catch {}
$pass = $up -and ($a.Reg -eq 'OK|7999000001') -and ($a.Who -match '^\|?WHO\|7999000001\|yes') -and
        ($b.Reg -eq 'OK|7999000002') -and ($b.Who -match '^WHO\|7999000002\|yes') -and
        ($registered -ge 2) -and ($log -match 'SEED LINE ') -and
        ($log -notmatch 'RELAY FAIL|Unhandled Exception')
if ($pass) { 'SMOKE PASS' } else { 'SMOKE FAIL'; Get-Content $errLog -ErrorAction SilentlyContinue }
if ($pass) { exit 0 } else { exit 1 }
