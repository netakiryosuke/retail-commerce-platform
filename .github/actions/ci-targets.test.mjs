import { execFileSync, spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { discoverTargets, selectPaths } from './ci-targets.mjs';

const spring = ['core', 'ec', 'inventory', 'member', 'mock-psp', 'point', 'product-master'];
const web = ['admin', 'core-admin', 'member-admin', 'storefront'];

test('単一サービス・Web・複数対象とKafka関連変更を選択する', () => {
  for (const [paths, expectedSpring, expectedWeb, kafka] of [
    [['services/product-master/smoke.sh'], ['product-master'], [], false],
    [['apps/storefront/src/app/page.tsx'], [], ['storefront'], false],
    [['services/member/src/main/java/Member.java', 'apps/member-admin/src/page.tsx'], ['member'], ['member-admin'], false],
    [['infra/local/kafka/compose.yaml'], [], [], true],
    [['services/core/src/main/java/Sale.java'], ['core'], [], true],
    [['services/point/pom.xml', 'services/ec/smoke.sh'], ['ec', 'point'], [], true],
  ]) assert.deepEqual(selectPaths(paths, spring, web, true),
    { spring: expectedSpring, web: expectedWeb, kafka, reason: 'changed-targets' });
});

test('横断契約・Harness・CI・不明パスは全対象、非契約文書だけは通常検査を省く', () => {
  for (const path of ['docs/events/order-event.v1.schema.json', 'docs/api/member/get-member.md',
    'docs/PRODUCT_API_ERD_USECASES.md', 'services/member/src/main/openapi/openapi.yaml',
    'services/member/.mvn/maven.config', '.harness/exceptions.json', '.github/workflows/member.yml',
    '.github/actions/ci-targets.mjs', 'infra/prod/main.tf', 'services/unknown.txt']) {
    assert.deepEqual(selectPaths([path], spring, web, true),
      { spring, web, kafka: true, reason: 'shared-or-unknown-change' });
  }
  assert.deepEqual(selectPaths(['README.md', 'docs/ROADMAP.md'], spring, web, true),
    { spring: [], web: [], kafka: false, reason: 'non-contract-docs-only' });
});

function fixture(testContext) {
  const root = mkdtempSync(join(tmpdir(), 'ci-targets-'));
  testContext.after(() => rmSync(root, { recursive: true, force: true }));
  const git = args => execFileSync('git', ['-C', root, ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
  const put = (file, content) => {
    const path = join(root, file);
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, content);
  };
  const commit = message => {
    git(['add', '-A']);
    git(['commit', '-qm', message]);
    return git(['rev-parse', 'HEAD']).trim();
  };
  git(['init', '-q', '-b', 'main']);
  git(['config', 'user.name', 'CI fixture']);
  git(['config', 'user.email', 'ci@example.invalid']);
  for (const name of spring) put('services/' + name + '/file', 'initial');
  for (const name of web) put('apps/' + name + '/file', 'initial');
  put('infra/local/kafka/smoke.sh', 'initial');
  const fork = commit('base');
  return { root, git, put, commit, fork };
}

test('実Gitで削除・rename・追加を検知し、未知の新サービスを省かない', context => {
  const { root, git, put, commit, fork } = fixture(context);
  git(['checkout', '-qb', 'feature']);
  git(['mv', 'services/member/file', 'apps/storefront/renamed']);
  rmSync(join(root, 'services/inventory'), { recursive: true });
  put('apps/admin/file', 'updated');
  const head = commit('change');
  const result = discoverTargets({ event: 'pull_request', base: fork, head }, git);
  assert.deepEqual(result, { spring: ['inventory', 'member'], web: ['admin', 'storefront'], kafka: false,
    reason: 'changed-targets' });
  put('services/new-service/file', 'new');
  const newHead = commit('new service');
  const full = discoverTargets({ event: 'pull_request', base: fork, head: newHead }, git);
  assert.deepEqual(full.spring, [...spring, 'new-service'].sort());
  assert.deepEqual(full.web, web);
  assert.equal(full.kafka, true);
});

test('base側変更とmerge checkoutを確認し、mainのpushは全対象を検査する', context => {
  const { git, put, commit } = fixture(context);
  git(['checkout', '-qb', 'feature']);
  put('apps/storefront/file', 'feature');
  const head = commit('feature');
  git(['checkout', '-q', 'main']);
  put('services/member/file', 'main change');
  const base = commit('main change');
  git(['merge', '--no-ff', '-qm', 'merge feature', 'feature']);
  const merged = git(['rev-parse', 'HEAD']).trim();
  assert.deepEqual(discoverTargets({ event: 'pull_request', base, head }, git),
    { spring: [], web: ['storefront'], kafka: false, reason: 'changed-targets' });
  assert.deepEqual(discoverTargets({ event: 'push', base, head: merged }, git),
    { spring, web, kafka: true, reason: 'main-push' });
});

test('Kafka削除は検査対象に残し、PR差分取得失敗は全実行、ref不正は失敗する', context => {
  const { root, git, commit, fork } = fixture(context);
  rmSync(join(root, 'infra/local/kafka'), { recursive: true });
  const head = commit('delete Kafka');
  assert.deepEqual(discoverTargets({ event: 'pull_request', base: fork, head }, git),
    { spring: [], web: [], kafka: true, reason: 'changed-targets' });
  const failedDiff = args => { if (args[0] === 'diff') throw new Error('diff error'); return git(args); };
  assert.deepEqual(discoverTargets({ event: 'pull_request', base: fork, head }, failedDiff),
    { spring, web, kafka: true, reason: 'diff-unavailable' });
  assert.throws(() => discoverTargets({ event: 'pull_request', base: 'bad', head }, git));
});

test('必須集約gateは失敗・取消・意図しないskipを成功扱いしない', () => {
  for (const [file, requiresDiff] of [['member.yml', true], ['storefront.yml', false]]) {
    const text = readFileSync(new URL('../workflows/' + file, import.meta.url), 'utf8');
    const gate = text.slice(text.indexOf('  gate:\n'));
    assert.match(gate, /if: \$\{\{ always\(\) \}\}/);
    const run = gate.split('        run: |\n')[1].split('\n')
      .filter(line => line.trim()).map(line => line.slice(10)).join('\n');
    for (const [discover, verify, targets, diff, ok] of [
      ['success', 'success', '["member"]', 'success', true],
      ['success', 'skipped', '[]', 'success', true],
      ['failure', 'skipped', '[]', 'success', false],
      ['cancelled', 'skipped', '[]', 'success', false],
      ['success', 'skipped', '["member"]', 'success', false],
      ['success', 'failure', '["member"]', 'success', false],
      ['success', 'cancelled', '["member"]', 'success', false],
      ['success', 'success', '', 'success', false],
      ['success', 'success', '["member"]', 'failure', !requiresDiff],
    ]) {
      const result = spawnSync('bash', ['-eo', 'pipefail', '-c', run], {
        env: { DISCOVER_RESULT: discover, VERIFY_RESULT: verify, TARGETS: targets, DIFF_RESULT: diff }
      });
      assert.equal(result.status === 0, ok, file + ' / ' + targets + ' / ' + verify + ' / ' + diff);
    }
  }
});

test('通常検査とリポジトリ全体のHarness差分検査が独立して残る', () => {
  const springWorkflow = readFileSync(new URL('../workflows/member.yml', import.meta.url), 'utf8');
  assert.match(springWorkflow, /run: \.\/mvnw -B -ntp clean verify/);
  assert.match(springWorkflow, /run: \.\/smoke\.sh/);
  const diff = springWorkflow.slice(springWorkflow.indexOf('  check-diff:\n'), springWorkflow.indexOf('  gate:\n'));
  assert.match(diff, /ci-harness-base\/services\/member/);
  assert.match(diff, /spring-api-harness-maven-plugin:0\.6\.0:check-diff/);
  assert.match(diff, /-Dharness.repository="\$GITHUB_WORKSPACE" -Dharness.base="\$BASE_SHA" -Dharness.head="\$HEAD_SHA"/);
  assert.equal((springWorkflow.match(/:check-diff/g) || []).length, 1);
});

test('Harnessの全4規約実行・base/head・承認moduleをSARIFで確認する', () => {
  const workflow = readFileSync(new URL('../workflows/member.yml', import.meta.url), 'utf8');
  const filter = /jq -e --arg base "\$BASE_SHA" --arg head "\$HEAD_SHA" '([\s\S]*?)' "\$report"/.exec(workflow)[1];
  const base = 'a'.repeat(40);
  const head = 'b'.repeat(40);
  const ruleIds = ['maven.build-change', 'maven.check-scope-change', 'maven.direct-dependency-change',
    'maven.quality-gate-change'];
  const valid = { version: '2.1.0', runs: ruleIds.map((id, index) => ({
    tool: { driver: { rules: [{ id }] } },
    properties: { base, head, approvalModule: '.', status: index === 0 ? 'WAIVED' : 'PASS' },
    invocations: [{ executionSuccessful: true }],
  })) };
  const check = report => spawnSync('jq', ['-e', '--arg', 'base', base, '--arg', 'head', head, filter],
    { input: JSON.stringify(report) }).status === 0;
  assert.equal(check(valid), true);
  for (const mutate of [
    report => report.runs.pop(),
    report => { report.runs[0].properties.status = 'SKIPPED'; },
    report => { report.runs[0].properties.status = 'FAIL'; },
    report => { report.runs[0].properties.head = base; },
    report => { report.runs[0].properties.approvalModule = 'wrong'; },
    report => { report.runs[0].invocations[0].executionSuccessful = false; },
    report => { report.runs[0].tool.driver.rules[0].id = ruleIds[1]; },
  ]) {
    const report = structuredClone(valid);
    mutate(report);
    assert.equal(check(report), false);
  }
});
