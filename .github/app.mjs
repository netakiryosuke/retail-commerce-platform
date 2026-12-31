import { appendFileSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { createHash } from 'node:crypto';

const unexpectedPR = 'Check created PR immediately: unexpected head or base';

function check(ok, message) {
  if (!ok) throw new Error(message);
}

function positive(value) {
  return typeof value === 'string' && /^[1-9][0-9]*$/.test(value) && Number.isSafeInteger(Number(value));
}

export function validate({
  operation, head = '', base = 'main', title = '', body = '', reviewed_sha = '', issue_number = '',
  path = '', line = '', side = '', comment_id = '', ...extra
}) {
  check(!Object.keys(extra).length, 'Unknown input');
  const isComment = operation === 'comment' || operation === 'comment-pr';
  const isLine = operation === 'comment-line' || operation === 'reply-line';
  check(operation === 'comment-line' || (path === '' && line === '' && side === ''), 'Unexpected location');
  check(operation === 'reply-line' || comment_id === '', 'Unexpected reply target');
  check(isComment || isLine || issue_number === '', 'Unexpected issue number');
  check(base === 'main', 'Invalid base');
  if (operation === 'smoke') {
    check([head, title, body, reviewed_sha].every(value => value === ''), 'Unexpected smoke inputs');
    return;
  }
  check(typeof body === 'string' && body.trim() && body.length <= 60000 &&
    !/\p{Cc}/u.test(body.replace(/[\r\n\t]/g, '')), 'Invalid body');
  if (operation === 'create-issue' || isComment) {
    check(head === '' && reviewed_sha === '', 'Unexpected PR inputs');
  }
  if (isComment || isLine) {
    check(title === '' && head === '' && positive(issue_number), 'Invalid comment inputs');
    if (isComment) return { body };
    check(typeof reviewed_sha === 'string' && /^[0-9a-f]{40}$/.test(reviewed_sha), 'Invalid HEAD');
    if (operation === 'reply-line') {
      check(positive(comment_id), 'Invalid comment ID');
      return { body };
    }
    check(typeof path === 'string' && !/[\p{Cc}\\]/u.test(path) &&
      path.split('/').every(part => part && part !== '.' && part !== '..'), 'Invalid path');
    check(positive(line) && ['LEFT', 'RIGHT'].includes(side), 'Invalid location');
    return { body, commit_id: reviewed_sha, path, line: Number(line), side };
  }
  check(typeof title === 'string' && title.trim() && title.length <= 256 &&
    !/[\p{Cc}\p{Zl}\p{Zp}]/u.test(title), 'Invalid title');
  if (operation === 'create-issue') return { title, body };
  check(operation === 'open-pr', 'Invalid operation');
  check(typeof head === 'string' && head.length <= 200 && head.toLowerCase() !== base &&
    head.split('/').every(part => /^[a-zA-Z0-9_][a-zA-Z0-9_.-]*$/.test(part) &&
      !part.includes('..') && !part.endsWith('.') && !part.endsWith('.lock')), 'Invalid head');
  check(typeof reviewed_sha === 'string' && /^[0-9a-f]{40}$/.test(reviewed_sha), 'Invalid reviewed SHA');
  return { head, base, title, body };
}

const repository = 'netakiryosuke/retail-commerce-platform';
const repositoryId = 1513492699;
const ownerId = 212022772;
const appUserId = 374186009;
const marker = '/app-open-pr\n';

function jsonFields(text) {
  // トップレベルの平坦な JSON のみ許可し、エスケープ表記でも重複キーを拒否する。
  const token = /[ \t\r\n]*("(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"|[{}:,]|1)/y;
  let position = 0;
  function next() {
    token.lastIndex = position;
    const match = token.exec(text);
    check(match, 'Invalid request JSON');
    position = token.lastIndex;
    return match[1];
  }
  check(next() === '{', 'Invalid request JSON');
  const data = Object.create(null);
  while (true) {
    const keyToken = next();
    check(keyToken.startsWith('"'), 'Invalid request key');
    const key = JSON.parse(keyToken);
    check(['version', 'head', 'expectedHeadSha', 'title', 'body'].includes(key) &&
      !Object.hasOwn(data, key), 'Unexpected or duplicate request key');
    check(next() === ':', 'Invalid request JSON');
    const value = next();
    check(value === '1' || value.startsWith('"'), 'Invalid request value');
    data[key] = JSON.parse(value);
    const separator = next();
    if (separator === '}') break;
    check(separator === ',', 'Invalid request JSON');
  }
  check(/^[ \t\r\n]*$/.test(text.slice(position)) &&
    Object.keys(data).length === 5 && data.version === 1, 'Invalid request JSON');
  return data;
}

function isOwner(user) {
  return user?.id === ownerId && user.type === 'User';
}

export function commentRequest(event, { repo, ref, attempt }) {
  const { repository: target, issue, comment, sender } = event;
  check(repo === repository && ref === 'refs/heads/main' && attempt === '1' &&
    target?.id === repositoryId && target.full_name === repo && target.private === true &&
    target.default_branch === 'main', 'Invalid repository or workflow run');
  check(event.action === 'created' && isOwner(sender) && isOwner(comment?.user) &&
    comment.author_association === 'OWNER', 'Invalid comment actor');
  check(issue && !('pull_request' in issue) && issue.state === 'open' &&
    Number.isSafeInteger(issue.id) && issue.id > 0 && Number.isSafeInteger(issue.number) && issue.number > 0 &&
    issue.repository_url === 'https://api.github.com/repos/' + repo &&
    issue.url === issue.repository_url + '/issues/' + issue.number &&
    Number.isSafeInteger(comment.id) && comment.id > 0 && comment.issue_url === issue.url && typeof comment.created_at === 'string' &&
    comment.created_at === comment.updated_at && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/.test(comment.created_at),
    'Invalid issue target');
  check(typeof comment.body === 'string' && comment.body.length <= 65536 &&
    comment.body.startsWith(marker), 'Invalid request marker or size');
  const request = jsonFields(comment.body.slice(marker.length));
  const issueLink = 'https://github.com/' + repo + '/issues/' + issue.number;
  const inputs = { operation: 'open-pr', base: 'main', head: request.head,
    reviewed_sha: request.expectedHeadSha, title: request.title, body: request.body };
  validate(inputs);
  const digest = createHash('sha256').update(comment.body).digest('hex');
  inputs.body += '\n\nRelated issue: ' + issueLink + '\nRequest: ' + issueLink + '#issuecomment-' + comment.id +
    '\n<!-- app-open-pr issue=' + issue.id + ' comment=' + comment.id + ' sha256=' + digest + ' -->';
  validate(inputs);
  return { inputs, issue: { id: issue.id, number: issue.number, commentId: comment.id, commentBody: comment.body, createdAt: comment.created_at, digest } };
}

async function checkHead(root, inputs, api) {
  const ref = await api(root + '/git/ref/heads/' + inputs.head);
  check(ref?.ref === 'refs/heads/' + inputs.head && ref.object?.type === 'commit' &&
    ref.object.sha === inputs.reviewed_sha, 'Head does not match reviewed SHA');
}

async function checkIssue(root, issue, api) {
  if (!issue) return;
  const target = await api(root + '/issues/' + issue.number);
  check(target?.id === issue.id && target.number === issue.number && target.state === 'open' &&
    !('pull_request' in target) && target.repository_url === 'https://api.github.com' + root &&
    target.url === target.repository_url + '/issues/' + issue.number, 'Issue changed');
  const comment = await api(root + '/issues/comments/' + issue.commentId);
  check(comment?.id === issue.commentId && comment.issue_url === target.url &&
    comment.body === issue.commentBody && isOwner(comment.user) && comment.author_association === 'OWNER' &&
    comment.created_at === issue.createdAt && comment.updated_at === issue.createdAt,
    'Request comment changed');
}

async function openPR(inputs, payload, repo, api, issue, report = () => {}, readAPI = api) {
  const root = '/repos/' + repo;
  await checkHead(root, inputs, api);
  async function findPRs() {
    const query = new URLSearchParams({ state: issue ? 'all' : 'open',
      head: repo.split('/')[0] + ':' + payload.head, base: payload.base, per_page: '100' });
    const results = [];
    for (let page = 1; page <= 30; page++) {
      query.set('page', String(page));
      const batch = await api(root + '/pulls?' + query);
      check(Array.isArray(batch) && batch.length <= 100, 'Unexpected PR matches');
      for (const match of batch) {
        check(match?.head?.ref === payload.head && match.head.repo?.full_name === repo &&
          match.base?.ref === payload.base && match.base.repo?.full_name === repo &&
          ['open', 'closed'].includes(match.state), 'Unexpected PR match');
        results.push(match);
      }
      if (batch.length < 100) return results;
    }
    throw new Error('PR search limit exceeded');
  }
  const matches = await findPRs();
  if (issue) {
    const provenance = '<!-- app-open-pr issue=' + issue.id + ' comment=' + issue.commentId + ' sha256=';
    check(!matches.some(pr => pr.state === 'closed' && pr.body?.includes(provenance)), 'Previously closed request');
  }
  if (issue) check(!matches.some(pr => pr.state === 'closed' && pr.head.sha === inputs.reviewed_sha),
    'Closed PR already used this HEAD');
  const existing = matches.filter(pr => pr.state === 'open');
  check(existing.length <= 1, 'Unexpected open PR matches');
  function checkPR(pr, message) {
    check(pr?.head?.sha === inputs.reviewed_sha && pr.head.ref === payload.head &&
      pr.head.repo?.full_name === repo && pr.base?.ref === payload.base &&
      pr.base.repo?.full_name === repo && pr.state === 'open' && pr.user?.id === appUserId &&
      pr.user.type === 'Bot' && pr.title === payload.title && pr.body === payload.body &&
      Number.isSafeInteger(pr.number) && pr.number > 0, message);
    return pr.number;
  }
  await checkIssue(root, issue, readAPI);
  await checkHead(root, inputs, api);
  let pr = existing[0];
  if (!pr) {
    try {
      pr = await api(root + '/pulls', payload);
    } catch (error) {
      // POST の結果が不明でも再送せず、確認できた候補だけを記録する。
      try {
        for (const candidate of (await findPRs()).filter(match => match.state === 'open')) report(candidate);
      } catch { /* 元の失敗を保持する */ }
      throw error;
    }
  }
  report(pr);
  const number = checkPR(pr, existing.length ? 'Existing PR does not match request' : unexpectedPR);
  const current = await api(root + '/pulls/' + number);
  report(current);
  checkPR(current, unexpectedPR);
  await checkHead(root, inputs, api);
  await checkIssue(root, issue, readAPI);
  return 'https://github.com/' + repo + '/pull/' + number;
}

// Unified diff headers give the first old/new file line for each hunk.
function includesLine(patch, { line, side }) {
  if (typeof patch !== 'string') return false;
  let oldLine, newLine;
  for (const row of patch.split('\n')) {
    const header = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/.exec(row);
    if (header) {
      oldLine = Number(header[1]);
      newLine = Number(header[2]);
    } else if (row.startsWith('-')) {
      if (oldLine++ === line && side === 'LEFT') return true;
    } else if (row.startsWith('+') || row.startsWith(' ')) {
      if (row.startsWith(' ')) oldLine++;
      if (newLine++ === line && side === 'RIGHT') return true;
    }
  }
  return false;
}

async function postLine(inputs, payload, repo, api) {
  const pulls = '/repos/' + repo + '/pulls';
  const prPath = pulls + '/' + inputs.issue_number;
  const prURL = 'https://api.github.com' + prPath;
  const sha = inputs.reviewed_sha;
  async function checkPR() {
    const pr = await api(prPath);
    check(pr?.url === prURL && pr.number === Number(inputs.issue_number) && pr.state === 'open' &&
      pr.base?.repo?.full_name === repo && pr.base.ref === 'main' && pr.base.sha &&
      pr.head?.repo?.full_name === repo && pr.head.sha === sha, 'Unexpected PR or HEAD');
    return pr.base.sha;
  }

  const base = await checkPR();
  let location = payload;
  let endpoint = prPath + '/comments';
  if (inputs.operation === 'reply-line') {
    const parent = await api(pulls + '/comments/' + inputs.comment_id);
    check(parent?.id === Number(inputs.comment_id) && parent.pull_request_url === prURL &&
      parent.commit_id === sha && parent.subject_type === 'line' && !parent.in_reply_to_id &&
      Number.isSafeInteger(parent.line) && parent.line > 0, 'Invalid parent comment');
    location = parent;
    endpoint += '/' + inputs.comment_id + '/replies';
  }

  let file;
  for (let page = 1; page <= 30; page++) {
    const files = await api(prPath + '/files?per_page=100&page=' + page);
    file = files.find(entry => entry.filename === location.path);
    if (file || files.length < 100) break;
  }
  check(includesLine(file?.patch, location), 'Line outside diff');
  check(await checkPR() === base, 'PR changed');
  const result = await api(endpoint, payload);
  const url = 'https://github.com/' + repo + '/pull/' + inputs.issue_number + '#discussion_r';
  check(result?.pull_request_url === prURL && result.commit_id === sha &&
    result.path === location.path && result.side === location.side && result.line === location.line &&
    (result.in_reply_to_id ?? null) === (location.id ?? null) &&
    Number.isSafeInteger(result.id) && result.id > 0 && result.html_url === url + result.id,
    'Invalid review comment response');
  check(await checkPR() === base, 'PR changed after posting');
  return result.html_url;
}

export async function run(inputs, repo, api, issue, report, readAPI) {
  const payload = validate(inputs);
  if (!payload) {
    const { total_count, repositories } = await api('/installation/repositories');
    check(total_count === 1 && repositories?.length === 1, 'Unexpected token scope');
    const [metadata] = repositories;
    check(metadata.full_name === repo && metadata.private === true, 'Unexpected repository');
    return 'Repository access confirmed';
  }
  if (inputs.operation === 'comment-line' || inputs.operation === 'reply-line') {
    return postLine(inputs, payload, repo, api);
  }
  const root = '/repos/' + repo;
  if (inputs.operation === 'create-issue') {
    const issue = await api(root + '/issues', payload);
    check(issue?.repository_url === 'https://api.github.com' + root &&
      Number.isSafeInteger(issue.number) && issue.number > 0, 'Invalid issue response');
    return 'https://github.com/' + repo + '/issues/' + issue.number;
  }
  if (inputs.operation === 'comment' || inputs.operation === 'comment-pr') {
    const isPR = inputs.operation === 'comment-pr';
    const number = inputs.issue_number;
    const path = root + '/issues/' + number;
    const lookup = isPR ? root + '/pulls/' + number : path;
    const target = await api(lookup);
    check(target?.url === 'https://api.github.com' + lookup && target.number === Number(number) &&
      (isPR ? target.base?.repo?.full_name === repo : !('pull_request' in target)), 'Invalid comment target');

    const comment = await api(path + '/comments', payload);
    const url = 'https://github.com/' + repo + (isPR ? '/pull/' : '/issues/') + number;
    check(comment?.issue_url === 'https://api.github.com' + path &&
      Number.isSafeInteger(comment.id) && comment.id > 0 &&
      comment.html_url === url + '#issuecomment-' + comment.id, 'Invalid comment response');
    return comment.html_url;
  }
  return openPR(inputs, payload, repo, api, issue, report, readAPI);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { GITHUB_EVENT_PATH, GITHUB_REPOSITORY, GITHUB_EVENT_NAME, GITHUB_REF,
    GITHUB_RUN_ATTEMPT, GITHUB_RUN_ID, GITHUB_OUTPUT, APP_TOKEN, READ_TOKEN } = process.env;
  let phase = 'validate';
  let status;
  function apiWithToken(token) {
    return async (path, payload) => {
      phase = payload ? 'POST' : 'GET';
      status = undefined;
      const response = await fetch('https://api.github.com' + path, {
        redirect: 'error',
        method: payload ? 'POST' : 'GET',
        headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      status = response.status;
      if (!response.ok) {
        const error = new Error('GitHub API request failed');
        error.httpPhase = phase;
        error.httpStatus = status;
        throw error;
      }
      phase += ' response';
      return response.json();
    };
  }
  try {
    const event = JSON.parse(readFileSync(GITHUB_EVENT_PATH, 'utf8'));
    const { inputs, issue } = GITHUB_EVENT_NAME === 'issue_comment'
      ? commentRequest(event, { repo: GITHUB_REPOSITORY, ref: GITHUB_REF, attempt: GITHUB_RUN_ATTEMPT })
      : { inputs: event.inputs };
    if (process.argv[2] === 'validate') {
      validate(inputs);
      if (issue) {
        check(READ_TOKEN, 'Missing read token');
        const root = '/repos/' + GITHUB_REPOSITORY;
        const readAPI = apiWithToken(READ_TOKEN);
        await checkIssue(root, issue, readAPI);
        await checkHead(root, inputs, readAPI);
      }
      if (GITHUB_OUTPUT) {
        // 同じhead/baseへの起票を手動とコメントの両方で直列化する。
        check(positive(GITHUB_RUN_ID), 'Invalid run ID');
        const lock = inputs.operation === 'open-pr' ? 'pr-' + inputs.head.toLowerCase() : 'run-' + GITHUB_RUN_ID;
        appendFileSync(GITHUB_OUTPUT, 'lock=' + lock + '\n');
      }
    } else {
      check(process.argv[2] === 'execute' && APP_TOKEN, 'Missing command or token');
      check(!issue || READ_TOKEN, 'Missing read token');
      console.log(await run(inputs, GITHUB_REPOSITORY, apiWithToken(APP_TOKEN), issue, pr => {
        if (Number.isSafeInteger(pr?.number) && pr.number > 0) {
          const actual = /^[0-9a-f]{40}$/.test(pr.head?.sha) ? pr.head.sha : 'unknown';
          console.log('PR candidate: https://github.com/' + GITHUB_REPOSITORY + '/pull/' + pr.number +
            ' expected=' + inputs.reviewed_sha + ' actual=' + actual);
        }
      }, issue ? apiWithToken(READ_TOKEN) : undefined));
    }
  } catch (error) {
    status = error?.httpStatus ?? status;
    phase = error?.httpPhase ?? phase;
    const http = Number.isInteger(status) ? ' HTTP ' + status : '';
    console.error(error?.message === unexpectedPR ? unexpectedPR :
      'App request failed: ' + phase + http);
    process.exitCode = 1;
  }
}
