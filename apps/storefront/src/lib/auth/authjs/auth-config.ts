import "server-only";
import type { NextAuthConfig } from "next-auth";
import Keycloak from "next-auth/providers/keycloak";
import { CUSTOMER_CLIENT_ID, KeycloakTokens } from "../keycloak/keycloak-tokens.ts";
import { SessionStore } from "../session/session-store.ts";
import { SessionAccess } from "../session/session-access.ts";
import { KeycloakRefresh } from "../keycloak/keycloak-refresh.ts";

const ABSOLUTE_SECONDS = 8 * 60 * 60;
const IDLE_SECONDS = 30 * 60;

type Configuration = Readonly<{
  origin: string;
  issuer: string;
  clientSecret: string;
  cookieSecret: string;
}>;

export function authOrigin(value: string): string {
  const url = new URL(value);
  const local = ["localhost", "127.0.0.1"].includes(url.hostname);
  if ((url.protocol !== "https:" && !(local && url.protocol === "http:")) ||
      url.username || url.password || url.search || url.hash || url.pathname !== "/" || url.origin !== value) {
    throw new Error("Invalid storefront authentication origin");
  }
  return url.origin;
}

export function createAuthConfig(configuration: Configuration, store: SessionStore, verifier: KeycloakTokens,
    access = new SessionAccess(store, new KeycloakRefresh(configuration.issuer, configuration.clientSecret, verifier))): NextAuthConfig {
  const origin = authOrigin(configuration.origin);
  const secure = origin.startsWith("https:");
  return {
    basePath: "/api/auth",
    secret: configuration.cookieSecret,
    trustHost: true, // 入口で AUTH_URL を固定する前提。
    useSecureCookies: secure,
    session: { strategy: "jwt", maxAge: ABSOLUTE_SECONDS },
    providers: [Keycloak({
      issuer: configuration.issuer,
      clientId: CUSTOMER_CLIENT_ID,
      clientSecret: configuration.clientSecret,
      checks: ["pkce", "state", "nonce"],
      authorization: { params: { scope: "openid email", prompt: "login" } },
    })],
    callbacks: {
      async jwt({ account, token }) {
        if (account) {
          if (account.provider !== "keycloak") return null;
          const verified = await verifier.verifyLogin(account);
          const reference = await store.create(
            verified.identity, verified.tokens, verified.accessExpiry,
            new Date(Date.now() + ABSOLUTE_SECONDS * 1000), IDLE_SECONDS,
          );
          return { reference };
        }
        if (typeof token.reference !== "string") return null;
        if (!await access.get(token.reference)) return null;
        return { reference: token.reference };
      },
      session({ session }) {
        return { expires: session.expires };
      },
      redirect({ url }) {
        try {
          const target = new URL(url, origin);
          return target.origin === origin && !target.username && !target.password ? target.href : origin;
        } catch {
          return origin;
        }
      },
    },
    // プロバイダーの応答をログに残さない。
    logger: {
      error() { console.error("Storefront authentication failed"); },
      warn() { console.warn("Storefront authentication warning"); },
      debug() {},
    },
  };
}
