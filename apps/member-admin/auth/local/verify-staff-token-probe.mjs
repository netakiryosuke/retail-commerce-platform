import assert from "node:assert/strict";
import { Buffer } from "node:buffer";
import { URL } from "node:url";
import process from "node:process";
import { get } from "node:https";
import { createRemoteJWKSet, customFetch, jwtVerify } from "jose";
import { StaffKeycloakTokens } from "../../src/lib/auth/keycloak/staff-tokens.ts";

function pinnedJwksFetch(expected, ca) {
  return async (url, options) => {
    assert.equal(url.toString(), expected.href);
    assert.equal(options.method, "GET");
    return await new Promise((resolve, reject) => {
      const request = get(expected, {
        ca,
        rejectUnauthorized: true,
        headers: Object.fromEntries(options.headers),
        signal: options.signal,
      }, (response) => {
        if (response.statusCode !== 200) {
          response.destroy();
          reject(new Error("JWKS response rejected"));
          return;
        }
        const chunks = [];
        let size = 0;
        response.on("data", (chunk) => {
          size += chunk.length;
          if (size > 1_000_000) {
            response.destroy(new Error("JWKS response too large"));
            return;
          }
          chunks.push(chunk);
        });
        response.on("error", reject);
        response.on("end", () => resolve(new globalThis.Response(Buffer.concat(chunks), { status: 200 })));
      });
      request.on("error", reject);
    });
  };
}

async function run() {
  let input = "";
  for await (const chunk of process.stdin) input += chunk;
  const { issuer, ca, tokens, nonce, mode, roles, client, audience, refreshed } = JSON.parse(input);
  const parsed = new URL(issuer);
  assert.equal(parsed.hostname, "127.0.0.1");
  assert.equal(parsed.protocol, "https:");
  assert.ok(parsed.port && !parsed.username && !parsed.password && !parsed.search && !parsed.hash);
  assert.equal(parsed.pathname, "/realms/staff");
  assert.equal(typeof ca, "string");
  const jwks = new URL(issuer + "/protocol/openid-connect/certs");
  const keys = createRemoteJWKSet(jwks, { [customFetch]: pinnedJwksFetch(jwks, ca) });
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
