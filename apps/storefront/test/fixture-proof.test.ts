import test from "node:test";
import assert from "node:assert/strict";
import { fixtureProof, fixtureConnection } from "./fixture-proof.ts";

const env = { STOREFRONT_AUTH_TEST_ISOLATED: "true", STOREFRONT_AUTH_TEST_SYSTEM_ID: "123456",
  STOREFRONT_AUTH_TEST_DATA_DIRECTORY: "/fixture/data", STOREFRONT_AUTH_TEST_PORT: "15432",
  STOREFRONT_AUTH_TEST_STARTED_AT: "123", STOREFRONT_AUTH_TEST_MARKER: "a".repeat(64) };

test("明示opt-inと全fixture識別情報が揃わない設定を拒否する", () => {
  for (const key of Object.keys(env)) assert.throws(() => fixtureProof({ ...env, [key]: undefined }));
  for (const port of ["5432", "0", "65536", "NaN"]) {
    assert.throws(() => fixtureProof({ ...env, STOREFRONT_AUTH_TEST_PORT: port }));
  }
  assert.throws(() => fixtureProof({ ...env, STOREFRONT_AUTH_TEST_MARKER: "bad" }));
});

test("専用DB/role/loopback/portだけを許可し任意URLや設定を拒否する", () => {
  const proof = fixtureProof(env);
  const valid = "postgres://storefront_auth_app:synthetic@127.0.0.1:15432/storefront_auth";
  const config = fixtureConnection(valid, "storefront_auth_app", proof);
  assert.equal(config.host, "127.0.0.1");
  assert.equal(config.port, 15432);
  assert.equal(config.ssl, false);
  for (const raw of [undefined, valid.replace("127.0.0.1", "example.test"), valid.replace("15432", "15433"),
    valid.replace("storefront_auth_app", "other"), valid.replace("/storefront_auth", "/postgres"),
    valid + "?sslmode=require", valid + "#secret"]) {
    assert.throws(() => fixtureConnection(raw, "storefront_auth_app", proof), /Isolated storefront fixture URL rejected/);
  }
});
