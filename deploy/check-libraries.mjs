// Stops when a backend library has a known security problem that is not in the list below.
// It sends only public library names and versions to https://osv.dev.
//   cd backend && ./mvnw dependency:list -DincludeScope=runtime -DoutputFile=target/libraries.txt
//   node ../deploy/check-libraries.mjs target/libraries.txt
import { readFileSync } from "node:fs";

// Looked at on 26 December 2026. Only Spring Boot 4 fixes these. Remove the list when FINWATCH moves to it.
const ACCEPTED = new Map([
  ["GHSA-qrf8-rpgm-gx6r", "Spring Boot's own request matchers, which FINWATCH does not use"],
  ["GHSA-96vf-qc2m-7q49", "form binding to lists, which FINWATCH does not use"],
  ["GHSA-jvvm-h938-83p5", "ELRequestMatcher, which FINWATCH does not use"],
  ["GHSA-vj7f-9q44-g5xv", "comparisons that take slightly different times. Waits for Spring Boot 4"],
  ["GHSA-53cv-4frm-9p27", "the reactive Jetty server, which FINWATCH does not use"],
  ["GHSA-549f-4rpc-3rw9", "error messages in server-made pages, which FINWATCH does not have"],
  ["GHSA-cqhh-73qg-8434", "server-sent events, which FINWATCH does not use"],
  ["GHSA-j9f9-w8pj-32f8", "server-sent events, which FINWATCH does not use"],
  ["GHSA-pc63-qcmh-9cmg", "XSLT pages, which FINWATCH does not use"],
]);

async function ask(path, body) {
  const response = await fetch(`https://api.osv.dev/v1/${path}`, {
    ...(body ? { method: "POST", body: JSON.stringify(body) } : {}),
    signal: AbortSignal.timeout(30_000),
  });
  if (!response.ok) {
    throw new Error(`osv.dev answered ${response.status}`);
  }
  return response.json();
}

const libraries = [...readFileSync(process.argv[2], "utf8")
  .matchAll(/^\s+([\w.-]+):([\w.-]+):jar:(?:[\w.-]+:)?([\w.-]+):(?:compile|runtime)/gm)]
  .map(([, group, name, version]) => ({ name: `${group}:${name}`, version }));
if (libraries.length === 0) {
  throw new Error("No libraries found in the list.");
}

const { results } = await ask("querybatch", {
  queries: libraries.map(({ name, version }) => ({ package: { ecosystem: "Maven", name }, version })),
});
if (results?.length !== libraries.length) {
  throw new Error("osv.dev did not answer for every library.");
}
const found = libraries.flatMap((library, index) =>
  (results[index].vulns ?? []).map(({ id }) => ({ ...library, id })));
const fresh = found.filter(({ id }) => !ACCEPTED.has(id));

console.log(`${libraries.length} libraries checked. ${new Set(found.map(({ id }) => id)).size} known problems, `
  + `${new Set(fresh.map(({ id }) => id)).size} of them new.`);
for (const { name, version, id } of fresh) {
  const { summary } = await ask(`vulns/${id}`);
  console.log(`NEW ${name} ${version}: ${summary ?? ""} https://osv.dev/vulnerability/${id}`);
}
for (const id of ACCEPTED.keys()) {
  if (!found.some((problem) => problem.id === id)) {
    console.log(`${id} is no longer found. Remove it from ACCEPTED.`);
  }
}
process.exitCode = fresh.length > 0 ? 1 : 0;
