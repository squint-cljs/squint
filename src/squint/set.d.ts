// Types for squint's clojure.set (set.js). Sets are js/Set or sorted sets; nil is an empty set.

import type { SortedMap, SortedSet } from './core.js';

type Nil = null | undefined;
type SetLike<E> = ReadonlySet<E> | SortedSet<E>;
type SetItem<S> = unknown extends S ? any : S extends Iterable<infer E> ? E : never;
type Simplify<T> = { [P in keyof T]: T[P] } & {};

/** The set a result is built from S: a sorted set stays sorted. Nil adds nothing. */
type SetOf<S, E> = unknown extends S ? any : S extends Nil ? never : S extends SortedSet<unknown> ? SortedSet<E> : Set<E>;

/** null when S may be nil. */
type NilOf<S> = unknown extends S ? never : [Extract<S, Nil>] extends [never] ? never : null;

type RenameKeys<T, KM> = unknown extends T
  ? any
  : Simplify<{ [P in keyof T as P extends keyof KM ? (KM[P] extends PropertyKey ? KM[P] : P) : P]: T[P] }>;

/**
 * nil with no sets, the set itself with one. The result has the kind of the
 * larger set (the first on a tie), and is nil when that set is nil, as in
 * ClojureScript, where (union nil #{}) is nil.
 */
export function union(): null;
export function union<S>(s: S): S;
export function union<A extends SetLike<unknown> | Nil, B extends SetLike<unknown> | Nil>(a: A, b: B): SetOf<A | B, SetItem<A | B>> | NilOf<A>;
export function union<Ss extends (SetLike<unknown> | Nil)[]>(...sets: Ss): SetOf<Ss[number], SetItem<Ss[number]>> | NilOf<Ss[number]>;
/**
 * nil with no sets, the set itself with one. The result has the kind of the
 * smaller set (the first on a tie), and is nil when that set is nil.
 */
export function intersection(): null;
export function intersection<S>(s: S): S;
export function intersection<Ss extends [SetLike<unknown> | Nil, ...(SetLike<unknown> | Nil)[]]>(
  ...sets: Ss
): SetOf<Ss[number], SetItem<Ss[0]>> | NilOf<Ss[number]>;
/** nil with no sets, the set itself with one. The result has the kind of the first set, and is nil when it is nil. */
export function difference(): null;
export function difference<S>(s: S): S;
export function difference<S extends SetLike<unknown> | Nil>(s: S, ...sets: (SetLike<unknown> | Nil)[]): SetOf<S, SetItem<S>> | NilOf<S>;
export function subset_QMARK_(x: SetLike<unknown> | Nil, y: SetLike<unknown> | Nil): boolean;
export function superset_QMARK_(x: SetLike<unknown> | Nil, y: SetLike<unknown> | Nil): boolean;
/** nil for a nil set; a sorted set stays sorted. */
export function select<X extends SetLike<unknown> | Nil, S extends SetItem<X>>(pred: (x: SetItem<X>) => x is S, xset: X): SetOf<X, S> | NilOf<X>;
export function select<X extends SetLike<unknown> | Nil>(pred: (x: SetItem<X>) => unknown, xset: X): SetOf<X, SetItem<X>> | NilOf<X>;
/** An empty or nil kmap leaves the keys as they are. */
export function rename_keys<T extends object, const KM extends { [k: string]: string } | Nil>(map: T, kmap: KM): RenameKeys<T, KM>;
export function rename<T extends object, const KM extends { [k: string]: string } | Nil>(xrel: Iterable<T>, kmap: KM): Set<RenameKeys<T, KM>>;
export function project<T extends object, const Ks extends readonly (keyof T)[]>(xrel: Iterable<T>, ks: Ks): Set<Pick<T, Ks[number]>>;
/** A js/Map or sorted map gives a js/Map. */
export function map_invert<K, V>(m: ReadonlyMap<K, V> | SortedMap<K, V>): Map<V, K>;
export function map_invert<T extends object>(m: T): { [k: string]: Extract<keyof T, string> };
export function map_invert(m: Nil): {};
/** The natural join on shared keys, or the join on kmap's keys to its values. */
export function join<A extends object, B extends object>(
  xrel: Iterable<A>,
  yrel: Iterable<B>,
  kmap?: { [k: string]: string }
): Set<Simplify<Omit<B, keyof A> & A>>;

export {};
