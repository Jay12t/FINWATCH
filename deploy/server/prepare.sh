#!/bin/bash
# Prepares a new Ubuntu server: swap, security updates, Docker. Safe to run again.
set -euo pipefail
if [ ! -f /swapfile ]; then
  sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile >/dev/null && sudo swapon /swapfile
  echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab >/dev/null
fi
export DEBIAN_FRONTEND=noninteractive
sudo apt-get update -q >/dev/null
sudo apt-get install -yq docker.io docker-compose-v2 unattended-upgrades >/dev/null
printf '{"log-driver":"local","log-opts":{"max-size":"10m","max-file":"3"}}\n' | sudo tee /etc/docker/daemon.json >/dev/null
sudo systemctl enable -q docker && sudo systemctl restart docker
mkdir -p ~/finwatch/deploy ~/finwatch/backups
free -m; docker --version || true; sudo docker compose version
