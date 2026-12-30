import "server-only";
import { backchannelLogout as handleBackchannelLogout } from "./keycloak/backchannel-logout.ts";
import { customerLogout as handleCustomerLogout } from "./authjs/customer-logout.ts";
import NextAuth from "next-auth";
import { authOrigin, createAuthConfig } from "./authjs/auth-config.ts";
import { customerIssuer, KeycloakTokens } from "./keycloak/keycloak-tokens.ts";
import { PostgresSessionDatabase } from "./postgres-session-database.ts";
import { SessionStore } from "./session/session-store.ts";
import { TokenVault } from "./session/token-vault.ts";
import { SessionAccess } from "./session/session-access.ts";
import { KeycloakRefresh } from "./keycloak/keycloak-refresh.ts";
import { sessionReference } from "./authjs/session-cookie.ts";

function required(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error("Missing authentication configuration");
  return value;
}

let runtime: { configuration: ReturnType<typeof createAuthConfig>; store: SessionStore; verifier: KeycloakTokens;
  access: SessionAccess; origin: string; issuer: string; cookieSecret: string } | undefined;

function loadCustomerAuth() {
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
  const access = new SessionAccess(store, new KeycloakRefresh(issuer, clientSecret, verifier));
  runtime = { configuration: createAuthConfig({ origin, issuer, clientSecret, cookieSecret }, store, verifier, access),
    store, verifier, access, origin, issuer, cookieSecret };
  return runtime;
}

// Server-only BFF helper. A returned access token is not by itself business
// authorization; callers still need the live IdP/API authorization contract.
export async function customerAccessToken(request: Request): Promise<string | null> {
  const { access, origin, cookieSecret } = loadCustomerAuth();
  const reference = await sessionReference(request, origin, cookieSecret);
  return reference ? access.get(reference) : null;
}

// Lazy initialization: the existing anonymous storefront can still build and
// run without the authentication DB or secrets. Auth routes cannot.
export const { handlers } = NextAuth(() => loadCustomerAuth().configuration);

export async function customerLogout(request: Request): Promise<Response> {
  const { store, origin, issuer, cookieSecret } = loadCustomerAuth();
  return handleCustomerLogout(request, { origin, issuer, cookieSecret }, store);
}

export async function backchannelLogout(request: Request): Promise<Response> {
  const { store, verifier } = loadCustomerAuth();
  return handleBackchannelLogout(request, verifier, store);
}
