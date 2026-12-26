# Going online

How to run FINWATCH on a public server, using `docker-compose.online.yml`. The setup has been checked
on a developer's computer. It has not been run on a rented or free server yet.

`docker-compose.yml` is for development. Never use it on a public server.

## What is different online

| Part | Online |
|---|---|
| Website | Built files served by Caddy, with HTTPS certificates it gets and renews itself |
| API | Reached only through the website's address, under `/api` |
| Database, health check and API description | Not reachable from the internet |
| Cookies | Sent only over HTTPS |
| Backups | Saved daily in `backups/`, kept for 7 days |

## Before inviting people

1. Have the terms and privacy pages reviewed, and add who runs FINWATCH and how to contact them.
2. Check the data protection rules where you and your users live, including any registration duty.
3. Read the known gaps in [Security architecture](../architecture/security-architecture.md#known-gaps).

## 1. Get a server

Any Linux server with Docker, 2 GB of memory and 20 GB of disk is a sensible start. It must allow
incoming ports 80 and 443, and outgoing email on port 587 or 465.

A free option in December 2026 is Oracle Cloud's Always Free Arm server, with up to 2 processors and
12 GB of memory. Check the [current limits](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm)
first, because they were reduced in 2026. Things to know:

- Signing up needs a real credit card, or a debit card that works like one. Prepaid and virtual cards
  are refused.
- Free servers are created only in your home region, which you choose at sign-up. They can be sold out.
- Oracle may take back a free server that is almost unused for 7 days. Keep a copy of the backups
  somewhere else.

## 2. Get an address

HTTPS needs a name, not a number. Use a domain you own, or a free name from a service such as
DuckDNS. Point it at the server's public IP address.

## 3. Put FINWATCH on the server

Install Docker with its Compose plugin, open ports 80 and 443, and get the code. The repository is
private, so give the server a read-only deploy key and not your own password. Then, in the FINWATCH
folder on the server:

```bash
cp .env.online.example .env.online
chmod 600 .env.online
```

Fill in `.env.online`. Make each database password with `openssl rand -hex 24`. Then start it:

```bash
docker compose --env-file .env.online -f docker-compose.online.yml up -d --build
```

Open the address in `SITE_URL`, and check that you can register and receive the code.

## 4. Look after it

See whether everything is running:

```bash
docker compose --env-file .env.online -f docker-compose.online.yml ps
```

Update to newer code. A short interruption signs everyone out:

```bash
git pull
docker compose --env-file .env.online -f docker-compose.online.yml up -d --build
```

Copy the newest file in `backups/` to another place regularly. A backup kept only on the server is
lost with the server.

Restore a backup into a new, empty server before the backend is started for the first time:

```bash
docker compose --env-file .env.online -f docker-compose.online.yml up -d mysql
gunzip < backups/FILE.sql.gz | docker compose --env-file .env.online -f docker-compose.online.yml \
  exec -T mysql sh -c 'mysql -u root -p"$MYSQL_ROOT_PASSWORD" finwatch'
```

A backup still holds the records of people who deleted their account after it was made. That is one
reason backups are kept for only 7 days.

## Behind another web server or tunnel

If something else provides HTTPS, set `SITE_LISTEN=:80`, and set `TRUSTED_PROXIES` to the address range
it connects from. Sign-in limits need this to tell visitors apart. Set it too wide and a visitor could
pretend to be someone else, so only include addresses you control.
