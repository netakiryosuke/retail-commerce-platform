import test from "node:test";
import assert from "node:assert/strict";
import { staffIssuer } from "../src/lib/auth/keycloak/staff-issuer.ts";

test("固定staff RealmのHTTPS issuerだけを許可しローカルのみHTTPを認める", () => {
  assert.equal(staffIssuer("https://identity.example.test/realms/staff"), "https://identity.example.test/realms/staff");
  assert.equal(staffIssuer("http://127.0.0.1:8080/realms/staff"), "http://127.0.0.1:8080/realms/staff");
  for (const issuer of [
    "https://identity.example.test/realms/customer",
    "https://identity.example.test/realms/master",
    "http://identity.example.test/realms/staff",
    "https://identity.example.test/realms/staff/",
    "https://identity.example.test/realms/staff?x=y",
    "https://identity.example.test/realms/staff#fragment",
    "https://user:password@identity.example.test/realms/staff",
  ]) {
    assert.throws(() => staffIssuer(issuer));
  }
});
