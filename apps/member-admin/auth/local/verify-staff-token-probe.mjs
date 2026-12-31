import assert from "node:assert/strict";
import process from "node:process";
import { createRemoteJWKSet, jwtVerify } from "jose";
import { StaffKeycloakTokens } from "../../src/lib/auth/keycloak/staff-tokens.ts";

async function run() {
  let input = "";
  for await (const chunk of process.stdin) input += chunk;
  const { issuer, tokens, nonce, mode, roles, client, audience, refreshed } = JSON.parse(input);
  const parsed = new URL(issuer);
  assert.equal(parsed.hostname, "127.0.0.1");
  assert.equal(parsed.protocol, "http:");
  assert.equal(parsed.pathname, "/realms/staff");
  const keys = createRemoteJWKSet(new URL(issuer + "/protocol/openid-connect/certs"));
  const id = (await jwtVerify(tokens.id_token, keys, {
    issuer, audience: client, algorithms: ["RS256"],
  })).payload;
  const access = (await jwtVerify(tokens.access_token, keys, {
    issuer, audience, algorithms: ["RS256"],
  })).payload;
  assert.equal(id.nonce, nonce);
  for (const [claims, expectedAudience, type] of [[id, client, "ID"], [access, audience, "Bearer"]]) {
    assert.deepEqual(Array.isArray(claims.aud) ? claims.aud : [claims.aud], [expectedAudience]);
    assert.equal(claims.azp, client);
    assert.equal(claims.typ, type);
    assert.equal(claims.acr, "2");
    assert.ok(Array.isArray(claims.amr) && claims.amr.includes("pwd") && claims.amr.includes("otp"));
    assert.ok(typeof claims.auth_time === "number" && Number.isSafeInteger(claims.auth_time) && claims.auth_time > 0);
    assert.ok(typeof claims.sub === "string" && claims.sub.length > 0);
    assert.ok(typeof claims.sid === "string" && claims.sid.length > 0);
  }
  assert.equal(id.sub, access.sub);
  assert.equal(id.sid, access.sid);
  assert.equal(id.auth_time, access.auth_time);
  assert.ok(typeof access.scope === "string" && access.scope.split(/\s+/).includes("openid"));
  const rolesClaim = access.resource_access?.["member-admin-api"]?.roles ?? [];
  assert.deepEqual([...rolesClaim].sort(), [...roles].sort());
  const validator = new StaffKeycloakTokens(issuer, keys);
  if (mode === "positive") {
    const verified = await validator.verifyLogin(tokens);
    assert.deepEqual([...verified.roles].sort(), [...roles].sort());
    assert.equal(verified.subject, id.sub);
    assert.equal(verified.sid, id.sid);
    assert.equal(verified.authenticatedAt, id.auth_time);
    if (refreshed !== null) assert.ok(typeof refreshed.access_token === "string");
    const renewed = await validator.verifyAccessToken(refreshed === null ? tokens.access_token : refreshed.access_token);
    assert.equal(renewed.subject, verified.subject);
    assert.equal(renewed.sid, verified.sid);
    assert.equal(renewed.authenticatedAt, verified.authenticatedAt);
    assert.deepEqual([...renewed.roles].sort(), [...roles].sort());
  } else {
    assert.equal(mode, "negative");
    await assert.rejects(() => validator.verifyLogin(tokens));
    await assert.rejects(() => validator.verifyAccessToken(tokens.access_token));
  }
}

try {
  await run();
} catch {
  // Signed tokens and raw claim contents must not appear in diagnostics.
  process.exitCode = 1;
}
