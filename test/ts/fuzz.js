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
  if (typeof v === 'number' && !Number.isFinite(v)) return String(v);
  if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') return JSON.stringify(v);
  if (v instanceof Map) return `new Map([${[...v].map(([k, x]) => `[${src(k)}, ${src(x)}]`).join(', ')}])`;
  if (v instanceof Set) return `new Set([${[...v].map(src).join(', ')}])`;
  // Array.from, not map: map on a squint list builds its result through the List constructor
  if (Array.isArray(v)) return `[${Array.from(v, src).join(', ')}]`;
  if (v instanceof Date) return `new Date(${v.getTime()})`;
  if (v instanceof RegExp) return `new RegExp(${JSON.stringify(v.source)}, ${JSON.stringify(v.flags)})`;
  if (v instanceof Error) return `new Error(${JSON.stringify(v.message)})`;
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

const ANY = 'number | string | boolean | null | undefined | number[] | Date | RegExp | Map<string, number> | Set<number> | { [k: string]: number }';
function genAny() {
  return pick([
    () => pick([0, 1, -2, 1.5, NaN]),
    () => pick(['', 'a', 'x/y', '/a', 'true', '12']),
    () => chance(0.5),
    () => null,
    () => undefined,
    () => genArr().v.filter((x) => typeof x === 'number'),
    () => new Date(0),
    () => /a(b)?/,
    () => genMap().v,
    () => new Set([1, 2]),
    () => ({ a: 1, b: 2 }),
  ])();
}
const NUM = () => pick([0, 1, 2, 3, -1, -4, 7, 1.5]);
const STR = () => pick(['', 'a', 'x/y', '/a', 'true', 'false', '12', '-3', '1.5', 'NaN', 'abcab']);
const RE = () => pick([/a/, /a(b)?/, /b+/, /x/, /^a/]);
const GEN = { any: [genAny, ANY], num: [NUM, 'number'], str: [STR, 'string'], re: [RE, 'RegExp'], nums: [() => Array.from({ length: Math.floor(rand() * 4) }, NUM), 'number[]'] };
const GUARDS = ['truth_', 'nil_QMARK_', 'some_QMARK_', 'string_QMARK_', 'number_QMARK_', 'boolean_QMARK_', 'fn_QMARK_', 'ifn_QMARK_',
  'array_QMARK_', 'double_QMARK_', 'float_QMARK_', 'false_QMARK_', 'true_QMARK_', 'ident_QMARK_', 'keyword_QMARK_', 'symbol_QMARK_',
  'inst_QMARK_', 'regexp_QMARK_'];
// a fn name and the kinds of its args, a kind ending in * being spread
const FIXED = [
  ...['associative_QMARK_', 'char_QMARK_', 'coll_QMARK_', 'counted_QMARK_', 'int_QMARK_', 'integer_QMARK_', 'nat_int_QMARK_', 'pos_int_QMARK_',
    'neg_int_QMARK_', 'list_QMARK_', 'map_entry_QMARK_', 'map_QMARK_', 'object_QMARK_', 'qualified_ident_QMARK_', 'qualified_keyword_QMARK_',
    'qualified_symbol_QMARK_', 'simple_ident_QMARK_', 'simple_keyword_QMARK_', 'simple_symbol_QMARK_', 'record_QMARK_', 'reduced_QMARK_',
    'reversible_QMARK_', 'seq_QMARK_', 'seqable_QMARK_', 'sequential_QMARK_', 'set_QMARK_', 'sorted_QMARK_', 'uuid_QMARK_', 'vector_QMARK_',
    'empty_QMARK_', 'NaN_QMARK_', 'not', 'boolean$', 'count', 'hash', 'ex_message', 'ex_data', 'ex_cause', 'js_keys', 'any_QMARK_', 'var_QMARK_',
    'num', 'byte$', 'short$', 'double$', 'float$', 'pr_str', 'prn_str', 'print_str', 'println_str'].map((f) => [f, ['any']]),
  ...['contains_QMARK_', 'identical_QMARK_', 'keyword_identical_QMARK_', 'equiv', 'compare'].map((f) => [f, ['any', 'any']]),
  ...['distinct_QMARK_', '_EQ_', 'not_EQ_', '_LT_', '_LT__EQ_', '_GT_', '_GT__EQ_'].map((f) => [f, ['any', 'any*']]),
  ...['inc', 'dec', 'abs', 'rand', 'rand_int', 'long$', 'unchecked_int', 'unchecked_inc_int', 'unchecked_dec_int', 'char$',
    'even_QMARK_', 'odd_QMARK_', 'pos_QMARK_', 'neg_QMARK_', 'zero_QMARK_'].map((f) => [f, ['num']]),
  ...['mod', 'quot', 'rem', 'unchecked_add_int'].map((f) => [f, ['num', 'num']]),
  ...['max', 'min', '_SLASH_'].map((f) => [f, ['num', 'nums*']]),
  ...['_PLUS_', '_STAR_'].map((f) => [f, ['nums*']]),
  ...['name', 'namespace', 'keyword', 'symbol', 'parse_boolean', 'parse_double', 'parse_long', 're_pattern', 'char$'].map((f) => [f, ['str']]),
  ['subs', ['str', 'num']], ['subs', ['str', 'num', 'num']], ['keyword', ['str', 'str']], ['symbol', ['str', 'str']],
  ...['re_find', 're_matches', 're_seq'].map((f) => [f, ['re', 'str']]),
  ['hash_ordered_coll', ['nums']], ['hash_unordered_coll', ['nums']], ['bounded_count', ['num', 'any']],
];
function genColl() {
  return pick([genArr, genMap, genObj, () => ({ v: new Set([1, 2]), t: 'Set<number>' }), () => ({ v: 'ab', t: 'string' }), () => ({ v: null, t: 'null' })])();
}
// an op built from a call template over the args v0, v1 and so on, and the runtime fn computing it
const custom = (call, run, ...args) => ['custom', args, { call, run }];
const B_OPS = [
  () => { const x = genColl(); return ['vec', [arg(x.v, x.t)]]; },
  () => { const x = genColl(); return ['set', [arg(x.v, x.t)]]; },
  () => { const x = genColl(); return ['to_array', [arg(x.v, x.t)]]; },
  () => { const x = genColl(); return ['empty', [arg(x.v, x.t)]]; },
  () => { const a = genArr(); return ['aclone', [arg(a.v, a.t)]]; },
  () => { const a = genArr(); return ['alength', [arg(a.v, a.t)]]; },
  () => { const ps = Array.from({ length: Math.floor(rand() * 3) }, genPrim); return [pick(['vector', 'list', 'hash_set']), ps.map((p) => arg(p.v, p.t))]; },
  () => { const x = pick([genArr, () => ({ v: new Set([1]), t: 'Set<number>' }), () => ({ v: null, t: 'null' })])(); const p = genPrim(); return ['conj', [arg(x.v, x.t), arg(p.v, p.t)]]; },
  () => { const x = genColl(); const p = genPrim(); return ['cons', [arg(p.v, p.t), arg(x.v, x.t)]]; },
  () => { const p = genPrim(); return [pick(['hash_map', 'array_map', 'js_obj']), [arg(pick(KEYS)), arg(p.v, p.t)]]; },
  () => ['range', [arg(NUM(), 'number')]],
  () => ['range', [arg(NUM(), 'number'), arg(NUM(), 'number')]],
  () => { const p = genPrim(); return ['repeat', [arg(Math.floor(rand() * 3), 'number'), arg(p.v, p.t)]]; },
  () => { const p = genPrim(); return custom('c.deref(c.atom(v0))', (x) => core.deref(core.atom(x)), arg(p.v, p.t)); },
  () => { const p = genPrim(); return custom('c.reset_BANG_(c.atom(v0), v0)', (x) => core.reset_BANG_(core.atom(x), x), arg(p.v, p.t)); },
  () => custom('c.swap_BANG_(c.atom(v0), c.inc)', (x) => core.swap_BANG_(core.atom(x), core.inc), arg(NUM(), 'number')),
  () => { const p = genPrim(); return custom('c.deref(c.volatile_BANG_(v0))', (x) => core.deref(core.volatile_BANG_(x)), arg(p.v, p.t)); },
  () => { const p = genPrim(); return custom('c.vreset_BANG_(c.volatile_BANG_(v0), v0)', (x) => core.vreset_BANG_(core.volatile_BANG_(x), x), arg(p.v, p.t)); },
  () => { const p = genPrim(); return custom('c.deref(c.reduced(v0))', (x) => core.deref(core.reduced(x)), arg(p.v, p.t)); },
  () => { const p = genPrim(); return custom('c.unreduced(c.reduced(v0))', (x) => core.unreduced(core.reduced(x)), arg(p.v, p.t)); },
  () => { const p = genPrim(); return [pick(['unreduced', 'force', 'transient$', 'persistent_BANG_']), [arg(p.v, p.t)]]; },
  () => { const o = genObj(); return ['with_meta', [arg(o.v, o.t), arg({ m: 1 })]]; },
  () => { const o = genObj(); const p = genPrim(); return ['assoc_BANG_', [arg(o.v, o.t), arg(pick(KEYS)), arg(p.v)]]; },
  () => { const a = genArr(); const p = genPrim(); return ['conj_BANG_', [arg(a.v, a.t), arg(p.v, p.t)]]; },
  () => { const o = genObj(); if (!o.keys.length) return null; return ['dissoc_BANG_', [arg(o.v, o.t), arg(pick(o.keys))]]; },
  () => ['disj_BANG_', [arg(new Set([1, 2]), 'Set<number>'), arg(pick([1, 3]))]],
  () => { const a = genArr(); if (!a.v.length) return null; return ['pop_BANG_', [arg(a.v, a.t)]]; },
];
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

const FIXED_OP = () => {
  const [fn, kinds] = pick(FIXED);
  return [fn, kinds.flatMap((k) => {
    if (!k.endsWith('*')) { const [g, t] = GEN[k]; return [arg(g(), t)]; }
    const [g, t] = GEN[k.slice(0, -1)];
    return Array.from({ length: Math.floor(rand() * 3) }, () => arg(g(), t)).flatMap((a) => (Array.isArray(a.v) && k === 'nums*' ? a.v.map((x) => arg(x, 'number')) : [a]));
  })];
};
// a predicate that is no guard narrows nothing, so this checks only the guards
const PREDS = [...GUARDS, ...FIXED.filter(([f, k]) => f.endsWith('_QMARK_') && k.length === 1 && k[0] === 'any').map(([f]) => f)];
const GUARD_OP = () => ['guard:' + pick(PREDS), [arg(genAny(), ANY)]];
const BASE_OP = () => pick(OPS)();
const nextOp = () => (chance(0.3) ? FIXED_OP : chance(0.3) ? GUARD_OP : chance(0.5) ? () => pick(B_OPS)() : BASE_OP)();

const cases = [];
const lines = [`import * as c from '../../src/squint/core.js';`, `function as<T>(x: T): T { return x; }`];
while (cases.length < N) {
  const op = nextOp();
  if (!op) continue;
  const [fn, args, tmpl] = op;
  const guard = fn.startsWith('guard:') && fn.slice(6);
  let result;
  try { result = (tmpl ? tmpl.run : core[guard || fn])(...args.map((a) => a.v)); } catch { continue; }
  const id = cases.length;
  // as<T>() keeps the declared type: a const of a union type narrows to its initial value
  const decls = args.flatMap((a, i) => (a.t ? [`const v${i} = as<${a.t}>(${a.s});`] : []));
  const call = tmpl ? tmpl.call : `c.${fn}(${args.map((a, i) => (a.t ? `v${i}` : a.s)).join(', ')})`;
  const start = lines.length + 1;
  if (guard) {
    lines.push(`{ // case ${id}`, ...decls, `if (${result ? '' : '!'}c.${guard}(v0)) {`, `const ok: typeof v0 = ${args[0].s};`, '}', '}');
  } else {
    lines.push(`{ // case ${id}`, ...decls, `const r = ${call};`, `const ok: typeof r = ${src(result)};`, '}');
  }
  cases.push({ id, start, end: lines.length, n: decls.length, fn, args, result, tmpl });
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
  const key = f.kind + (f.k.tmpl ? f.k.tmpl.call : f.k.fn) + f.code;
  if (shown.has(key)) continue;
  shown.add(key);
  const shownCall = f.k.tmpl ? f.k.tmpl.call.replace(/v(\d+)/g, (_, i) => f.k.args[i].s) : `${f.k.fn}(${f.k.args.map((a) => a.s).join(', ')})`;
  console.log(`\n[${kinds[f.kind]}] case ${f.k.id}: ${shownCall} => ${src(f.k.result)}`);
  console.log(`  types: ${f.k.args.map((a) => a.t ?? 'literal').join(', ')}`);
  console.log(`  ${f.code} ${f.msg}`);
}
process.exit(found.length ? 1 : 0);
