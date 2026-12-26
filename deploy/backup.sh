#!/bin/bash
# Saves the whole database every day and keeps the last 7 days.
set -o pipefail
umask 077

# On a new server the backend creates the tables first. A backup before that would be empty.
until mysql -h mysql -u root finwatch -e 'SELECT 1 FROM users LIMIT 1' > /dev/null 2>&1; do
  sleep 10
done
sleep 60

while true; do
  file="/backups/finwatch-$(date +%Y-%m-%d-%H%M).sql.gz"
  if mysqldump -h mysql -u root --single-transaction --triggers --no-tablespaces finwatch \
      | gzip > "$file.part"; then
    mv "$file.part" "$file"
    echo "Saved $file"
    find /backups -name 'finwatch-*.sql.gz' -mtime +7 -delete
    sleep 86400
  else
    rm -f "$file.part"
    echo "BACKUP FAILED, trying again in 10 minutes" >&2
    sleep 600
  fi
done
