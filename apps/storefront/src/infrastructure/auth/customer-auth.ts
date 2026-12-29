import "server-only";
import NextAuth from "next-auth";
import { authOrigin, createAuthConfig } from "./auth-config.ts";
import { customerIssuer, KeycloakTokens } from "./keycloak-tokens.ts";
import { PostgresSessionDatabase } from "./postgres-session-database.ts";
import { SessionStore } from "./session-store.ts";
import { TokenVault } from "./token-vault.ts";

function required(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error("Missing authentication configuration");
  return value;
}

let runtime: { configuration: ReturnType<typeof createAuthConfig>; store: SessionStore; verifier: KeycloakTokens } | undefined;

export function loadCustomerAuth() {
  if (runtime) return runtime;
  const origin = authOrigin(required("AUTH_URL"));
  const issuer = customerIssuer(required("STOREFRONT_KEYCLOAK_ISSUER"));
  const clientSecret = required("STOREFRONT_KEYCLOAK_CLIENT_SECRET");
  const cookieSecret = required("AUTH_SECRET");
  const keyText = required("STOREFRONT_AUTH_TOKEN_KEY");
  if (!/^[A-Za-z0-9_-]{43}$/.test(keyText) || cookieSecret.length < 43 || cookieSecret === keyText) {
    throw new Error("Invalid authentication key configuration");
  }
  const key = Buffer.from(keyText, "base64url");
  const database = new PostgresSessionDatabase({
    connectionString: required("STOREFRONT_AUTH_DATABASE_URL"),
  });
  const store = new SessionStore(database, new TokenVault("v1", new Map([["v1", key]])));
  const verifier = new KeycloakTokens(issuer);
  runtime = { configuration: createAuthConfig({ origin, issuer, clientSecret, cookieSecret }, store, verifier), store, verifier };
  return runtime;
}

// Lazy initialization: the existing anonymous storefront can still build and
// run without the authentication DB or secrets. Auth routes cannot.
export const { handlers } = NextAuth(() => loadCustomerAuth().configuration);
