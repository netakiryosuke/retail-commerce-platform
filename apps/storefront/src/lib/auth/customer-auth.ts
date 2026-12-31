import "server-only";
import type { NextRequest } from "next/server";
import NextAuth from "next-auth";
import { authOrigin, createAuthConfig } from "./authjs/auth-config.ts";
import { customerLogout } from "./authjs/customer-logout.ts";
import { customerIssuer } from "./keycloak/keycloak-tokens.ts";
import { dependenciesForSession } from "./dependencies.ts";

function required(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error("Missing authentication configuration");
  return value;
}

function configuration() {
  const origin = authOrigin(required("AUTH_URL"));
  const issuer = customerIssuer(required("STOREFRONT_KEYCLOAK_ISSUER"));
  const cookieSecret = required("AUTH_SECRET");
  if (cookieSecret.length < 43 || cookieSecret === process.env.STOREFRONT_AUTH_TOKEN_KEY) {
    throw new Error("Invalid session key");
  }
  return { origin, issuer, cookieSecret };
}

function authHandlers(onStoreError: () => void) {
  const settings = { ...configuration(), clientSecret: required("STOREFRONT_KEYCLOAK_CLIENT_SECRET") };
  const { store, verifier } = dependenciesForSession();
  const auth = createAuthConfig(settings, store, verifier);
  const jwt = auth.callbacks?.jwt;
  if (!jwt) throw new Error("Missing session callback");
  // Auth.js はコールバックの例外を匿名応答に変換する。障害時にCookie削除を返さないよう要求単位で識別する。
  return NextAuth({
    ...auth,
    callbacks: {
      ...auth.callbacks,
      async jwt(parameters) {
        try {
          return await jwt(parameters);
        } catch (error) {
          if (!parameters.account) onStoreError();
          throw error;
        }
      },
    },
  }).handlers;
}

const unavailable = () => new Response(null, { status: 503, headers: { "Cache-Control": "no-store" } });

export async function customerAuthentication(request: NextRequest) {
  const path = request.nextUrl.pathname;
  try {
    // Auth.js 標準の signout はDB失効を保証しないため、許可する操作を限定する。
    if (request.method === "POST" && path === "/api/auth/signout") {
      return await customerLogout(request, configuration(), dependenciesForSession().store);
    }
    const login = request.method === "POST" && path === "/api/auth/signin/keycloak";
    if (login && (request.nextUrl.search || request.headers.get("origin") !== configuration().origin)) {
      return new Response(null, { status: 403 });
    }
    const allowed = request.method === "GET" && [
      "/api/auth/signin", "/api/auth/callback/keycloak", "/api/auth/session",
      "/api/auth/csrf", "/api/auth/error",
    ].includes(path);
    if (!login && !allowed) return new Response(null, { status: 404 });
    let failed = false;
    const handlers = authHandlers(() => { failed = true; });
    const response = await (login ? handlers.POST(request) : handlers.GET(request));
    return failed ? unavailable() : response;
  } catch {
    return unavailable();
  }
}
