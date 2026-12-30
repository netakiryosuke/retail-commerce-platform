import "server-only";
import { CUSTOMER_CLIENT_ID, customerIssuer, KeycloakTokens } from "./keycloak-tokens.ts";
import type { RefreshClaim } from "../session/session-store.ts";
import type { RefreshProvider, RefreshResult } from "../session/session-access.ts";

function formEncode(value: string): string {
  return new URLSearchParams({ v: value }).toString().slice(2);
}

export class KeycloakRefresh implements RefreshProvider {
  readonly #endpoint: string;
  readonly #authorization: string;
  readonly #verifier: KeycloakTokens;
  readonly #fetch: typeof fetch;

  constructor(issuer: string, clientSecret: string, verifier: KeycloakTokens, fetcher: typeof fetch = fetch) {
    this.#endpoint = customerIssuer(issuer) + "/protocol/openid-connect/token";
    this.#authorization = "Basic " + Buffer.from(
      formEncode(CUSTOMER_CLIENT_ID) + ":" + formEncode(clientSecret), "utf8").toString("base64");
    this.#verifier = verifier;
    this.#fetch = fetcher;
  }

  async refresh(claim: RefreshClaim): Promise<RefreshResult> {
    // Exactly one outbound request. Never follow redirects or retry the token.
    const response = await this.#fetch(this.#endpoint, {
      method: "POST",
      headers: { Authorization: this.#authorization },
      body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: claim.tokens.refreshToken }),
      redirect: "error",
      cache: "no-store",
      signal: AbortSignal.timeout(5_000),
    });
    if (!response.ok) throw new Error("Customer refresh rejected");
    const value: unknown = await response.json();
    if (!value || typeof value !== "object" ||
        !("token_type" in value) || typeof value.token_type !== "string" || value.token_type.toLowerCase() !== "bearer" ||
        !("access_token" in value) || typeof value.access_token !== "string" ||
        !("refresh_token" in value) || typeof value.refresh_token !== "string" ||
        ("id_token" in value && typeof value.id_token !== "string")) {
      throw new Error("Invalid refresh response");
    }
    return this.#verifier.verifyRefresh({
      access_token: value.access_token, refresh_token: value.refresh_token,
      id_token: "id_token" in value && typeof value.id_token === "string" ? value.id_token : undefined,
    }, claim);
  }
}
