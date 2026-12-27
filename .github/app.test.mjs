import test from 'node:test';
import assert from 'node:assert/strict';
import { run, validate } from './app.mjs';

const repo = 'owner/repo';
const sha = 'a'.repeat(40);
const input = { operation: 'open-pr', head: 'feature/a', base: 'main',
  title: 'Update docs', body: '説明\n$(false) `echo hi` ${{ secrets.TEST }}', reviewed_sha: sha };
const ref = { ref: 'refs/heads/feature/a', object: { type: 'commit', sha } };

test('smoke only reads private repository metadata', async () => {
  const calls = [];
  await run({ operation: 'smoke' }, repo, async (...args) => {
    calls.push(args);
    return { full_name: repo, private: true };
  });
  assert.deepEqual(calls, [['']]);
  await assert.rejects(run({ operation: 'smoke' }, repo, async () => ({})));
});

test('reject invalid inputs before API access', () => {
  for (const [field, values] of Object.entries({
    operation: ['smoke', 'comment', 'OPEN-PR'],
    head: ['', 'main', 'MAIN', 'fork:branch', '../bad', 'x//y', 'x/.foo', 'a.lock', 'a;id', 'x\ny'],
    base: ['dev', 'Main', ''], title: [' ', 'a\nb', 'x'.repeat(257)],
    body: [null, '\n', 'a\0', 'x'.repeat(60001)], reviewed_sha: ['', 'a'.repeat(39), 'g'.repeat(40)],
  })) for (const value of values) assert.throws(() => validate({ ...input, [field]: value }));
});

test('wrong ref or SHA prevents POST', async () => {
  for (const result of [{ ...ref, ref: 'refs/heads/other' }, { ...ref, object: { type: 'commit', sha: 'b'.repeat(40) } }]) {
    const calls = [];
    await assert.rejects(run(input, repo, async path => { calls.push(path); return result; }), /Head/);
    assert.deepEqual(calls, ['/git/ref/heads/feature/a']);
  }
});

test('send only PR fields as data and detect concurrent updates', async () => {
  const { head, base, title, body } = input;
  const api = async (path, payload) => {
    if (!payload) return ref;
    assert.equal(path, '/pulls');
    assert.deepEqual(payload, { head, base, title, body });
    return { number: 1, head: { ref: head, sha, repo: { full_name: repo } }, base: { ref: base } };
  };
  assert.equal(await run(input, repo, api), 'https://github.com/owner/repo/pull/1');
  await assert.rejects(run(input, repo, async (_, payload) => payload ? { head: { sha: 'other' } } : ref), /created PR/);
});
