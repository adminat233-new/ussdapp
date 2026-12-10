# ussd-relayd — headless relay server

A small console host for the **existing** `CallServer` from the Windows app.
It is not a rewrite of the protocol: the daemon compiles the shipped
`..\Csharp\CallServer.cs`, `..\Csharp\Security.cs` and
`..\Csharp\NumberLease.cs` unchanged, so verbs, sealing, leases, mail queue,
identity pins and state files stay byte-compatible with `UssdApp.exe`.

## Why it exists

The mast board runs Linux and cannot execute the WPF app. The app's relay is a
class inside that exe, so the board needs a host for the same class. Only three
WPF-side dependencies are replaced:

| Dependency | Replacement |
|---|---|
| `VoipCrypto` (DH + AES-CTR + HMAC) | `VoipCrypto.g.cs`, extracted verbatim from `VoipService.cs` by `sync_crypto.ps1` / `sync_crypto.py` |
| `Hang.Trace` | `Shims.cs` (opt-in via `USSD_RELAY_TRACE=1`) |
| `VoipService.GetLocalIp` | `Shims.cs` (same UDP route probe) |

`Program.cs` supplies CLI parsing, a `ussd_config.json` reader with the same
regex/field names as `AppConfig.Load`, journald-friendly stderr logging, the
seed line, and SIGINT/Ctrl+C shutdown.

These files are intentionally **not** added to the app's four build scripts:
they are a separate target and would duplicate `VoipCrypto` if mixed into the
WPF build (AGENTS.md L8 applies to app sources, not to this tree).

## Build

Windows (this repository's toolchain, C# 5 / .NET Framework 4.0):

```
cd relayd
build.bat                 # -> ussd-relayd.exe
```

Linux / ARM64 board (Mono, no NuGet or SDK):

```
sudo apt install mono-complete python3
sh build.sh               # -> ussd-relayd.exe
sudo sh install-linux.sh  # user, /var/lib/ussd-relay, systemd unit, enable
```

Build regenerates `VoipCrypto.g.cs` from `VoipService.cs` every time. Do not
edit the generated file; edit the app's crypto and rebuild.

## Run

```
mono ussd-relayd.exe --home=/var/lib/ussd-relay --relay-policy=everyone \
  --relay-peers=other.example.org:45675 --verbose
```

`--help` lists every option. Defaults: port 45675, policy `allowed`, state at
`/var/lib/ussd-relay` on Linux (exe directory on Windows), config at
`<home>/ussd_config.json`. Scripts that normally launch `UssdApp.exe --serve`
can point at this exe: `--serve` and `--serve-timeout=<s>` are accepted.

TLS: put `relay_tls.pfx` in `<home>`, set `USSD_RELAY_TLS_PFX_PASSWORD`, and
pass `--relay-tls` (or set `relay_tls: true` in the config). If the certificate
is missing or unusable the daemon refuses to start; it never silently falls
back to cleartext. `relay_tls` remains a server-hosting option only.

Client-side TLS enforcement is separate: run the shipped app with
`--require-relay-tls`, or set `"require_relay_tls": true` in its config. A
cleartext relay address is then refused before a socket is opened or `REG` is
sent; the relay address must be `tls://host:port` or `ssl://host:port` with a
trusted, hostname-matching certificate. Negative test:
`powershell -File require_relay_tls_test.ps1`.

Smoke test (Windows, real TCP): `powershell -File smoke_test.ps1`.
Cross-relay test (two daemons + shipped app endpoints):
`powershell -File federation_test.ps1`.
TLS test (self-signed cert, pinned client): `powershell -File tls_test.ps1`.
App-over-TLS test (shipped app, OS trust chain): `powershell -File tls_app_test.ps1`.

## Verified 2026-12-01

- Builds with the repository's `csc.exe`; generated crypto source is ASCII.
- `smoke_test.ps1`: REG returns `OK`, WHO returns `yes`, seed line printed,
  two registrations logged, no exceptions. PASS.
- `federation_test.ps1`: two daemon relays negotiated a link, merged their
  directories, carried sealed chat A→B and a sealed reply B→A exactly once,
  and neither relay log contained either message in clear. 8/8 PASS.
- `tls_test.ps1`: TLS 1.2 handshake, pinned certificate/hostname check,
  `RPUB|` identity and `REG`/`OK` over TLS all PASS; wrong hostname and
  cleartext protocol both rejected.
- `tls_app_test.ps1`: the **shipped `UssdApp.exe`** connected to the daemon
  with `--relay=tls://localhost:<port>` using the OS trust chain (no pin),
  the relay logged its registration, and no TLS failure appeared. The test
  root certificate is removed after the run.

## Honest limits

- Not run on Linux/Mono here — no Mono runtime is installed on this machine.
  The build script and systemd unit are provided, but board bring-up is still
  a verification task.
- The shipped app uses the OS trust chain and has no "accept once" path; a
  self-signed board certificate must be installed as a trusted root for the
  app to connect with `tls://`. The pinned test proves the server side only.
- `--relay-port-map` is accepted for config compatibility but UPnP is **not**
  implemented in the daemon. Forward TCP 45675 at the router instead.
- The daemon does not write `ussd_config.json`; configure by file or CLI.
- LoRa/RNode is a separate USB-serial endpoint on the board; this service
  does not open it.
- The radio, modem, PoE and regulatory claims in `docs/RELAY_BOARD_SPEC.md`
  remain unverified hardware work, not consequences of this port.
