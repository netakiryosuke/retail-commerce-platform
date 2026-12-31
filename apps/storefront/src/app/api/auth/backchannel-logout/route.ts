import { receiveLogout } from "../../../../lib/auth/receive-logout.ts";

export const runtime = "nodejs";

export async function POST(request: Request): Promise<Response> {
  return receiveLogout(request);
}
