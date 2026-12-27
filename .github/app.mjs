import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const unexpectedPR = 'Check created PR immediately: unexpected head or base';

function check(ok, message) {
  if (!ok) throw new Error(message);
}

export function validate({ operation, head = '', base = 'main', title = '', body = '', reviewed_sha = '', issue_number = '', ...extra }) {
  check(!Object.keys(extra).length, 'Unknown input');
  check(operation === 'comment' || issue_number === '', 'Unexpected issue number');
  check(base === 'main', 'Invalid base');
  if (operation === 'smoke') {
    check([head, title, body, reviewed_sha].every(value => value === ''), 'Unexpected smoke inputs');
    return;
  }
  check(typeof body === 'string' && body.trim() && body.length <= 60000 &&
    !/\p{Cc}/u.test(body.replace(/[\r\n\t]/g, '')), 'Invalid body');
  if (operation === 'create-issue' || operation === 'comment') {
    check(head === '' && reviewed_sha === '', 'Unexpected PR inputs');
  }
  if (operation === 'comment') {
    check(title === '', 'Unexpected comment title');
    check(typeof issue_number === 'string' && /^[1-9][0-9]*$/.test(issue_number) &&
      Number.isSafeInteger(Number(issue_number)), 'Invalid issue number');
    return { body };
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

export async function run(inputs, repo, api) {
  const payload = validate(inputs);
  if (!payload) {
    const { total_count, repositories } = await api('/installation/repositories');
    check(total_count === 1 && repositories?.length === 1, 'Unexpected token scope');
    const [metadata] = repositories;
    check(metadata.full_name === repo && metadata.private === true, 'Unexpected repository');
    return 'Repository access confirmed';
  }
  const root = '/repos/' + repo;
  if (inputs.operation === 'create-issue') {
    const issue = await api(root + '/issues', payload);
    check(issue?.repository_url === 'https://api.github.com' + root &&
      Number.isSafeInteger(issue.number) && issue.number > 0, 'Invalid issue response');
    return 'https://github.com/' + repo + '/issues/' + issue.number;
  }
  if (inputs.operation === 'comment') {
    const path = root + '/issues/' + inputs.issue_number;
    const comment = await api(path + '/comments', payload);
    check(comment.issue_url === 'https://api.github.com' + path &&
      Number.isSafeInteger(comment.id) && comment.id > 0, 'Invalid comment response');
    return 'https://github.com/' + repo + '/issues/' + inputs.issue_number + '#issuecomment-' + comment.id;
  }
  const ref = await api(root + '/git/ref/heads/' + payload.head);
  check(ref.ref === 'refs/heads/' + payload.head && ref.object?.type === 'commit' &&
    ref.object.sha === inputs.reviewed_sha, 'Head does not match reviewed SHA');
  const pr = await api(root + '/pulls', payload);
  check(pr.head?.sha === inputs.reviewed_sha && pr.head.ref === payload.head &&
    pr.head.repo?.full_name === repo && pr.base?.ref === payload.base &&
    Number.isSafeInteger(pr.number), unexpectedPR);
  return 'https://github.com/' + repo + '/pull/' + pr.number;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { GITHUB_EVENT_PATH, GITHUB_REPOSITORY, APP_TOKEN } = process.env;
  try {
    const inputs = JSON.parse(readFileSync(GITHUB_EVENT_PATH, 'utf8')).inputs;
    if (process.argv[2] === 'validate') validate(inputs);
    else {
      check(process.argv[2] === 'execute' && APP_TOKEN, 'Missing command or token');
      console.log(await run(inputs, GITHUB_REPOSITORY, async (path, payload) => {
        const response = await fetch('https://api.github.com' + path, {
          redirect: 'error',
          method: payload ? 'POST' : 'GET',
          headers: { Authorization: 'Bearer ' + APP_TOKEN, 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
        });
        check(response.ok, 'GitHub API request failed');
        return response.json();
      }));
    }
  } catch (error) {
    console.error(error?.message === unexpectedPR ? unexpectedPR :
      'App request failed. Check inputs, permissions and existing posts before retrying.');
    process.exitCode = 1;
  }
}
