import { loadCustomerAuth } from "../../../../infrastructure/auth/customer-auth.ts";
import { customerLogout } from "../../../../infrastructure/auth/customer-logout.ts";

export const runtime = "nodejs";

export async function POST(request: Request): Promise<Response> {
  try {
    const { store, origin, issuer, cookieSecret } = loadCustomerAuth();
    return await customerLogout(request, { origin, issuer, cookieSecret }, store);
  } catch {
    return new Response(null, { status: 503, headers: { "Cache-Control": "no-store" } });
  }
}
