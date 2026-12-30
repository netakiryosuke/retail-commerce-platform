import "server-only";
import { createRemoteJWKSet, decodeJwt, jwtVerify, type JWTVerifyGetKey } from "jose";
import type { Tokens } from "../session/token-vault.ts";
import { InvalidLogoutEvent, type RefreshClaim, type VerifiedLogout } from "../session/session-store.ts";

export const LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout";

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

  // Auth.js validates the authorization response, PKCE, state and nonce.
  // Independently validate both token purposes before persisting the session.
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
    scopes(a.scope);
    if (i.typ !== "ID" || a.typ !== "Bearer" ||
        i.azp !== CUSTOMER_CLIENT_ID || a.azp !== CUSTOMER_CLIENT_ID ||
        i.email_verified !== true || typeof i.email !== "string" || !i.email ||
        typeof i.sub !== "string" || !i.sub || i.sub !== a.sub ||
        typeof i.sid !== "string" || !i.sid || i.sid !== a.sid ||
        !Number.isSafeInteger(i.iat) || typeof i.iat !== "number" ||
        typeof i.auth_time !== "number" || !Number.isSafeInteger(i.auth_time) ||
        i.auth_time <= 0 || i.auth_time > i.iat ||
        typeof a.exp !== "number") {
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
    // The old token is the previously verified, encrypted store value. It may
    // now be expired; decode only to compare scope, never authorize with it.
    const previous = decodeJwt(claim.tokens.accessToken);
    const previousScopes = scopes(previous.scope);
    const refreshedScopes = scopes(access.scope);
    const priorAudiences = new Set(Array.isArray(previous.aud) ? previous.aud : [previous.aud]);
    const refreshedAudiences = Array.isArray(access.aud) ? access.aud : [access.aud];
    if (refreshedAudiences.some(audience => !priorAudiences.has(audience)) ||
        [...refreshedScopes].some(scope => !previousScopes.has(scope)) ||
        access.typ !== "Bearer" || access.azp !== CUSTOMER_CLIENT_ID ||
        access.sub !== claim.identity.subject || access.sid !== claim.identity.sid ||
        typeof access.exp !== "number" || access.exp * 1000 <= Date.now() + 30_000 ||
        !Number.isSafeInteger(access.iat) || typeof access.iat !== "number" || access.iat * 1000 > Date.now() + 5_000) {
      throw new Error("Invalid customer refresh");
    }
    if (account.id_token) {
      const { payload: id } = await jwtVerify(account.id_token, this.#keys, { ...common, audience: CUSTOMER_CLIENT_ID });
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

  async verifyLogout(token: string): Promise<VerifiedLogout> {
    const { payload } = await jwtVerify(token, this.#keys, {
      issuer: this.#issuer, audience: CUSTOMER_CLIENT_ID, algorithms: ["RS256"],
      requiredClaims: ["iss", "aud", "iat", "exp", "jti", "events"],
      maxTokenAge: "5m", clockTolerance: 5,
    });
    const { iat, exp, jti, events, sid, sub } = payload;
    const event = events && typeof events === "object" && !Array.isArray(events)
      ? (events as Record<string, unknown>)[LOGOUT_EVENT] : undefined;
    const validIdentity = (value: unknown): value is string => typeof value === "string" && value.length > 0 && value.length <= 1024;
    if (!Number.isSafeInteger(iat) || !Number.isSafeInteger(exp) || typeof iat !== "number" ||
        typeof exp !== "number" || exp <= iat || exp - iat > 300 || !validIdentity(jti) ||
        "nonce" in payload || !event || typeof event !== "object" || Array.isArray(event) ||
        (sid !== undefined && !validIdentity(sid)) || (sub !== undefined && !validIdentity(sub)) ||
        (!validIdentity(sid) && !validIdentity(sub))) {
      throw new InvalidLogoutEvent("Invalid logout claims");
    }
    return { issuer: this.#issuer, jti, issuedAt: iat, expiresAt: exp,
      sid: validIdentity(sid) ? sid : undefined, subject: validIdentity(sub) ? sub : undefined };
  }
}
