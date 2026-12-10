#!/bin/sh
# Build on the Linux board with Mono's C# compiler. No NuGet, no SDK.
set -e
cd "$(dirname "$0")"
python3 sync_crypto.py
mcs -optimize+ -target:exe -out:ussd-relayd.exe \
  -r:System.Numerics.dll -r:System.Security.dll \
  Program.cs Shims.cs VoipCrypto.g.cs \
  ../Csharp/CallServer.cs ../Csharp/Security.cs ../Csharp/NumberLease.cs
echo "BUILD OK: $(pwd)/ussd-relayd.exe"
