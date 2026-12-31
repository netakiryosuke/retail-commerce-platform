import { appendFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

const shaPattern = /^[0-9a-f]{40}$/;
const targetPattern = /^[a-z][a-z0-9-]*$/;
const safeDocs = new Set(['README.md', 'docs/ROADMAP.md']);
const knownSpring = new Set(['member', 'product-master', 'inventory', 'ec', 'mock-psp', 'point', 'core']);
const knownWeb = new Set(['storefront', 'member-admin', 'admin', 'core-admin']);
const kafkaServices = new Set(['ec', 'point', 'core']);

function readGit(args) {
  return execFileSync('git', ['--no-replace-objects', ...args], { encoding: 'utf8',
    maxBuffer: 16 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] });
}

function requireCommit(git, sha) {
  if (!shaPattern.test(sha ?? '') || git(['cat-file', '-t', sha]).trim() !== 'commit') {
    throw new Error('Expected complete Git commit ID');
  }
}

function treeTargets(git, ref, root) {
  const rootEntry = git(['--literal-pathspecs', 'ls-tree', '-z', ref, '--', root]);
  if (!rootEntry) return [];
  if (!rootEntry.startsWith('040000 tree ')) throw new Error('Target root is not a Git directory');
  return git(['ls-tree', '-z', ref + ':' + root]).split('\0').filter(Boolean).flatMap(entry => {
    const separator = entry.indexOf('\t');
    if (separator < 0) throw new Error('Invalid target tree entry');
    const metadata = entry.slice(0, separator);
    const name = entry.slice(separator + 1);
    if (metadata.startsWith('100644 blob ') || metadata.startsWith('100755 blob ')) return [];
    if (!/^040000 tree [0-9a-f]{40}$/.test(metadata) || !targetPattern.test(name)) {
      throw new Error('Invalid target directory name or type');
    }
    return [name];
  });
}

function allTargets(git, refs, root) {
  return [...new Set(refs.flatMap(ref => treeTargets(git, ref, root)))].sort();
}

function hasKafka(git, refs) {
  return refs.map(ref => {
    const item = git(['--literal-pathspecs', 'ls-tree', '-z', ref, '--', 'infra/local/kafka']);
    if (item && !item.startsWith('040000 tree ')) throw new Error('Kafka foundation is not a directory');
    return Boolean(item);
  }).some(Boolean);
}

export function selectPaths(paths, spring, web, kafkaExists) {
  const all = reason => ({ spring, web, kafka: kafkaExists, reason });
  const selectedSpring = new Set();
  const selectedWeb = new Set();
  let selectedKafka = false;
  for (const path of paths) {
    if (safeDocs.has(path)) continue;
    const [root, target, ...rest] = path.split('/');
    // OpenAPIはBFF等の他ターゲットとの契約であるため、サービス固有変更として扱わない。
    if (root === 'services' && spring.includes(target) && knownSpring.has(target) && rest.length > 0 &&
        !rest.join('/').startsWith('src/main/openapi/') &&
        !(target === 'member' && (['pom.xml', 'mvnw', 'mvnw.cmd', '.mvn'].includes(rest[0])))) {
      selectedSpring.add(target);
      selectedKafka ||= kafkaServices.has(target);
    } else if (root === 'apps' && web.includes(target) && knownWeb.has(target) && rest.length > 0) {
      selectedWeb.add(target);
    } else if (path === 'infra/local/kafka' || path.startsWith('infra/local/kafka/')) {
      selectedKafka = true;
    } else {
      return all('shared-or-unknown-change');
    }
  }
  return { spring: [...selectedSpring].sort(), web: [...selectedWeb].sort(),
    kafka: kafkaExists && selectedKafka,
    reason: selectedSpring.size || selectedWeb.size || selectedKafka ? 'changed-targets' : 'non-contract-docs-only' };
}

export function discoverTargets({ event, base, head }, git = readGit) {
  const checkout = git(['rev-parse', 'HEAD']).trim();
  for (const sha of [base, head, checkout]) requireCommit(git, sha);
  if (git(['rev-parse', '--is-shallow-repository']).trim() !== 'false') throw new Error('Full Git history required');
  const refs = [base, head, checkout];
  const spring = allTargets(git, refs, 'services');
  const web = allTargets(git, refs, 'apps');
  const kafkaExists = hasKafka(git, refs);
  if (!spring.includes('member') || !web.includes('storefront') || !web.includes('member-admin')) {
    throw new Error('Expected baseline targets are missing');
  }
  const all = reason => ({ spring, web, kafka: kafkaExists, reason });
  if (event === 'push') {
    if (checkout !== head) throw new Error('Push checkout does not match head');
    return all('main-push');
  }
  if (event !== 'pull_request') throw new Error('Unsupported CI event');
  // PRの検査はbase/head両方を含むGitHubのmerge checkoutで行う。
  for (const sha of [base, head]) {
    git(['merge-base', '--is-ancestor', sha, checkout]);
  }
  let paths;
  try {
    const ancestors = git(['merge-base', '--all', base, head]).trim().split('\n');
    if (ancestors.length !== 1 || !shaPattern.test(ancestors[0])) return all('ambiguous-merge-base');
    // head差分に加え、実際に検査するmerge checkoutとの差分も含める。
    const changes = [[ancestors[0], head], [base, checkout]].map(([from, to]) =>
      git(['diff', '--no-renames', '--name-only', '-z', from, to, '--']));
    if (changes.some(names => names && !names.endsWith('\0'))) return all('invalid-diff-output');
    paths = [...new Set(changes.flatMap(names => names.split('\0')).filter(Boolean))];
  } catch {
    return all('diff-unavailable');
  }
  return selectPaths(paths, spring, web, kafkaExists);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const result = discoverTargets({ event: process.env.GITHUB_EVENT_NAME,
      base: process.env.BASE_SHA, head: process.env.HEAD_SHA });
    console.log('CI selection: ' + JSON.stringify(result));
    if (process.env.GITHUB_OUTPUT) {
      appendFileSync(process.env.GITHUB_OUTPUT,
        Object.entries(result).map(([key, value]) => key + '=' + JSON.stringify(value)).join('\n') + '\n');
    }
  } catch {
    console.error('CI target discovery failed; no successful gate is possible');
    process.exitCode = 1;
  }
}
