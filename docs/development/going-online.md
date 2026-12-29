# Going online

How to run FINWATCH on a public server, using `docker-compose.online.yml`. It has run on a
1 GB Azure server (B2ats v2, Ubuntu 24.04) since 26 December 2026, as a small test. Sign-up has been open since
28 December 2026.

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

Any Linux server with Docker, 1 GB of memory and 20 GB of disk is enough for a
small launch. It must allow incoming ports 80 and 443, and outgoing email on port 587 or 465.

The memory limits in `docker-compose.online.yml` are set for 1 GB. Give such a server 2 GB of swap too, so
that a busy moment slows it down instead of stopping it. Raise the limits on a bigger server.

[Azure for Students](https://azure.microsoft.com/en-us/free/students) needs no card. In December 2026 it gives
$100 of credit and 750 hours a month of a 1 GB server for 12 months, and can be renewed while you study. Create
the server on that offer, not on the 30-day trial. Which regions are allowed differs for each student.
Azure's form for free servers gives the server no public address: create a Standard one, with a DNS name label for
a free web name, and attach it to the server's network interface. It costs about $3.65 a month of credit.

Another free option in December 2026 is Oracle Cloud's Always Free Arm server, with up to 2 processors and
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

A 1 GB server cannot build FINWATCH, so build it on your own computer and copy the result. The server then
needs no access to the private repository.

On your computer, in the FINWATCH folder:

```bash
docker build -t finwatch-online-backend backend
docker build -t finwatch-online-web -f frontend/Dockerfile.online frontend
docker save -o finwatch-images.tar finwatch-online-backend finwatch-online-web
```

For an Arm server, add `--platform linux/arm64` to both build commands. This has not been tried yet.

On Ubuntu, the scripts in `deploy/server` do the server's part. Copy them to `~/finwatch` and run them in this order:

1. `prepare.sh` adds swap, updates and Docker.
2. `settings.sh https://your-address` writes `.env.online` with random passwords and open sign-up.
3. `email.sh` asks for the Gmail address and app password without showing the password, then starts FINWATCH. Run it
   after copying the files and loading the images below.

To do it by hand, install Docker with its Compose plugin on the server, and open ports 80 and 443. Copy `finwatch-images.tar`,
`docker-compose.online.yml`, `deploy/backup.sh` (keep it in a `deploy` folder) and `.env.online.example` to
one folder there. Then, in that folder:

```bash
docker load -i finwatch-images.tar
cp .env.online.example .env.online
chmod 600 .env.online
```

Fill in `.env.online`. Make each database password with `openssl rand -hex 24`. Then start it:

```bash
docker compose --env-file .env.online -f docker-compose.online.yml up -d --no-build
```

Open the address in `SITE_URL`, and check that you can register and receive the code.

### A small launch first

Anyone can join, until `FINWATCH_MAX_PEOPLE` have. To invite people only, set `FINWATCH_INVITE_CODE` to a code
instead of `open` and run the start command again.

- Everyone uses the same code. People who already joined keep their accounts when it changes, and sign in again.
- Someone who never confirms their email gives the place back after a day.
- With a code, the sign-up page also says that this is a small test.
- When FINWATCH is ready for everyone, set the code to `open` and the number to `0`, which means no limit.

## 4. Look after it

See whether everything is running:

```bash
docker compose --env-file .env.online -f docker-compose.online.yml ps
```

Update to newer code by building, saving, copying and loading the images again as in step 3, then run the
start command. A short interruption signs everyone out.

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
