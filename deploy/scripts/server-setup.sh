#!/usr/bin/env bash
# One-time hardening + Docker install for a fresh Ubuntu 22.04 / 24.04 server. Run as root.
# Usage: sudo scripts/server-setup.sh <deploy-user>
set -euo pipefail
[[ $EUID -eq 0 ]] || { echo "Run as root (sudo)." >&2; exit 1; }
DEPLOY_USER=${1:?Usage: $0 <deploy-user>}
. /etc/os-release
[[ "$ID" == "ubuntu" ]] || { echo "This script supports Ubuntu only." >&2; exit 1; }

echo "==> System update"
apt-get update -y && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y
DEBIAN_FRONTEND=noninteractive apt-get install -y ca-certificates curl gnupg ufw fail2ban unattended-upgrades openssl git

echo "==> Docker Engine (official repository)"
install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
chmod a+r /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${VERSION_CODENAME} stable" \
  > /etc/apt/sources.list.d/docker.list
apt-get update -y
apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now docker

echo "==> Deploy user '$DEPLOY_USER'"
id "$DEPLOY_USER" >/dev/null 2>&1 || adduser --disabled-password --gecos "" "$DEPLOY_USER"
usermod -aG docker "$DEPLOY_USER"
mkdir -p /opt/secureedge-lending /var/backups/secureedge-lending
chown -R "$DEPLOY_USER":"$DEPLOY_USER" /opt/secureedge-lending /var/backups/secureedge-lending

echo "==> Firewall: SSH, HTTP, HTTPS only"
ufw default deny incoming
ufw default allow outgoing
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

echo "==> Automatic security updates, fail2ban for SSH"
dpkg-reconfigure -f noninteractive unattended-upgrades
systemctl enable --now fail2ban

echo "==> Server time in UTC (the app shows IST in the UI)"
timedatectl set-timezone UTC

if [[ $(free -m | awk '/^Mem:/{print $2}') -lt 4096 && ! -f /swapfile ]]; then
  echo "==> Less than 4 GB RAM: adding 2 GB swap"
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

echo
echo "Done. Next (as $DEPLOY_USER): clone both repositories into /opt/secureedge-lending and follow docs/DEPLOYMENT.md."
echo "Note: Docker publishes ports past ufw; only the proxy publishes ports (80/443) in this stack."
