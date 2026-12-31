import { createHash } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { commentRequest, run, validate } from './app.mjs';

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

function openPRFixture(payload, repository = repo) {
  return { number: 1, state: 'open', user: { id: 374186009, type: 'Bot' },
    head: { ref: payload.head, sha, repo: { full_name: repository } },
    base: { ref: payload.base, repo: { full_name: repository } },
    title: payload.title, body: payload.body };
}

test('PR 作成に必要な項目だけを送信し、作成中のブランチ更新を検出する', async () => {
  const { head, base, title, body } = input;
  const payload = { head, base, title, body };
  const pr = openPRFixture(payload);
  function apiFor(response) {
    return async (path, data) => {
      if (path.includes('/git/ref/')) return ref;
      if (path.includes('/pulls?')) return [];
      if (!data) return pr;
      assert.equal(path, '/repos/owner/repo/pulls');
      assert.deepEqual(data, payload);
      return response;
    };
  }
  assert.equal(await run(input, repo, apiFor(pr)), 'https://github.com/owner/repo/pull/1');
  await assert.rejects(run(input, repo, apiFor({ head: { sha: 'other' } })), /created PR/);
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
  assert.ok(step.includes("if: inputs.operation == 'comment-pr' || inputs.operation == 'comment-line' || inputs.operation == 'reply-line'"));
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

const lineRequest = { ...prComment, operation: 'comment-line', reviewed_sha: sha,
  path: 'src/資料.md', line: '21', side: 'RIGHT' };
const replyRequest = { ...prComment, operation: 'reply-line', reviewed_sha: sha, comment_id: '5066553502' };
const prPath = '/repos/owner/repo/pulls/42';
const parent = { id: 5066553502, pull_request_url: prTarget.url, subject_type: 'line',
  commit_id: sha, path: lineRequest.path, line: 21, side: 'RIGHT' };
const patch = '@@ -1 +1 @@\n-a\n+b\n@@ -10,2 +20,3 @@\n old\n-removed\n+added\n+more';

function reviewAPI({ target = parent, diff = patch, changeAt, pr = {}, response = {}, paged = false } = {}) {
  const posts = [];
  let reads = 0;
  async function api(path, payload) {
    if (payload) {
      posts.push([path, payload]);
      return { ...parent, id: 8, html_url: 'https://github.com/owner/repo/pull/42#discussion_r8',
        in_reply_to_id: payload.path ? undefined : parent.id, ...response };
    }
    if (path === prPath) return { ...prTarget, state: 'open',
      base: { ...prTarget.base, ref: 'main', sha: 'c'.repeat(40) },
      head: { repo: { full_name: repo }, sha: ++reads === changeAt ? 'b'.repeat(40) : sha }, ...pr };
    if (path === '/repos/owner/repo/pulls/comments/5066553502') return target;
    if (paged && path === prPath + '/files?per_page=100&page=1') return Array(100).fill({ filename: 'other' });
    assert.equal(path, prPath + '/files?per_page=100&page=' + (paged ? 2 : 1));
    return [{ filename: lineRequest.path, patch: diff }];
  }
  return { posts, api };
}

test('複数ページの差分から追加行・削除行・前後の行を照合して指定の位置に一度だけ投稿する', async () => {
  for (const [side, line] of [['RIGHT', 21], ['LEFT', 11], ['RIGHT', 20]]) {
    const { posts, api } = reviewAPI({ paged: true, response: { side, line } });
    await run({ ...lineRequest, side, line: String(line) }, repo, api);
    assert.deepEqual(posts, [[prPath + '/comments',
      { commit_id: sha, path: lineRequest.path, side, line, body: input.body }]]);
  }
});

test('同じ PR の現在の親コメントへの返信では本文だけを送る', async () => {
  const { posts, api } = reviewAPI();
  await run(replyRequest, repo, api);
  assert.deepEqual(posts, [[prPath + '/comments/5066553502/replies', { body: input.body }]]);
});

test('操作に合わない入力や不正な位置・番号は API 呼び出し前に拒否する', () => {
  for (const fields of [{ path: '../x' }, { line: '0' }, { side: 'right' }, { comment_id: '7' },
    { reviewed_sha: 'abc' }, { issue_number: '42/1' }, { title: '不要' }]) {
    assert.throws(() => validate({ ...lineRequest, ...fields }));
  }
  assert.throws(() => validate({ ...replyRequest, comment_id: '1/replies' }));
  assert.throws(() => validate({ ...replyRequest, line: '3' }));
  assert.throws(() => validate({ ...prComment, path: 'other' }));
});

test('差分外の行・左右の誤り・差分欠落・HEAD 不一致では投稿しない', async () => {
  for (const [fields, options] of [[{ line: '19' }], [{ side: 'LEFT' }], [{ path: 'other' }],
    [{}, { diff: null }], [{}, { changeAt: 1 }], [{}, { changeAt: 2 }]]) {
    const { posts, api } = reviewAPI(options);
    await assert.rejects(run({ ...lineRequest, ...fields }, repo, api), /Line outside diff|Unexpected PR/);
    assert.equal(posts.length, 0);
  }
});

test('閉じた PR や対象外の PR・フォークには行コメントを投稿しない', async () => {
  for (const pr of [{ state: 'closed' }, { number: 43 }, { url: 'other' },
    { head: { repo: { full_name: 'fork/repo' }, sha } }, { base: { ...prTarget.base, ref: 'dev', sha } }]) {
    const { posts, api } = reviewAPI({ pr });
    await assert.rejects(run(lineRequest, repo, api), /Unexpected PR/);
    assert.equal(posts.length, 0);
  }
});

test('別 PR・古いコミット・返信・差分外のコメントには返信しない', async () => {
  for (const fields of [{ pull_request_url: 'other' }, { commit_id: 'old' }, { in_reply_to_id: 9 },
    { line: null }, { line: 999 }, { id: 9 }, { subject_type: 'file' }]) {
    const { posts, api } = reviewAPI({ target: { ...parent, ...fields } });
    await assert.rejects(run(replyRequest, repo, api), /Invalid parent|Line outside diff/);
    assert.equal(posts.length, 0);
  }
});

test('投稿後に HEAD が変わった場合や返信先が異なる場合は失敗し再送しない', async () => {
  for (const options of [{ changeAt: 3 }, { response: { in_reply_to_id: 2 } }, { response: { html_url: 'other' } }]) {
    const { posts, api } = reviewAPI(options);
    await assert.rejects(run(replyRequest, repo, api), /Unexpected PR|Invalid review comment/);
    assert.equal(posts.length, 1);
  }
});

const commentRepo = 'netakiryosuke/retail-commerce-platform';
const root = '/repos/' + commentRepo;
const owner = { id: 212022772, type: 'User' };
const issueURL = 'https://api.github.com' + root + '/issues/148';
const command = { version: 1, head: input.head, expectedHeadSha: sha, title: input.title, body: input.body };
const event = { action: 'created', sender: owner,
  repository: { id: 1513492699, full_name: commentRepo, private: true, default_branch: 'main' },
  issue: { id: 23, number: 148, state: 'open', url: issueURL, repository_url: 'https://api.github.com' + root },
  comment: { id: 42, user: owner, author_association: 'OWNER', issue_url: issueURL,
    created_at: '2027-01-01T00:00:00Z', updated_at: '2027-01-01T00:00:00Z',
    body: '/app-open-pr\n' + JSON.stringify(command) } };
const context = { repo: commentRepo, ref: 'refs/heads/main', attempt: '1' };

test('起票コメントの本文をデータとして保持し、対象Issueとコメントの参照を追加する', () => {
  const request = commentRequest(event, context);
  assert.equal(request.inputs.body, input.body +
    '\n\nRelated issue: https://github.com/' + commentRepo + '/issues/148' +
    '\nRequest: https://github.com/' + commentRepo + '/issues/148#issuecomment-42' +
    '\n<!-- app-open-pr issue=23 comment=42 sha256=' + createHash('sha256').update(event.comment.body).digest('hex') + ' -->');
  assert.equal(request.inputs.reviewed_sha, sha);
});

test('別repo、外部actor、Bot、編集、PR、閉じたIssue、再実行、非mainの依頼を拒否する', () => {
  for (const mutation of [
    { repository: { ...event.repository, id: 1 } }, { sender: { ...owner, id: 1 } },
    { sender: { ...owner, type: 'Bot' } }, { comment: { ...event.comment, user: { ...owner, id: 1 } } },
    { comment: { ...event.comment, author_association: 'MEMBER' } }, { action: 'edited' },
    { issue: { ...event.issue, pull_request: {} } }, { issue: { ...event.issue, state: 'closed' } },
    { comment: { ...event.comment, issue_url: 'other' } },
    { comment: { ...event.comment, updated_at: '2027-01-01T00:00:01Z' } }, { repository: { ...event.repository, private: false } },
  ]) assert.throws(() => commentRequest({ ...event, ...mutation }, context));
  for (const mutation of [{ attempt: '2' }, { ref: 'refs/heads/Main' }, { repo: 'other/repo' }])
    assert.throws(() => commentRequest(event, { ...context, ...mutation }));
});

test('通常コメント、誤ったマーカー、未知キー、重複キー、型違反、シェル文字列のheadを拒否する', () => {
  for (const body of ['普通のコメント', '/APP-OPEN-PR\n' + JSON.stringify(command),
    '/app-open-pr\n{"version":1,"version":1}', '/app-open-pr\n' + JSON.stringify(command).replace('"head":', '"h\\u0065ad":"a","head":'),
    ...[{ unknown: 1 }, { version: '1' }, { head: 'a;id' }, { expectedHeadSha: 'abc' }, { body: null },
      { title: 'x'.repeat(257) }, { body: 'x'.repeat(65537) }].map(fields =>
      '/app-open-pr\n' + JSON.stringify({ ...command, ...fields }))]) {
    assert.throws(() => commentRequest({ ...event, comment: { ...event.comment, body } }, context));
  }
});

function requestAPI({ existing = [], issueChange = false, changedComment = false, editedComment = false, changedHeadAt, postChange = {} } = {}) {
  const request = commentRequest(event, context);
  const pr = openPRFixture(request.inputs, commentRepo);
  const posts = [];
  let heads = 0;
  async function api(path, payload) {
    if (path.startsWith(root + '/git/ref/')) return ++heads === changedHeadAt
      ? { ...ref, object: { ...ref.object, sha: 'b'.repeat(40) } } : ref;
    if (path.startsWith(root + '/pulls?')) return existing;
    if (path === root + '/issues/148') return issueChange ? { ...event.issue, state: 'closed' } : event.issue;
    if (path === root + '/issues/comments/42') return changedComment ? { ...event.comment, body: 'edited' } :
      editedComment ? { ...event.comment, updated_at: '2027-01-01T00:00:01Z' } : event.comment;
    if (path === root + '/pulls') {
      posts.push(payload);
      return { ...pr, ...postChange };
    }
    assert.equal(path, root + '/pulls/1');
    return pr;
  }
  return { request, pr, posts, api };
}

test('同一内容の既存PRは再作成せず、それ以外の競合、閉鎖、HEAD変更は停止する', async () => {
  const normal = requestAPI();
  assert.equal(await run(normal.request.inputs, commentRepo, normal.api, normal.request.issue),
    'https://github.com/' + commentRepo + '/pull/1');
  assert.equal(normal.posts.length, 1);
  const repeat = requestAPI({ existing: [normal.pr] });
  await run(repeat.request.inputs, commentRepo, repeat.api, repeat.request.issue);
  assert.equal(repeat.posts.length, 0);
  for (const options of [{ existing: [{ ...normal.pr, body: 'different' }] },
    { existing: [normal.pr, normal.pr] }, { existing: [{ ...normal.pr, state: 'closed' }] }, { issueChange: true }, { changedComment: true }, { editedComment: true },
    { changedHeadAt: 1 }, { changedHeadAt: 2 }]) {
    const failure = requestAPI(options);
    await assert.rejects(run(failure.request.inputs, commentRepo, failure.api, failure.request.issue));
    assert.equal(failure.posts.length, 0);
  }
  for (const options of [{ changedHeadAt: 3 }, { postChange: { user: owner } }]) {
    const failure = requestAPI(options);
    await assert.rejects(run(failure.request.inputs, commentRepo, failure.api, failure.request.issue));
    assert.equal(failure.posts.length, 1);
  }
});

test('実際のCLIで新規コメントの検証を読み取りAPIだけで実行する', () => {
  const mock = `
    import fs from 'node:fs';
    import { syncBuiltinESMExports } from 'node:module';
    const read = fs.readFileSync;
    fs.readFileSync = (path, ...args) => path === 'mock-event'
      ? ${JSON.stringify(JSON.stringify(event))} : read(path, ...args);
    syncBuiltinESMExports();
    globalThis.fetch = async (url, options) => {
      if (options.method !== 'GET' || options.headers.Authorization !== 'Bearer read-only') throw Error('unexpected call');
      if (url === 'https://api.github.com${root}/issues/148') return Response.json(${JSON.stringify(event.issue)});
      if (url === 'https://api.github.com${root}/issues/comments/42') return Response.json(${JSON.stringify(event.comment)});
      if (url === 'https://api.github.com${root}/git/ref/heads/feature/a') return Response.json(${JSON.stringify(ref)});
      throw Error('unexpected URL');
    };
  `;
  const result = spawnSync(process.execPath,
    ['--import', 'data:text/javascript,' + encodeURIComponent(mock), '.github/app.mjs', 'validate'],
    { encoding: 'utf8', env: { GITHUB_EVENT_PATH: 'mock-event', GITHUB_EVENT_NAME: 'issue_comment',
      GITHUB_REPOSITORY: commentRepo, GITHUB_REF: context.ref, GITHUB_RUN_ATTEMPT: '1', READ_TOKEN: 'read-only' } });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout, '');
});

test('POSTの結果が不明なら検索し直して候補を記録するが再送も成功扱いもしない', async () => {
  const fixture = requestAPI();
  let searches = 0;
  let posts = 0;
  const reported = [];
  await assert.rejects(run(fixture.request.inputs, commentRepo, async (path, payload) => {
    if (path.startsWith(root + '/pulls?')) return ++searches === 1 ? [] : [fixture.pr];
    if (path === root + '/pulls') {
      posts++;
      throw Error('unknown POST result');
    }
    return fixture.api(path, payload);
  }, fixture.request.issue, candidate => reported.push(candidate)));
  assert.equal(posts, 1);
  assert.equal(searches, 2);
  assert.deepEqual(reported, [fixture.pr]);
});

test('CLI executeでコメントからAppトークンを使う起票経路を検証する', () => {
  const fixture = requestAPI();
  const mock = `
    import fs from 'node:fs';
    import { syncBuiltinESMExports } from 'node:module';
    const read = fs.readFileSync;
    fs.readFileSync = (path, ...args) => path === 'mock-event'
      ? ${JSON.stringify(JSON.stringify(event))} : read(path, ...args);
    syncBuiltinESMExports();
    globalThis.fetch = async (url, options) => {
      const issueRead = url.includes('/issues/');
      if (options.headers.Authorization !== (issueRead ? 'Bearer read-only' : 'Bearer fake-app') ||
          (issueRead && options.method !== 'GET')) throw Error('unexpected token or method');
      if (url === 'https://api.github.com${root}/issues/148') return Response.json(${JSON.stringify(event.issue)});
      if (url === 'https://api.github.com${root}/issues/comments/42') return Response.json(${JSON.stringify(event.comment)});
      if (url === 'https://api.github.com${root}/git/ref/heads/feature/a') return Response.json(${JSON.stringify(ref)});
      if (url.startsWith('https://api.github.com${root}/pulls?')) return Response.json([]);
      if (url === 'https://api.github.com${root}/pulls/1') return Response.json(${JSON.stringify(fixture.pr)});
      if (url === 'https://api.github.com${root}/pulls' && options.method === 'POST') {
        const data = JSON.parse(options.body);
        if (data.body !== ${JSON.stringify(fixture.request.inputs.body)}) throw Error('body mismatch');
        return Response.json(${JSON.stringify(fixture.pr)}, {status: 201});
      }
      throw Error('unexpected URL');
    };
  `;
  const result = spawnSync(process.execPath,
    ['--import', 'data:text/javascript,' + encodeURIComponent(mock), '.github/app.mjs', 'execute'],
    { encoding: 'utf8', env: { GITHUB_EVENT_PATH: 'mock-event', GITHUB_EVENT_NAME: 'issue_comment',
      GITHUB_REPOSITORY: commentRepo, GITHUB_REF: context.ref, GITHUB_RUN_ATTEMPT: '1', APP_TOKEN: 'fake-app', READ_TOKEN: 'read-only' } });
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /https:\/\/github.com\/netakiryosuke\/retail-commerce-platform\/pull\/1/);
  assert.doesNotMatch(result.stdout, /fake-app|echo hi/);
});

test('起票のロックはheadで共通化し、その他の手動実行はrun IDごとに独立する', () => {
  const mocks = [
    [{ inputs: input }, 'workflow_dispatch', '101', 'pr-feature/a'],
    [{ inputs: { ...input, head: 'Feature/A' } }, 'workflow_dispatch', '102', 'pr-feature/a'],
    [event, 'issue_comment', '103', 'pr-feature/a'],
    [{ inputs: { operation: 'smoke' } }, 'workflow_dispatch', '104', 'run-104'],
    [{ inputs: comment }, 'workflow_dispatch', '105', 'run-105'],
  ];
  for (const [payload, eventName, runId, expected] of mocks) {
    const mock = `
      import fs from 'node:fs';
      import { syncBuiltinESMExports } from 'node:module';
      const read = fs.readFileSync;
      fs.readFileSync = (path, ...args) => path === 'mock-event'
        ? ${JSON.stringify(JSON.stringify(payload))} : read(path, ...args);
      fs.appendFileSync = (path, data) => {
        if (path !== 'mock-output') throw Error('unexpected output');
        process.stdout.write(data);
      };
      syncBuiltinESMExports();
      globalThis.fetch = async url => {
        if (url === 'https://api.github.com${root}/issues/148') return Response.json(${JSON.stringify(event.issue)});
        if (url === 'https://api.github.com${root}/issues/comments/42') return Response.json(${JSON.stringify(event.comment)});
        if (url === 'https://api.github.com${root}/git/ref/heads/feature/a') return Response.json(${JSON.stringify(ref)});
        throw Error('unexpected URL');
      };
    `;
    const result = spawnSync(process.execPath,
      ['--import', 'data:text/javascript,' + encodeURIComponent(mock), '.github/app.mjs', 'validate'],
      { encoding: 'utf8', env: { GITHUB_EVENT_PATH: 'mock-event', GITHUB_EVENT_NAME: eventName,
        GITHUB_REPOSITORY: commentRepo, GITHUB_REF: context.ref, GITHUB_RUN_ATTEMPT: '1',
        GITHUB_RUN_ID: runId, GITHUB_OUTPUT: 'mock-output', READ_TOKEN: 'read-only' } });
    assert.equal(result.status, 0, result.stderr);
    assert.equal(result.stdout, 'lock=' + expected + '\n');
  }
});
