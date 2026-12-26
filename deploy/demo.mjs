// Runs the test copy of FINWATCH: node deploy/demo.mjs start | check | stop | reset
// Passwords are generated into .env.demo, which Git ignores.
import { execFileSync } from "node:child_process";
import { randomBytes, randomInt, randomUUID } from "node:crypto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

process.chdir(fileURLToPath(new URL("..", import.meta.url)));
const FILE = ".env.demo";
const LOCAL = "http://127.0.0.1:18090";
const TESTERS = [1, 2, 3].map((number) => `tester${number}@example.test`);
const run = (command, args, options) => execFileSync(command, args, { encoding: "utf8", ...options });
const compose = (args, options) =>
  run("docker", ["compose", "--env-file", FILE, "-f", "docker-compose.demo.yml", ...args], options);
const settings = () => Object.fromEntries(readFileSync(FILE, "utf8").split(/\r?\n/)
  .filter((line) => /^\w+=/.test(line))
  .map((line) => [line.slice(0, line.indexOf("=")), line.slice(line.indexOf("=") + 1).replace(/^'|'$/g, "")]));
const hash = (password) =>
  run("docker", ["run", "--rm", "caddy:2-alpine", "caddy", "hash-password", "--plaintext", password]).trim();

function tailscaleAddress() {
  for (const command of ["tailscale", "C:\\Program Files\\Tailscale\\tailscale.exe"]) {
    try {
      const name = JSON.parse(run(command, ["status", "--json"], { stdio: "pipe" })).Self?.DNSName;
      if (name) return `https://${name.replace(/\.$/, "")}`;
    } catch { /* not installed, or not signed in */ }
  }
  return null;
}

/** One browser: its own cookies, and optionally another visitor address or no testers' password. */
function visitor({ gate = true, address = "198.51.100.10" } = {}) {
  const env = settings();
  const cookies = {};
  return async function call(method, path, body, extra = {}) {
    const headers = { "X-Forwarded-For": address, "X-Forwarded-Proto": "https", ...extra };
    if (gate) headers.Authorization = `Basic ${Buffer.from(`${env.GATE_NAME ?? "tester"}:${env.GATE_PASSWORD}`).toString("base64")}`;
    if (method !== "GET") {
      const csrf = await call("GET", "/api/v1/auth/csrf");
      Object.assign(headers, { "Content-Type": "application/json", "Idempotency-Key": randomUUID(), Origin: env.DEMO_URL,
        [csrf.body?.headerName ?? "X-XSRF-TOKEN"]: csrf.body?.token ?? "none", ...extra });
    }
    headers.Cookie = Object.entries(cookies).map((pair) => pair.join("=")).join("; ");
    const response = await fetch(LOCAL + path, { method, headers, body: body && JSON.stringify(body) });
    const setCookies = response.headers.getSetCookie();
    for (const cookie of setCookies) {
      const [name, ...value] = cookie.split(";")[0].split("=");
      cookies[name] = value.join("=");
    }
    const text = await response.text();
    let parsed = null;
    try { parsed = JSON.parse(text); } catch { /* a page */ }
    return { status: response.status, body: parsed, text, headers: response.headers, setCookies };
  };
}

/** Easy to type on a phone: no capitals, and no letters that look like numbers. */
function easyPassword() {
  const letters = "abcdefghjkmnpqrstuvwxyz23456789";
  const part = () => Array.from({ length: 4 }, () => letters[randomInt(letters.length)]).join("");
  return [part(), part(), part()].join("-");
}

async function start() {
  const url = tailscaleAddress();
  if (!existsSync(FILE)) {
    const secret = () => randomBytes(18).toString("hex");
    const gate = easyPassword();
    writeFileSync(FILE, [
      "# Made by deploy/demo.mjs for the test copy only. Never commit it.",
      "# Testers need both: first this name and password for the page, then an account.",
      "# You can change GATE_NAME, GATE_PASSWORD and ACCOUNT_PASSWORD only: passwords need 12 or more letters, numbers, - or _ and no spaces.",
      "# Then save, and run: node deploy/demo.mjs start",
      "GATE_NAME=tester",
      `GATE_PASSWORD=${gate}`,
      `ACCOUNT_PASSWORD=${easyPassword()}`,
      `# Accounts: ${TESTERS.join(", ")}`,
      "# Optional: your own email, for one more test account with the same password. Nothing is sent to it.",
      "MY_EMAIL=",
      `GATE_HASH='${hash(gate)}'`,
      `MYSQL_PASSWORD=${secret()}`,
      `MYSQL_ROOT_PASSWORD=${secret()}`,
      `DEMO_URL=${url ?? LOCAL}`, ""].join("\n"), { mode: 0o600 });
  } else if (url) {
    writeFileSync(FILE, readFileSync(FILE, "utf8").replace(/^DEMO_URL=.*$/m, `DEMO_URL=${url}`));
  }
  // The website gets only a hash, made again here in case the name or password was edited.
  const { GATE_NAME = "tester", GATE_PASSWORD = "", ACCOUNT_PASSWORD = "" } = settings();
  if (!/^[\w-]+$/.test(GATE_NAME) || ![GATE_PASSWORD, ACCOUNT_PASSWORD].every((password) => /^[\w-]{12,72}$/.test(password))) {
    throw new Error(`In ${FILE}, use only letters, numbers, - and _, and 12 to 72 characters in both passwords.`);
  }
  const gateHash = hash(GATE_PASSWORD);
  writeFileSync(FILE, readFileSync(FILE, "utf8").replace(/^GATE_HASH=.*$/m, () => `GATE_HASH='${gateHash}'`));
  compose(["up", "-d", ...(process.argv.includes("--no-build") ? ["--no-build"] : ["--build"])], { stdio: "inherit" });
  const call = visitor();
  for (let attempt = 0; ; attempt++) {
    const ready = await call("GET", "/api/v1/auth/csrf").then((answer) => answer.status === 200, () => false);
    if (ready) break;
    if (attempt === 120) throw new Error("The test copy did not start. See: docker logs finwatch-demo-backend-1");
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }
  await addTestData();
  // Follow an edited ACCOUNT_PASSWORD. The new version ends sessions opened with the old one.
  const signIn = await visitor()("POST", "/api/v1/auth/login", { email: TESTERS[0], password: ACCOUNT_PASSWORD });
  if (signIn.status === 401) {
    sql(`UPDATE users SET password_hash = '${hash(ACCOUNT_PASSWORD)}', credential_version = credential_version + 1`);
  }
  console.log(`Ready on this computer: ${LOCAL}`);
  console.log(url ? `Address for testers, once Funnel is on: ${url}` : "Tailscale is not signed in yet, so there is no outside address.");
  console.log(`The passwords for testers are in ${FILE}.`);
}

const sql = (text) => compose(["exec", "-T", "mysql", "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -u root finwatch'],
  { input: text, stdio: ["pipe", "pipe", "inherit"] }).trim();

async function addTestData() {
  const { MY_EMAIL } = settings();
  if (MY_EMAIL && !/^[\w.+-]+@[\w.-]+$/.test(MY_EMAIL)) throw new Error(`MY_EMAIL in ${FILE} is not an email address.`);
  const existing = sql("SELECT email FROM users").split(/\s+/);
  const missing = [...TESTERS, ...(MY_EMAIL ? [MY_EMAIL.toLowerCase()] : [])].filter((email) => !existing.includes(email));
  if (missing.length === 0) return;
  const password = settings().ACCOUNT_PASSWORD;
  const passwordHash = hash(password);
  const day = (ago) => new Date(Date.now() - ago * 864e5).toISOString().slice(0, 10);
  for (const email of missing) {
    const name = TESTERS.includes(email) ? `Test Person ${TESTERS.indexOf(email) + 1}` : "Test Owner";
    sql(`SET @t = UUID_TO_BIN(UUID()), @u = UUID_TO_BIN(UUID());
      INSERT INTO tenants (id, name, status, tenant_type) VALUES (@t, 'Test workspace', 'ACTIVE', 'PERSONAL');
      INSERT INTO users (id, email, display_name, password_hash, status, email_verified_at)
        VALUES (@u, '${email}', '${name}', '${passwordHash}', 'ACTIVE', NOW(6));
      INSERT INTO tenant_memberships (id, tenant_id, user_id, role, status)
        VALUES (UUID_TO_BIN(UUID()), @t, @u, 'OWNER', 'ACTIVE');`);
    const call = visitor();
    const must = async (method, path, body) => {
      const answer = await call(method, path, body);
      if (answer.status >= 300) throw new Error(`${path} answered ${answer.status}`);
      return answer.body;
    };
    await must("POST", "/api/v1/auth/login", { email, password });
    await must("PUT", "/api/v1/onboarding/profile", { countryCode: "GH" });
    const account = (name, type, currentBalance) => must("POST", "/api/v1/accounts", {
      name, type, accountClass: "ASSET", providerName: "Test only", accountNumberLast4: "0000", currency: "GHS",
      currentBalance, includeInTracking: true });
    const bank = await account("TEST bank", "BANK", 3000);
    const cash = await account("TEST savings", "BANK", 500);
    const food = await must("POST", "/api/v1/transaction-categories", { kind: "EXPENSE", name: "Food" });
    const record = (type, amount, ago, description, categoryId = null) => must("POST", "/api/v1/transactions", {
      type, accountId: bank.id, amount, currency: "GHS", categoryId, description, occurredOn: day(ago) });
    for (const ago of [5, 35, 65]) {
      await record("INCOME", "2000", ago, "Test salary");
      await record("EXPENSE", "850", ago - 1, "Test rent");
    }
    for (let ago = 0; ago < 28; ago += 4) await record("EXPENSE", `${30 + ago * 2}.50`, ago, "Test groceries", food.id);
    await must("POST", "/api/v1/transfers", { sourceAccountId: bank.id, destinationAccountId: cash.id, amount: "200",
      currency: "GHS", description: "Test transfer", occurredOn: day(2) });
    await must("POST", "/api/v1/savings-goals", { name: "TEST laptop", targetAmount: "4000", currency: "GHS",
      targetDate: day(-200), fundingAccountId: bank.id });
  }
}

async function check() {
  const env = settings();
  const results = [];
  const expect = (name, passed, seen = "") => results.push([passed ? "ok  " : "FAIL", name, passed ? "" : `(${seen})`]);
  const stranger = visitor({ gate: false });
  for (const path of ["/", "/api/v1/countries", "/api/v1/auth/csrf", "/assets/x.js"]) {
    const { status } = await stranger("GET", path);
    expect(`no testers' password: ${path} is refused`, status === 401, status);
  }
  const one = visitor();
  expect("the page opens with the testers' password", (await one("GET", "/")).text.includes('id="root"'));
  expect("records need a FINWATCH sign-in", (await one("GET", "/api/v1/accounts")).status === 401);
  for (const path of ["/actuator/health", "/actuator/env", "/swagger-ui/index.html", "/v3/api-docs", "/.env", "/.env.demo", "/src/main.tsx", "/@vite/client", "/@fs/app/package.json"]) {
    const { text, status } = await one("GET", path);
    // Any address without a page gives the website itself.
    expect(`${path} gives nothing private`, status === 404 || text.includes('id="root"') && !text.includes("@vite"), status);
  }
  for (const path of ["/api/v1/auth/register", "/api/v1/auth/password-recovery", "/api/v1/auth/verification-resend", "/api/v1/auth/verify-email", "/api/v1/auth/password-reset", "/api/v1/auth/account-deletion", "/api/v1/consents"]) {
    const { status, body } = await one("POST", path, {});
    expect(`${path} is turned off`, status === 403 && body?.detail?.includes("turned off"), status);
  }
  const signIn = (call, email, password, extra) => call("POST", "/api/v1/auth/login", { email, password }, extra);
  const signedIn = await signIn(one, TESTERS[0], env.ACCOUNT_PASSWORD);
  const session = signedIn.setCookies.find((cookie) => cookie.startsWith("JSESSIONID")) ?? "";
  expect("a test account can sign in", signedIn.status === 200, signedIn.status);
  expect("its session cookie is Secure, HttpOnly and SameSite", /secure/i.test(session) && /httponly/i.test(session) && /samesite=lax/i.test(session));
  const accounts = (await one("GET", "/api/v1/accounts")).body;
  expect("it has test accounts", accounts?.length > 0 && accounts.every((account) => account.name.startsWith("TEST")));
  const two = visitor();
  await signIn(two, TESTERS[1], env.ACCOUNT_PASSWORD);
  expect("another test account cannot open them", (await two("GET", `/api/v1/accounts/${accounts?.[0]?.id}`)).status === 404);
  const evil = await one("GET", "/api/v1/accounts", null, { Origin: "https://evil.example" });
  expect("another website is refused", evil.status === 403 && !evil.headers.get("access-control-allow-origin"), evil.status);
  const own = await one("GET", "/api/v1/accounts", null, { Origin: env.DEMO_URL });
  expect("the FINWATCH address is allowed", own.status === 200, own.status);
  const forged = await one("POST", "/api/v1/transaction-categories", { kind: "EXPENSE", name: "Forged" }, { "X-XSRF-TOKEN": "wrong" });
  expect("a change without the right CSRF token is refused", forged.status === 403, forged.status);
  expect("passkeys need a FINWATCH sign-in", (await visitor()("GET", "/api/v1/auth/passkeys")).status === 401);
  const passkey = await one("POST", "/api/v1/auth/passkeys/options", { password: "wrong-password-1" });
  expect("adding a passkey needs the current password", passkey.status === 400, passkey.status);
  const line = { type: "EXPENSE", amount: "1", occurredOn: "2026-01-01", source: "check" };
  const read = await one("POST", "/api/v1/statement-imports/check", { accountId: accounts?.[0]?.id, lines: [line] });
  expect("a statement line can be checked without saving it", read.body?.statuses?.length === 1, read.status);
  const places = await one("GET", "/api/v1/connections/institutions");
  expect("institutions are listed and none claims to be connectable",
    places.body?.length > 0 && places.body.every((place) => place.status !== "ACTIVE"), places.status);
  const start = await one("POST", "/api/v1/connections",
    { institutionCode: places.body?.[0]?.code, scopes: ["READ_ACCOUNTS"], policyVersion: "any" });
  expect("connecting without a working integration is refused", start.status === 409, start.status);
  const unsigned = await visitor()("POST", "/api/v1/provider-notifications/ecobank", { id: "1" });
  expect("a notification without a genuine signature is refused", unsigned.status === 401, unsigned.status);
  const others = await two("POST", "/api/v1/statement-imports/check", { accountId: accounts?.[0]?.id, lines: [line] });
  expect("another test account cannot import into them", others.status === 404, others.status);
  const news = await one("GET", "/api/v1/news/headlines");
  expect("real news arrives, linking only to its publishers", news.body?.length > 0 && news.body.every((item) => /^https:\/\/www\.(federalreserve\.gov|ecb\.europa\.eu)\//.test(item.url)), news.status);
  for (const kind of ["CRYPTO", "GHANA_SHARE"]) {
    const read = () => one("GET", `/api/v1/investments/instruments?kind=${kind}`);
    let prices = await read();
    if (!prices.body?.length) {
      // A source that failed is asked again after a minute.
      await new Promise((resolve) => setTimeout(resolve, 65_000));
      prices = await read();
    }
    expect(`live ${kind} prices arrive`, prices.body?.length > 10 && Date.now() - Date.parse(prices.body[0].asOf) < 3_600_000, prices.status);
  }
  const change = await one("POST", "/api/v1/auth/password-change", { currentPassword: "wrong-password-1", newPassword: "another-password-1" });
  expect("a password change needs the current password", change.status === 400, change.status);
  await one("POST", "/api/v1/auth/logout");
  expect("signing out ends the session", (await one("GET", "/api/v1/accounts")).status === 401);
  const address = `198.51.100.${20 + randomBytes(1)[0] % 200}`;
  const nobody = `nobody-${randomUUID()}@example.test`;
  const tries = [];
  for (let attempt = 1; attempt <= 6; attempt++) {
    // A visitor's own claim comes first in the list; Tailscale's address is last and must win.
    tries.push((await signIn(visitor(), nobody, "wrong-password-1", { "X-Forwarded-For": `203.0.113.${attempt}, ${address}` })).status);
  }
  expect("the sixth wrong password is blocked, also with a false address", tries.join() === "401,401,401,401,401,429", tries);
  expect("another visitor is not blocked by it", (await signIn(visitor({ address: "198.51.100.9" }), nobody, "wrong-password-1")).status === 401);
  const ports = JSON.parse(`[${compose(["ps", "--format", "json"]).trim().split(/\r?\n/).join(",")}]`).flat()
    .flatMap((service) => (service.Publishers ?? []).filter((port) => port.PublishedPort).map((port) => `${service.Service} ${port.URL}:${port.PublishedPort}`));
  expect("only the website has a port, for this computer only", [...new Set(ports)].join() === "web 127.0.0.1:18090", ports);
  const names = compose(["exec", "-T", "web", "env"]);
  expect("the website holds no database password", !names.includes(env.MYSQL_PASSWORD) && !names.includes(env.MYSQL_ROOT_PASSWORD));
  for (const line of results) console.log(line.join(" "));
  const failed = results.filter(([mark]) => mark === "FAIL").length;
  console.log(`${results.length - failed} of ${results.length} checks passed.`);
  process.exitCode = failed ? 1 : 0;
}

const command = process.argv[2];
if (command === "start") await start();
else if (command === "check") await check();
else if (command === "stop") compose(["down"], { stdio: "inherit" });
else if (command === "reset") compose(["down", "-v"], { stdio: "inherit" });
else console.log("Use: node deploy/demo.mjs start | check | stop | reset (reset also erases the test data)");
