import "server-only";
import { SessionStore } from "../session/session-store.ts";
import { clearSessionCookie, sessionReference } from "./session-cookie.ts";
import { CUSTOMER_CLIENT_ID, customerIssuer } from "../keycloak/keycloak-tokens.ts";

type Configuration = Readonly<{ origin: string; issuer: string; cookieSecret: string }>;

const deny = (status: number) => new Response(null, { status, headers: { "Cache-Control": "no-store" } });

export async function customerLogout(request: Request, configuration: Configuration, store: SessionStore): Promise<Response> {
  if (request.method !== "POST") return deny(405);
  if (request.headers.get("origin") !== configuration.origin) return deny(403);
  const reference = await sessionReference(request, configuration.origin, configuration.cookieSecret);
  if (!reference) return deny(401);
  try {
    await store.revoke(reference);
    const target = new URL(customerIssuer(configuration.issuer) + "/protocol/openid-connect/logout");
    target.searchParams.set("client_id", CUSTOMER_CLIENT_ID);
    target.searchParams.set("post_logout_redirect_uri", configuration.origin + "/");
    return new Response(null, { status: 303, headers: {
      Location: target.href, "Set-Cookie": clearSessionCookie(configuration.origin), "Cache-Control": "no-store",
    } });
  } catch {
    return deny(503);
  }
}
