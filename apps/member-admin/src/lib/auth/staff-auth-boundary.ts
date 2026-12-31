import "server-only";
import { MEMBER_ADMIN_CLIENT_ID, STAFF_MFA_ACR, staffIssuer } from "./keycloak/staff-issuer.ts";

export function staffAuthOrigin(value: string): string {
  const url = new URL(value);
  const local = ["localhost", "127.0.0.1"].includes(url.hostname);
  if ((url.protocol !== "https:" && !(local && url.protocol === "http:")) ||
      url.username || url.password || url.search || url.hash || url.pathname !== "/" || url.origin !== value) {
    throw new Error("Invalid member-admin authentication origin");
  }
  return url.origin;
}

export function staffCookiePolicy(origin: string) {
  const secure = staffAuthOrigin(origin).startsWith("https:");
  const prefix = secure ? "__Host-member-admin" : "member-admin";
  const cookie = (suffix: string) => ({
    name: prefix + "." + suffix,
    options: { httpOnly: true, sameSite: "lax" as const, path: "/", secure },
  });
  return {
    sessionToken: cookie("session-token"),
    callbackUrl: cookie("callback-url"),
    csrfToken: cookie("csrf-token"),
    pkceCodeVerifier: cookie("pkce.code-verifier"),
    state: cookie("state"),
    nonce: cookie("nonce"),
  };
}

export function staffOidcPolicy(issuer: string, origin: string) {
  return {
    issuer: staffIssuer(issuer),
    clientId: MEMBER_ADMIN_CLIENT_ID,
    redirectUri: staffAuthOrigin(origin) + "/api/auth/callback/keycloak",
    checks: ["pkce", "state", "nonce"] as const,
    authorization: { scope: "openid", acr_values: STAFF_MFA_ACR, prompt: "login" },
  };
}

export function staffLogoutLocation(issuer: string, origin: string): string {
  const target = new URL(staffIssuer(issuer) + "/protocol/openid-connect/logout");
  target.searchParams.set("client_id", MEMBER_ADMIN_CLIENT_ID);
  target.searchParams.set("post_logout_redirect_uri", staffAuthOrigin(origin) + "/");
  return target.href;
}
