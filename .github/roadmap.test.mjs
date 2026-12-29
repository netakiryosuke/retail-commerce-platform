import assert from 'node:assert/strict';
import test from 'node:test';
import { refresh } from './roadmap.mjs';

const date = new Date('2026-12-29T16:00Z');
function fixture() {
  const issues = Array.from({ length: 42 }, (_, index) => {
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
    '<!-- ROADMAP:START -->\n旧図\n<!-- ROADMAP:END -->\n補足';
  item(41).pull_request = {};
  item(7).status.name = 'Todo';
  item(14).status.name = 'In review';
  item(29).status.name = 'In progress';
  item(30).status.name = 'Todo';
  item(31).status.name = 'Todo';
  item(31).issue_dependencies_summary = { total_blocked_by: 2, blocked_by: 1 };
  item(32).status = null;
  const writes = [];
  async function request(path, body) {
    if (body !== undefined) {
      writes.push(path);
      assert.equal(path, '/issues/40');
      board.body = body;
    }
    if (path === '/issues/40') return { data: board };
    const page = Number(new URLSearchParams(path.split('?')[1]).get('page'));
    assert.ok([1, 2].includes(page));
    const first = page === 1;
    if (path.startsWith('/issues/31/dependencies/blocked_by?')) {
      return { data: [item(first ? 2 : 29)], next: first };
    }
    assert.ok(path.startsWith('/issues?state=all&'));
    return { data: first ? issues.slice(0, 30) : issues.slice(30), next: first };
  }
  return { request, item, board, writes };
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
  assert.equal(board.body.split('```').length, 5);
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
