import test from "node:test";
import assert from "node:assert/strict";
import { StaffRecoveryGate } from "../src/lib/auth/session/staff-recovery-gate.ts";

const open = (epoch: string) => ({ accepting: true, same_server: true, epoch });

test("DB障害を観測した世代は管理復旧の新世代を確認するまで受付を拒否する", () => {
  const gate = new StaffRecoveryGate();
  gate.observe(open("10"));
  gate.failed();
  assert.throws(() => gate.assertCommitted(), /recovery required/);
  assert.throws(() => gate.observe(open("10")), /recovery required/);
  assert.throws(() => gate.observe({ ...open("11"), accepting: false }), /acceptance closed/);
  assert.throws(() => gate.observe({ ...open("11"), same_server: false }), /acceptance closed/);
  gate.observe(open("11"));
  gate.assertCommitted();
});

test("障害発生前に世代を観測していないBFFは再起動前に独自復旧しない", () => {
  const gate = new StaffRecoveryGate();
  gate.failed();
  assert.throws(() => gate.observe(open("100")), /recovery required/);
  assert.throws(() => gate.observe(open("101")), /recovery required/);
});

test("PG bigint世代を精度損失なく比較し旧世代・不正ゲートを拒否する", () => {
  const gate = new StaffRecoveryGate();
  gate.observe(open("9007199254740993"));
  assert.throws(() => gate.observe(open("9007199254740992")), /unavailable/);
  assert.throws(() => gate.observe(open("9007199254740993")), /recovery required/);
  gate.observe(open("9007199254740994"));
  assert.throws(() => gate.observe(open("invalid")), /unavailable/);
  assert.throws(() => gate.observe(undefined), /unavailable/);
});

test("停止したゲート・サーバ再起動は成功扱いせず復旧後は新しい世代を採用できる", () => {
  const gate = new StaffRecoveryGate();
  assert.throws(() => gate.observe({ ...open("1"), accepting: false }), /acceptance closed/);
  assert.throws(() => gate.observe({ ...open("1"), same_server: false }), /acceptance closed/);
  gate.observe(open("2"));
  gate.assertCommitted();
});

