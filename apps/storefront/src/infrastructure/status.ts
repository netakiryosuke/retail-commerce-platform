import "server-only";

// 開発用の応答をプロセス内で返す。外部サービスには接続しない。
export async function mockStatus(request: Request): Promise<Response> {
  if (request.method !== "GET" || request.url !== "https://storefront.invalid/status") {
    return new Response(null, { status: 404 });
  }
  return Response.json({ status: "UP", source: "internal-status-fixture" });
}

export async function isReady(send: (request: Request) => Promise<Response>): Promise<boolean> {
  const request = new Request("https://storefront.invalid/status", { redirect: "error" });
  const response = await send(request);
  if (!response.ok) return false;
  const data: unknown = await response.json();
  return typeof data === "object" && data !== null && "status" in data && data.status === "UP";
}
