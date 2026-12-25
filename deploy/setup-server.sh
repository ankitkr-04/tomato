#!/usr/bin/env bash
# Prepares a new server, once: Docker, swap, SSH only with keys, security updates, nightly backup.
# For Debian 13 or Ubuntu 24.04, ARM or Intel. Can be repeated without harm.
# Usage, on the server: sudo ./setup-server.sh USER      USER is the one who logs in, such as admin or ubuntu.
set -euo pipefail

readonly APP=/opt/tomato
user=${1:?name the user who logs in, such as admin or ubuntu}
[[ $EUID -eq 0 ]] || { echo 'run it with sudo' >&2; exit 1; }
id "$user" >/dev/null
# Passwords are switched off below. Without a key nobody could log in again.
[[ -s $(getent passwd "$user" | cut -d: -f6)/.ssh/authorized_keys ]] || { echo "$user has no SSH key yet" >&2; exit 1; }
. /etc/os-release

timedatectl set-timezone Asia/Kolkata

# Docker from its own repository: the packages of the distribution are older and lack Compose.
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -qy ca-certificates cron curl rsync unattended-upgrades
install -m 0755 -d /etc/apt/keyrings
curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/$ID $VERSION_CODENAME stable" \
    >/etc/apt/sources.list.d/docker.list
apt-get update -q
apt-get install -qy docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
usermod -aG docker "$user"
systemctl enable --now docker

# For a moment of too much memory. The containers themselves may not swap.
if [[ ! -e /swapfile ]]; then
    fallocate -l 2G /swapfile
    chmod 600 /swapfile
    mkswap /swapfile
    echo '/swapfile none swap sw 0 0' >>/etc/fstab
fi
swapon --show=NAME --noheadings | grep -qx /swapfile || swapon /swapfile
echo 'vm.swappiness=10' >/etc/sysctl.d/90-tomato.conf
sysctl -q --system

cat >/etc/ssh/sshd_config.d/10-tomato.conf <<'CONF'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin no
CONF
sshd -t
systemctl reload ssh

install -m 0755 -d /etc/systemd/journald.conf.d
printf '[Journal]\nSystemMaxUse=200M\n' >/etc/systemd/journald.conf.d/90-tomato.conf
systemctl restart systemd-journald

# Security updates by themselves. Docker is not among them, so the containers are not restarted at noon.
# A new kernel needs a restart: at 04:00, when nobody orders. Everything comes back by itself.
cat >/etc/apt/apt.conf.d/52tomato <<'CONF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "04:00";
CONF

install -d -o "$user" -g "$user" -m 0750 "$APP" "$APP/backups"
cat >/etc/cron.d/tomato-backup <<CONF
30 3 * * * $user $APP/backup.sh >>$APP/backups/backup.log 2>&1
CONF
# cron reads the time zone only when it starts.
systemctl restart cron

echo "ready. $user must log in again, so that docker works without sudo"
