# Showing FINWATCH to testers

How to let a few testers open a test copy of FINWATCH from anywhere, using Tailscale Funnel. The copy
runs on your computer, next to your everyday FINWATCH, and shares nothing with it.

This is for testing only. It is not the public setup; for that see [Going online](going-online.md).

```text
Tester's phone -- HTTPS --> Tailscale Funnel --> this computer, port 18090
    --> web (testers' password, website files) --> backend --> mysql
```

| Protection | How |
|---|---|
| Strangers | The whole site, including the API, needs the testers' password first |
| Database | Has no port, and no connection to the internet |
| Your records | Not in the copy. It has three test accounts with invented money |
| Your email password | Not in the copy, which cannot send email |
| Internet access | The backend and database have none; the website container passes on public news and price feeds |
| Unfinished or risky parts | Registration, recovery, account deletion and consent are turned off |
| Developer tools | The API description, health check and development server are not reachable |

Never point Funnel at ports 5173, 8080, 3306 or 3307. Those belong to your everyday FINWATCH.

## Set up once

1. Install Tailscale from [tailscale.com/download](https://tailscale.com/download) and sign in.
2. Give this computer a neutral name. The name becomes part of a public address and is listed in public
   certificate records, so do not use a person's name:

   ```powershell
   tailscale set --hostname=finwatch-test
   ```

## Start

1. Open Docker Desktop, then start the test copy. The first time also makes the passwords and test data:

   ```powershell
   node deploy/demo.mjs start
   ```

2. Check it. Every line must say `ok`:

   ```powershell
   node deploy/demo.mjs check
   ```

3. Open it to the internet, in a terminal window you keep open:

   ```powershell
   tailscale funnel 18090
   ```

   The first time, Tailscale shows a link where you allow Funnel for your account. A new address can
   take about 10 minutes to work.

4. Send testers the `https://` address, and the passwords from `.env.demo` in a separate message.
   Testers enter `GATE_NAME` with `GATE_PASSWORD`, then sign in as `tester1@example.test`,
   `tester2@example.test` or `tester3@example.test` with `ACCOUNT_PASSWORD`. Ask them not to enter
   real names or real money.

## Verify from outside

On a phone, turn Wi-Fi off and turn Tailscale off if it is installed, then open the address:

1. The page password is asked for first, and a wrong one is refused.
2. After signing in, the Overview shows accounts that start with `TEST`.
3. Add a small expense. It must appear in Transactions.
4. Adding `/v3/api-docs` to the address must not show an API description.
5. Close Funnel on the computer. The address must stop working.

## Stop

1. Press `Ctrl+C` in the Funnel window. Confirm that nothing is shared any more:

   ```powershell
   tailscale funnel status
   ```

2. Stop the test copy. Its test data stays for next time:

   ```powershell
   node deploy/demo.mjs stop
   ```

Changing a password in Settings works in the test copy. Testers who share an account also share its
new password. If `tester1` can no longer sign in with `ACCOUNT_PASSWORD`, the next start sets every
account back to it.

To erase the test data, use `node deploy/demo.mjs reset`. To change all the passwords as well, delete
`.env.demo` after that. Do both when a round of testing ends.

## What to keep in mind

- Anyone with the address reaches the password page. Close Funnel when nobody is testing.
- Guessing the testers' password is not limited, so keep the long generated one.
- To change the page name or a password, edit `GATE_NAME`, `GATE_PASSWORD` or `ACCOUNT_PASSWORD` in
  `.env.demo`, save, and run
  `node deploy/demo.mjs start` again. Use at least 12 characters and no spaces.
- For a test account with your own email, fill in `MY_EMAIL` in `.env.demo` and run the start command.
  It has invented money and the same `ACCOUNT_PASSWORD`. No email is sent to it.
- Testers who share an account see each other's changes.
- The address works only while this computer is on and awake.
- Tailscale limits how much data Funnel carries, and does not publish the figure.
