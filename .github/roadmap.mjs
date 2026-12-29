import { pathToFileURL } from 'node:url';

const repo = 'netakiryosuke/retail-commerce-platform';
const api = 'https://api.github.com/repos/' + repo;
const target = '/issues/40';
const start = '<!-- ROADMAP:START -->';
const end = '<!-- ROADMAP:END -->';
const stamp = /^更新: \d{4}-\d\d-\d\d \d\d:\d\d JST(?:（初回スナップショット。自動更新は設定中）)?(?=\r?$)/gm;
const labels = {
  done: 'Done', active: 'In progress', review: 'In review', ready: 'Todo（着手可能）',
  waiting: 'Todo（依存待ち）', backlog: 'Backlog', unknown: '未登録・その他', final: '終了時',
};

function requireData(valid) {
  if (!valid) throw new Error('Incomplete or inconsistent roadmap data');
}

function checkTarget(issue) {
  requireData(issue.number === 40 && issue.id === 7348366497 && issue.repository_url === api &&
    !issue.pull_request && issue.state === 'open' && typeof issue.body === 'string');
  const { body } = issue;
  requireData(body.split('ROADMAP:').length === 3 && body.split(start).length === 2 && body.split(end).length === 2 &&
    body.indexOf(start) < body.indexOf(end) && body.match(stamp)?.length === 1 &&
    body.slice(0, body.indexOf(start)).match(stamp));
  return body;
}

async function pages(request, path) {
  const result = [];
  const seen = new Set();
  const separator = path.includes('?') ? '&' : '?';
  for (let page = 1; ; page++) {
    const { data, next } = await request(path + separator + 'per_page=100&page=' + page);
    requireData(Array.isArray(data) && (!next && page === 1 || data.length > 0));
    for (const item of data) {
      requireData(item.repository_url === api && Number.isSafeInteger(item.number) &&
        item.number > 0 && !seen.has(item.number) && Number.isSafeInteger(item.id));
      seen.add(item.number);
      result.push(item);
    }
    if (!next) return result;
  }
}

function phase(issue, pending) {
  if (issue.state === 'closed') return 'done';
  if (issue.number === 7) return 'final';
  switch (issue.status?.name) {
    case 'In progress': return 'active';
    case 'In review': return 'review';
    case 'Todo': return pending ? 'waiting' : 'ready';
    case 'Backlog': return 'backlog';
    default: return 'unknown';
  }
}

// 初回の手書き表と以降の生成表で共通の、同一リポジトリへのリンクだけを読む。
function previousNumbers(body) {
  const block = body.slice(body.indexOf(start) + start.length, body.indexOf(end));
  const numbers = new Set();
  for (const row of block.split(/\r?\n/).filter(line => line.startsWith('| [#'))) {
    const match = /^\| \[#([1-9]\d*) [^\]]+\]\(([^)]+)\) \|/.exec(row);
    requireData(match && match[2] === 'https://github.com/' + repo + '/issues/' + match[1]);
    const number = Number(match[1]);
    requireData(Number.isSafeInteger(number) && !numbers.has(number));
    numbers.add(number);
  }
  const count = /^## 進捗と着手順（計 (\d+) 件）$/m.exec(block);
  requireData(numbers.size > 0 && (count ? numbers.size === Number(count[1]) :
    /^### 個別Issue一覧$/m.test(block)));
  return numbers;
}

async function collect(request, previous) {
  const all = await pages(request, '/issues?state=all&sort=created&direction=asc');
  checkTarget(all.find(i => i.number === 40));
  const tasks = all.filter(i => !i.pull_request && ![12, 40].includes(i.number));
  const byNumber = new Map(tasks.map(i => [i.number, i]));
  for (const number of previous) requireData(byNumber.has(number));
  // 初回確定済みの対象が欠けていれば、削除・移管を確認するまで公開しない。
  requireData([2, 3, 4, 5, 6, 7, 14, 15, 16, 17, 18, 19, 22, 23, 24,
    29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39].every(n => byNumber.has(n)));
  for (const i of tasks) {
    requireData(['open', 'closed'].includes(i.state) && typeof i.title === 'string' &&
      i.title.trim() && (i.status === null || typeof i.status?.name === 'string'));
    const summary = i.issue_dependencies_summary;
    requireData(Number.isSafeInteger(summary.total_blocked_by) && summary.total_blocked_by >= 0);
    const deps = summary.total_blocked_by === 0 ? [] :
      await pages(request, '/issues/' + i.number + '/dependencies/blocked_by');
    requireData(deps.length === summary.total_blocked_by && deps.every(d =>
      d.number !== i.number && byNumber.get(d.number)?.id === d.id && byNumber.get(d.number).state === d.state));
    const pending = deps.filter(d => d.state === 'open').length;
    requireData(pending === summary.blocked_by);
    i.deps = deps.map(d => d.number).sort((a, b) => a - b);
    i.phase = phase(i, pending);
    // No Markdown, HTML, mentions, diagram syntax or control characters from titles.
    i.label = i.title.replace(/[^\p{L}\p{N}ー・、。]+/gu, ' ').trim() || '無題';
  }
  return tasks.sort((a, b) => a.number - b.number);
}

const ref = n => '#' + n;
const list = numbers => numbers.map(ref).join('、') || '—';
const feature = n => n >= 29 && n <= 39;

function graph(tasks, members) {
  const main = tasks.filter(i => members === feature(i.number));
  const included = new Set(main.flatMap(i => [i.number, ...i.deps]));
  if (members) included.add(14);
  const lines = ['```mermaid', 'flowchart LR'];
  for (const i of tasks.filter(i => included.has(i.number))) {
    const short = Array.from(i.label).slice(0, 18).join('');
    lines.push(`  I${i.number}["#${i.number} ${short}"]:::${i.phase}`);
  }
  for (const i of main) {
    for (const d of i.deps) lines.push(`  I${d} --> I${i.number}`);
  }
  if (!members) {
    for (const [from, to] of [[2, 3], [3, 6], [4, 6], [5, 6]]) {
      if (!main.find(i => i.number === to).deps.includes(from)) lines.push(`  I${from} -.-> I${to}`);
    }
  }
  const colors = { done: '#ddf4e7', active: '#fff0cf', review: '#ecdfff', ready: '#dcecff',
    waiting: '#ffdede', backlog: '#edf1f5', unknown: '#ffffff', final: '#eadfce' };
  for (const [key, fill] of Object.entries(colors)) {
    lines.push(`  classDef ${key} fill:${fill},stroke:#516070,color:#152535`);
  }
  return [...lines, '```'].join('\n');
}

function render(tasks) {
  const selected = (...states) => tasks.filter(i => states.includes(i.phase));
  const summary = (...states) => selected(...states).map(i => '#' + i.number + ' ' + i.label).join(' ／ ') || 'なし';
  const lines = [
    '## 進捗と着手順（計 ' + tasks.length + ' 件）', '',
    '| ' + Object.values(labels).join(' | ') + ' |',
    '|' + '---:|'.repeat(Object.keys(labels).length),
    '| ' + Object.keys(labels).map(k => selected(k).length).join(' | ') + ' |', '',
    '- **進行中・レビュー中**　' + summary('active', 'review'),
    '- **着手可能**　' + summary('ready'),
    '- **依存待ちの Todo**　' + summary('waiting'),
    '- #7 はプロジェクト終了時に実施。', '',
    '実線は GitHub の先行 Issue → 後続 Issue、点線は初期の本文上の関係（着手判定外）。',
    '🟢 完了　🟠 進行中　🟣 レビュー中　🔵 着手可能　🔴 依存待ち　灰色 Backlog　白 未登録・その他　茶色 終了時',
    '', '### 全体（会員実装の詳細は次図）', '', graph(tasks, false),
    '', '### 会員・認証（#14 の分割）', '', graph(tasks, true),
    '', '### 個別 Issue 一覧', '', '| Issue | 状態 | 先行 Issue（登録済み） |', '|---|---|---|',
  ];
  for (const i of tasks) {
    const url = 'https://github.com/' + repo + '/issues/' + i.number;
    lines.push(`| [#${i.number} ${i.label}](${url}) | ${labels[i.phase]} | ${list(i.deps)} |`);
  }
  return lines.join('\n');
}

export async function refresh(request, now = new Date()) {
  const original = checkTarget((await request(target)).data);
  const tasks = await collect(request, previousNumbers(original));
  const prefix = original.slice(0, original.indexOf(start) + start.length);
  const suffix = original.slice(original.indexOf(end));
  const compose = rows => prefix + '\n\n' + render(rows) + '\n\n' + suffix;
  let generated = compose(tasks);
  if (generated.length > 65536) {
    generated = compose(tasks.map(i => ({ ...i, label: Array.from(i.label).slice(0, 24).join('') })));
  }
  if (generated === original) return false;
  const jst = new Date(now.getTime() + 9 * 3600000).toISOString().slice(0, 16).replace('T', ' ');
  const body = generated.replace(stamp, '更新: ' + jst + ' JST');
  requireData(body.length <= 65536 && checkTarget((await request(target)).data) === original);
  const saved = await request(target, body);
  requireData(checkTarget(saved.data) === body);
  return true;
}

async function github(path, body) {
  const response = await fetch(api + path, {
    method: body === undefined ? 'GET' : 'PATCH',
    headers: {
      Authorization: 'Bearer ' + process.env.GITHUB_TOKEN,
      'X-GitHub-Api-Version': '2026-03-10',
      'Content-Type': 'application/json',
    },
    redirect: 'error', signal: AbortSignal.timeout(15000),
    body: body === undefined ? undefined : JSON.stringify({ body }),
  });
  if (response.status !== 200) throw new Error('GitHub HTTP ' + response.status);
  const data = await response.json();
  const next = /rel="next"/.test(response.headers.get('link') || '');
  return { data, next };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    requireData(process.env.GITHUB_TOKEN && process.env.GITHUB_REF === 'refs/heads/main' &&
      process.env.GITHUB_REPOSITORY === repo);
    console.log(await refresh(github) ? 'Updated issue 40' : 'No changes');
  } catch {
    console.error('Roadmap refresh failed. Check GitHub access, data and issue markers before retrying.');
    process.exitCode = 1;
  }
}
