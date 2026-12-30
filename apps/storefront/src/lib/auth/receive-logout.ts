import "server-only";
import { backchannelLogout } from "./keycloak/backchannel-logout.ts";
import { KeycloakTokens } from "./keycloak/keycloak-tokens.ts";
import { PostgresSessionDatabase } from "./postgres-session-database.ts";
import { SessionStore } from "./session/session-store.ts";
import { TokenVault } from "./session/token-vault.ts";

function createDependencies() {
  const issuer = process.env.STOREFRONT_KEYCLOAK_ISSUER;
  const connectionString = process.env.STOREFRONT_AUTH_DATABASE_URL;
  const key = process.env.STOREFRONT_AUTH_TOKEN_KEY;
  if (!issuer || !connectionString || !key || !/^[A-Za-z0-9_-]{43}$/.test(key)) {
    throw new Error("Invalid logout configuration");
  }
  const verifier = new KeycloakTokens(issuer);
  const vault = new TokenVault("v1", new Map([["v1", Buffer.from(key, "base64url")]]));
  const database = new PostgresSessionDatabase({ connectionString });
  return { verifier, store: new SessionStore(database, vault) };
}

// 匿名ページのビルドでは認証設定を要求せず、初回の成功後はDB接続プールと鍵キャッシュを共有する。
let dependencies: ReturnType<typeof createDependencies> | undefined;

export async function receiveLogout(request: Request): Promise<Response> {
  try {
    dependencies ??= createDependencies();
  } catch {
    return new Response(null, { status: 503, headers: { "Cache-Control": "no-store" } });
  }
  return backchannelLogout(request, dependencies.verifier, dependencies.store);
}
