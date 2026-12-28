#!/bin/bash
# Writes .env.online once, with random passwords. Anyone can join, up to 10 people. Give it the full web address.
set -euo pipefail
site=${1:?Give the full web address, such as https://your-name.example}
cd ~/finwatch; umask 077
[ -f .env.online ] && { echo "settings already there"; exit 0; }
cat > .env.online <<X
SITE_URL=$site
FINWATCH_INVITE_CODE=open
FINWATCH_MAX_PEOPLE=10
MYSQL_PASSWORD=$(openssl rand -hex 24)
MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
SMTP_HOST=smtp.gmail.com
SMTP_PORT=465
SMTP_TLS_MODE=IMPLICIT_TLS
X
echo "settings written"
