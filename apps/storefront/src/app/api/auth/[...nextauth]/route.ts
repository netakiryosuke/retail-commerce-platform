import { type NextRequest, NextResponse } from "next/server";
import { handlers } from "../../../../infrastructure/auth/customer-auth.ts";

export const runtime = "nodejs";

const unavailable = () => NextResponse.json({ error: "authentication_unavailable" }, {
  status: 503, headers: { "Cache-Control": "no-store" },
});

export async function GET(request: NextRequest) {
  // Do not expose Auth.js cookie-only signout while durable revocation is not
  // wired. No protected business API consumes this initial login slice.
  if (request.nextUrl.pathname === "/api/auth/signout") return unavailable();
  try {
    return await handlers.GET(request);
  } catch {
    return unavailable();
  }
}

export async function POST(request: NextRequest) {
  if (request.nextUrl.pathname === "/api/auth/signout") return unavailable();
  try {
    return await handlers.POST(request);
  } catch {
    return unavailable();
  }
}
