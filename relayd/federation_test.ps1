# End-to-end: two HOSTLESS DAEMON relays + the shipped app as endpoints.
# Proves the daemon carries sealed cross-relay chat, not just REG/KA/WHO.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$daemon = Join-Path $PSScriptRoot 'ussd-relayd.exe'
$appExe = Join-Path $root 'Csharp\UssdApp.exe'
foreach ($p in @($daemon, $appExe)) { if (-not (Test-Path $p)) { "FAIL: missing $p"; exit 2 } }

$portA = 45911; $portB = 45912
$numA = '7003258811'; $numB = '7003258812'
$canary = 'DAEMON-FED-' + (Get-Date -Format 'HHmmss')
$back = 'DAEMON-BACK-' + (Get-Date -Format 'HHmmss')
$base = Join-Path $env:TEMP 'opencode\relayd-fed'
$dirA = Join-Path $base 'nodeA'; $dirB = Join-Path $base 'nodeB'
$dirR = Join-Path $base 'recv';  $dirS = Join-Path $base 'send'
foreach ($c in (Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)) {
  if ($c.CommandLine -and $c.CommandLine.Contains($base)) { try { Stop-Process -Id $c.ProcessId -Force } catch {} }
}
Start-Sleep -Seconds 1
try { Remove-Item -Path $base -Recurse -Force -ErrorAction SilentlyContinue } catch { }
foreach ($d in @($dirA, $dirB, $dirR, $dirS)) { New-Item -ItemType Directory -Force -Path $d | Out-Null }

function Read-Text([string]$p) {
  if (-not (Test-Path $p)) { return '' }
  try {
    $fs = [IO.File]::Open($p, 'Open', 'Read', 'ReadWrite')
    try { $sr = New-Object IO.StreamReader($fs); return $sr.ReadToEnd() } finally { $fs.Close() }
  } catch { return '' }
}

$nodeA = Start-Process -FilePath $daemon `
  -ArgumentList @("--port=$portA", "--home=$dirA", '--relay-policy=everyone',
                  "--relay-peers=127.0.0.1:$portB", '--verbose', '--serve-timeout=120') `
  -WorkingDirectory $dirA -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput (Join-Path $dirA 'out.txt') -RedirectStandardError (Join-Path $dirA 'err.txt')
$nodeB = Start-Process -FilePath $daemon `
  -ArgumentList @("--port=$portB", "--home=$dirB", '--relay-policy=everyone', '--verbose', '--serve-timeout=120') `
  -WorkingDirectory $dirB -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput (Join-Path $dirB 'out.txt') -RedirectStandardError (Join-Path $dirB 'err.txt')

$logA = Join-Path $dirA 'err.txt'; $logB = Join-Path $dirB 'err.txt'
$linked = $false; $ready = (Get-Date).AddSeconds(30)
while ((Get-Date) -lt $ready) {
  if ((Read-Text $logA) -match 'Link up' -and (Read-Text $logB) -match 'Link up') { $linked = $true; break }
  if ($nodeA.HasExited -or $nodeB.HasExited) { break }
  Start-Sleep -Milliseconds 250
}
'daemon link negotiated: ' + $linked

foreach ($d in @($dirR, $dirS)) { Copy-Item $appExe -Destination (Join-Path $d 'UssdApp.exe') -Force }
Copy-Item (Join-Path $root 'Csharp\UssdApp.ico') -Destination $dirR -Force -ErrorAction SilentlyContinue
Copy-Item (Join-Path $root 'Csharp\UssdApp.ico') -Destination $dirS -Force -ErrorAction SilentlyContinue
$env:USSD_TRACE = '1'

$outR = Join-Path $dirR 'recv_out.txt'; $outS = Join-Path $dirS 'send_out.txt'
$recv = Start-Process -FilePath (Join-Path $dirR 'UssdApp.exe') `
  -ArgumentList @("--home=$dirR", "--number=$numB", "--relay=127.0.0.1:$portB", '--watch=55') `
  -WorkingDirectory $dirR -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput $outR -RedirectStandardError (Join-Path $dirR 'recv_err.txt')
$regB = $false; $ready = (Get-Date).AddSeconds(25)
while ((Get-Date) -lt $ready) {
  if ((Read-Text $outR) -match 'connected=True') { $regB = $true; break }
  Start-Sleep -Milliseconds 250
}
'receiver registered on daemon B: ' + $regB

$merge = $false; $ready = (Get-Date).AddSeconds(25)
while ((Get-Date) -lt $ready) {
  if ((Read-Text $logA) -match 'remote=([1-9])') { $merge = $true; break }
  Start-Sleep -Milliseconds 400
}
'daemon A learned a peer registered on daemon B: ' + $merge

$send = Start-Process -FilePath (Join-Path $dirS 'UssdApp.exe') `
  -ArgumentList @("--home=$dirS", "--number=$numA", "--relay=127.0.0.1:$portA",
                  "--send=$numB|$canary", '--watch=45') `
  -WorkingDirectory $dirS -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput $outS -RedirectStandardError (Join-Path $dirS 'send_err.txt')
$arrived = $false; $ready = (Get-Date).AddSeconds(60)
while ((Get-Date) -lt $ready) {
  if ((Read-Text $outR).IndexOf($canary) -ge 0) { $arrived = $true; break }
  Start-Sleep -Milliseconds 400
}
'sealed chat crossed A -> B: ' + $arrived

try { if (-not $recv.HasExited) { $recv.Kill() } } catch {}
Start-Sleep -Seconds 2
$backOut = Join-Path $dirR 'sendback_out.txt'
$sendBack = Start-Process -FilePath (Join-Path $dirR 'UssdApp.exe') `
  -ArgumentList @("--home=$dirR", "--number=$numB", "--relay=127.0.0.1:$portB",
                  "--send=$numA|$back", '--linger=20') `
  -WorkingDirectory $dirR -PassThru -WindowStyle Hidden `
  -RedirectStandardOutput $backOut -RedirectStandardError (Join-Path $dirR 'sendback_err.txt')
$backOk = $false; $ready = (Get-Date).AddSeconds(40)
while ((Get-Date) -lt $ready) {
  if ((Read-Text $outS).IndexOf($back) -ge 0) { $backOk = $true; break }
  Start-Sleep -Milliseconds 400
}
'sealed reply crossed B -> A: ' + $backOk

Start-Sleep -Seconds 2
foreach ($p in @($nodeA, $nodeB)) { try { if (-not $p.HasExited) { $p.Kill(); $p.WaitForExit(3000) | Out-Null } } catch {} }
$ta = Read-Text $logA; $tb = Read-Text $logB; $tr = Read-Text $outR; $ts = Read-Text $outS
$canaryHits = ([regex]::Matches($tr, 'INBOUND chat from #' + $numA + ': ' + [regex]::Escape($canary))).Count
$backHits = ([regex]::Matches($ts, 'INBOUND chat from #' + $numB + ': ' + [regex]::Escape($back))).Count
$leak = ($ta.IndexOf($canary) -ge 0 -or $tb.IndexOf($canary) -ge 0 -or $ta.IndexOf($back) -ge 0 -or $tb.IndexOf($back) -ge 0)

$checks = @()
$checks += @{ n = 'two daemon relays negotiated a link'; ok = $linked }
$checks += @{ n = 'outgoing link logged by A'; ok = ($ta -match 'Link up \(outgoing\)') }
$checks += @{ n = 'incoming link logged by B'; ok = ($tb -match 'Link up \(incoming\)') }
$checks += @{ n = 'receiver took its slot on B'; ok = $regB }
$checks += @{ n = 'directory merge over the daemon link'; ok = $merge }
$checks += @{ n = 'sealed chat delivered exactly once A->B'; ok = ($arrived -and $canaryHits -eq 1) }
$checks += @{ n = 'sealed reply delivered exactly once B->A'; ok = ($backOk -and $backHits -eq 1) }
$checks += @{ n = 'neither daemon log saw either message in clear'; ok = (-not $leak) }

'=== verdict ==='
$allOk = $true
foreach ($c in $checks) {
  $s = if ($c.ok) { 'PASS' } else { $allOk = $false; 'FAIL' }
  '{0,-6} {1}' -f $s, $c.n
}
'OVERALL: ' + $(if ($allOk) { 'PASS' } else { 'FAIL' })
'--- daemon A tail ---'; ($ta -split "`n" | Select-Object -Last 8)
'--- daemon B tail ---'; ($tb -split "`n" | Select-Object -Last 8)

foreach ($c in (Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)) {
  if ($c.CommandLine -and $c.CommandLine.Contains($base)) { try { Stop-Process -Id $c.ProcessId -Force } catch {} }
}
if ($allOk) { exit 0 } else { exit 1 }
