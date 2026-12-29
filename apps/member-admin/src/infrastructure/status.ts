import "server-only";

// 固定のモックをプロセス内で解決する。実サービスへの通信は行わない。
const mock = async () => Response.json({ status: "UP", source: "member-admin-fixture" });

export async function isReady(read: () => Promise<Response> = mock): Promise<boolean> {
  const response = await read();
  if (!response.ok) return false;
  const data: unknown = await response.json();
  return typeof data === "object" && data !== null && "status" in data && data.status === "UP";
}
