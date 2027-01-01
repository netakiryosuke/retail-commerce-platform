import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, unlinkSync, renameSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { test } from 'node:test';
import { selectTargets, SPRING, WEB } from './ci-targets.mjs';

function fixture(t) {
  const cwd = mkdtempSync(join(tmpdir(), 'ci-targets-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', args, {
    cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'],
  }).trim();
  git('init', '-q', '-b', 'main', '--template=');
  git('config', 'user.name', 'CI test');
  git('config', 'user.email', 'ci@example.invalid');
  git('config', 'commit.gpgsign', 'false');
  const write = (path, contents = 'test\n') => {
    const destination = join(cwd, path);
    mkdirSync(dirname(destination), { recursive: true });
    writeFileSync(destination, contents);
  };
  const commit = () => {
    git('add', '-A');
    git('commit', '-qm', 'fixture', '--allow-empty');
    return git('rev-parse', 'HEAD');
  };
  for (const service of SPRING) write(`services/${service}/src/main/java/Test.java`);
  for (const app of WEB) write(`apps/${app}/src/page.tsx`);
  write('infra/local/kafka/smoke.sh');
  write('README.md');
  write('docs/ROADMAP.md');
  const base = commit();
  return { cwd, git, write, commit, base,
    select: (head, overrides = {}) => selectTargets({ event: 'pull_request', base, head, cwd, ...overrides }) };
}

function expected(spring = [], web = [], kafka = false, reason = 'targeted') {
  return { spring, web, kafka, reason };
}

function all(reason) {
  return expected([...SPRING], [...WEB], true, reason);
}

test('単一Springの追加は対象サービスのみ', t => {
  const f = fixture(t);
  f.write('services/member/src/test/Member.java');
  assert.deepEqual(f.select(f.commit()), expected(['member']));
});

test('単一Webの変更は対象アプリのみ', t => {
  const f = fixture(t);
  f.write('apps/storefront/src/page.tsx', 'changed');
  assert.deepEqual(f.select(f.commit()), expected([], ['storefront']));
});

test('複数の対象を固定順で重複なく選ぶ', t => {
  const f = fixture(t);
  f.write('services/point/src/main/java/Test.java', 'changed');
  f.write('services/member/src/main/java/Test.java', 'changed');
  f.write('services/member/src/test/Test.java');
  f.write('apps/admin/src/page.tsx', 'changed');
  f.write('apps/member-admin/src/page.tsx', 'changed');
  assert.deepEqual(f.select(f.commit()), expected(['member', 'point'], ['member-admin', 'admin'], true));
});

test('Kafka基盤の削除でKafkaと関連Spring全基盤を選ぶ', t => {
  const f = fixture(t);
  unlinkSync(join(f.cwd, 'infra/local/kafka/smoke.sh'));
  assert.deepEqual(f.select(f.commit()), expected(['ec', 'point', 'core'], [], true));
});

test('Kafka基盤の構成追加・変更でKafkaと関連Spring全基盤を選ぶ', t => {
  const f = fixture(t);
  f.write('infra/local/kafka/compose.yaml', 'new config');
  assert.deepEqual(f.select(f.commit()), expected(['ec', 'point', 'core'], [], true));
  f.write('infra/local/kafka/compose.yaml', 'changed config');
  assert.deepEqual(f.select(f.commit()), expected(['ec', 'point', 'core'], [], true));
});

test('EC・ポイント・基幹の各変更でKafkaを選ぶ', t => {
  const f = fixture(t);
  for (const service of ['ec', 'point', 'core']) {
    f.git('reset', '--hard', f.base);
    f.write(`services/${service}/src/main/java/Test.java`, 'changed');
    assert.deepEqual(f.select(f.commit()), expected([service], [], true));
  }
});

test('対象の全ファイル削除も対象を選ぶ', t => {
  const f = fixture(t);
  unlinkSync(join(f.cwd, 'services/inventory/src/main/java/Test.java'));
  assert.deepEqual(f.select(f.commit()), expected(['inventory']));
});

test('対象境界をまたぐrenameの両側を選ぶ', t => {
  const f = fixture(t);
  renameSync(join(f.cwd, 'services/member/src/main/java/Test.java'), join(f.cwd, 'apps/admin/src/Moved.java'));
  assert.deepEqual(f.select(f.commit()), expected(['member'], ['admin']));
});

test('普通の文書だけの変更と空差分は明示する', t => {
  const f = fixture(t);
  assert.deepEqual(f.select(f.base), expected([], [], false, 'empty-diff'));
  f.write('README.md', 'updated');
  f.write('docs/ROADMAP.md', 'updated');
  assert.deepEqual(f.select(f.commit()), expected([], [], false, 'docs-only'));
});

test('契約・依存設定・CI・Harness・未知経路は全対象', t => {
  const f = fixture(t);
  const paths = ['docs/api/member.openapi.json', 'docs/UNKNOWN_EVENT.md',
    'services/member/src/main/openapi/member.json', 'services/member/pom.xml',
    'apps/admin/package-lock.json', '.github/workflows/member.yml', '.harness/exceptions.json',
    'services/new-service/src/main/java/X.java', 'apps/new-app/index.tsx', 'shared/unknown.json', 'unknown'];
  for (const path of paths) {
    f.git('reset', '--hard', f.base);
    f.write(path, 'updated');
    assert.deepEqual(f.select(f.commit()), all('shared-or-unknown'), path);
  }
});

test('PRはbase先行の差分を除きmerge-baseから選ぶ', t => {
  const f = fixture(t);
  f.git('checkout', '-qb', 'pr');
  f.write('apps/storefront/src/page.tsx', 'PR');
  const head = f.commit();
  f.git('checkout', '-q', 'main');
  f.write('services/member/src/main/java/Test.java', 'main only');
  const base = f.commit();
  assert.deepEqual(f.select(head, { base }), expected([], ['storefront']));
});

test('シェル風の文字を含むパスはデータとして扱う', t => {
  const f = fixture(t);
  f.write('services/member/src/test/$(echo unsafe)\n::error::.java');
  assert.deepEqual(f.select(f.commit()), expected(['member']));
});

test('UTF-8 BOMで始まる未知ディレクトリは既知に変換しない', t => {
  const f = fixture(t);
  f.write('\uFEFFservices/member/src/Test.java');
  assert.deepEqual(f.select(f.commit()), all('shared-or-unknown'));
});

test('main pushは差分の取得可否に関係なく全対象', t => {
  const f = fixture(t);
  assert.deepEqual(f.select('', { event: 'push' }), all('push'));
});

test('不正SHA・存在しないcommit・履歴のないパスは全対象', t => {
  const f = fixture(t);
  assert.deepEqual(f.select('HEAD'), all('invalid-event-or-sha'));
  assert.deepEqual(f.select(f.base + '\n'), all('invalid-event-or-sha'));
  assert.deepEqual(f.select('--help'), all('invalid-event-or-sha'));
  assert.deepEqual(f.select('1'.repeat(40)), all('diff-unavailable'));
  assert.deepEqual(f.select(f.base, { cwd: join(f.cwd, 'absent') }), all('diff-unavailable'));
  assert.deepEqual(f.select(f.base, { event: 'unexpected' }), all('invalid-event-or-sha'));
});

test('浅いcloneで履歴が不足した場合は全対象', t => {
  const f = fixture(t);
  f.write('apps/admin/src/page.tsx', 'changed');
  const head = f.commit();
  const clone = mkdtempSync(join(tmpdir(), 'ci-targets-shallow-'));
  t.after(() => rmSync(clone, { recursive: true, force: true }));
  f.git('clone', '-q', '--depth=1', 'file://' + f.cwd, clone);
  assert.deepEqual(f.select(head, { cwd: clone }), all('diff-unavailable'));
});
