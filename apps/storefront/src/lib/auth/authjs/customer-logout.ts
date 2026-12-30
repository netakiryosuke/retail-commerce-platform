import "server-only";
import { SessionStore } from "../session/session-store.ts";
import { clearSessionCookie, sessionReference } from "./session-cookie.ts";
import { CUSTOMER_CLIENT_ID, customerIssuer } from "../keycloak/keycloak-tokens.ts";

type Configuration = Readonly<{ origin: string; issuer: string; cookieSecret: string }>;

const deny = (status: number) => new Response(null, { status, headers: { "Cache-Control": "no-store" } });

export async function customerLogout(request: Request, configuration: Configuration, store: SessionStore): Promise<Response> {
  if (request.method !== "POST") return deny(405);
  // Strict Origin verification, not a user-controlled Host or redirect value.
  // No GET or cross-origin form is permitted to mutate the session.
  if (request.headers.get("origin") !== configuration.origin) return deny(403);
  const reference = await sessionReference(request, configuration.origin, configuration.cookieSecret);
  if (!reference) return deny(401);
  try {
    await store.revoke(reference);
    // Local revocation committed. Continue to the fixed IdP endpoint for SSO
    // logout; no access/refresh/ID token or user-selected URL enters Location.
    const target = new URL(customerIssuer(configuration.issuer) + "/protocol/openid-connect/logout");
    target.searchParams.set("client_id", CUSTOMER_CLIENT_ID);
    target.searchParams.set("post_logout_redirect_uri", configuration.origin + "/");
    return new Response(null, { status: 303, headers: {
      Location: target.href, "Set-Cookie": clearSessionCookie(configuration.origin), "Cache-Control": "no-store",
    } });
  } catch {
    // A store failure is not successful logout. Preserve the cookie for retry.
    return deny(503);
  }
}
