# C1 user-path proof: tick "Always awake", close the window, and a headless
# listener really takes the relay slot over.
#
# Everything else about the agent is covered by agent_e2e.ps1. What this file
# tests is the part a person touches: the checkbox, the setting it writes, the
# sign-in registration, and the hand-off on exit. It cleans up after itself,
# including the HKCU Run entry it creates - a test must not leave the user's
# machine starting a temp-folder exe at every logon.
$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Documents\Default Project\ussdApp'
$gDir = Join-Path $env:TEMP 'opencode\instG'
$numG = '7003256433'
$port = 45693
$wire = Join-Path $root 'diagnostics\wake_relay.log'
$trace = Join-Path $gDir 'hang_trace.txt'
$runKey = 'Software\Microsoft\Windows\CurrentVersion\Run'
$runValue = 'UssdWakeAgent'
$shimExe = Join-Path $gDir 'netsh.exe'
$shimSrc = Join-Path $env:TEMP 'opencode\netsh_shim.cs'
$netshLog = Join-Path $gDir 'netsh_shim.log'
$controlPeer = '7009999999'
$plainPeer = '7008888888'
$stamp = Get-Date -Format 'HHmmss'
$controlCanary = 'RCMD_RES|sysinfo|CANARY-' + $stamp
$plainCanary = 'PLAIN-CANARY-' + $stamp

Add-Type -AssemblyName UIAutomationClient
Add-Type -AssemblyName UIAutomationTypes
Add-Type @"
using System;
using System.Text;
using System.Runtime.InteropServices;
public class Wake {
  public delegate bool EnumProc(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr l);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetClassName(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int cmd);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint msg, IntPtr w, IntPtr l);
  public static int pid;
  public static System.Collections.Generic.List<IntPtr> hl = new System.Collections.Generic.List<IntPtr>();
}
"@

function Read-Text([string]$p) {
  if (-not (Test-Path $p)) { return '' }
  try {
    $fs = [System.IO.File]::Open($p, 'Open', 'Read', 'ReadWrite')
    try { $sr = New-Object System.IO.StreamReader($fs); return $sr.ReadToEnd() } finally { $fs.Close() }
  } catch { return '' }
}
function Find-Win([int]$procId, [string]$titleLike = '*USSD Manager Pro*') {
  [Wake]::pid = $procId; [Wake]::hl.Clear()
  $cb = [Wake+EnumProc] { param($h, $l)
    $o = 0; [Wake]::GetWindowThreadProcessId($h, [ref]$o) | Out-Null
    if ($o -eq [Wake]::pid) { [Wake]::hl.Add($h) }
    return $true }
  [Wake]::EnumWindows($cb, [IntPtr]::Zero) | Out-Null
  foreach ($h in [Wake]::hl) {
    $tb = New-Object System.Text.StringBuilder 256
    [Wake]::GetWindowText($h, $tb, 256) | Out-Null
    if ($tb.ToString() -like $titleLike) { return $h }
  }
  return [IntPtr]::Zero
}
function Find-Uia([IntPtr]$h, [string]$name) {
  try {
    $r = [System.Windows.Automation.AutomationElement]::FromHandle($h)
    $cond = New-Object System.Windows.Automation.PropertyCondition(
      [System.Windows.Automation.AutomationElement]::NameProperty, $name)
    return $r.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $cond)
  } catch { return $null }
}
function Find-Uia-Like([IntPtr]$h, [string]$nameLike) {
  try {
    $r = [System.Windows.Automation.AutomationElement]::FromHandle($h)
    $all = $r.FindAll([System.Windows.Automation.TreeScope]::Descendants,
      [System.Windows.Automation.Condition]::TrueCondition)
    foreach ($el in $all) {
      if ($el.Current.Name -like $nameLike) { return $el }
    }
  } catch { }
  return $null
}
function Invoke-Uia($el) {
  if ($null -eq $el) { return $false }
  try {
    $sp = $null
    if ($el.TryGetCurrentPattern([System.Windows.Automation.ScrollItemPattern]::Pattern, [ref]$sp)) {
      $sp.ScrollIntoView()
    }
  } catch { }
  try {
    $pat = $null
    if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$pat)) {
      $pat.Invoke(); return $true
    }
  } catch { }
  return $false
}
function Toggle-Uia($el) {
  if ($null -eq $el) { return $false }
  try {
    $pat = $null
    if ($el.TryGetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern, [ref]$pat)) {
      $pat.Toggle(); return $true
    }
  } catch { }
  return $false
}

# --- clean slate ------------------------------------------------------------
Get-Process UssdApp, UssdAgent -ErrorAction SilentlyContinue | Where-Object {
  try { $_.Path -and $_.Path.StartsWith((Join-Path $env:TEMP 'opencode'), 'OrdinalIgnoreCase') } catch { $false }
} | ForEach-Object { try { $_.Kill() } catch { } }
try { Remove-ItemProperty -Path ('HKCU:\' + $runKey) -Name $runValue -ErrorAction SilentlyContinue } catch { }
Start-Sleep -Seconds 2
if (-not (Test-Path $gDir)) { New-Item -ItemType Directory -Path $gDir | Out-Null }
foreach ($f in @('identity.key', 'peers_identity.txt', 'ussd_config.json', 'hang_trace.txt', 'startup.log', 'wake_agent.log')) {
  Remove-Item -Path (Join-Path $gDir $f) -Force -ErrorAction SilentlyContinue
}
Remove-Item -Path (Join-Path $gDir 'chats') -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item -Path (Join-Path $gDir 'wake_inbox') -Recurse -Force -ErrorAction SilentlyContinue
Copy-Item (Join-Path $root 'Csharp\UssdApp.exe') -Destination $gDir -Force
Copy-Item (Join-Path $root 'Csharp\UssdAgent.exe') -Destination $gDir -Force
Copy-Item (Join-Path $root 'Csharp\UssdApp.ico') -Destination $gDir -Force -ErrorAction SilentlyContinue
# A netsh stand-in next to the exe. CreateProcess looks in the app's own folder
# before System32, so any call to `netsh` lands here and leaves a line we can
# read. It exits 0 to keep the app's own success path honest.
Set-Content -Path $shimSrc -Value @"
using System;
using System.IO;
class NetshShim {
  static void Main(string[] args) {
    string p = Environment.GetEnvironmentVariable("NETSH_SHIM_LOG");
    if (!string.IsNullOrEmpty(p)) File.AppendAllText(p, string.Join(" ", args) + "\n");
  }
}
"@ -Encoding ASCII
$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path $csc)) { $csc = 'C:\Windows\Microsoft.NET\Framework\v4.0.30319\csc.exe' }
$oldTemp = $env:TEMP; $oldTmp = $env:TMP
$env:TEMP = 'C:\Users\Admin\AppData\Local\Temp\opencode'
$env:TMP = 'C:\Users\Admin\AppData\Local\Temp\opencode'
& $csc /nologo /target:exe /out:$shimExe $shimSrc | Out-Null
$env:TEMP = $oldTemp; $env:TMP = $oldTmp
if (-not (Test-Path $shimExe)) { throw 'netsh shim did not compile' }
Remove-Item -Path $netshLog -Force -ErrorAction SilentlyContinue
# Two wake-inbox messages: a control frame must be dropped, an ordinary text
# from the same path must survive. Without the second one, an empty chat file
# would prove only that the harness never delivered anything.
$inbox = Join-Path $gDir 'wake_inbox'
New-Item -ItemType Directory -Force -Path $inbox | Out-Null
Set-Content -Path (Join-Path $inbox '0000000000000001.msg') -Value ($controlPeer + "`n" + $controlCanary) -Encoding UTF8
Set-Content -Path (Join-Path $inbox '0000000000000002.msg') -Value ($plainPeer + "`n" + $plainCanary) -Encoding UTF8
# A profile with the relay configured and the listener off: that is the state a
# new install is in, and the only thing the test should change is the checkbox.
Set-Content -Path (Join-Path $gDir 'ussd_config.json') -Value ('{
  "mifi_ip": "",
  "com_port": "",
  "baud": "115200",
  "use_serial": false,
  "auto_connect": false,
  "virtual_number": "' + $numG + '",
  "number_token": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "relay_server": "127.0.0.1:' + $port + '",
  "host_calls": false,
  "theme": "dark",
  "display_name": "WakeTest",
  "noise_filter": true,
  "record_calls": false,
  "always_awake": false
}') -Encoding UTF8

# --- a relay that only has to acknowledge the registration ------------------
Set-Content -Path $wire -Value ('=== relay on 127.0.0.1:' + $port + ' ' + (Get-Date -Format 'o'))
$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, $port)
$listener.Start()
$clients = New-Object System.Collections.ArrayList
function Wire([string]$s) { Add-Content -Path $wire -Value ((Get-Date -Format 'HH:mm:ss.fff') + ' ' + $s) }
function Poll-Relay {
  if ($listener.Pending()) {
    $tc = $listener.AcceptTcpClient()
    [void]$clients.Add([pscustomobject]@{ Tcp = $tc; Stream = $tc.GetStream(); Pending = '' })
    Wire ('+ connection ' + $tc.Client.RemoteEndPoint)
  }
  foreach ($c in @($clients)) {
    try {
      while ($c.Stream.DataAvailable) {
        $buf = New-Object byte[] 8192
        $n = $c.Stream.Read($buf, 0, $buf.Length)
        if ($n -le 0) { Wire ('- closed'); [void]$clients.Remove($c); break }
        $c.Pending += [System.Text.Encoding]::UTF8.GetString($buf, 0, $n)
        while ($c.Pending.Contains("`n")) {
          $i = $c.Pending.IndexOf("`n")
          $ln = $c.Pending.Substring(0, $i).TrimEnd("`r").TrimStart([char]0xFEFF)
          $c.Pending = $c.Pending.Substring($i + 1)
          Wire ('<- ' + $ln.Substring(0, [Math]::Min(90, $ln.Length)))
          $p = $ln -split '\|', 4
          if ($p[0] -eq 'REG') {
            $b = [System.Text.Encoding]::UTF8.GetBytes('OK|' + $p[1] + "`n")
            try { $c.Stream.Write($b, 0, $b.Length) } catch { }
          }
        }
      }
    } catch { [void]$clients.Remove($c) }
  }
}

# --- open the window --------------------------------------------------------
$env:USSD_FAKE_MIC = '1'
$env:USSD_TRACE = '1'
$env:NETSH_SHIM_LOG = $netshLog
$ps = Start-Process -FilePath (Join-Path $gDir 'UssdApp.exe') -WorkingDirectory $gDir -PassThru
'hwindow pid=' + $ps.Id
$hwnd = [IntPtr]::Zero
# Cold WPF startup on this machine has measurably taken 141 s to `Show returned`
# (startup.log in instG), and routes_e2e.ps1 already allows 240 s for the same
# cold path. A 120 s deadline sampled the window before the app had finished
# constructing its UI and failed the whole suite even though the app appeared.
# Wait long enough for the observed path, not for the fastest run we have seen.
$up = (Get-Date).AddSeconds(240)
$chk = $null
while ((Get-Date) -lt $up) {
  Poll-Relay
  if ($hwnd -eq [IntPtr]::Zero) { $hwnd = Find-Win $ps.Id }
  if ($hwnd -ne [IntPtr]::Zero -and -not $chk) {
    try {
      [Wake]::ShowWindow($hwnd, 9) | Out-Null   # SW_RESTORE: the harness desktop may minimize it
      $r = [System.Windows.Automation.AutomationElement]::FromHandle($hwnd)
      $cond = New-Object System.Windows.Automation.PropertyCondition(
        [System.Windows.Automation.AutomationElement]::NameProperty, 'Always awake')
      $chk = $r.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $cond)
    } catch { $chk = $null }
  }
  if ($chk) { break }
  Start-Sleep -Milliseconds 400
}
if (-not $chk) {
  'FAIL: the Always awake checkbox was never found in the UI'
  'diagnostic: selected hwnd=' + $hwnd
  [Wake]::pid = $ps.Id; [Wake]::hl.Clear()
  $dbgCb = [Wake+EnumProc] { param($h, $l)
    $o = 0; [Wake]::GetWindowThreadProcessId($h, [ref]$o) | Out-Null
    if ($o -eq [Wake]::pid) { [Wake]::hl.Add($h) }
    return $true }
  [Wake]::EnumWindows($dbgCb, [IntPtr]::Zero) | Out-Null
  foreach ($h in [Wake]::hl) {
    $tb = New-Object System.Text.StringBuilder 256
    [Wake]::GetWindowText($h, $tb, 256) | Out-Null
    $cbx = New-Object System.Text.StringBuilder 256
    [Wake]::GetClassName($h, $cbx, 256) | Out-Null
    'diagnostic: top hwnd=' + $h + ' title=[' + $tb.ToString() + '] class=[' + $cbx.ToString() + '] visible=' + [Wake]::IsWindowVisible($h)
  }
  try {
    if ($hwnd -eq [IntPtr]::Zero) { throw 'selected hwnd was zero' }
    $dbgRoot = [System.Windows.Automation.AutomationElement]::FromHandle($hwnd)
    $dbgAll = $dbgRoot.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)
    'diagnostic: UIA count=' + $dbgAll.Count
    for ($di = 0; $di -lt $dbgAll.Count; $di++) {
      $dn = [string]$dbgAll.Item($di).Current.Name
      if ($dn -match 'Always awake|Firewall|Settings|Application & AI') {
        'diagnostic: UIA [' + $di + '] ' + $dn
      }
    }
  } catch { 'diagnostic: UIA dump failed: ' + $_.Exception.Message }
}
else { 'found the checkbox: "' + [string]$chk.Current.Name + '" offscreen=' + $chk.Current.IsOffscreen }

$checks = @()
$checks += @{ n = 'the window shows an Always awake control'; ok = ($null -ne $chk); d = '' }

# An ordinary start with always_awake=false must not leave a sign-in entry.
$runBefore = $null
try { $runBefore = (Get-ItemProperty -Path ('HKCU:\' + $runKey) -ErrorAction Stop).$runValue } catch { $runBefore = $null }
$checks += @{ n = 'startup with Always awake off leaves no sign-in entry'; ok = ($null -eq $runBefore); d = 'run=' + $runBefore }

# Copying a connection card is not permission to change firewall policy. The
# button lives in the Settings dialog, not on the main window.
$gearClicked = Invoke-Uia (Find-Uia $hwnd 'Application & AI Settings')
# An owned WPF dialog is not reliably a child of the UIA desktop. Enumerate the
# app's own top-level HWNDs instead; that is the same OS object the user clicks.
$settingsHwnd = [IntPtr]::Zero
$settingsDeadline = (Get-Date).AddSeconds(15)
while ((Get-Date) -lt $settingsDeadline) {
  Poll-Relay
  $settingsHwnd = Find-Win $ps.Id '*Settings*'
  if ([IntPtr]::Zero -ne $settingsHwnd) { break }
  Start-Sleep -Milliseconds 250
}
$cardBtn = $null
if ([IntPtr]::Zero -ne $settingsHwnd) {
  $cardBtn = Find-Uia $settingsHwnd 'Generate & Copy Connection Card'
  if ($null -eq $cardBtn) { $cardBtn = Find-Uia-Like $settingsHwnd '*Connection Card*' }
}
'gear=' + $gearClicked + ' settingsHwnd=' + $settingsHwnd + ' card=' + $(if ($null -eq $cardBtn) { '<not found>' } else { $cardBtn.Current.Name })
$cardClicked = Invoke-Uia $cardBtn
Start-Sleep -Seconds 2
$netshAfterCard = Read-Text $netshLog
$checks += @{ n = 'copying a connection card calls netsh'; ok = ($netshAfterCard -eq ''); d = 'shim log=' + ($(if ($netshAfterCard) { $netshAfterCard } else { '<empty>' })) }
$checks += @{ n = 'the settings gear and connection card button were invoked'; ok = ($gearClicked -and $cardClicked); d = 'gear=' + $gearClicked + ' card=' + $cardClicked }
if ([IntPtr]::Zero -ne $settingsHwnd) {
  [Wake]::PostMessage($settingsHwnd, 0x0010, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null
  $closeSettings = (Get-Date).AddSeconds(8)
  while ((Get-Date) -lt $closeSettings -and [IntPtr]::Zero -ne (Find-Win $ps.Id '*Settings*')) {
    Poll-Relay
    Start-Sleep -Milliseconds 250
  }
  $checks += @{ n = 'the settings dialog was closed before hand-off'; ok = ([IntPtr]::Zero -eq (Find-Win $ps.Id '*Settings*')); d = '' }
}

# The wake-inbox replay goes through the same ChatInbound path as relay text.
$chatControl = Join-Path $gDir ('chats\chat_' + $controlPeer + '.txt')
$chatPlain = Join-Path $gDir ('chats\chat_' + $plainPeer + '.txt')
$plainSeen = $false
$chatDeadline = (Get-Date).AddSeconds(12)
while ((Get-Date) -lt $chatDeadline) {
  if ((Read-Text $chatPlain).Contains($plainCanary)) { $plainSeen = $true; break }
  Start-Sleep -Milliseconds 250
}
$controlText = Read-Text $chatControl
$checks += @{ n = 'an ordinary wake-inbox message is stored as chat'; ok = $plainSeen; d = 'file=' + $chatPlain }
$checks += @{ n = 'a forged RCMD_RES result is not stored as chat'; ok = (-not $controlText.Contains($controlCanary)); d = 'file=' + $chatControl + ' canary=' + $controlCanary }

# --- tick it ----------------------------------------------------------------
$toggled = $false
if ($chk) {
  $pat = $null
  if ($chk.TryGetCurrentPattern([System.Windows.Automation.TogglePattern]::Pattern, [ref]$pat)) {
    $pat.Toggle(); $toggled = $true
  }
}
Start-Sleep -Seconds 3
Poll-Relay
$cfgAfter = Read-Text (Join-Path $gDir 'ussd_config.json')
$reg = $null
try { $reg = (Get-ItemProperty -Path ('HKCU:\' + $runKey) -ErrorAction Stop).$runValue } catch { $reg = $null }
$checks += @{ n = 'the tick persisted always_awake in the config'; ok = ($toggled -and $cfgAfter -match '"always_awake":\s*true'); d = '' }
$checks += @{ n = 'the tick registered the listener at sign-in'; ok = ($reg -and $reg -match '--agent' -and $reg -match [regex]::Escape($gDir)); d = 'run=' + $reg }

# Only the explicit firewall tick may reach netsh.
$fwChk = Find-Uia $hwnd 'Allow relay port through Windows Firewall'
$fwToggled = Toggle-Uia $fwChk
Start-Sleep -Seconds 2
$netshAfterTick = Read-Text $netshLog
$checks += @{ n = 'the firewall checkbox was found and toggled'; ok = $fwToggled; d = '' }
$checks += @{ n = 'ticking the firewall opt-in adds the relay rule'; ok = ($netshAfterTick -match 'advfirewall firewall add rule'); d = 'shim log=' + $netshAfterTick }
'trace of the toggle: ' + (((Read-Text $trace) -split "`n" | Select-String -SimpleMatch 'Wake agent' | Select-Object -Last 2) -join ' | ')

# --- close the window for real (the first close only goes to the tray) ------
# Process.CloseMainWindow stops working once the app hides itself: there is no
# main window handle any more, so it silently does nothing. WM_CLOSE posted to
# the HWND is what the tray's Exit item ends up doing, and it reaches a hidden
# WPF window fine.
if ($hwnd -ne [IntPtr]::Zero) {
  [Wake]::PostMessage($hwnd, 0x0010, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null   # WM_CLOSE -> tray
  Start-Sleep -Seconds 4
  Poll-Relay
  [Wake]::PostMessage($hwnd, 0x0010, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null   # WM_CLOSE -> exit
  Poll-Relay
}
$agentPid = 0
$agentSeenAt = $null
$gone = (Get-Date).AddSeconds(40)
while ((Get-Date) -lt $gone) {
  Poll-Relay
  $a = @(Get-Process UssdAgent -ErrorAction SilentlyContinue | Where-Object {
      try { $_.Path -eq (Join-Path $gDir 'UssdAgent.exe') } catch { $false } })
  if ($a.Count -gt 0) { $agentPid = $a[0].Id; $agentSeenAt = Get-Date; break }
  Start-Sleep -Milliseconds 250
}
$agentCmd = ''
if ($agentPid) {
  try { $agentCmd = (Get-CimInstance Win32_Process -Filter ('ProcessId=' + $agentPid)).CommandLine } catch { }
}
# A started process is not a listener. The only thing that proves the hand-off
# worked is this number appearing on the wire again, from the agent, after the
# window's socket went away - so wait for the second REG rather than assuming it.
$regLines = ([regex]::Matches((Read-Text $wire), [regex]::Escape('REG|' + $numG))).Count
$regAt = $null
$wireDeadline = (Get-Date).AddSeconds(45)
while ((Get-Date) -lt $wireDeadline) {
  Poll-Relay
  $regLines = ([regex]::Matches((Read-Text $wire), [regex]::Escape('REG|' + $numG))).Count
  if ($regLines -ge 2) { $regAt = Get-Date; break }
  Start-Sleep -Milliseconds 250
}
# The window's exit watchdog joins cleanup for up to 2.5 s before ending the
# process. Sampling once here would fail while that watchdog is still running.
$windowStillUp = $true
$winDeadline = (Get-Date).AddSeconds(20)
while ((Get-Date) -lt $winDeadline) {
  $windowStillUp = @(Get-Process UssdApp -ErrorAction SilentlyContinue | Where-Object { try { $_.Id -eq $ps.Id } catch { $false } }).Count -gt 0
  if (-not $windowStillUp) { break }
  Poll-Relay
  Start-Sleep -Milliseconds 250
}
$checks += @{ n = 'exiting the window started the listener'; ok = ($agentPid -ne 0); d = 'pid=' + $agentPid }
# The listener is launched with no console, so its own log file is the only word
# from it. Checking that file is what distinguishes "registered" from "connected
# and then lost the slot" in the wire log.
$agentLog = ''
$logDeadline = (Get-Date).AddSeconds(20)
while ((Get-Date) -lt $logDeadline) {
  $agentLog = Read-Text (Join-Path $gDir 'wake_agent.log')
  if ($agentLog -match 'AGENT number=' + $numG + ' .*connected=True') { break }
  Poll-Relay
  Start-Sleep -Milliseconds 250
}
$checks += @{ n = 'the listener left a readable log of itself'; ok = ($agentLog -match 'AGENT number=' + $numG + ' .*connected=True'); d = (($agentLog -split "`n" | Select-String -SimpleMatch 'AGENT ' | Select-Object -First 2) -join ' | ') }
$checks += @{ n = 'the listener was handed this profile, number and relay'; ok = ($agentCmd -match '--agent' -and $agentCmd -match [regex]::Escape($gDir) -and $agentCmd -match $numG -and $agentCmd -match ('--relay=127.0.0.1:' + $port)); d = $agentCmd }
$checks += @{ n = 'the listener registered on the relay'; ok = ($regLines -ge 2); d = 'REG lines=' + $regLines + ' within ' + $(if ($regAt -and $agentSeenAt) { [int]($regAt - $agentSeenAt).TotalSeconds } else { '>' + 44 }) + ' s of it starting' }
$checks += @{ n = 'the window is gone, so nothing is fighting for the slot'; ok = (-not $windowStillUp); d = 'windowUp=' + $windowStillUp }

# --- cleanup: no temp exe may survive into the user's sign-in --------------
Get-Process UssdAgent -ErrorAction SilentlyContinue | ForEach-Object { try { $_.Kill() } catch { } }
try { Remove-ItemProperty -Path ('HKCU:\' + $runKey) -Name $runValue -Force -ErrorAction SilentlyContinue } catch { }
foreach ($c in @($clients)) { try { $c.Tcp.Close() } catch { } }
try { $listener.Stop() } catch { }
Remove-Item -Path $shimExe, $netshLog -Force -ErrorAction SilentlyContinue
Remove-Item Env:\NETSH_SHIM_LOG -ErrorAction SilentlyContinue
$regFinal = $null
try { $regFinal = (Get-ItemProperty -Path ('HKCU:\' + $runKey) -ErrorAction Stop).$runValue } catch { $regFinal = $null }
$checks += @{ n = 'the test left no sign-in entry behind'; ok = ($null -eq $regFinal); d = 'still=' + $regFinal }

'=== verdict ==='
$allOk = $true
foreach ($c in $checks) {
  $s = if ($c.ok) { 'PASS' } else { $allOk = $false; 'FAIL' }
  '{0,-6} {1} {2}' -f $s, $c.n, $c.d
}
'OVERALL: ' + $(if ($allOk) { 'PASS' } else { 'FAIL' })
if (-not $allOk) { exit 1 }
exit 0
