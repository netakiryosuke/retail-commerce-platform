import "server-only";
import { decodeJwt } from "jose";
import { MEMBER_ADMIN_CLIENT_ID, staffIssuer } from "./staff-issuer.ts";
import { StaffKeycloakTokens } from "./staff-tokens.ts";
import type { RefreshClaim } from "../session/session-store.ts";
import type { Tokens } from "../session/token-vault.ts";

function formEncode(value: string): string {
  return new URLSearchParams({ v: value }).toString().slice(2);
}

export type StaffRefreshResult = Readonly<{ tokens: Tokens; accessExpiry: Date }>;

export class StaffKeycloakRefresh {
  readonly #issuer: string;
  readonly #authorization: string;
  readonly #verifier: StaffKeycloakTokens;
  readonly #fetch: typeof fetch;

  constructor(issuer: string, clientSecret: string, verifier: StaffKeycloakTokens, fetcher: typeof fetch = fetch) {
    this.#issuer = staffIssuer(issuer);
    if (!clientSecret) throw new Error("Missing member-admin refresh configuration");
    this.#authorization = "Basic " + Buffer.from(
      formEncode(MEMBER_ADMIN_CLIENT_ID) + ":" + formEncode(clientSecret), "utf8").toString("base64");
    this.#verifier = verifier;
    this.#fetch = fetcher;
  }

  // 呼出側はStoreから取得した更新権を一度だけ使用し、失敗時には旧refreshを再送せずセッションを閉じる。
  async refresh(claim: RefreshClaim): Promise<StaffRefreshResult> {
    try {
      if (claim.identity.issuer !== this.#issuer || !claim.tokens.refreshToken) {
        throw new Error("Invalid member-admin refresh claim");
      }
      // AEADで復元済みの旧accessは期限切れでも認証時刻の比較にのみ使い、認可には使わない。
      const previous = decodeJwt(claim.tokens.accessToken);
      if (previous.iss !== this.#issuer || previous.sub !== claim.identity.subject ||
          previous.sid !== claim.identity.sid || typeof previous.auth_time !== "number" ||
          !Number.isSafeInteger(previous.auth_time) || previous.auth_time <= 0) {
        throw new Error("Invalid stored member-admin identity");
      }
      const response = await this.#fetch(this.#issuer + "/protocol/openid-connect/token", {
        method: "POST",
        headers: { Authorization: this.#authorization },
        body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: claim.tokens.refreshToken }),
        redirect: "error",
        cache: "no-store",
        signal: AbortSignal.timeout(5_000),
      });
      if (!response.ok) throw new Error("Member-admin refresh rejected");
      const value: unknown = await response.json();
      if (!value || typeof value !== "object" || Array.isArray(value) ||
          !("token_type" in value) || typeof value.token_type !== "string" || value.token_type.toLowerCase() !== "bearer" ||
          !("access_token" in value) || typeof value.access_token !== "string" || !value.access_token ||
          !("refresh_token" in value) || typeof value.refresh_token !== "string" || !value.refresh_token ||
          value.refresh_token === claim.tokens.refreshToken ||
          ("id_token" in value && (typeof value.id_token !== "string" || !value.id_token))) {
        throw new Error("Invalid member-admin refresh response");
      }
      const identity = await this.#verifier.verifyAccessToken(value.access_token);
      if (identity.issuer !== this.#issuer || identity.subject !== claim.identity.subject ||
          identity.sid !== claim.identity.sid || identity.authenticatedAt !== previous.auth_time) {
        throw new Error("Invalid refreshed member-admin identity");
      }
      if ("id_token" in value && typeof value.id_token === "string") {
        await this.#verifier.verifyLogin({
          id_token: value.id_token, access_token: value.access_token, refresh_token: value.refresh_token,
        });
      }
      return {
        tokens: {
          accessToken: value.access_token, refreshToken: value.refresh_token,
          ...("id_token" in value && typeof value.id_token === "string" ? { idToken: value.id_token } : {}),
        },
        accessExpiry: identity.accessExpiry,
      };
    } catch {
      throw new Error("Member-admin refresh failed; fresh authentication required");
    }
  }
}
