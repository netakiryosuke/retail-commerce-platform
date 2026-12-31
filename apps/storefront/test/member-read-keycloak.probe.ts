import { createHash, randomBytes, randomUUID, timingSafeEqual } from "node:crypto";
import { readFileSync } from "node:fs";
import { Agent as HttpsAgent, request as httpsRequest } from "node:https";
import { Agent, createServer, request as httpRequest, type IncomingMessage } from "node:http";
import { createInterface } from "node:readline/promises";
import { decodeJwt } from "jose";
import { KeycloakTokens, CUSTOMER_CLIENT_ID, MEMBER_API_AUDIENCE, type LoginTokens } from "../src/lib/auth/keycloak/keycloak-tokens.ts";

const CALLBACK_PATH = "/api/auth/callback/keycloak";
const SCOPE = "openid email";
const MEMBER_READ = "member.read";

function loopbackOrigin(value: string, tls = false): string {
  const url = new URL(value);
  if (url.protocol !== (tls ? "https:" : "http:") || url.hostname !== "127.0.0.1" || !url.port ||
      url.username || url.password || url.pathname !== "/" || url.search || url.hash || url.origin !== value) {
    throw new Error("Fixture origins must be explicit loopback ports");
  }
  return url.origin;
}

function exactSecret(left: string, right: string): boolean {
  const leftBytes = Buffer.from(left);
  const rightBytes = Buffer.from(right);
  return leftBytes.length === rightBytes.length && timingSafeEqual(leftBytes, rightBytes);
}

async function obtainLogin(issuer: string, origin: string, clientSecret: string): Promise<{ tokens: LoginTokens; nonce: string }> {
  const state = randomBytes(32).toString("base64url");
  const nonce = randomBytes(32).toString("base64url");
  const verifier = randomBytes(48).toString("base64url");
  const challenge = createHash("sha256").update(verifier).digest("base64url");
  const redirectUri = origin + CALLBACK_PATH;
  const authUrl = new URL(issuer + "/protocol/openid-connect/auth");
  authUrl.search = new URLSearchParams({
    client_id: CUSTOMER_CLIENT_ID, redirect_uri: redirectUri, response_type: "code",
    scope: SCOPE, prompt: "login", state, nonce, code_challenge: challenge, code_challenge_method: "S256",
  }).toString();

  let complete!: (code: string) => void;
  let reject!: (error: Error) => void;
  const callback = new Promise<string>((resolve, fail) => { complete = resolve; reject = fail; });
  let settled = false;
  const server = createServer((request, response) => {
    const url = new URL(request.url ?? "/", origin);
    response.setHeader("Cache-Control", "no-store");
    if (settled || request.method !== "GET" || url.origin !== origin || url.pathname !== CALLBACK_PATH ||
        request.headers.host !== new URL(origin).host) {
      response.writeHead(404).end();
      return;
    }
    settled = true;
    const code = url.searchParams.get("code");
    const returnedState = url.searchParams.get("state");
    const responseIssuer = url.searchParams.get("iss");
    if (!code || !returnedState || url.searchParams.getAll("code").length !== 1 ||
        url.searchParams.getAll("state").length !== 1 || url.searchParams.getAll("iss").length > 1 ||
        !exactSecret(returnedState, state) || url.searchParams.has("error") ||
        (responseIssuer !== null && responseIssuer !== issuer)) {
      response.writeHead(400).end("Fixture callback rejected");
      reject(new Error("Invalid fixture authorization callback"));
      return;
    }
    response.writeHead(200, { "Content-Type": "text/plain; charset=utf-8" }).end("Fixture authorization received");
    complete(code);
  });
  const timeout = setTimeout(() => {
    if (!settled) { settled = true; reject(new Error("Fixture authorization timed out")); }
  }, 180_000);
  let code: string;
  try {
    await new Promise<void>((resolve, fail) => {
      server.once("error", fail);
      server.listen(Number(new URL(origin).port), "127.0.0.1", resolve);
    });
    // This URL contains only a synthetic code-flow request, never credentials or tokens.
    console.log("Open in the isolated fixture browser:", authUrl.href);
    code = await callback;
  } finally {
    clearTimeout(timeout);
    server.close();
  }

  const body = new URLSearchParams({
    grant_type: "authorization_code", client_id: CUSTOMER_CLIENT_ID, client_secret: clientSecret,
    redirect_uri: redirectUri, code, code_verifier: verifier,
  }).toString();
  const response = await localRequest(issuer + "/protocol/openid-connect/token", "POST", {
    "Content-Type": "application/x-www-form-urlencoded",
    "Content-Length": String(Buffer.byteLength(body)),
  }, body);
  if (response.status !== 200) throw new Error("Fixture token exchange failed");
  const tokens = JSON.parse(response.body) as LoginTokens;
  return { tokens, nonce };
}

// Explicit direct loopback agent: no environment-configured global HTTP proxy or automatic redirects
// may receive the fixture's client secret, code or bearer token.
async function localRequest(address: string, method: string, headers: Record<string, string>,
    body?: string): Promise<{ status: number; body: string; contentType: string; challenge: string }> {
  const url = new URL(address);
  const tls = url.protocol === "https:";
  loopbackOrigin(url.origin, tls);
  if (url.username || url.password || url.hash) throw new Error("Invalid fixture endpoint");
  const caPath = process.env.MEMBER_READ_FIXTURE_CA;
  if (tls && !caPath) throw new Error("Fixture CA is required");
  const agent = tls ? new HttpsAgent({ ca: readFileSync(caPath ?? ""), rejectUnauthorized: true, keepAlive: false }) : new Agent({ keepAlive: false });
  try {
    return await new Promise((resolve, reject) => {
      const request = (tls ? httpsRequest : httpRequest)(url, { method, headers, agent }, (response: IncomingMessage) => {
        let size = 0;
        const chunks: Buffer[] = [];
        response.on("data", (chunk: Buffer) => {
          size += chunk.length;
          if (size > 256 * 1024) {
            response.destroy(new Error("Fixture response too large"));
            return;
          }
          chunks.push(chunk);
        });
        response.on("error", reject);
        response.on("end", () => {
          if (response.statusCode === undefined) {
            reject(new Error("Missing fixture response status"));
            return;
          }
          resolve({ status: response.statusCode, body: Buffer.concat(chunks).toString("utf8"),
            contentType: response.headers["content-type"] ?? "", challenge: response.headers["www-authenticate"] ?? "" });
        });
      });
      request.setTimeout(5_000, () => request.destroy(new Error("Fixture endpoint timeout")));
      request.on("error", reject);
      request.end(body);
    });
  } finally {
    agent.destroy();
  }
}

async function userInfo(issuer: string, token: string) {
  return localRequest(issuer + "/protocol/openid-connect/userinfo", "GET",
    { Authorization: "Bearer " + token, Accept: "application/json" });
}

async function memberLookup(origin: string, id: string, token: string): Promise<{
    status: number; data: unknown; contentType: string; challenge: string;
}> {
  const response = await localRequest(origin + "/members/" + id, "GET",
    { ...(token ? { Authorization: "Bearer " + token } : {}), Accept: "application/json, application/problem+json" });
  let data: unknown;
  try { data = JSON.parse(response.body); } catch { data = null; }
  return { status: response.status, data, contentType: response.contentType, challenge: response.challenge };
}

function containsMemberData(value: unknown): boolean {
  if (!value || typeof value !== "object") return false;
  const data = value;
  return ["memberId", "memberCode", "profile", "consent", "verifiedEmail"].some(field => field in data);
}

function assertProblem(response: { status: number; data: unknown; contentType: string; challenge: string },
    status: number, code: string) {
  const value = response.data;
  if (response.status !== status || !response.contentType.startsWith("application/problem+json") ||
      !value || typeof value !== "object" || containsMemberData(value) ||
      Object.keys(value).sort().join(",") !== "code,correlationId,detail,instance,status,title,type") {
    throw new Error("Unexpected safe Problem Details envelope");
  }
  const body = value as Record<string, unknown>;
  const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
  const expected = new Map<number, [string, string]>([
    [401, ["Unauthorized", "Authentication is required."]],
    [403, ["Forbidden", "The requested operation is not permitted."]],
    [404, ["Not Found", "The requested resource is not available."]],
    [422, ["Unprocessable Content", "The request contains invalid input."]],
    [503, ["Service Unavailable", "A required service is unavailable."]],
  ]);
  const description = expected.get(status);
  if (!description || body.title !== description[0] || body.detail !== description[1] ||
      body.type !== "about:blank" || body.status !== status || body.code !== code ||
      typeof body.title !== "string" || !body.title || typeof body.detail !== "string" || !body.detail ||
      typeof body.instance !== "string" || !body.instance.startsWith("urn:uuid:") ||
      !uuid.test(body.instance.slice(9)) || typeof body.correlationId !== "string" ||
      !uuid.test(body.correlationId) || body.instance.slice(9) === body.correlationId ||
      (status === 401 && response.challenge !== "Bearer")) {
    throw new Error("Unexpected safe Problem Details fields");
  }
}

async function main() {
  const [issuerArgument, callbackArgument, memberArgument, memberId, mode] = process.argv.slice(2);
  if (!issuerArgument || !callbackArgument || !memberArgument || !memberId ||
      !["logout", "disabled", "missing-scope", "unavailable"].includes(mode) ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(memberId)) {
    throw new Error("Fixture arguments: issuer callback-origin member-origin member-id logout|disabled|missing-scope|unavailable");
  }
  const issuerUrl = new URL(issuerArgument);
  const issuerOrigin = loopbackOrigin(issuerUrl.origin, true);
  if (issuerArgument !== issuerOrigin + "/realms/customer") throw new Error("Fixture issuer must be customer Realm");
  const origin = loopbackOrigin(callbackArgument);
  const memberOrigin = loopbackOrigin(memberArgument);
  const clientSecret = process.env.STOREFRONT_KEYCLOAK_CLIENT_SECRET;
  if (!clientSecret || !process.env.MEMBER_READ_FIXTURE_CA ||
      process.env.NODE_EXTRA_CA_CERTS !== process.env.MEMBER_READ_FIXTURE_CA ||
      process.env.NODE_TLS_REJECT_UNAUTHORIZED === "0" || process.env.NODE_USE_ENV_PROXY === "1") {
    throw new Error("Private fixture client secret and explicit TLS CA are required");
  }
  const { tokens, nonce } = await obtainLogin(issuerArgument, origin, clientSecret);

  // Production #190 verifies real signed access and ID tokens against the configured IdP.
  const verifier = new KeycloakTokens(issuerArgument);
  const login = await verifier.verifyLogin(tokens);
  if (!tokens.id_token || decodeJwt(tokens.id_token).nonce !== nonce) throw new Error("Fixture nonce mismatch");
  const accessToken = login.tokens.accessToken;
  const claims = decodeJwt(accessToken);
  const audience = Array.isArray(claims.aud) ? claims.aud : [claims.aud];
  const scopes = typeof claims.scope === "string" ? new Set(claims.scope.split(" ")) : new Set<string>();
  const expectedScopes = new Set(mode === "missing-scope" ? ["openid", "email"] : ["openid", "email", MEMBER_READ]);
  if (claims.azp !== CUSTOMER_CLIENT_ID || audience.length !== 1 || audience[0] !== MEMBER_API_AUDIENCE ||
      scopes.size !== expectedScopes.size || [...expectedScopes].some(scope => !scopes.has(scope))) {
    throw new Error("Unexpected real fixture token audience/client/scopes");
  }
  const initial = await userInfo(issuerArgument, accessToken);
  if (initial.status !== 200) throw new Error("Active fixture UserInfo did not succeed");
  const profile: unknown = JSON.parse(initial.body);
  if (!profile || typeof profile !== "object" || !("sub" in profile) || profile.sub !== login.identity.subject ||
      !("email_verified" in profile) || profile.email_verified !== true) {
    throw new Error("Fixture UserInfo did not confirm the signed customer");
  }
  const before = await memberLookup(memberOrigin, memberId, accessToken);
  assertProblem(await memberLookup(memberOrigin, memberId, ""), 401, "UNAUTHORIZED");
  const tampered = accessToken.slice(0, accessToken.lastIndexOf(".") + 1) + "AA";
  assertProblem(await memberLookup(memberOrigin, memberId, tampered), 401, "UNAUTHORIZED");
  if (mode === "missing-scope") {
    assertProblem(before, 403, "FORBIDDEN");
    console.log("PASS: real signed storefront token without member.read rejected");
    return;
  }
  if (before.status !== 200 || !before.data || typeof before.data !== "object" ||
      !("memberId" in before.data) || before.data.memberId !== memberId) {
    throw new Error("Seeded own member fixture lookup did not succeed");
  }
  assertProblem(await memberLookup(memberOrigin, randomUUID(), accessToken), 404, "NOT_FOUND");
  assertProblem(await memberLookup(memberOrigin, "1-1-1-1-1", accessToken), 422, "INVALID_INPUT");
  console.log("PASS: real signed storefront token has expected scope/audience, own lookup succeeds and negative HTTP contract checks pass");

  const readline = createInterface({ input: process.stdin, output: process.stdout });
  try {
    const confirmation = await readline.question(
      mode === "unavailable"
        ? "Stop only the verified owned disposable Keycloak process. Type done: "
        : mode === "logout"
        ? "In the verified disposable Keycloak admin, revoke this fixture user's sessions. Type done: "
        : "In the verified disposable Keycloak admin, disable this fixture user. Type done: ",
      { signal: AbortSignal.timeout(120_000) },
    );
    if (confirmation.trim() !== "done") throw new Error("Fixture action not confirmed");
  } finally {
    readline.close();
  }
  // A still-unexpired token is required to distinguish current-state rejection from JWT expiry.
  if (typeof claims.exp !== "number" || claims.exp * 1000 <= Date.now() + 5_000) {
    throw new Error("Fixture token expired; repeat the real login rather than counting expiry as revocation proof");
  }
  if (mode === "unavailable") {
    let unavailable = false;
    try { await userInfo(issuerArgument, accessToken); } catch { unavailable = true; }
    if (!unavailable) throw new Error("Fixture IdP still reachable");
    assertProblem(await memberLookup(memberOrigin, memberId, accessToken), 503, "DEPENDENCY_UNAVAILABLE");
    if (claims.exp * 1000 <= Date.now()) throw new Error("Fixture token expired");
    console.log("PASS: still-unexpired token receives safe 503 when owned fixture IdP is stopped");
    return;
  }
  const revoked = await userInfo(issuerArgument, accessToken);
  const after = await memberLookup(memberOrigin, memberId, accessToken);
  if (![401, 403].includes(revoked.status) || after.status !== 403 || containsMemberData(after.data) ||
      claims.exp * 1000 <= Date.now()) {
    throw new Error("Still-unexpired fixture token was not rejected after IdP action");
  }
  assertProblem(after, 403, "FORBIDDEN");
  console.log("PASS: real UserInfo and own member API reject the same still-unexpired token after IdP action");
}

main().catch(() => {
  // Never report exception contents: library errors can contain tokens, codes or response PII.
  console.error("Real Keycloak fixture probe failed; verify local setup, claims and currentness without logging credentials");
  process.exitCode = 1;
});
