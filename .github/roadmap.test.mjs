import assert from 'node:assert/strict';
import test from 'node:test';
import { refresh } from './roadmap.mjs';

const date = new Date('2026-12-29T16:00Z');
function fixture(size = 42) {
  const issues = Array.from({ length: size }, (_, index) => {
    const number = index + 1;
    return {
      repository_url: 'https://api.github.com/repos/netakiryosuke/retail-commerce-platform',
      id: number, number, title: 'テスト' + number,
      state: number <= 6 ? 'closed' : 'open', status: { name: 'Backlog' },
      issue_dependencies_summary: { total_blocked_by: 0, blocked_by: 0 },
    };
  });
  const item = n => issues[n - 1];
  const board = item(40);
  board.id = 7348366497;
  board.body = '手書き\n更新: 2026-12-29 11:36 JST（初回スナップショット。自動更新は設定中）\n' +
    '<!-- ROADMAP:START -->\n### 個別Issue一覧\n' +
    '| [#2 初期](https://github.com/netakiryosuke/retail-commerce-platform/issues/2) | Done | — |\n<!-- ROADMAP:END -->\n補足';
  item(41).pull_request = {};
  item(7).status.name = 'Todo';
  item(14).status.name = 'In review';
  item(29).status.name = 'In progress';
  item(30).status.name = 'Todo';
  item(31).status.name = 'Todo';
  item(31).issue_dependencies_summary = { total_blocked_by: 2, blocked_by: 1 };
  item(32).status = null;
  const dependencies = new Map([[31, [2, 29]]]);
  function setDeps(number, numbers) {
    dependencies.set(number, numbers);
    item(number).issue_dependencies_summary = {
      total_blocked_by: numbers.length, blocked_by: numbers.filter(n => item(n).state === 'open').length,
    };
  }
  const writes = [];
  async function request(path, body) {
    if (body !== undefined) {
      writes.push(path);
      assert.equal(path, '/issues/40');
      board.body = body;
    }
    if (path === '/issues/40') return { data: board };
    const page = Number(new URLSearchParams(path.split('?')[1]).get('page'));
    assert.ok(page >= 1 && page <= Math.ceil(size / 30));
    const dependencyMatch = /^\/issues\/(\d+)\/dependencies\/blocked_by\?/.exec(path);
    if (dependencyMatch) {
      const numbers = dependencies.get(Number(dependencyMatch[1]));
      assert.ok(numbers);
      const limit = Number(dependencyMatch[1]) === 31 ? 1 : 100;
      return { data: numbers.slice((page - 1) * limit, page * limit).map(item), next: page * limit < numbers.length };
    }
    assert.ok(path.startsWith('/issues?state=all&'));
    const limit = size > 100 ? 100 : 30;
    return { data: issues.slice((page - 1) * limit, page * limit), next: page * limit < size };
  }
  return { request, item, board, writes, setDeps };
}

test('一覧と依存の全ページから状態を集計し、手書き部分を残して変更時だけ更新する', async () => {
  const { request, board, writes } = fixture();
  assert.equal(await refresh(request, date), true);
  assert.ok(board.body.startsWith('手書き\n更新: 2026-12-30 01:00 JST\n<!-- ROADMAP:START -->'));
  assert.ok(board.body.endsWith('<!-- ROADMAP:END -->\n補足'));
  assert.ok(board.body.includes('| 6 | 1 | 1 | 1 | 1 | 27 | 1 | 1 |'));
  assert.ok(board.body.includes('- **着手可能**　#30 テスト30\n'));
  assert.ok(board.body.includes('I29 --> I31'));
  assert.ok(board.body.includes('I2 -.-> I3'));
  assert.ok(board.body.includes('I42['));
  assert.doesNotMatch(board.body, /テスト(12|40|41)\b/);
  assert.equal(await refresh(request, new Date('2027-01-01')), false);
  assert.deepEqual(writes, ['/issues/40']);
});

test('タイトルから図の命令・HTML・リンク・メンションを挿入できない', async () => {
  const { item, request, board } = fixture();
  item(42).title = '危険"]\nclick I1 "javascript:bad"\n``` <img> [x](url) | @user <!-- ROADMAP:END -->';
  await refresh(request, date);
  assert.ok(board.body.includes('危険 click I1 javascript bad img x url user ROADMAP END'));
  assert.doesNotMatch(board.body, /\nclick|<img>|@user|javascript:|\[x\]/);
  const normal = fixture();
  await refresh(normal.request, date);
  assert.equal(board.body.split('```').length, normal.board.body.split('```').length);
});

test('対象・マーカー・状態・依存の欠損や不一致では保存しない', async () => {
  for (const change of [
    f => f.board.number++,
    f => f.board.id++,
    f => f.board.body += '<!-- ROADMAP:START -->',
    f => f.board.body = f.board.body.replace('END', 'なし'),
    f => f.board.body = f.board.body.replace('更新:', '欠落'),
    f => delete f.item(29).status,
    f => f.item(30).state = '',
    f => f.item(31).issue_dependencies_summary.total_blocked_by++,
    f => f.item(29).repository_url = 'other',
    f => f.item(29).number = 30,
  ]) {
    const f = fixture();
    change(f);
    await assert.rejects(refresh(f.request));
    assert.equal(f.writes.length, 0);
  }
});

test('依存取得失敗と生成中の手書き変更を検出して中止する', async () => {
  for (const fail of [true, false]) {
    const f = fixture();
    await assert.rejects(refresh(async (path, body) => {
      if (path.includes('blocked_by')) {
        if (fail) throw new Error('HTTP 403');
        f.board.body += '追記';
      }
      return f.request(path, body);
    }));
    assert.equal(f.writes.length, 0);
  }
});

test('初回の手書き一覧にある追加番号の欠落やリンクの不一致を拒否する', async () => {
  for (const number of [2, 43]) {
    const f = fixture();
    f.board.body = f.board.body.replace('#2 初期', '#43 初期').replace('issues/2)', 'issues/' + number + ')');
    await assert.rejects(refresh(f.request));
    assert.equal(f.writes.length, 0);
  }
});

test('201件掲載後に次ページ情報が消え先頭100件しか取得できなければ本文を維持する', async () => {
  const f = fixture(204); // PR・閲覧用・一時検証を除く
  await refresh(f.request, date);
  const original = f.board.body;
  assert.ok(original.includes('計 201 件'));
  assert.ok(original.includes('issues/204)'));
  await assert.rejects(refresh(async (path, body) => {
    const result = await f.request(path, body);
    if (path.startsWith('/issues?')) result.next = false;
    return result;
  }));
  assert.deepEqual(f.writes, ['/issues/40']);
  assert.equal(f.board.body, original);
});

test('長い題名は全件を残して短縮し、短縮後も上限を超えると書き込まない', async () => {
  const f = fixture(204);
  for (let i = 1; i <= 204; i++) f.item(i).title = '題'.repeat(250);
  await refresh(f.request, date);
  assert.ok(f.board.body.length <= 65536);
  assert.equal(f.board.body.match(/^\| \[#/gm).length, 201);
  assert.equal(await refresh(f.request, date), false);
  const large = fixture(604);
  await assert.rejects(refresh(large.request));
  assert.equal(large.writes.length, 0);
});

function diagrams(body) {
  return Array.from(body.matchAll(/^\x60\x60\x60mermaid\n([\s\S]+?)\n\x60\x60\x60$/gm), match => match[1]);
}

function detailNodes(graph) {
  return Array.from(graph.matchAll(/^  I(\d+)\["([^"]+)"\]:::(\w+)$/gm),
    match => ({ number: Number(match[1]), reference: match[2].endsWith('（参照）'), phase: match[3] }));
}

function edges(graph, arrow) {
  const pattern = arrow === '-->' ? /^  I(\d+) --> I(\d+)$/gm : /^  I(\d+) -\.-> I(\d+)$/gm;
  return Array.from(graph.matchAll(pattern), match => match[1] + ':' + match[2]);
}

test('全体は基盤間の概念図、全Issueと実線・点線は機能別の詳細図の和で過不足なく表示する', async () => {
  const f = fixture(151);
  f.setDeps(6, [3]); // 本文の同じ関係は点線では重複させない。
  f.setDeps(50, [14, 47]);
  f.setDeps(72, [23, 50, 56, 151]);
  f.setDeps(100, [72, 87]);
  f.setDeps(151, [2, 100]);
  await refresh(f.request, date);
  const [overview, ...details] = diagrams(f.board.body);
  assert.ok(f.board.body.includes('### 全体（基盤間の概念図）'));
  assert.ok(overview.match(/^  [A-Z]\["/gm).length <= 10);
  assert.doesNotMatch(overview, /I\d+\[/);
  for (const title of ['会員・認証', '商品マスタ・ECカタログ・税', '在庫', '注文・決済・PSP', 'ポイント',
    '返品・領収書', '基幹売上・Kafka', '共通基盤・品質・インフラ', 'その他（未分類）']) {
    assert.ok(f.board.body.includes('### ' + title));
  }
  const expectedNumbers = Array.from({ length: 151 }, (_, index) => index + 1).filter(n => ![12, 40, 41].includes(n));
  const owners = details.flatMap(graph => detailNodes(graph).filter(issue => !issue.reference).map(issue => issue.number));
  assert.deepEqual(owners.sort((a, b) => a - b), expectedNumbers);
  const native = ['2:31', '29:31', '3:6', '14:50', '47:50', '23:72', '50:72', '56:72', '151:72',
    '72:100', '87:100', '2:151', '100:151'];
  const dotted = ['2:3', '4:6', '5:6'];
  assert.deepEqual(details.flatMap(graph => edges(graph, '-->')).sort(), native.sort());
  assert.deepEqual(details.flatMap(graph => edges(graph, '-.->')).sort(), dotted.sort());
  for (const graph of details) {
    const nodes = detailNodes(graph);
    assert.ok(nodes.length <= 24);
    assert.ok(nodes.filter(issue => !issue.reference).length <= 16);
    for (const edge of [...edges(graph, '-->'), ...edges(graph, '-.->')]) {
      const [from, to] = edge.split(':').map(Number);
      assert.ok(nodes.some(issue => issue.number === from));
      assert.ok(nodes.some(issue => issue.number === to && !issue.reference));
    }
  }
  const orderGraph = details.find(graph => edges(graph, '-->').includes('151:72'));
  assert.ok(detailNodes(orderGraph).some(issue => issue.number === 151 && issue.reference));
  assert.ok(details.some(graph => detailNodes(graph).some(issue => issue.number === 151 && !issue.reference)));
  assert.ok(details.some(graph => detailNodes(graph).some(issue => issue.number === 29 && issue.phase === 'active')));
  assert.equal(f.board.body.match(/^\| \[#/gm).length, expectedNumbers.length);
  assert.match(f.board.body, /\| \[#6 [^\n]+\| #3 \| #4、#5 \|/);
  assert.match(f.board.body, /\| \[#72 [^\n]+\| #23、#50、#56、#151 \| — \|/);
});

test('1件の依存だけで分割目安を超えても参照と実線を省略しない', async () => {
  const f = fixture(151);
  const dependencies = Array.from({ length: 30 }, (_, index) => index + 1).filter(n => n !== 12);
  f.setDeps(151, dependencies);
  await refresh(f.request, date);
  const [, ...details] = diagrams(f.board.body);
  const graph = details.find(graph => detailNodes(graph).some(issue => issue.number === 151 && !issue.reference));
  assert.equal(detailNodes(graph).length, dependencies.length + 1);
  assert.deepEqual(edges(graph, '-->'), dependencies.map(n => n + ':151'));
});
