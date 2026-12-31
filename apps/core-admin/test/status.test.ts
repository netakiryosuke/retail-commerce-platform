import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";
import { isReady } from "../src/infrastructure/status.ts";

test("画面にはモックの内部情報を含めず真偽値だけを渡す", async () => {
  assert.equal(await isReady(), true);
  assert.equal(await isReady(async () => Response.json({ status: "UNKNOWN" })), false);
  assert.equal(await isReady(async () => new Response(null, { status: 503 })), false);
});

test("サーバー条件のない実行環境ではモックの読み込みを拒否する", () => {
  const result = spawnSync(process.execPath, ["src/infrastructure/status.ts"], { encoding: "utf8" });
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /cannot be imported from a Client Component/);
});
