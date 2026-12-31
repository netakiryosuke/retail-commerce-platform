import "server-only";
import { backchannelLogout } from "./keycloak/backchannel-logout.ts";
import { dependenciesForSession } from "./dependencies.ts";

export async function receiveLogout(request: Request): Promise<Response> {
  try {
    const { verifier, store } = dependenciesForSession();
    return await backchannelLogout(request, verifier, store);
  } catch {
    return new Response(null, { status: 503, headers: { "Cache-Control": "no-store" } });
  }
}
