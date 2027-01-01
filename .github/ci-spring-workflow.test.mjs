import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { test } from 'node:test';

const source = readFileSync(new URL('./ci-targets.mjs', import.meta.url), 'utf8');
const workflow = readFileSync(new URL('./workflows/member.yml', import.meta.url), 'utf8');
const select = workflow.split('        run: |\n')[1].split('\n\n  verify:')[0].split('\n').map(l => l.slice(10)).join('\n');
const gate = workflow.split('      - name: Require all Spring checks')[1].split('        run: |\n')[1].split('\n').map(l => l.slice(10)).join('\n');
const known = ['member', 'product-master', 'inventory', 'ec', 'mock-psp', 'point', 'core'];

function fixture(t, classifier = source) {
  const cwd = mkdtempSync(join(tmpdir(), 'spring-selection-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', args, {
    cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'],
  }).trim();
  git('init', '-q', '-b', 'main', '--template=');
  git('config', 'user.name', 'CI test');
  git('config', 'user.email', 'ci@example.invalid');
  git('config', 'commit.gpgsign', 'false');
  function write(path, contents = 'test\n') {
    const location = join(cwd, path);
    mkdirSync(dirname(location), { recursive: true });
    writeFileSync(location, contents);
  }
  function commit() {
    git('add', '-A');
    git('commit', '-qm', 'fixture', '--allow-empty');
    return git('rev-parse', 'HEAD');
  }
  for (const service of known) write('services/' + service + '/test.java');
  write('apps/admin/page.tsx');
  write('README.md');
  if (classifier !== null) write('.github/ci-targets.mjs', classifier);
  const base = commit();
  git('checkout', '-qb', 'pr');
  const outputDir = mkdtempSync(join(tmpdir(), 'spring-output-'));
  t.after(() => rmSync(outputDir, { recursive: true, force: true }));
  function run({ head, base: eventBase = base, checkout = git('rev-parse', 'HEAD'), event = 'pull_request' }) {
    const output = join(outputDir, 'output');
    writeFileSync(output, '');
    const result = spawnSync('bash', ['-e', '-o', 'pipefail', '-c', select], {
      cwd, encoding: 'utf8',
      env: { ...process.env, BASE_SHA: eventBase, HEAD_SHA: head, GITHUB_SHA: checkout,
        GITHUB_EVENT_NAME: event, GITHUB_OUTPUT: output },
    });
    const lines = readFileSync(output, 'utf8').trim().split('\n');
    if (result.status !== 0) return { status: result.status };
    return { status: result.status, targets: JSON.parse(lines[0].slice('targets='.length)),
      hasTargets: lines[1].slice('has_targets='.length) };
  }
  function merge(head, mutate) {
    git('checkout', '-q', 'main');
    git('merge', '--no-ff', '--no-commit', head);
    if (mutate) { mutate(); git('add', '-A'); }
    git('commit', '-qm', 'synthetic merge');
    return git('rev-parse', 'HEAD');
  }
  return { cwd, git, write, commit, base, run, merge };
}
const expected = targets => ({ status: 0, targets, hasTargets: String(targets.length > 0) });

test('単一Spring変更は合成mergeと一致する場合に対象を限定する', t => {
  const f = fixture(t);
  f.write('services/member/test.java', 'changed');
  const head = f.commit();
  f.merge(head);
  assert.deepEqual(f.run({ head }), expected(['member']));
});
test('文書のみとWebのみの変更は明示的な空matrixを返す', t => {
  for (const path of ['README.md', 'apps/admin/page.tsx']) {
    const f = fixture(t);
    f.write(path, 'changed');
    const head = f.commit();
    f.merge(head);
    assert.deepEqual(f.run({ head }), expected([]));
  }
});
test('合成mergeでのみ生じた差分を対象に加える', t => {
  const f = fixture(t);
  f.write('services/member/test.java', 'changed');
  const head = f.commit();
  f.merge(head, () => f.write('services/ec/test.java', 'merge extra'));
  assert.deepEqual(f.run({ head }), expected(['member', 'ec']));
});
test('PRで変更されたclassifierを実行せず全対象を選ぶ', t => {
  const f = fixture(t);
  f.write('.github/ci-targets.mjs', 'throw new Error("PR classifier must not execute");');
  const head = f.commit();
  f.merge(head);
  assert.deepEqual(f.run({ head }), expected(known));
});
test('base classifier欠落・不正結果・例外の場合は全対象を選ぶ', t => {
  for (const classifier of [null, 'export function selectTargets() { return { spring: ["unknown"] }; }',
      'throw new Error("synthetic classifier failure");']) {
    const f = fixture(t, classifier);
    f.write('README.md', 'changed');
    const head = f.commit();
    f.merge(head);
    assert.deepEqual(f.run({ head }), expected(known));
  }
});
test('checkout一致でも親commit不一致なら全対象を選ぶ', t => {
  const f = fixture(t);
  f.write('services/member/test.java', 'changed');
  const head = f.commit();
  assert.deepEqual(f.run({ head }), expected(known));
});
test('検証checkout不一致なら対象を出力せず失敗する', t => {
  const f = fixture(t);
  f.write('README.md', 'changed');
  const head = f.commit();
  f.merge(head);
  assert.notEqual(f.run({ head, checkout: f.base }).status, 0);
});
test('未知・削除・非treeのサービス構成を拒否する', t => {
  for (const change of [
    f => f.write('services/unknown/test.java'), 
    f => rmSync(join(f.cwd, 'services/member'), { recursive: true }),
    f => { rmSync(join(f.cwd, 'services/member'), { recursive: true }); f.write('services/member'); },
  ]) {
    const f = fixture(t);
    change(f);
    const head = f.commit();
    f.merge(head);
    assert.notEqual(f.run({ head }).status, 0);
  }
});
test('サービス構成commitが欠落した場合は失敗する', t => {
  const f = fixture(t);
  f.write('README.md', 'changed');
  const head = f.commit();
  f.merge(head);
  assert.notEqual(f.run({ head, base: '1'.repeat(40) }).status, 0);
});
test('main pushでは文書のみの変更でも全7サービスを選ぶ', t => {
  const f = fixture(t);
  f.write('README.md', 'changed');
  const head = f.commit();
  assert.deepEqual(f.run({ head, event: 'push' }), expected(known));
});
test('gateは明示的な空対象skipまたは非空対象の成功のみ許可する', () => {
  const valid = [
    { DISCOVER_RESULT: 'success', VERIFY_RESULT: 'skipped', TARGETS: '[]', HAS_TARGETS: 'false' },
    { DISCOVER_RESULT: 'success', VERIFY_RESULT: 'success', TARGETS: '["member"]', HAS_TARGETS: 'true' },
  ];
  function run(env) {
    return spawnSync('bash', ['-e', '-o', 'pipefail', '-c', gate], { encoding: 'utf8', env: { ...process.env, ...env } }).status;
  }
  for (const env of valid) assert.equal(run(env), 0);
  for (const override of [{ VERIFY_RESULT: 'failure' }, { VERIFY_RESULT: 'cancelled' },
    { VERIFY_RESULT: 'skipped' }, { DISCOVER_RESULT: 'failure' }, { DISCOVER_RESULT: 'cancelled' },
    { TARGETS: '["unknown"]' }, { TARGETS: '["member","member"]' }, { TARGETS: '{}' },
    { TARGETS: '[]' }, { HAS_TARGETS: 'false' }]) {
    assert.notEqual(run({ ...valid[1], ...override }), 0, JSON.stringify(override));
  }
  for (const override of [{ VERIFY_RESULT: 'success' }, { VERIFY_RESULT: 'failure' },
    { HAS_TARGETS: 'true' }]) {
    assert.notEqual(run({ ...valid[0], ...override }), 0);
  }
});


test('workflow取消は通常gateの前に明示的に失敗する', () => {
  const cancellation = workflow.split('      - name: Reject cancelled workflow\n')[1]
    .split('      - name: Require all Spring checks')[0];
  assert.match(cancellation, /if: \$\{\{ cancelled\(\) \}\}/);
  const command = cancellation.match(/run: (.+)/)[1];
  assert.notEqual(spawnSync('bash', ['-e', '-o', 'pipefail', '-c', command]).status, 0);
  assert.doesNotMatch(workflow, /WORKFLOW_CANCELLED:/);
});
