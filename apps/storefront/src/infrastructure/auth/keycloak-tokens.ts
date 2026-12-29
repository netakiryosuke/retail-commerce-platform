import "server-only";
import { createRemoteJWKSet, jwtVerify, type JWTVerifyGetKey } from "jose";
import type { Tokens } from "./token-vault.ts";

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

export interface LoginTokens {
  access_token?: string;
  refresh_token?: string;
  id_token?: string;
}

export type VerifiedLogin = Readonly<{
  identity: { issuer: string; subject: string; sid: string };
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
    if (i.typ !== "ID" || a.typ !== "Bearer" ||
        i.azp !== CUSTOMER_CLIENT_ID || a.azp !== CUSTOMER_CLIENT_ID ||
        i.email_verified !== true || typeof i.email !== "string" || !i.email ||
        typeof i.sub !== "string" || !i.sub || i.sub !== a.sub ||
        typeof i.sid !== "string" || !i.sid || i.sid !== a.sid ||
        typeof a.exp !== "number") {
      throw new Error("Invalid customer login");
    }
    return {
      identity: { issuer: this.#issuer, subject: i.sub, sid: i.sid },
      tokens: { accessToken: account.access_token, refreshToken: account.refresh_token, idToken: account.id_token },
      accessExpiry: new Date(a.exp * 1_000),
    };
  }
}
