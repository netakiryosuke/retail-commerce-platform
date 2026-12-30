import "server-only";
import { createRemoteJWKSet, decodeJwt, jwtVerify, type JWTPayload, type JWTVerifyGetKey } from "jose";
import type { Tokens } from "../session/token-vault.ts";
import type { RefreshClaim } from "../session/session-store.ts";

export const CUSTOMER_CLIENT_ID = "storefront";
export const MEMBER_API_AUDIENCE = "member-api";

export function customerIssuer(value: string): string {
  const url = new URL(value);
  const local = ["localhost", "127.0.0.1"].includes(url.hostname);
  if ((url.protocol !== "https:" && !(local && url.protocol === "http:")) ||
      url.username || url.password || url.search || url.hash ||
      url.pathname !== "/realms/customer" || url.href !== value) {
    throw new Error("Invalid customer issuer configuration");
  }
  return value;
}

function checkIssuedAt(token: JWTPayload): asserts token is JWTPayload & { iat: number; exp: number } {
  const { iat, exp } = token;
  if (typeof iat !== "number" || !Number.isSafeInteger(iat) || iat <= 0 ||
      typeof exp !== "number" || iat >= exp || iat * 1000 > Date.now() + 5_000) {
    throw new Error("Invalid token issue time");
  }
}

function scopes(value: unknown): Set<string> {
  if (typeof value !== "string") throw new Error("Invalid customer token scope");
  const result = new Set(value.split(/\s+/).filter(Boolean));
  if (!result.has("openid") || !result.has("email")) throw new Error("Invalid customer token scope");
  return result;
}

export interface LoginTokens {
  access_token?: string;
  refresh_token?: string;
  id_token?: string;
}

export type VerifiedLogin = Readonly<{
  identity: { issuer: string; subject: string; sid: string; authenticatedAt: number; issuedAt: number };
  tokens: Tokens;
  accessExpiry: Date;
}>;

export class KeycloakTokens {
  readonly #issuer: string;
  readonly #keys: JWTVerifyGetKey;

  constructor(issuer: string, keys?: JWTVerifyGetKey) {
    this.#issuer = customerIssuer(issuer);
    this.#keys = keys ?? createRemoteJWKSet(
      new URL(this.#issuer + "/protocol/openid-connect/certs"),
      { timeoutDuration: 3_000, cooldownDuration: 5_000 },
    );
  }

  async verifyLogin(account: LoginTokens): Promise<VerifiedLogin> {
    if (!account.id_token || !account.access_token || !account.refresh_token) {
      throw new Error("Missing login tokens");
    }
    const common = { issuer: this.#issuer, algorithms: ["RS256"], requiredClaims: ["iss", "sub", "aud", "exp", "iat"] };
    const [id, access] = await Promise.all([
      jwtVerify(account.id_token, this.#keys, { ...common, audience: CUSTOMER_CLIENT_ID }),
      jwtVerify(account.access_token, this.#keys, { ...common, audience: MEMBER_API_AUDIENCE }),
    ]);
    const i = id.payload;
    const a = access.payload;
    checkIssuedAt(i);
    checkIssuedAt(a);
    scopes(a.scope);
    if (i.typ !== "ID" || a.typ !== "Bearer" ||
        i.azp !== CUSTOMER_CLIENT_ID || a.azp !== CUSTOMER_CLIENT_ID ||
        i.email_verified !== true || typeof i.email !== "string" || !i.email ||
        typeof i.sub !== "string" || !i.sub || i.sub !== a.sub ||
        typeof i.sid !== "string" || !i.sid || i.sid !== a.sid ||
        typeof i.auth_time !== "number" || !Number.isSafeInteger(i.auth_time) ||
        i.auth_time <= 0 || i.auth_time > i.iat) {
      throw new Error("Invalid customer login");
    }
    return {
      identity: { issuer: this.#issuer, subject: i.sub, sid: i.sid, authenticatedAt: i.auth_time, issuedAt: i.iat },
      tokens: { accessToken: account.access_token, refreshToken: account.refresh_token, idToken: account.id_token },
      accessExpiry: new Date(a.exp * 1_000),
    };
  }

  async verifyRefresh(account: LoginTokens, claim: RefreshClaim): Promise<{ tokens: Tokens; accessExpiry: Date }> {
    if (claim.identity.issuer !== this.#issuer || !account.access_token || !account.refresh_token ||
        account.refresh_token === claim.tokens.refreshToken) {
      throw new Error("Invalid customer refresh");
    }
    const common = { issuer: this.#issuer, algorithms: ["RS256"], requiredClaims: ["iss", "sub", "aud", "exp", "iat"] };
    const { payload: access } = await jwtVerify(account.access_token, this.#keys, { ...common, audience: MEMBER_API_AUDIENCE });
    checkIssuedAt(access);
    // 期限切れの旧トークンは権限拡大の検出にだけ使い、認可には使わない。
    const previous = decodeJwt(claim.tokens.accessToken);
    const previousScopes = scopes(previous.scope);
    const refreshedScopes = scopes(access.scope);
    const priorAudiences = new Set(Array.isArray(previous.aud) ? previous.aud : [previous.aud]);
    const refreshedAudiences = Array.isArray(access.aud) ? access.aud : [access.aud];
    if (refreshedAudiences.some(audience => !priorAudiences.has(audience)) ||
        [...refreshedScopes].some(scope => !previousScopes.has(scope)) ||
        access.typ !== "Bearer" || access.azp !== CUSTOMER_CLIENT_ID ||
        access.sub !== claim.identity.subject || access.sid !== claim.identity.sid ||
        access.exp * 1000 <= Date.now() + 30_000) {
      throw new Error("Invalid customer refresh");
    }
    if (account.id_token) {
      const { payload: id } = await jwtVerify(account.id_token, this.#keys, { ...common, audience: CUSTOMER_CLIENT_ID });
      checkIssuedAt(id);
      if (id.typ !== "ID" || id.azp !== CUSTOMER_CLIENT_ID || id.sub !== claim.identity.subject ||
          id.sid !== claim.identity.sid || id.email_verified !== true) {
        throw new Error("Invalid refreshed identity");
      }
    }
    return {
      tokens: { accessToken: account.access_token, refreshToken: account.refresh_token,
        ...(account.id_token ? { idToken: account.id_token } : {}) },
      accessExpiry: new Date(access.exp * 1000),
    };
  }
}
