import type { ClientConfig } from "pg";

export type StorefrontFixtureProof = Readonly<{
  systemId: string; dataDirectory: string; port: number; startedAt: number; marker: string;
}>;

export function fixtureProof(env: Readonly<Record<string, string | undefined>>): StorefrontFixtureProof {
  const systemId = env.STOREFRONT_AUTH_TEST_SYSTEM_ID;
  const dataDirectory = env.STOREFRONT_AUTH_TEST_DATA_DIRECTORY;
  const marker = env.STOREFRONT_AUTH_TEST_MARKER;
  const port = Number(env.STOREFRONT_AUTH_TEST_PORT);
  const startedAt = Number(env.STOREFRONT_AUTH_TEST_STARTED_AT);
  if (env.STOREFRONT_AUTH_TEST_ISOLATED !== "true" || !systemId || !/^[0-9]+$/.test(systemId) ||
      !dataDirectory?.startsWith("/") || !marker || !/^[0-9a-f]{64}$/.test(marker) ||
      !Number.isSafeInteger(port) || port < 1 || port > 65535 || port === 5432 ||
      !Number.isSafeInteger(startedAt) || startedAt <= 0) throw new Error("Isolated storefront fixture proof required");
  return Object.freeze({ systemId, dataDirectory, port, startedAt, marker });
}

export function fixtureConnection(raw: string | undefined, user: "storefront_auth_owner" | "storefront_auth_app",
                                  proof: StorefrontFixtureProof): ClientConfig {
  try {
    if (!raw) throw new Error();
    const url = new URL(raw);
    if (!["postgres:", "postgresql:"].includes(url.protocol) || url.hostname !== "127.0.0.1" ||
        url.username !== user || url.pathname !== "/storefront_auth" || !url.port || !url.password ||
        Number(url.port) !== proof.port || url.search || url.hash) throw new Error();
    const password = decodeURIComponent(url.password);
    if (!password || password.includes("\0")) throw new Error();
    return { host: "127.0.0.1", port: proof.port, database: "storefront_auth", user,
      password, ssl: false, options: "-c search_path=public,pg_catalog", connectionTimeoutMillis: 3000,
      statement_timeout: 5000 };
  } catch {
    throw new Error("Isolated storefront fixture URL rejected");
  }
}
