import test from "node:test";
import assert from "node:assert/strict";
import { Client } from "pg";
import { fixtureProof, fixtureConnection, type StorefrontFixtureProof } from "./fixture-proof.ts";

const proof = fixtureProof(process.env);
const app = fixtureConnection(process.env.STOREFRONT_AUTH_TEST_DATABASE_URL, "storefront_auth_app", proof);
const owner = fixtureConnection(process.env.STOREFRONT_AUTH_TEST_ADMIN_DATABASE_URL, "storefront_auth_owner", proof);

async function verified(client: Client, expected: StorefrontFixtureProof) {
  const result = await client.query("SELECT public.storefront_test_fixture_matches($1,$2,$3,$4,$5) AS allowed",
    [expected.systemId, expected.dataDirectory, expected.port, expected.startedAt, expected.marker]);
  return result.rows[0]?.allowed === true;
}

for (const config of [app, owner]) {
  test("専用物理接続の正しいfixtureだけを受理し、誤った識別子は拒否する: " + config.user, async () => {
    const client = new Client(config);
    try {
      await client.connect();
      await client.query("BEGIN READ ONLY");
      assert.equal(await verified(client, proof), true);
      for (const invalid of [
        { ...proof, marker: "0".repeat(64) === proof.marker ? "1".repeat(64) : "0".repeat(64) },
        { ...proof, systemId: proof.systemId + "1" }, { ...proof, port: proof.port === 65535 ? 65534 : proof.port + 1 },
        { ...proof, dataDirectory: proof.dataDirectory + "-other" }, { ...proof, startedAt: proof.startedAt + 1 },
      ]) assert.equal(await verified(client, invalid), false);
      assert.equal((await client.query("SELECT current_database() = 'storefront_auth' AND current_user = $1 AND session_user = $1 AS allowed", 
        [config.user])).rows[0]?.allowed, true);
      await client.query("ROLLBACK");
    } finally { await client.end(); }
  });
}

test("appは所有者でも管理者でもなく、guard行の直接読取や変更ができない", async () => {
  const client = new Client(app);
  try {
    await client.connect();
    assert.equal(await verified(client, proof), true);
    const result = await client.query(`SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls OR rolinherit)
      AND NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member = r.oid)
      AND (SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname=current_database()) = 'storefront_auth_owner'
      AND NOT has_database_privilege(current_user,current_database(),'CREATE,TEMP')
      AND NOT has_schema_privilege(current_user,'public','CREATE')
      AND NOT has_table_privilege(current_user,'public.storefront_test_fixture_guard','SELECT,INSERT,UPDATE,DELETE,TRUNCATE')
      AS allowed FROM pg_roles r WHERE rolname=current_user`);
    assert.equal(result.rows[0]?.allowed, true);
  } finally { await client.end(); }
});
