import "server-only";
import { decode } from "next-auth/jwt";

export function sessionCookieName(origin: string): string {
  return (origin.startsWith("https:") ? "__Secure-" : "") + "authjs.session-token";
}

export async function sessionReference(request: Request, origin: string, secret: string): Promise<string | null> {
  const name = sessionCookieName(origin);
  // The reference-only JWE is a single small cookie. Ignore Authorization and
  // reject duplicate/chunked values rather than guessing the intended session.
  const candidates = (request.headers.get("cookie") ?? "").split(";")
    .map(part => part.trim()).filter(part => part.startsWith(name + "=") || part.startsWith(name + "."));
  if (candidates.length !== 1 || !candidates[0].startsWith(name + "=")) return null;
  try {
    const token = await decode({ token: candidates[0].slice(name.length + 1), salt: name, secret });
    return typeof token?.reference === "string" && /^[A-Za-z0-9_-]{43}$/.test(token.reference)
      ? token.reference : null;
  } catch {
    return null;
  }
}

export function clearSessionCookie(origin: string): string {
  return sessionCookieName(origin) + "=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0"
    + (origin.startsWith("https:") ? "; Secure" : "");
}
