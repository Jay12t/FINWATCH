# Setup guide

How to run FINWATCH on your own computer. The commands are for Windows PowerShell and start from the
repository folder.

## 1. Install the tools

| Tool | Needed for |
|---|---|
| Docker Desktop | Running FINWATCH, and the database tests |
| Git | Getting the code |
| Java 21 | Backend work outside Docker |
| Node.js 24 | Frontend work outside Docker |

## 2. Get the code

The repository is private, so sign in to a GitHub account that has access.

```powershell
git clone https://github.com/Jay12t/FINWATCH.git
```

```powershell
cd FINWATCH
```

## 3. Create your settings

```powershell
Copy-Item .env.example .env
```

Open `.env` and fill in the four `MYSQL_` settings with your own values. Do not send this file to
anyone or commit it.

## 4. Set up email

New accounts must confirm a six-digit code, so registration does not work without email. Fill in:

- `SMTP_HOST`, `SMTP_PORT` and `SMTP_TLS_MODE` from your email provider
- `SMTP_USERNAME` and `SMTP_PASSWORD`
- `FINWATCH_EMAIL_SMTP_ENABLED=true`

Gmail needs an [app password](https://support.google.com/accounts/answer/185833), not your normal
password. Port 587 uses `STARTTLS`, and port 465 uses `IMPLICIT_TLS`.

## 5. Start FINWATCH

```powershell
docker compose up --build
```

The first start downloads a lot and can take several minutes. When it is ready, open these **local
development addresses** on the same computer:

- Website: `http://localhost:5173/`
- Backend health: `http://localhost:8080/actuator/health`, which should say `UP`
- API description: `http://localhost:8080/swagger-ui/index.html`

## 6. Everyday commands

Start in the background:

```powershell
docker compose up -d
```

Rebuild one part after changing its code:

```powershell
docker compose up -d --build frontend
```

See what the backend is saying:

```powershell
docker compose logs -f backend
```

Stop, and keep your data:

```powershell
docker compose down
```

`docker compose down -v` also deletes the database and everything in it.

## Working on the frontend outside Docker

Stop the Docker frontend first, because both use port 5173. Keep the backend running.

```powershell
docker compose stop frontend
```

```powershell
npm.cmd --prefix frontend ci
```

```powershell
npm.cmd --prefix frontend run dev
```

## Opening it on your phone

1. Connect the phone and computer to the same Wi-Fi.
2. Run `ipconfig` on the computer and find its IPv4 address.
3. On the phone, open `http://` followed by that address and `:5173`.
4. Windows Firewall may ask to allow Docker on private networks.

Links in emails use `FRONTEND_URL`. Set it to the same address if you want them to open on the phone,
then run `docker compose up -d backend`.

## Tests

```powershell
.\backend\mvnw.cmd -f backend\pom.xml verify
```

```powershell
npm.cmd --prefix frontend test
```

```powershell
npm.cmd --prefix frontend run build
```

Start Docker Desktop before the backend tests. Without it the database tests are skipped.

## Changing the database

Add a new file such as `V11__short_description.sql` to `backend/src/main/resources/db/migration`.
Never edit one that has been applied. See [Database architecture](../architecture/database-architecture.md).

## Common problems

| Problem | What to do |
|---|---|
| GitHub shows 404 | Sign in with an account that has access. The repository is private |
| "Set MYSQL_DATABASE in .env" | A required setting in `.env` is empty |
| "Email delivery is not configured" | Finish step 4, then run `docker compose up -d backend` |
| Port 5173, 8080 or 3307 is in use | Stop the other program. For MySQL, you can set `MYSQL_PORT` in `.env` |
| `/swagger-ui.html` shows 401 | Use `/swagger-ui/index.html` |
| Signed out after a rebuild | Expected. Sessions are kept in the backend's memory |
| MySQL refuses a changed password | The volume keeps the first password. Change it inside MySQL, or use `down -v` to start empty |
