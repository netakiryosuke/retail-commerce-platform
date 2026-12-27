import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { run, validate } from './app.mjs';

const repo = 'owner/repo';
const sha = 'a'.repeat(40);
const input = { operation: 'open-pr', head: 'feature/a', base: 'main',
  title: 'Update docs', body: '説明\n$(false) `echo hi` ${{ secrets.TEST }}', reviewed_sha: sha };
const ref = { ref: 'refs/heads/feature/a', object: { type: 'commit', sha } };

test('スモークテストでは対象の非公開リポジトリだけにアクセスできることを読み取り専用で確認する', async () => {
  const calls = [];
  await run({ operation: 'smoke' }, repo, async (...args) => {
    calls.push(args);
    return { total_count: 1, repositories: [{ full_name: repo, private: true }] };
  });
  assert.deepEqual(calls, [['/installation/repositories']]);
  for (const [total_count, full_name, isPrivate] of [[2, repo, true], [1, 'other/repo', true], [1, repo, false]]) {
    await assert.rejects(run({ operation: 'smoke' }, repo, async () => ({
      total_count, repositories: [{ full_name, private: isPrivate }],
    })));
  }
  await assert.rejects(run({ operation: 'smoke' }, repo, async () => ({})));
});

test('API を呼び出す前に不正な入力を拒否する', () => {
  for (const [field, values] of Object.entries({
    operation: ['smoke', 'comment', 'OPEN-PR'],
    head: ['', 'main', 'MAIN', 'fork:branch', '../bad', 'x//y', 'x/.foo', 'a.lock', 'a;id', 'x\ny'],
    base: ['dev', 'Main', ''], title: [' ', 'a\nb', 'x'.repeat(257)],
    body: [null, '\n', 'a\0', 'x'.repeat(60001)], reviewed_sha: ['', 'a'.repeat(39), 'g'.repeat(40)],
  })) for (const value of values) assert.throws(() => validate({ ...input, [field]: value }));
});

test('ブランチ名または SHA がレビュー時と異なる場合は PR を作成しない', async () => {
  for (const result of [{ ...ref, ref: 'refs/heads/other' }, { ...ref, object: { type: 'commit', sha: 'b'.repeat(40) } }]) {
    const calls = [];
    await assert.rejects(run(input, repo, async path => { calls.push(path); return result; }), /Head/);
    assert.deepEqual(calls, ['/repos/owner/repo/git/ref/heads/feature/a']);
  }
});

test('PR 作成に必要な項目だけを送信し、作成中のブランチ更新を検出する', async () => {
  const { head, base, title, body } = input;
  const api = async (path, payload) => {
    if (!payload) return ref;
    assert.equal(path, '/repos/owner/repo/pulls');
    assert.deepEqual(payload, { head, base, title, body });
    return { number: 1, head: { ref: head, sha, repo: { full_name: repo } }, base: { ref: base } };
  };
  assert.equal(await run(input, repo, api), 'https://github.com/owner/repo/pull/1');
  await assert.rejects(run(input, repo, async (_, payload) => payload ? { head: { sha: 'other' } } : ref), /created PR/);
});

test('実行元と既定ブランチがどちらも main に完全一致する場合だけチェックアウトに進む', () => {
  const workflow = readFileSync(new URL('./workflows/github-app.yml', import.meta.url), 'utf8');
  const first = workflow.split('    steps:\n')[1].split('      - ')[1];
  assert.match(first, /DEFAULT_BRANCH: \$\{\{ github\.event\.repository\.default_branch \}\}/);
  const command = first.match(/run: (.+)/)[1];
  for (const [ref, branch, expected] of [
    ['refs/heads/main', 'main', 0], ['refs/heads/Main', 'main', 1],
    ['refs/heads/MAIN', 'MAIN', 1], ['refs/heads/main', 'Main', 1],
    ['refs/tags/main', 'main', 1], ['refs/heads/main', '', 1],
  ]) {
    const { status } = spawnSync('bash', ['-eo', 'pipefail', '-c', command], {
      env: { GITHUB_REF: ref, DEFAULT_BRANCH: branch },
    });
    assert.equal(status, expected, ref + ' / ' + branch);
  }
});

const issue = { operation: 'create-issue', title: '確認事項', body: input.body };
const comment = { operation: 'comment', issue_number: '42', body: input.body };

const prComment = { ...comment, operation: 'comment-pr' };
const issueTarget = { number: 42, url: 'https://api.github.com/repos/owner/repo/issues/42' };
const prTarget = { number: 42, url: 'https://api.github.com/repos/owner/repo/pulls/42',
  base: { repo: { full_name: repo } } };

test('Issue 作成ではタイトルと本文だけを、通常コメントでは本文だけをそのまま送る', async () => {
  const path = '/repos/owner/repo/issues';
  const calls = [];
  const api = async (...args) => {
    calls.push(args);
    if (!args[1]) return issueTarget;
    return args[0] === path ? { number: 42, repository_url: 'https://api.github.com/repos/owner/repo' } : {
      id: 7, issue_url: issueTarget.url, html_url: url + '#issuecomment-7',
    };
  };
  const url = 'https://github.com/owner/repo/issues/42';
  assert.equal(await run(issue, repo, api), url);
  assert.equal(await run(comment, repo, api), url + '#issuecomment-7');
  assert.deepEqual(calls, [
    [path, { title: issue.title, body: issue.body }],
    [path + '/42'],
    [path + '/42/comments', { body: comment.body }],
  ]);
});

test('Issue 番号が有効でも応答のリポジトリ URL が別の投稿先を示すか欠けていれば失敗する', async () => {
  for (const response of [
    { number: 42, repository_url: 'https://api.github.com/repos/owner/repo-other' },
    { number: 42 },
  ]) {
    await assert.rejects(run(issue, repo, async () => response), /Invalid issue response/);
  }
});

test('不正な番号や操作に不要な入力がある場合は API にアクセスしない', async () => {
  let calls = 0;
  for (const invalid of [
    ...['', '0', '-1', '01', '1.5', '1e3', ' 1', '1/../2', '1?x', '9007199254740992', 1, null]
      .map(issue_number => ({ ...comment, issue_number })),
    { ...prComment, issue_number: '1/2' }, { ...prComment, head: 'other' },
    { ...comment, title: '題名' }, { ...comment, body: ' ' }, { ...comment, reviewed_sha: sha },
    { ...issue, head: 'branch' }, { ...issue, issue_number: '1' }, { ...issue, title: 'a\nb' },
    { ...issue, body: 'a\0' }, { ...issue, labels: ['bug'] }, { ...comment, base: 'dev' },
    { ...input, issue_number: '1' }, { operation: 'smoke', issue_number: '1' },
  ]) await assert.rejects(run(invalid, repo, async () => { calls++; }));
  assert.equal(calls, 0);
});

test('作成結果が不明な場合や投稿先が異なる場合は失敗し、自動再送しない', async () => {
  for (const request of [issue, comment]) {
    let calls = 0;
    await assert.rejects(run(request, repo, async (_, payload) => {
      if (!payload) return issueTarget;
      calls++;
      return { number: -1, repository_url: 'https://api.github.com/repos/owner/repo', id: 7, issue_url: 'https://api.github.com/repos/owner/repo/issues/43' };
    }), /Invalid .* response/);
    assert.equal(calls, 1);
  }
});

test('入力検証後に Issue 作成と Issue コメント専用のトークンを Issues 書き込み権限だけで発行する', () => {
  const workflow = readFileSync(new URL('./workflows/github-app.yml', import.meta.url), 'utf8');
  const steps = workflow.split('      - ');
  const index = steps.findIndex(step => step.includes('id: issues'));
  assert.ok(index > 0 && steps.slice(0, index).some(step => step.includes('node .github/app.mjs validate')));
  assert.ok(steps[index].includes("if: inputs.operation == 'create-issue' || inputs.operation == 'comment'"));
  assert.deepEqual(steps[index].match(/permission-[\w-]+: \w+/g), ['permission-issues: write']);
  assert.doesNotMatch(steps[index], /\b(owner|repositories|enterprise):/);
  assert.ok(steps[index + 1].includes('steps.issues.outputs.token'));
});

test('PR の会話には Pull requests 書き込みだけを要求し、PR を確認してから本文だけを投稿する', async () => {
  const workflow = readFileSync(new URL('./workflows/github-app.yml', import.meta.url), 'utf8');
  const step = workflow.split('      - ').find(s => s.includes('id: conversation'));
  assert.ok(step.includes("if: inputs.operation == 'comment-pr'"));
  assert.deepEqual(step.match(/permission-[\w-]+: \w+/g), ['permission-pull-requests: write']);
  assert.doesNotMatch(step, /\b(owner|repositories|enterprise):/);
  assert.ok(workflow.includes('steps.conversation.outputs.token'));
  const calls = [];
  const html_url = 'https://github.com/owner/repo/pull/42#issuecomment-7';
  const result = await run(prComment, repo, async (...args) => {
    calls.push(args);
    return args[1] ? { id: 7, issue_url: issueTarget.url, html_url } : prTarget;
  });
  assert.equal(result, html_url);
  assert.deepEqual(calls, [
    ['/repos/owner/repo/pulls/42'],
    ['/repos/owner/repo/issues/42/comments', { body: comment.body }],
  ]);
});

test('Issue と PR の取り違えや別リポジトリの PR は読み取りだけで停止する', async () => {
  for (const [request, target] of [
    [comment, { ...issueTarget, pull_request: {} }], [prComment, issueTarget],
    [prComment, { ...prTarget, base: { repo: { full_name: 'other/repo' } } }],
  ]) {
    const calls = [];
    await assert.rejects(run(request, repo, async (...args) => {
      calls.push(args);
      return target;
    }), /Invalid comment target/);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].length, 1);
  }
});

test('PR コメントの 403 と投稿後の URL 不一致を区別し、本文や認証情報を出力しない', () => {
  for (const [status, expected] of [[403, 'POST HTTP 403'], [201, 'POST response HTTP 201']]) {
    const mock = `
      import fs from 'node:fs';
      import { syncBuiltinESMExports } from 'node:module';
      const read = fs.readFileSync;
      fs.readFileSync = (path, ...args) => path === 'mock-event'
        ? JSON.stringify({inputs: {operation:'comment-pr', issue_number:'42', body:'private text'}})
        : read(path, ...args);
      syncBuiltinESMExports();
      globalThis.fetch = async (_, options) => options.method === 'GET'
        ? Response.json(${JSON.stringify(prTarget)})
        : Response.json({id:7, issue_url:'${issueTarget.url}', html_url:'wrong', message:'raw response'},
            { status: ${status} });
    `;
    const result = spawnSync(process.execPath,
      ['--import', 'data:text/javascript,' + encodeURIComponent(mock), '.github/app.mjs', 'execute'],
      { encoding: 'utf8', env: { GITHUB_EVENT_PATH: 'mock-event', GITHUB_REPOSITORY: repo, APP_TOKEN: 'fake' } });
    assert.equal(result.status, 1);
    assert.equal(result.stdout, '');
    assert.equal(result.stderr.trim(), 'App request failed: ' + expected);
  }
});
