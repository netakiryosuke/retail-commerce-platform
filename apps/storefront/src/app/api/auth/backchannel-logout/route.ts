import { loadCustomerAuth } from "../../../../infrastructure/auth/customer-auth.ts";
import { backchannelLogout } from "../../../../infrastructure/auth/backchannel-logout.ts";

export const runtime = "nodejs";

export async function POST(request: Request): Promise<Response> {
  try {
    const { store, verifier } = loadCustomerAuth();
    return await backchannelLogout(request, verifier, store);
  } catch {
    return new Response(null, { status: 503, headers: { "Cache-Control": "no-store" } });
  }
}
