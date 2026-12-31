import test from "node:test";
import assert from "node:assert/strict";
import { StaffPostgresSessionDatabase } from "../src/lib/auth/postgres-session-database.ts";

test("専用DB・専用ユーザー以外やURL上書き設定は接続開始前に固定エラーで拒否する", () => {
  for (const url of [
    "postgres://storefront_auth_app:synthetic-password@127.0.0.1:5432/member_admin_auth",
    "postgres://member_admin_auth_app:synthetic-password@127.0.0.1:5432/storefront_auth",
    "postgres://member_admin_auth_app:synthetic-password@127.0.0.1:5432/member_admin_auth?sslmode=disable",
    "postgres://member_admin_auth_app:synthetic-password@127.0.0.1:5432/member_admin_auth#private",
    "postgres://member_admin_auth_app@127.0.0.1:5432/member_admin_auth",
  ]) {
    assert.throws(() => new StaffPostgresSessionDatabase(url), { message: "Invalid member-admin session database configuration" });
  }
});
