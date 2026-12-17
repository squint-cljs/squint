// Type expectations for src/squint/core.d.ts. Run: npx tsc -p test/ts
import * as c from '../../src/squint/core.js';

type Equal<A, B> = (<T>() => T extends A ? 1 : 2) extends (<T>() => T extends B ? 1 : 2) ? true : false;
function expect<T extends true>() {}

type User = { name: string; title?: string | null; age: number };
declare const user: User;
declare const maybeUser: User | null;
declare const m: Map<string, number>;
declare const xs: (string | number)[];

expect<Equal<ReturnType<typeof getName>, string>>();
function getName() { return c.get(user, 'name'); }
expect<Equal<ReturnType<typeof getTitle>, string | null | undefined>>();
function getTitle() { return c.get(user, 'title'); }
expect<Equal<ReturnType<typeof getNil>, string | undefined>>();
function getNil() { return c.get(maybeUser, 'name'); }
expect<Equal<ReturnType<typeof getDefault>, string | null | 'none'>>();
function getDefault() { return c.get(user, 'title', 'none' as const); }
expect<Equal<ReturnType<typeof getMap>, number | undefined>>();
function getMap() { return c.get(m, 'a'); }
expect<Equal<ReturnType<typeof getArr>, string | number | undefined>>();
function getArr() { return c.get(xs, 0); }
// @ts-expect-error misspelled key
c.get(user, 'nmae');

expect<Equal<ReturnType<typeof assocNew>, { name: string; title?: string | null; age: number; admin: boolean }>>();
function assocNew() { return c.assoc(user, 'admin', true); }
expect<Equal<ReturnType<typeof assocReplace>, { name: string; title?: string | null; age: string }>>();
function assocReplace() { return c.assoc(user, 'age', 'old'); }
expect<Equal<ReturnType<typeof assocNil>, { a: number }>>();
function assocNil() { return c.assoc(null, 'a', 1); }

expect<Equal<ReturnType<typeof dissocAge>, { name: string; title?: string | null }>>();
function dissocAge() { return c.dissoc(user, 'age'); }
// @ts-expect-error misspelled key
c.dissoc(user, 'aeg');

expect<Equal<ReturnType<typeof selectKeys>, { name: string; title?: string | null | undefined }>>();
function selectKeys() { return c.select_keys(user, ['name', 'title']); }

expect<Equal<ReturnType<typeof mergeOpt>, { a: number | string | undefined; b: boolean }>>();
function mergeOpt() { return c.merge({ a: 1 }, { b: true } as { a?: string; b: boolean }); }

expect<Equal<ReturnType<typeof firstXs>, string | number | undefined>>();
function firstXs() { return c.first(xs); }
declare const untyped: any;
expect<Equal<ReturnType<typeof firstAny>, any>>();
function firstAny() { return c.first(untyped); }
expect<Equal<ReturnType<typeof mapNames>, Iterable<string>>>();
function mapNames() { return c.map((u: User) => u.name, [user]); }
expect<Equal<ReturnType<typeof mapKw>, Iterable<string | undefined>>>();
function mapKw() { return c.map('name', [user]); }
expect<Equal<ReturnType<typeof filterStrings>, Iterable<string>>>();
function filterStrings() { return c.filter(c.string_QMARK_, xs); }

function narrow(s: string | null): string {
  if (c.truth_(s)) return s;
  return 'none';
}
narrow(null);

function narrowElse(x: string | number[] | null): number {
  if (c.string_QMARK_(x)) return x.length;
  if (c.array_QMARK_(x)) return x[0];
  return 0;
}
narrowElse(null);
expect<Equal<ReturnType<typeof kwAny>, any>>();
function kwAny() { return c.keyword(untyped); }
expect<Equal<ReturnType<typeof reFind>, string | (string | undefined)[] | null>>();
function reFind() { return c.re_find(/a(b)?/, 'a'); }
// @ts-expect-error inc takes a number
c.inc('1');

const counter = c.atom(0);
expect<Equal<ReturnType<typeof swapInc>, number>>();
function swapInc() { return c.swap_BANG_(counter, c.inc); }
expect<Equal<ReturnType<typeof derefCounter>, number>>();
function derefCounter() { return c.deref(counter); }
expect<Equal<ReturnType<typeof derefAny>, any>>();
function derefAny() { return c.deref(untyped); }
// @ts-expect-error the atom holds a number
c.reset_BANG_(counter, 'one');
expect<Equal<ReturnType<typeof resetCustom>, any>>();
function resetCustom() { return c.reset_BANG_(new (class RAtom {})(), 'one'); }
expect<Equal<ReturnType<typeof conjMixed>, (number | string)[]>>();
function conjMixed() { return c.conj([1], 'a'); }
expect<Equal<ReturnType<typeof vecMap>, [string, number][]>>();
function vecMap() { return c.vec(new Map([['a', 1]])); }
expect<Equal<ReturnType<typeof vecAny>, any[]>>();
function vecAny() { return c.vec(untyped); }
