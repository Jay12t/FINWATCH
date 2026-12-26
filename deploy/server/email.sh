#!/bin/bash
# Asks for the sending email account and starts FINWATCH. Nothing typed is shown or sent anywhere else.
set -euo pipefail
cd ~/finwatch
echo "FINWATCH sends sign-up codes from a Gmail address."
while true; do
  read -rp "Gmail address: " address
  address=${address//[[:space:]]/}
  [[ $address == *@*.* ]] && break
  echo "That does not look like an email address. Try again."
done
while true; do
  read -rsp "Paste the 16 letters here, then press Enter (nothing will show): " password; echo
  # Google's copy and the window's paste can add spaces and hidden characters.
  password=${password//[^a-zA-Z]/}
  [[ ${#password} -eq 16 ]] && break
  echo "That had ${#password} letters, not 16. Copy only the 16 letters and try again."
done
umask 077
grep -vE '^(SMTP_USERNAME|SMTP_PASSWORD|FINWATCH_EMAIL_FROM)=' .env.online > .env.new
printf 'SMTP_USERNAME=%s\nSMTP_PASSWORD=%s\nFINWATCH_EMAIL_FROM=%s\n' "$address" "$password" "$address" >> .env.new
mv .env.new .env.online
echo "Saved. Starting FINWATCH, which takes a minute or two..."
sudo docker compose --env-file .env.online -f docker-compose.online.yml up -d --no-build
echo "Done. Your invitation code is: $(grep ^FINWATCH_INVITE_CODE= .env.online | cut -d= -f2)"
echo "Give it only to people you invite. You can close this window."
