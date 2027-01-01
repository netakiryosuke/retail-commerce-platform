import { execFileSync } from 'node:child_process';

export const SPRING = Object.freeze(['member', 'product-master', 'inventory', 'ec', 'mock-psp', 'point', 'core']);
export const WEB = Object.freeze(['storefront', 'member-admin', 'admin', 'core-admin']);
const KAFKA_SERVICES = new Set(['ec', 'point', 'core']);
const DOC_ONLY = new Set(['README.md', 'docs/ROADMAP.md']);
const SHA = /^[0-9a-f]{40}$/;
const isSha = value => typeof value === 'string' && value.length === 40 && SHA.test(value);

function full(reason) {
  return { spring: [...SPRING], web: [...WEB], kafka: true, reason };
}

export function classify(paths) {
  const spring = new Set();
  const web = new Set();
  let kafka = false;
  for (const path of paths) {
    if (DOC_ONLY.has(path)) continue;
    const [root, target, ...relative] = path.split('/');
    if (!relative.length || relative.some(part => !part || part === '.' || part === '..')) {
      return full('shared-or-unknown');
    }
    // Contracts, build/dependency configuration and service-local shared tooling
    // conservatively select everything until their scope is independently proven.
    if (relative[0] === 'src' && relative[1] === 'main' && relative[2] === 'openapi'
        || relative.some(part => ['pom.xml', '.mvn', 'mvnw', 'mvnw.cmd', 'package.json',
          'package-lock.json', 'npm-shrinkwrap.json', 'bun.lock', 'bun.lockb', 'pnpm-lock.yaml',
          'yarn.lock', 'tsconfig.json', '.npmrc', '.node-version'].includes(part))) {
      return full('shared-or-unknown');
    }
    if (root === 'services' && SPRING.includes(target)) {
      spring.add(target);
      kafka ||= KAFKA_SERVICES.has(target);
    } else if (root === 'apps' && WEB.includes(target)) {
      web.add(target);
    } else if (root === 'infra' && target === 'local' && relative[0] === 'kafka' && relative.length > 1) {
      for (const service of KAFKA_SERVICES) spring.add(service);
      kafka = true;
    } else {
      return full('shared-or-unknown');
    }
  }
  return {
    spring: SPRING.filter(target => spring.has(target)),
    web: WEB.filter(target => web.has(target)),
    kafka,
    reason: paths.length === 0 ? 'empty-diff' : spring.size || web.size || kafka ? 'targeted' : 'docs-only',
  };
}

export function selectTargets({ event, base, head, cwd }) {
  if (event === 'push') return full('push');
  if (event !== 'pull_request' || !isSha(base) || !isSha(head)) {
    return full('invalid-event-or-sha');
  }

  // Only literal SHA arguments are accepted. Paths remain NUL-terminated data,
  // never command arguments, output variables or shell fragments.
  const git = (...args) => execFileSync('git', args, {
    cwd, maxBuffer: 16 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'],
  });

  try {
    if (git('rev-parse', '--is-shallow-repository').toString().trim() !== 'false'
        || git('cat-file', '-t', base).toString().trim() !== 'commit'
        || git('cat-file', '-t', head).toString().trim() !== 'commit') {
      return full('diff-unavailable');
    }
    const mergeBase = git('merge-base', '--all', base, head).toString().trim();
    if (!isSha(mergeBase)) return full('diff-unavailable');
    // Disabling rename detection deliberately yields both the removed and
    // added paths, even when Git would ordinarily report a single rename.
    const raw = git('diff', '--no-renames', '--no-ext-diff', '--no-textconv', '--ignore-submodules=none', '--name-only', '-z', mergeBase, head, '--');
    if (raw.length === 0) return classify([]);
    if (raw[raw.length - 1] !== 0) return full('diff-unavailable');
    const decoded = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(raw);
    const paths = decoded.slice(0, -1).split('\0');
    if (paths.some(path => !path)) return full('diff-unavailable');
    return classify(paths);
  } catch {
    return full('diff-unavailable');
  }
}
