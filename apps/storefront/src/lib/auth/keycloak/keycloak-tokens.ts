import "server-only";
import { createRemoteJWKSet, decodeJwt, jwtVerify, type JWTPayload, type JWTVerifyGetKey } from "jose";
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

function checkIssuedAt(token: JWTPayload): asserts token is JWTPayload & { iat: number; exp: number } {
  const { iat, exp } = token;
  if (typeof iat !== "number" || !Number.isSafeInteger(iat) || iat <= 0 ||
      typeof exp !== "number" || iat >= exp || iat * 1000 > Date.now() + 5_000) {
    throw new Error("Invalid token issue time");
  }
}

function checkAccessAudience(audience: JWTPayload["aud"]): void {
  if (audience !== MEMBER_API_AUDIENCE &&
      !(Array.isArray(audience) && audience.length === 1 && audience[0] === MEMBER_API_AUDIENCE)) {
    throw new Error("Invalid customer access token audience");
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
    const [verifiedIdToken, verifiedAccessToken] = await Promise.all([
      jwtVerify(account.id_token, this.#keys, { ...common, audience: CUSTOMER_CLIENT_ID }),
      jwtVerify(account.access_token, this.#keys, { ...common, audience: MEMBER_API_AUDIENCE }),
    ]);
    const idTokenPayload = verifiedIdToken.payload;
    const accessTokenPayload = verifiedAccessToken.payload;
    checkIssuedAt(idTokenPayload);
    checkIssuedAt(accessTokenPayload);
    checkAccessAudience(accessTokenPayload.aud);
    scopes(accessTokenPayload.scope);
    if (idTokenPayload.typ !== "ID" || accessTokenPayload.typ !== "Bearer" ||
        idTokenPayload.azp !== CUSTOMER_CLIENT_ID || accessTokenPayload.azp !== CUSTOMER_CLIENT_ID ||
        idTokenPayload.email_verified !== true || typeof idTokenPayload.email !== "string" || !idTokenPayload.email ||
        typeof idTokenPayload.sub !== "string" || !idTokenPayload.sub || idTokenPayload.sub !== accessTokenPayload.sub ||
        typeof idTokenPayload.sid !== "string" || !idTokenPayload.sid || idTokenPayload.sid !== accessTokenPayload.sid ||
        typeof idTokenPayload.auth_time !== "number" || !Number.isSafeInteger(idTokenPayload.auth_time) ||
        idTokenPayload.auth_time <= 0 || idTokenPayload.auth_time > idTokenPayload.iat) {
      throw new Error("Invalid customer login");
    }
    return {
      identity: {
        issuer: this.#issuer,
        subject: idTokenPayload.sub,
        sid: idTokenPayload.sid,
        authenticatedAt: idTokenPayload.auth_time,
        issuedAt: idTokenPayload.iat
      },
      tokens: { accessToken: account.access_token, refreshToken: account.refresh_token, idToken: account.id_token },
      accessExpiry: new Date(accessTokenPayload.exp * 1_000),
    };
  }

  async verifyRefresh(account: LoginTokens, claim: RefreshClaim): Promise<{ tokens: Tokens; accessExpiry: Date }> {
    if (claim.identity.issuer !== this.#issuer || !account.access_token || !account.refresh_token ||
        account.refresh_token === claim.tokens.refreshToken) {
      throw new Error("Invalid customer refresh");
    }
    const common = { issuer: this.#issuer, algorithms: ["RS256"], requiredClaims: ["iss", "sub", "aud", "exp", "iat"] };
    const { payload: accessTokenPayload } = await jwtVerify(account.access_token, this.#keys, {
      ...common, audience: MEMBER_API_AUDIENCE
    });
    checkIssuedAt(accessTokenPayload);
    checkAccessAudience(accessTokenPayload.aud);
    const previousAccessTokenPayload = decodeJwt(claim.tokens.accessToken);
    const previousScopes = scopes(previousAccessTokenPayload.scope);
    const refreshedScopes = scopes(accessTokenPayload.scope);
    const priorAudiences = new Set(Array.isArray(previousAccessTokenPayload.aud)
      ? previousAccessTokenPayload.aud : [previousAccessTokenPayload.aud]);
    const refreshedAudiences = Array.isArray(accessTokenPayload.aud) ? accessTokenPayload.aud : [accessTokenPayload.aud];
    if (refreshedAudiences.some(audience => !priorAudiences.has(audience)) ||
        [...refreshedScopes].some(scope => !previousScopes.has(scope)) ||
        accessTokenPayload.typ !== "Bearer" || accessTokenPayload.azp !== CUSTOMER_CLIENT_ID ||
        accessTokenPayload.sub !== claim.identity.subject || accessTokenPayload.sid !== claim.identity.sid ||
        accessTokenPayload.exp * 1000 <= Date.now() + 30_000) {
      throw new Error("Invalid customer refresh");
    }
    if (account.id_token) {
      const { payload: idTokenPayload } = await jwtVerify(account.id_token, this.#keys, { ...common, audience: CUSTOMER_CLIENT_ID });
      checkIssuedAt(idTokenPayload);
      if (idTokenPayload.typ !== "ID" || idTokenPayload.azp !== CUSTOMER_CLIENT_ID ||
          idTokenPayload.sub !== claim.identity.subject ||
          idTokenPayload.sid !== claim.identity.sid || idTokenPayload.email_verified !== true) {
        throw new Error("Invalid refreshed identity");
      }
    }
    return {
      tokens: { accessToken: account.access_token, refreshToken: account.refresh_token,
        ...(account.id_token ? { idToken: account.id_token } : {}) },
      accessExpiry: new Date(accessTokenPayload.exp * 1000),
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
