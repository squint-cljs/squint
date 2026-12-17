// Checks that each core.js result fits its type in core.d.ts.
// Run: node test/ts/fuzz.js [cases] [seed]
import * as core from '../../src/squint/core.js';
import { writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const dir = dirname(fileURLToPath(import.meta.url));
const N = Number(process.argv[2] ?? 500);
let seed = Number(process.argv[3] ?? Date.now() % 100000);
const startSeed = seed;

function rand() {
  seed |= 0; seed = (seed + 0x6d2b79f5) | 0;
  let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
}
const pick = (xs) => xs[Math.floor(rand() * xs.length)];
const chance = (p) => rand() < p;
const KEYS = ['a', 'b', 'c', 'd'];

function src(v) {
  if (v === undefined) return 'undefined';
  if (v === null) return 'null';
  if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') return JSON.stringify(v);
  if (v instanceof Map) return `new Map([${[...v].map(([k, x]) => `[${src(k)}, ${src(x)}]`).join(', ')}])`;
  if (v instanceof Set) return `new Set([${[...v].map(src).join(', ')}])`;
  if (Array.isArray(v)) return `[${v.map(src).join(', ')}]`;
  if (typeof v === 'object' && v[Symbol.iterator]) return src([...v]);
  return `{${Object.entries(v).map(([k, x]) => `${JSON.stringify(k)}: ${src(x)}`).join(', ')}}`;
}

// a primitive value and a type that holds it, sometimes widened
function genPrim() {
  const [v, t] = pick([
    () => [Math.floor(rand() * 10), 'number'],
    () => [pick(['x', 'y', '']), 'string'],
    () => [chance(0.5), 'boolean'],
    () => [null, 'null'],
  ])();
  const extra = chance(0.3) ? pick(['number', 'string', 'boolean', 'null']) : null;
  return { v, t: extra && extra !== t ? `${t} | ${extra}` : t };
}

function genObj() {
  const v = {}, fields = [];
  for (const k of KEYS) {
    if (chance(0.6)) {
      const p = genPrim();
      v[k] = p.v;
      fields.push(`${k}${chance(0.3) ? '?' : ''}: ${p.t}`);
    } else if (chance(0.4)) {
      fields.push(`${k}?: ${genPrim().t}`);
    }
  }
  return { v, t: `{ ${fields.join('; ')} }`, keys: fields.map((f) => f[0]) };
}

function genArr() {
  const t = pick(['number', 'string', 'number | string', 'number | null']);
  const gen = { number: () => Math.floor(rand() * 10), string: () => pick(['x', 'y']), 'number | string': () => pick([1, 'x']), 'number | null': () => pick([1, null]) }[t];
  return { v: Array.from({ length: Math.floor(rand() * 4) }, gen), t: `(${t})[]` };
}

function genMap() {
  const v = new Map();
  for (const k of KEYS) if (chance(0.5)) v.set(k, Math.floor(rand() * 10));
  return { v, t: 'Map<string, number>' };
}

const nilable = (x) => (chance(0.3) ? { v: null, t: `${x.t} | null`, keys: x.keys } : x);
const arg = (v, t) => ({ v, s: src(v), t });

// an op returns a fn name and args {v, s, t}, t being the declared type or null
const OPS = [
  () => { const o = nilable(genObj()); if (!o.keys.length) return null; return ['get', [arg(o.v, o.t), arg(pick(o.keys))]]; },
  () => { const o = nilable(genObj()); if (!o.keys.length) return null; return ['get', [arg(o.v, o.t), arg(pick(o.keys)), arg('dflt')]]; },
  () => { const m = genMap(); return ['get', [arg(m.v, m.t), arg(pick(KEYS))]]; },
  () => { const a = genArr(); return ['get', [arg(a.v, a.t), arg(Math.floor(rand() * 4))]]; },
  () => { const o = nilable(genObj()); const p = genPrim(); return ['assoc', [arg(o.v, o.t), arg(pick(KEYS)), arg(p.v)]]; },
  () => { const o = nilable(genObj()); return ['assoc', [arg(o.v, o.t), arg(pick(KEYS)), arg(genPrim().v), arg(pick(KEYS)), arg(genPrim().v)]]; },
  () => { const o = genObj(); if (!o.keys.length) return null; return ['dissoc', [arg(o.v, o.t), arg(pick(o.keys))]]; },
  () => { const m = genMap(); return ['dissoc', [arg(m.v, m.t), arg(pick(KEYS))]]; },
  () => { const o = nilable(genObj()); return ['select_keys', [arg(o.v, o.t), arg(o.keys.filter(() => chance(0.5)))]]; },
  () => { const a = genObj(), b = genObj(); return ['merge', [arg(a.v, a.t), arg(b.v, b.t)]]; },
  () => { const x = pick([genArr, genMap, genObj, () => ({ v: 'xy', t: 'string' }), () => ({ v: null, t: 'null' })])(); return ['first', [arg(x.v, x.t)]]; },
  () => { const a = genArr(); return ['map', [{ v: (x) => ({ v: x }), s: '(x) => ({ v: x })' }, arg(a.v, a.t)]]; },
  () => { const os = Array.from({ length: 3 }, genObj); const o = os[0]; if (!o.keys.length) return null; return ['map', [arg(pick(o.keys)), arg([o.v], `(${o.t})[]`)]]; },
  () => { const a = genArr(); return ['filter', [{ v: core.string_QMARK_, s: 'c.string_QMARK_' }, arg(a.v, a.t)]]; },
  () => { const a = genArr(); return ['filter', [{ v: core.some_QMARK_, s: 'c.some_QMARK_' }, arg(a.v, a.t)]]; },
];

const cases = [];
const lines = [`import * as c from '../../src/squint/core.js';`, `function as<T>(x: T): T { return x; }`];
while (cases.length < N) {
  const op = pick(OPS)();
  if (!op) continue;
  const [fn, args] = op;
  const result = core[fn](...args.map((a) => a.v));
  const id = cases.length;
  // as<T>() keeps the declared type: a const of a union type narrows to its initial value
  const decls = args.flatMap((a, i) => (a.t ? [`const v${i} = as<${a.t}>(${a.s});`] : []));
  const call = `c.${fn}(${args.map((a, i) => (a.t ? `v${i}` : a.s)).join(', ')})`;
  const start = lines.length + 1;
  lines.push(`{ // case ${id}`, ...decls, `const r = ${call};`, `const ok: typeof r = ${src(result)};`, '}');
  cases.push({ id, start, end: lines.length, n: decls.length, fn, args, result });
}
const file = join(dir, 'fuzz_cases.ts');
writeFileSync(file, lines.join('\n') + '\n');

const tsc = join(dir, '../../node_modules/.bin/tsc');
const out = spawnSync(tsc, ['--strict', '--noEmit', '--target', 'es2022', '--module', 'esnext',
  '--moduleResolution', 'bundler', '--pretty', 'false', file], { encoding: 'utf8' }).stdout;

const kinds = { input: 'generator bug', call: 'call rejected', result: 'result does not fit type' };
const found = [];
for (const line of out.split('\n')) {
  const m = line.match(/\((\d+),\d+\): error (TS\d+): (.*)$/);
  if (!m) continue;
  const ln = Number(m[1]);
  const k = cases.find((x) => ln >= x.start && ln <= x.end);
  const off = ln - k.start - 1;
  const kind = off < k.n ? 'input' : off === k.n ? 'call' : 'result';
  found.push({ kind, k, code: m[2], msg: m[3] });
}
const counts = {};
for (const f of found) counts[f.kind] = (counts[f.kind] ?? 0) + 1;
console.log(`seed ${startSeed}, ${N} cases, ${found.length} errors`, counts);
const shown = new Set();
for (const f of found) {
  const key = f.kind + f.k.fn + f.code;
  if (shown.has(key)) continue;
  shown.add(key);
  console.log(`\n[${kinds[f.kind]}] case ${f.k.id}: ${f.k.fn}(${f.k.args.map((a) => a.s).join(', ')}) => ${src(f.k.result)}`);
  console.log(`  types: ${f.k.args.map((a) => a.t ?? 'literal').join(', ')}`);
  console.log(`  ${f.code} ${f.msg}`);
}
process.exit(found.length ? 1 : 0);
