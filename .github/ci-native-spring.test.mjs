import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, renameSync, rmSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';

const services = ['member', 'product-master', 'inventory', 'ec', 'mock-psp', 'point', 'core'];
const workflows = new Map(services.map(service => [service, readFileSync(new URL(
  './workflows/' + (service === 'member' ? 'member.yml' : 'spring-' + service + '.yml'), import.meta.url), 'utf8')]));
const common = readFileSync(new URL('./workflows/spring-verify.yml', import.meta.url), 'utf8');
const ci = readFileSync(new URL('./workflows/ci.yml', import.meta.url), 'utf8');

function patterns(workflow) {
  const block = workflow.split('    paths:\n')[1].split('\n  push:')[0];
  return [...block.matchAll(/^      - '([^']+)'$/gm)].map(match => match[1]);
}

// Test the limited literal/** and single-* subset used by these workflow declarations.
// GitHub Actions itself owns runtime path filtering; this is not a replacement classifier.
function pathMatches(pattern, path) {
  assert.match(pattern, /^[\w.*\/-]+$/);
  const expression = pattern.split('**').map(part => part.split('*')
    .map(literal => literal.replace(/[.]/g, '\\.')).join('[^/]*')).join('.*');
  return new RegExp('^' + expression + '$').test(path);
}

function triggered(paths) {
  return services.filter(service => paths.some(path => {
    let selected = false;
    for (const pattern of patterns(workflows.get(service))) {
      if (pathMatches(pattern.replace(/^!/, ''), path)) selected = !pattern.startsWith('!');
    }
    return selected;
  }));
}

test('全7基盤に独立したnative pathsとmain全回帰の固定callerがある', () => {
  for (const [service, workflow] of workflows) {
    assert.match(workflow, /pull_request:\n    branches: \[main\]\n    paths:/);
    assert.match(workflow, /push:\n    branches: \[main\]\npermissions:\n  contents: read/);
    assert.match(workflow, new RegExp('uses: \\.\\/\\.github\\/workflows\\/spring-verify\\.yml\\n    with:\\n      service: ' + service + '\\n'));
    assert.ok(patterns(workflow).includes('services/' + service + '/**'));
    assert.doesNotMatch(workflow, /matrix:|run:|secrets:|pull_request_target:/);
  }
  assert.match(common, /workflow_call:\n    inputs:\n      service:\n        required: true\n        type: string/);
  assert.match(common, /permissions:\n  contents: read/);
  assert.match(common, /persist-credentials: false/);
  assert.match(common, /run: \.\/mvnw -B -ntp clean verify/);
  assert.match(common, /run: \.\/smoke\.sh/);
  assert.doesNotMatch(common, /pull_request:|issue_comment:|secrets:/);
});

test('単一・複数Spring変更は該当基盤だけを選ぶ', () => {
  for (const service of services) {
    assert.deepEqual(triggered(['services/' + service + '/src/test/Test.java']), [service]);
    assert.deepEqual(triggered(['services/' + service + '/src/main/resources/db/migration/V2.sql']), [service]);
  }
  assert.deepEqual(triggered(['services/ec/src/main/java/A.java', 'services/point/src/main/java/B.java']),
    ['ec', 'point']);
});

test('既知のWebと安全な文書だけではSpringを起動しない', () => {
  for (const app of ['storefront', 'member-admin', 'admin', 'core-admin']) {
    assert.deepEqual(triggered(['apps/' + app + '/src/page.tsx']), []);
  }
  assert.deepEqual(triggered(['README.md', 'docs/ROADMAP.md']), []);
  assert.deepEqual(triggered(['README.md', 'services/core/src/main/A.java']), ['core']);
});

test('共通設定・契約・未知の経路はすべてを選ぶ', () => {
  for (const path of ['.github/workflows/ci.yml', '.harness/exceptions.json', 'docs/api/point.openapi.json',
    'docs/api/pom.xml', 'docs/events/order-event.v1.schema.json', 'docs/ORDER_EVENT_ID_CONTRACT.md',
    'package.json', 'infra/local/keycloak/realm.json', 'services/unknown/src/A.java', 'apps/unknown/src/A.ts',
    'unknown/path']) {
    assert.deepEqual(triggered([path]), services, path);
  }
  for (const service of services) {
    for (const path of ['pom.xml', '.mvn', '.mvn/wrapper/maven-wrapper.properties', 'mvnw', 'mvnw.cmd',
      'src/main/openapi', 'src/main/openapi/api.json']) {
      assert.deepEqual(triggered(['services/' + service + '/' + path]), services, path);
    }
  }
});

test('Kafka基盤の追加・削除・変更は関係Springを選ぶ', () => {
  assert.deepEqual(triggered(['infra/local/kafka/compose.yaml']), ['ec', 'point', 'core']);
  assert.deepEqual(triggered(['infra/local/kafka/smoke.sh', 'services/member/src/Test.java']),
    ['member', 'ec', 'point', 'core']);
});

function script(name) {
  const lines = ci.split('\n');
  const start = lines.indexOf('      - name: ' + name);
  const run = lines.indexOf('        run: |', start);
  assert.ok(start >= 0 && run > start);
  const body = [];
  for (const line of lines.slice(run + 1)) {
    if (line && !line.startsWith('          ')) break;
    body.push(line.slice(10));
  }
  return body.join('\n');
}

const inventory = script('Require complete known Spring inventory');
const renameGuard = script('Validate pull request size and rename boundaries');

function fixture(t) {
  const cwd = mkdtempSync(join(tmpdir(), 'native-spring-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
  git('init', '-q', '-b', 'main', '--template=');
  git('config', 'user.name', 'CI test');
  git('config', 'user.email', 'ci@example.invalid');
  git('config', 'commit.gpgsign', 'false');
  function write(path, content = 'synthetic fixture\n') {
    const destination = join(cwd, path);
    mkdirSync(dirname(destination), { recursive: true });
    writeFileSync(destination, content);
  }
  function commit() {
    git('add', '-A');
    git('commit', '-qm', 'fixture', '--allow-empty');
    return git('rev-parse', 'HEAD');
  }
  for (const service of services) write('services/' + service + '/src/A.java', 'source ' + service + '\n');
  write('services/member/pom.xml', 'member build\n');
  write('services/member/src/main/openapi/api.json', 'member contract\n');
  write('infra/local/kafka/compose.yaml', 'kafka fixture\n');
  write('README.md', 'readme fixture\n');
  const base = commit();
  function run(command, head, eventBase = base, checkout = head) {
    return spawnSync('bash', ['-e', '-o', 'pipefail', '-c', command], { cwd, encoding: 'utf8',
      env: { ...process.env, BASE_SHA: eventBase, HEAD_SHA: head, GITHUB_SHA: checkout } }).status;
  }
  function move(from, to) {
    mkdirSync(dirname(join(cwd, to)), { recursive: true });
    renameSync(join(cwd, from), join(cwd, to));
  }
  return { cwd, git, base, write, commit, move, run };
}

test('既知7基盤のinventoryを許可し未知基盤・削除・非treeを拒否する', t => {
  for (const change of [
    f => f.write('services/new-service/src/A.java'),
    f => rmSync(join(f.cwd, 'services/core'), { recursive: true }),
    f => { rmSync(join(f.cwd, 'services/core'), { recursive: true }); f.write('services/core'); },
  ]) {
    const f = fixture(t);
    assert.equal(f.run(inventory, f.base), 0);
    change(f);
    const head = f.commit();
    assert.notEqual(f.run(inventory, head), 0);
  }
});

test('履歴欠損・誤ったcheckoutではinventoryが安全側で失敗する', t => {
  const f = fixture(t);
  f.write('services/member/src/B.java');
  const head = f.commit();
  assert.notEqual(f.run(inventory, head, '1'.repeat(40)), 0);
  assert.notEqual(f.run(inventory, head, f.base, f.base), 0);
});

test('実Gitの同一対象renameを許可し対象境界cross renameを拒否する', t => {
  const cases = [
    ['services/member/src/A.java', 'services/member/src/B.java', 0],
    ['services/member/src/A.java', 'services/inventory/src/B.java', 1],
    ['services/member/pom.xml', 'services/member/pom-old.xml', 1],
    ['services/member/src/main/openapi/api.json', 'services/member/src/api.json', 1],
    ['infra/local/kafka/compose.yaml', 'README.md.backup', 1],
    ['README.md', 'docs/ROADMAP.md', 0],
    ['README.md', 'docs/INVENTORY_API_ERD_USECASES.md', 1],
  ];
  for (const [from, to, result] of cases) {
    const f = fixture(t);
    f.move(from, to);
    const status = f.run(renameGuard, f.commit());
    assert.equal(status, result, from + ' → ' + to);
  }
});

test('実Gitの300差分を許容し301差分では必須guardが失敗する', t => {
  const f = fixture(t);
  for (let i = 0; i < 300; i++) f.write('services/member/src/file-' + i);
  assert.equal(f.run(renameGuard, f.commit()), 0);
  f.write('services/member/src/file-300');
  assert.notEqual(f.run(renameGuard, f.commit()), 0);
});
