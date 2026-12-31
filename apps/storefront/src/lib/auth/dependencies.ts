import "server-only";
import { KeycloakTokens } from "./keycloak/keycloak-tokens.ts";
import { PostgresSessionDatabase } from "./postgres-session-database.ts";
import { SessionStore } from "./session/session-store.ts";
import { TokenVault } from "./session/token-vault.ts";

function createDependencies() {
  const issuer = process.env.STOREFRONT_KEYCLOAK_ISSUER;
  const connectionString = process.env.STOREFRONT_AUTH_DATABASE_URL;
  const key = process.env.STOREFRONT_AUTH_TOKEN_KEY;
  if (!issuer || !connectionString || !key || !/^[A-Za-z0-9_-]{43}$/.test(key)) {
    throw new Error("Invalid session configuration");
  }
  const verifier = new KeycloakTokens(issuer);
  const vault = new TokenVault("v1", new Map([["v1", Buffer.from(key, "base64url")]]));
  const database = new PostgresSessionDatabase({ connectionString });
  return { verifier, store: new SessionStore(database, vault) };
}

let dependencies: ReturnType<typeof createDependencies> | undefined;

export function dependenciesForSession() {
  return dependencies ??= createDependencies();
}
