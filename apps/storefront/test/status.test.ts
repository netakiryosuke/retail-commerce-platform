import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";
import { isReady, mockStatus } from "../src/infrastructure/status.ts";

test("固定の GET だけを使い、モック応答から真偽値だけを返す", async () => {
  const ready = await isReady(async (request) => {
    assert.equal(request.url, "https://storefront.invalid/status");
    assert.equal(request.method, "GET");
    assert.equal(request.redirect, "error");
    return mockStatus(request);
  });
  assert.equal(ready, true);
});

test("HTTP エラーや想定外の応答を正常扱いしない", async () => {
  assert.equal(await isReady(async () => Response.json({ status: "UP" }, { status: 503 })), false);
  assert.equal(await isReady(async () => Response.json({ status: "UNKNOWN" })), false);
});

test("サーバー条件なしで API モジュールを読み込むと拒否される", () => {
  const result = spawnSync(process.execPath, ["src/infrastructure/status.ts"], { encoding: "utf8" });
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /cannot be imported from a Client Component/);
});
