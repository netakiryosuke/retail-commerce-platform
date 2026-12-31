import test from "node:test";
import assert from "node:assert/strict";
import realm from "../auth/local/staff-realm.json" with { type: "json" };

const memberRoles = ["search", "status", "detail", "delegated-withdraw"];

test("ローカルstaff Realmの専用client・API権限と試験利用者だけを構成する", () => {
  assert.equal(realm.realm, "staff");
  assert.equal(realm.registrationAllowed, false);
  assert.equal(realm.resetPasswordAllowed, false);
  assert.deepEqual(realm.clients.map(client => client.clientId), ["member-admin", "member-admin-api"]);
  const [bff, api] = realm.clients;
  assert.equal(bff.publicClient, false);
  assert.equal(bff.standardFlowEnabled, true);
  assert.equal(api.bearerOnly, true);
  assert.equal(api.standardFlowEnabled, false);
  for (const client of realm.clients) {
    assert.equal(client.fullScopeAllowed, false);
    assert.equal(client.directAccessGrantsEnabled, false);
    assert.equal(client.implicitFlowEnabled, false);
    assert.equal(client.serviceAccountsEnabled, false);
    assert.deepEqual(client.optionalClientScopes, []);
    assert.equal(Object.hasOwn(client, "secret"), false);
  }
  assert.deepEqual(bff.defaultClientScopes, ["basic", "acr"]);
  assert.deepEqual(bff.redirectUris, ["https://localhost:3444/api/auth/callback/keycloak"]);
  assert.equal(bff.attributes?.["post.logout.redirect.uris"], "https://localhost:3444/");
  assert.equal(bff.attributes?.["pkce.code.challenge.method"], "S256");
  assert.deepEqual(realm.roles.client["member-admin-api"].map(role => role.name), memberRoles);
  assert.deepEqual(realm.clientScopeMappings["member-admin-api"], [{ client: "member-admin", roles: memberRoles }]);
  assert.deepEqual(realm.users.map(user => ({
    username: user.username,
    roles: user.clientRoles["member-admin-api"],
  })), [
    { username: "local-member-reader", roles: memberRoles.slice(0, 3) },
    { username: "local-member-withdrawal", roles: memberRoles },
    { username: "local-staff-no-member-role", roles: [] },
  ]);
  for (const user of realm.users) {
    assert.deepEqual(user.requiredActions, ["CONFIGURE_TOTP"]);
    assert.equal(Object.hasOwn(user, "credentials"), false);
  }
});

test("専用認証フローは実パスワードとOTPの必須実行にLoA2とAMR referenceを対応付ける", () => {
  const [bff] = realm.clients;
  const browser = realm.authenticationFlows.find(flow => flow.alias === realm.browserFlow);
  assert.ok(browser);
  assert.equal(bff.authenticationFlowBindingOverrides?.browser, browser.id);
  assert.equal(bff.attributes?.["minimum.acr.value"], "2");
  assert.equal(bff.attributes?.["default.acr.values"], "2");
  assert.deepEqual(JSON.parse(realm.attributes["acr.loa.map"]), { "2": 2 });
  assert.deepEqual(browser.authenticationExecutions, [{
    authenticatorFlow: true, flowAlias: "member-admin LoA2", requirement: "CONDITIONAL",
    priority: 10, userSetupAllowed: false,
  }]);
  const sub = realm.authenticationFlows.find(flow => flow.alias === "member-admin LoA2");
  assert.ok(sub);
  assert.deepEqual(sub.authenticationExecutions, [
    { authenticator: "conditional-level-of-authentication", authenticatorConfig: "member-admin loa2 condition",
      authenticatorFlow: false, requirement: "REQUIRED", priority: 10, userSetupAllowed: false },
    { authenticator: "auth-username-password-form", authenticatorConfig: "member-admin password reference",
      authenticatorFlow: false, requirement: "REQUIRED", priority: 20, userSetupAllowed: false },
    { authenticator: "auth-otp-form", authenticatorConfig: "member-admin otp reference",
      authenticatorFlow: false, requirement: "REQUIRED", priority: 30, userSetupAllowed: false },
  ]);
  assert.deepEqual(realm.authenticatorConfig, [
    { alias: "member-admin loa2 condition", config: { "loa-condition-level": "2", "loa-max-age": "0" } },
    { alias: "member-admin password reference", config: { "default.reference.value": "pwd", "default.reference.maxAge": "300" } },
    { alias: "member-admin otp reference", config: { "default.reference.value": "otp", "default.reference.maxAge": "300" } },
  ]);
});

test("access tokenの専用audienceとrole、成功済み認証方式mapperだけを登録する", () => {
  const [bff] = realm.clients;
  const mappers = bff.protocolMappers;
  assert.ok(mappers);
  assert.deepEqual(mappers.map(mapper => mapper.protocolMapper), [
    "oidc-audience-mapper", "oidc-usermodel-client-role-mapper", "oidc-amr-mapper",
  ]);
  const [audience, roles, methods] = mappers;
  assert.deepEqual(audience.config, {
    "included.custom.audience": "member-admin-api", "access.token.claim": "true", "id.token.claim": "false",
  });
  assert.deepEqual(roles.config, {
    "usermodel.clientRoleMapping.clientId": "member-admin-api", "usermodel.clientRoleMapping.rolePrefix": "",
    "claim.name": "resource_access.member-admin-api.roles", "jsonType.label": "String", "multivalued": "true",
    "access.token.claim": "true", "id.token.claim": "false", "userinfo.token.claim": "false",
  });
  assert.deepEqual(methods.config, { "access.token.claim": "true", "id.token.claim": "true" });
});
