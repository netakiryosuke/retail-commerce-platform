import { backchannelLogout } from "../../../../lib/auth/customer-auth.ts";

export const runtime = "nodejs";

export async function POST(request: Request): Promise<Response> {
  try {
    return await backchannelLogout(request);
  } catch {
    return new Response(null, { status: 503, headers: { "Cache-Control": "no-store" } });
  }
}
