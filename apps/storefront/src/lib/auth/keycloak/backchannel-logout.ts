import "server-only";
import { errors } from "jose";
import { KeycloakTokens } from "./keycloak-tokens.ts";
import { InvalidLogoutEvent, SessionStore } from "../session/session-store.ts";

const MAX_FORM_BYTES = 16_384;

function response(status: number): Response {
  return new Response(null, { status, headers: { "Cache-Control": "no-store" } });
}

async function readToken(request: Request): Promise<string> {
  if (request.headers.get("content-type")?.split(";")[0].trim().toLowerCase() !== "application/x-www-form-urlencoded") {
    throw new InvalidLogoutEvent("Invalid logout form");
  }
  const reader = request.body?.getReader();
  if (!reader) throw new InvalidLogoutEvent("Missing logout form");
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let length = 0;
  let body = "";
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      length += value.byteLength;
      if (length > MAX_FORM_BYTES) throw new InvalidLogoutEvent("Logout form too large");
      body += decoder.decode(value, { stream: true });
    }
    body += decoder.decode();
  } catch {
    await reader.cancel().catch(() => {});
    throw new InvalidLogoutEvent("Invalid logout form");
  } finally {
    reader.releaseLock();
  }
  const values = new URLSearchParams(body).getAll("logout_token");
  if (values.length !== 1 || !values[0]) throw new InvalidLogoutEvent("Missing or duplicate logout token");
  return values[0];
}

const INVALID_CODES = new Set([
  "ERR_JWT_EXPIRED", "ERR_JWT_CLAIM_VALIDATION_FAILED", "ERR_JWS_SIGNATURE_VERIFICATION_FAILED",
  "ERR_JWS_INVALID", "ERR_JWT_INVALID", "ERR_JOSE_ALG_NOT_ALLOWED", "ERR_JWKS_NO_MATCHING_KEY",
]);

export async function backchannelLogout(request: Request, verifier: KeycloakTokens, store: SessionStore): Promise<Response> {
  if (request.method !== "POST") return response(405);
  try {
    const token = await readToken(request);
    const event = await verifier.verifyLogout(token);
    await store.revokeIdentity(event);
    return response(200);
  } catch (error) {
    // Never log or return the form, token, claims, SQL parameters or raw errors.
    if (error instanceof InvalidLogoutEvent || (error instanceof errors.JOSEError && INVALID_CODES.has(error.code))) {
      return response(400);
    }
    return response(503);
  }
}
