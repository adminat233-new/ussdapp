#!/bin/sh
# Install the relay daemon on an ARM64 Linux board with Mono installed.
# Run as root: sudo sh install-linux.sh
set -e
cd "$(dirname "$0")"
if ! command -v mono >/dev/null 2>&1 || ! command -v mcs >/dev/null 2>&1; then
  echo "Mono is required: apt install mono-complete" >&2
  exit 2
fi
sh build.sh
id -u ussdrelay >/dev/null 2>&1 || useradd --system --home /var/lib/ussd-relay --shell /usr/sbin/nologin ussdrelay
install -d -o ussdrelay -g ussdrelay -m 0750 /var/lib/ussd-relay
install -d -m 0755 /opt/ussd-relayd
install -m 0755 ussd-relayd.exe /opt/ussd-relayd/ussd-relayd.exe
install -m 0644 ussd-relayd.service /etc/systemd/system/ussd-relayd.service
systemctl daemon-reload
systemctl enable ussd-relayd
echo "installed. Edit /etc/systemd/system/ussd-relayd.service for TLS password and options."
echo "start with: systemctl start ussd-relayd ; journalctl -u ussd-relayd -f"
