// Types for squint's core library. Maps are objects (or a js/Map), vectors are
// arrays, sets are js/Set, keywords are strings and nil is null or undefined.
// The types follow what core.js does with nil and missing values, and use
// `any` where a precise type would be wrong. tsc types an overloaded function
// passed as a value by its last overload, so the arity most often passed that
// way comes last.

// ---------------------------------------------------------------------------
// Type helpers (not exported)

/** Clojure nil: squint produces both null and undefined. */
type Nil = null | undefined;

/** A value squint can seq over: nil, a string, an iterable, or an object (a map, which seqs as [key, value] entries). */
type Seqable = object | string | null | undefined;

type AnyFn = (...args: any[]) => any;

/** Collections and keywords that core.js calls as a lookup function. */
type IFnColl = string | SetLike<any> | MapLike<any, any> | readonly any[] | { [k: string]: unknown };

/** A js/Map or a sorted map. Sorted collections are not assignable to ReadonlyMap and ReadonlySet, so types name them too. */
type MapLike<K, V> = ReadonlyMap<K, V> | SortedMap<K, V>;

/** A js/Set or a sorted set. */
type SetLike<E> = ReadonlySet<E> | SortedSet<E>;

/** A map that is not iterable, such as a plain object. Its any index signature admits interface types. */
type ObjectMap = { readonly [Symbol.iterator]?: never; readonly [k: string]: any };

/** Values that are neither nil nor false: the values `truth_` accepts. */
type Truthy<T> = Exclude<T, Nil | false>;

type Simplify<T> = { [P in keyof T]: T[P] } & {};

/** T, without letting an argument or an expected result of this type drive inference (NoInfer before TypeScript 5.4). */
type Uninferred<T> = [T][T extends any ? 0 : never];

/** The element type of T as squint iterates it (see `iterable`): an object seqs as [key, value] entries, nil as nothing. */
type Item<T> = unknown extends T
  ? any
  : T extends Nil
    ? never
    : T extends Iterable<infer E>
      ? E
      : T extends object
        ? Entry<T>
        : never;

/**
 * The [key value] entries a plain-object map seqs as. With an `any`
 * collection, overload resolution picks the plain-object signatures, so any
 * maps to any.
 */
type Entry<T> = unknown extends T ? any : MapEntry<string, T[keyof T]>;

/** A collection of E: an iterable or nil. Plain-object maps, which seq as entries, take separate signatures. */
type Coll<E> = Iterable<E> | Nil;

/**
 * TypeScript gives empty literals in JavaScript files bottom types (`[]` is
 * never[], `#{}` is Set<never>, nil is null). Widen<T> turns those into an
 * accumulator type that can grow, for reduce, atom and volatile!.
 */
type Widen<T> = unknown extends T
  ? any
  : [T] extends [Nil]
    ? any
    : T extends readonly (infer E)[]
      ? [E] extends [never] ? any[] : T
      : T extends ReadonlyMap<infer K, any>
        ? [K] extends [never] ? Map<any, any> : T
        : T extends ReadonlySet<infer E>
          ? [E] extends [never] ? Set<any> : T
          : T;

/** What a reducing function may return for an accumulator of type A. */
type WidenStep<A> = Widen<Uninferred<A>> | Reduced<Widen<Uninferred<A>>>;

/** A plain map held by an atom or volatile is open: a key added later reads as any. Other values are unchanged. */
type OpenMap<T> = unknown extends T
  ? T
  : T extends readonly unknown[] | MapLike<unknown, unknown> | SetLike<unknown> | AnyFn
    ? T
    : T extends { [k: string]: unknown }
      ? T & { [k: string]: any }
      : T;

/** The value an update function receives: any for a value typed unknown, so typed functions such as (fnil inc 0) fit. */
type UpdateArg<V> = unknown extends V ? any : V;

/** The keys of T other than its index signatures. */
type KnownKeyOf<T> = keyof { [P in keyof T as string extends P ? never : number extends P ? never : symbol extends P ? never : P]: 0 };

/** Omit that keeps index signatures (Omit drops every known key of a type that has one). */
type OmitKeys<T, K> = { [P in keyof T as P extends K ? never : P]: T[P] };

/** Replaces undefined in V with the not-found value D, as `get` does. */
type Defaulted<V, D> = undefined extends V ? Exclude<V, undefined> | D : V;

type IndexLookup<T extends readonly unknown[], K, D> = number extends T['length']
  ? Defaulted<T[number], D> | PastEndDefault<D>
  : K extends keyof T
    ? Defaulted<T[K], D>
    : D;

/** The result of (get T K D). */
type Lookup<T, K, D = undefined> = unknown extends T
  ? any
  : 0 extends 1 & K
    ? any
    : T extends Nil
      ? D
      : T extends string
        ? K extends number ? string | PastEndDefault<D> : D
        : T extends readonly unknown[]
          ? K extends number ? IndexLookup<T, K, D> : D
          : T extends { get(key: any): infer V }
            ? Defaulted<V, D>
            : T extends SetLike<infer E>
              ? E | D
              : [keyof T] extends [never]
                ? any
                : K extends KnownKeyOf<T>
                  ? Defaulted<T[K], D>
                  : string extends keyof T
                    ? Exclude<T[K & keyof T], undefined> | D
                    : string extends K
                      ? Exclude<T[keyof T], undefined> | D
                      : D;

/** The keys of a map type with a closed set of keys, or never when T takes any key. */
type ClosedKeys<T> = unknown extends T
  ? never
  : T extends string | readonly unknown[] | SetLike<unknown> | { get(key: any): unknown }
    ? never
    : T extends object
      ? [keyof T] extends [never] ? never : string extends keyof T ? never : keyof T
      : never;

/**
 * Rejects a literal key that a map type with closed keys does not have, like
 * property access does. A non-literal key (a string variable) is allowed. req!
 * applies it, and so does :keys! destructuring, which calls req!.
 */
type KeyCheck<T, K> = [ClosedKeys<NonNullable<T>>] extends [never]
  ? unknown
  : [K] extends [ClosedKeys<NonNullable<T>>]
    ? unknown
    : string extends K
      ? unknown
      : number extends K
        ? unknown
        : { "is not a key of the map, whose keys are": ClosedKeys<NonNullable<T>> };

/** The result of (assoc T K V). assoc on a string, number or boolean throws. */
type Assoc<T, K, V> = unknown extends T
  ? any
  : T extends Nil
    ? AssocKey<{}, K, V>
    : T extends string | number | boolean | bigint | symbol
      ? never
      : T extends List<infer E>
        ? List<E | V>
        : T extends readonly (infer E)[]
          ? (E | V)[]
          : T extends SortedMap<infer MK, infer MV>
            ? SortedMap<MK | K, MV | V>
            : T extends ReadonlyMap<infer MK, infer MV>
              ? Map<MK | K, MV | V>
              : AssocKey<T, K, V>;

type AssocKey<T, K, V> = K extends string | number
  ? string extends K
    ? AssocAnyKey<T, V>
    : number extends K
      ? AssocAnyKey<T, V>
      : Simplify<OmitKeys<T, K | `${K}`> & { [P in K]: V }>
  : any;

/** assoc with a key that is not a literal: an open map stays as it is, other maps lose their known keys. */
type AssocAnyKey<T, V> = unknown extends T[string & keyof T] ? T : { [k: string]: T[keyof T] | V };

/** The result of (dissoc T ...K). */
type Dissoc<T, K> = unknown extends T
  ? any
  : T extends Nil
    ? undefined
    : T extends MapLike<any, any>
      ? T
      : string extends K
        ? Partial<T>
        : Simplify<OmitKeys<T, K & PropertyKey>>;

type GetIn<T, P, D> = unknown extends T
  ? any
  : P extends readonly []
    ? Defaulted<T, D>
    : P extends readonly [infer K, ...infer R]
      ? GetIn<Lookup<T, K>, R, D>
      : any;

type AssocIn<T, P, V, Root = T> = P extends readonly [infer K]
  ? AssocLevel<T, K, V, Root>
  : P extends readonly [infer K, ...infer R]
    ? AssocLevel<T, K, AssocIn<Lookup<T, K> | MissingIndex<T>, R, V, Root>, Root>
    : any;

/** assoc at one level of assoc-in: a missing or nil level is a js/Map under a js/Map or sorted map root, else a map. */
type AssocLevel<T, K, V, Root> = T extends Nil ? ([Root] extends [MapLike<unknown, unknown>] ? Map<K, V> : Assoc<T, K, V>) : Assoc<T, K, V>;

/** An index into an array may be missing, and assoc-in then creates the level: undefined, which Lookup leaves out (like TypeScript's indexed access). */
type MissingIndex<T> = T extends readonly unknown[] ? (number extends T['length'] ? undefined : never) : never;

type OptionalKeys<T> = { [P in keyof T]-?: {} extends Pick<T, P> ? P : never }[keyof T];

/** The map (merge A B) builds: B's keys win, an optional key of B may keep A's value. */
type Spread<A, B> = unknown extends A
  ? any
  : unknown extends B
    ? any
    : Simplify<
        OmitKeys<A, keyof B> &
          Pick<B, Exclude<keyof B, OptionalKeys<B>>> &
          { [P in OptionalKeys<B> & KnownKeyOf<A>]: A[P] | B[P] } &
          Pick<B, Exclude<OptionalKeys<B>, KnownKeyOf<A>>>
      >;

/** Like Spread, for a B that may be nil (and then adds nothing). */
type MaybeSpread<A, B> = unknown extends A
  ? any
  : unknown extends B
    ? any
    : Simplify<
        OmitKeys<A, keyof B> &
          { [P in keyof B & KnownKeyOf<A>]: A[P] | B[P] } &
          { [P in Exclude<keyof B, KnownKeyOf<A>>]?: B[P] }
      >;

/** Merges the map H into Acc: nil adds nothing, a map that may be nil adds optional keys. */
type MergeOne<Acc, H> = unknown extends H
  ? any
  : [NonNullable<H>] extends [never]
    ? Acc
    : [NonNullable<H>] extends [MapLike<unknown, infer V>]
      ? MergeEntriesInto<Acc, V>
      : Nil extends H
        ? MaybeSpread<Acc, NonNullable<H>>
        : null extends H
          ? MaybeSpread<Acc, NonNullable<H>>
          : undefined extends H
            ? MaybeSpread<Acc, NonNullable<H>>
            : Spread<Acc, H>;

/** Merging a js/Map or sorted map into an object map: its entries may land on any key. */
type MergeEntriesInto<Acc, V> = Simplify<{ [P in keyof Acc]: Acc[P] | V } & { [k: string]: Acc[keyof Acc] | V }>;

type MergeAll<Ms extends readonly unknown[], Acc> = Ms extends readonly [infer H, ...infer R]
  ? MergeAll<R, MergeOne<Acc, H>>
  : Acc;

type AllMaybeNil<Ms extends readonly unknown[]> = Ms extends readonly [infer H, ...infer R]
  ? null extends H ? AllMaybeNil<R> : undefined extends H ? AllMaybeNil<R> : false
  : true;

/** The result of (merge ...Ms): a map of the first map's kind (a sorted map stays sorted), nil when every map is nil. */
type Merge<Ms extends readonly unknown[]> = number extends Ms['length']
  ? any
  : Ms extends readonly [infer H, ...unknown[]]
    ? unknown extends H
      ? any
      : [H] extends [SortedMap<unknown, unknown>]
        ? SortedMap<MergeKV<Ms[number]>[0], MergeKV<Ms[number]>[1]>
        : [H] extends [ReadonlyMap<unknown, unknown>]
          ? Map<MergeKV<Ms[number]>[0], MergeKV<Ms[number]>[1]>
          : MergeAll<Ms, {}> | (AllMaybeNil<Ms> extends true ? null : never)
    : MergeAll<Ms, {}> | (AllMaybeNil<Ms> extends true ? null : never);

/** The [key value] types a map M adds to a merged js/Map or sorted map. */
type MergeKV<M> = M extends Nil ? [never, never] : M extends MapLike<infer K, infer V> ? [K, V] : [string, M[keyof M]];

/** Adds X to the object map T, the way conj, into and merge add to a map: X is a [key value] entry or a map. */
type IntoObject<T, X> = unknown extends X
  ? { [k: string]: any }
  : [X] extends [never]
    ? T
    : X extends readonly [unknown, infer V]
      ? { [k: string]: T[keyof T] | V }
      : X extends readonly (infer E)[]
        ? { [k: string]: T[keyof T] | E }
        : X extends Nil
          ? T
          : X extends object
            ? Spread<T, X>
            : { [k: string]: any };

type EntryKey<X> = X extends readonly [infer K, unknown] ? K : any;
type EntryVal<X> = X extends readonly [unknown, infer V] ? V : any;

/** The result of (conj T ...X) (and of into, which conjs onto a copy). */
type Conj<T, X, NilAs> = unknown extends T
  ? any
  : [X] extends [never]
    ? T
    : T extends Nil
      ? NilAs
      : T extends List<infer E>
        ? List<E | X>
        : T extends readonly (infer E)[]
          ? (E | X)[]
          : T extends SortedMap<infer K, infer V>
            ? SortedMap<K | EntryKey<X>, V | EntryVal<X>>
            : T extends ReadonlyMap<infer K, infer V>
              ? Map<K | EntryKey<X>, V | EntryVal<X>>
              : T extends SortedSet<infer E>
                ? SortedSet<E | X>
                : T extends ReadonlySet<infer E>
                  ? Set<E | X>
                  : T extends Iterable<infer E>
                    ? LazySeq<E | X>
                    : T extends object
                      ? IntoObject<T, X>
                      : never;

type First<T> = unknown extends T
  ? any
  : T extends Nil
    ? undefined
    : T extends readonly [infer H, ...unknown[]]
      ? H
      : T extends readonly unknown[]
        ? T[number]
        : Item<T> | undefined;

type Second<T> = unknown extends T
  ? any
  : T extends Nil
    ? undefined
    : T extends readonly [unknown, infer S, ...unknown[]]
      ? S
      : Item<T> | undefined;

/** The result of (seq T): nil for an empty collection, the collection itself when it is already a seq. */
type Seq<T> = unknown extends T
  ? any
  : T extends null
    ? null
    : T extends undefined
      ? undefined
      : T extends string
        ? string[] | null
        : T extends readonly []
          ? null
          : T extends readonly [unknown, ...unknown[]]
            ? T
            : T extends readonly unknown[]
              ? T | null
              : T extends MapLike<infer K, infer V>
                ? MapEntry<K, V>[] | null
                : T extends SetLike<infer E>
                  ? E[] | null
                  : T extends Iterable<unknown>
                    ? T | null
                    : Entry<T>[] | null;

/** The result of (next T): an array for an array, otherwise a LazySeq; nil when nothing is left. */
type Next<T> = unknown extends T
  ? any
  : T extends Nil
    ? null
    : T extends readonly [unknown, ...infer R]
      ? R extends readonly []
        ? null
        : R extends readonly [unknown, ...unknown[]]
          ? R
          : R | null
      : T extends readonly (infer E)[]
        ? E[] | null
        : LazySeq<Item<T>> | null;

/**
 * The result of (nth T I D), where D is the not-found value and never means
 * there is none. A nil collection gives D, or nil when there is none, a literal
 * index past the end of a tuple gives D, and any other index that may be out
 * of range adds PastEndDefault<D>.
 */
type Nth<T, I, D> = unknown extends T
  ? any
  : T extends Nil
    ? [D] extends [never] ? null : D
    : T extends readonly unknown[]
      ? number extends T['length']
        ? T[number] | PastEndDefault<D>
        : number extends I
          ? T[number] | PastEndDefault<D>
          : `${I & number}` extends keyof T
            ? T[I & keyof T]
            : D
      : Item<T> | PastEndDefault<D>;

/** What an index read adds for a missing element: nothing for a nil not-found, like TypeScript's indexed access, else the not-found value. */
type PastEndDefault<D> = [D] extends [Nil] ? never : D;

/** The result of (empty T): an empty collection of the same kind, nil for a non-collection. */
type Empty<T> = unknown extends T
  ? any
  : T extends SortedSet<infer E>
    ? SortedSet<E>
    : T extends SortedMap<infer K, infer V>
      ? SortedMap<K, V>
      : T extends List<infer E>
        ? List<E>
        : T extends readonly (infer E)[]
          ? E[]
          : T extends ReadonlyMap<infer K, infer V>
            ? Map<K, V>
            : T extends ReadonlySet<infer E>
              ? Set<E>
              : T extends Iterable<infer E>
                ? T extends string ? null : LazySeq<E>
                : T extends object
                  ? Partial<T> | null
                  : null;

/** The keys reduce-kv passes for T: Map keys, vector indexes or object keys. */
type MapKey<T> = unknown extends T
  ? any
  : T extends MapLike<infer K, any>
    ? K
    : T extends readonly unknown[]
      ? number
      : string;

type MapVal<T> = unknown extends T
  ? any
  : T extends MapLike<any, infer V>
    ? V
    : T extends readonly (infer E)[]
      ? E
      : T[keyof T];

declare const TYPE_TAG: unique symbol;

// ---------------------------------------------------------------------------
// Exported types

/** A [key value] pair, as squint seqs a map. */
export type MapEntry<K, V> = [K, V];

/** A list: an array that conj and peek treat at its front. */
export interface List<T> extends Array<T> {
  readonly [TYPE_TAG]: 4;
}

/** A value wrapped by `reduced` to stop a reduce early. */
export interface Reduced<T> {
  value: T;
  readonly [IDeref__deref]: (self: any) => T;
}

export interface Volatile<T> {
  v: T;
  readonly [IDeref__deref]: (self: any) => T;
}

/** The error `ex_info` creates. */
export declare class ExceptionInfo<D = unknown> extends Error {
  constructor(message: string, data: D, cause?: unknown);
  _data: D;
  _cause: unknown;
}

export interface Eduction<T> extends Iterable<T> {
  xform: AnyFn;
  coll: unknown;
}

/** What sorted-set returns. */
export interface SortedSet<T> extends Iterable<T> {
  readonly size: number;
  add(x: T): this;
  delete(x: T): this;
  has(x: unknown): boolean;
  keys(): IterableIterator<T>;
  values(): IterableIterator<T>;
  entries(): IterableIterator<[T, T]>;
  /** Calls f in sorted order. */
  forEach(f: (value: T, key: T, set: this) => void, thisArg?: unknown): void;
  clear(): void;
}

export interface SortedMap<K, V> extends Iterable<[K, V]> {
  readonly size: number;
  set(k: K, v: V): this;
  get(k: K): V | undefined;
  has(k: unknown): boolean;
  delete(k: K): this;
  keys(): IterableIterator<K>;
  values(): IterableIterator<V>;
  entries(): IterableIterator<[K, V]>;
  forEach(f: (v: V, k: K, m: this) => void): void;
  clear(): void;
}

/** A protocol object: defprotocol and the core protocols carry their marker symbol under __sym. */
export interface Protocol {
  __sym: symbol;
}

/** A reducing function: (rf), (rf acc) and (rf acc x). Only the step arity is typed. */
export type ReducingFn<R, X> = (acc: R, x: X) => R | Reduced<R>;

/** A transducer from input items A to output items B. */
export type Transducer<A, B> = <R>(rf: ReducingFn<R, B>) => ReducingFn<R, A>;

/** Anything `deref` reads: atoms, delays, volatiles, reduced values and types implementing IDeref. */
export interface IDerefable<T> {
  readonly [IDeref__deref]: (self: any) => T;
}

// ---------------------------------------------------------------------------
// Classes

export declare class Atom<T> {
  constructor(init: T);
  val: T;
  _watches: Record<string, (key: any, ref: any, oldVal: any, newVal: any) => unknown>;
  _hasWatches: boolean;
  readonly [IDeref__deref]: (self: any) => T;
}

/**
 * A lazy seq. Core functions return lazy seqs whose class is not exported;
 * `x instanceof LazySeq` is true for all of them.
 */
export declare class LazySeq<T> implements Iterable<T> {
  constructor(f: () => Iterable<T> | Nil);
  [Symbol.iterator](): Iterator<T>;
  /** Index of x by reference equality, -1 when absent, like Array.prototype.indexOf. */
  indexOf(x: unknown, fromIndex?: number): number;
}

export declare class Cons<T> implements Iterable<T> {
  constructor(x: T, coll: Seqable);
  x: T;
  coll: unknown;
  [Symbol.iterator](): Iterator<T>;
}

export declare class UUID {
  constructor(uuid: string);
  uuid: string;
  toString(): string;
}

export declare class Delay<T> {
  /** Compiled `delay` forms pass a second argument, which is ignored. */
  constructor(f: () => T, meta?: unknown);
  f: () => T;
  v?: T;
  realized?: boolean;
  _deref(): T;
  readonly [IDeref__deref]: (self: any) => T;
}

// ---------------------------------------------------------------------------
// Internal helper shared with other squint modules; not public API.

export function __toFn(x: unknown): any;

// ---------------------------------------------------------------------------
// Equality and arithmetic

export function _EQ_(...xs: unknown[]): boolean;
export function not_EQ_(...xs: unknown[]): boolean;
export function _GT_(...xs: (number | bigint | string | Date)[]): boolean;
export function _GT__EQ_(...xs: (number | bigint | string | Date)[]): boolean;
export function _LT_(...xs: (number | bigint | string | Date)[]): boolean;
export function _LT__EQ_(...xs: (number | bigint | string | Date)[]): boolean;
export function _PLUS_(...xs: number[]): number;
export function _STAR_(...xs: number[]): number;
export function _(x: number, ...xs: number[]): number;
export function _SLASH_(x: number, ...xs: number[]): number;
export function inc(n: number): number;
export function dec(n: number): number;
export function mod(x: number, y: number): number;
export function quot(n: number, d: number): number;
export function rem(n: number, d: number): number;
/** Returns one of its arguments; nil acts like zero and NaN propagates. */
export function max(x: number, ...more: number[]): number;
export function min(x: number, ...more: number[]): number;
export function abs(x: number): number;
export function long$(x: number): number;
/** Returns x unchanged. */
export function float$<T>(x: T): T;
/** Returns x unchanged. */
export function double$<T>(x: T): T;
/** Returns x unchanged. */
export function num<T>(x: T): T;
/** Returns x unchanged. */
export function byte$<T>(x: T): T;
/** Returns x unchanged. */
export function short$<T>(x: T): T;
export function unchecked_int(x: number): number;
export function unchecked_inc_int(x: number): number;
export function unchecked_dec_int(x: number): number;
export function unchecked_add_int(x: number, y: number): number;
export function rand(n?: number): number;
export function rand_int(n: number): number;
export function compare(x: unknown, y: unknown): -1 | 0 | 1;
export function identical_QMARK_(x: unknown, y: unknown): boolean;
export function keyword_identical_QMARK_(x: unknown, y: unknown): boolean;
export function equiv(x: unknown, y: unknown): boolean;
export function hash(o: unknown): number;
export function hash_ordered_coll(coll: Iterable<unknown>): number;
export function hash_unordered_coll(coll: Iterable<unknown>): number;
export function system_time(): number;

// ---------------------------------------------------------------------------
// Truthiness and predicates

/** Clojure truthiness: everything but nil and false. Narrows its argument. */
export function truth_<T>(x: T): x is Exclude<T, Nil | false>;
/** @deprecated Use truth_. */
export function t<T>(x: T): x is Exclude<T, Nil | false>;
export function not<T>(x: T): x is Extract<T, Nil | false>;
export function boolean$(x: unknown): boolean;
export function nil_QMARK_(x: unknown): x is Nil;
export function some_QMARK_<T>(x: T): x is NonNullable<T>;
export function true_QMARK_(x: unknown): x is true;
export function false_QMARK_(x: unknown): x is false;
export function boolean_QMARK_(x: unknown): x is boolean;
export function string_QMARK_(x: unknown): x is string;
export function number_QMARK_(x: unknown): x is number;
export function double_QMARK_(x: unknown): x is number;
export function float_QMARK_(x: unknown): x is number;
export function int_QMARK_(x: unknown): boolean;
export function integer_QMARK_(x: unknown): boolean;
export function pos_int_QMARK_(x: unknown): boolean;
export function nat_int_QMARK_(x: unknown): boolean;
export function neg_int_QMARK_(x: unknown): boolean;
/** Coercing, like js/isNaN: (NaN? "foo") is true. */
export function NaN_QMARK_(x: unknown): boolean;
export function zero_QMARK_(x: number): boolean;
export function pos_QMARK_(x: number): boolean;
export function neg_QMARK_(x: number): boolean;
/** Throws unless x is an integer. */
export function even_QMARK_(x: number): boolean;
/** Throws unless x is an integer. */
export function odd_QMARK_(x: number): boolean;
export function fn_QMARK_(x: unknown): x is AnyFn;
export function ifn_QMARK_(x: unknown): x is AnyFn;
export function array_QMARK_(x: unknown): x is any[];
export function regexp_QMARK_(x: unknown): x is RegExp;
export function inst_QMARK_(x: unknown): x is Date;
export function uuid_QMARK_(x: unknown): x is UUID;
export function char_QMARK_(x: unknown): boolean;
/** Keywords are strings in squint. */
export function keyword_QMARK_(x: unknown): x is string;
/** Symbols are strings in squint. */
export function symbol_QMARK_(x: unknown): x is string;
export function ident_QMARK_(x: unknown): x is string;
export function simple_keyword_QMARK_(x: unknown): boolean;
export function qualified_keyword_QMARK_(x: unknown): boolean;
export function simple_ident_QMARK_(x: unknown): boolean;
export function qualified_ident_QMARK_(x: unknown): boolean;
export function simple_symbol_QMARK_(x: unknown): boolean;
export function qualified_symbol_QMARK_(x: unknown): boolean;
/** Squint has no Var objects, so this is always false. */
export function var_QMARK_(x: unknown): false;
export function any_QMARK_(x: unknown): true;
/** True for anything with a Symbol.iterator, arrays and strings included. */
export function seq_QMARK_(x: unknown): boolean;
/** True for vectors, lists, lazy seqs, eductions and IVector types; false for sets, maps and strings. */
export function sequential_QMARK_(x: unknown): boolean;
export function seqable_QMARK_(x: unknown): boolean;
/** True for arrays other than lists, and for IVector types. */
export function vector_QMARK_(x: unknown): boolean;
export function list_QMARK_(x: unknown): x is List<unknown>;
export function map_QMARK_(x: unknown): boolean;
export function map_entry_QMARK_(x: unknown): boolean;
export function set_QMARK_(x: unknown): boolean;
export function object_QMARK_(x: unknown): boolean;
export function coll_QMARK_(x: unknown): boolean;
export function associative_QMARK_(x: unknown): boolean;
export function sorted_QMARK_(x: unknown): boolean;
export function reversible_QMARK_(x: unknown): boolean;
export function counted_QMARK_(x: unknown): boolean;
export function record_QMARK_(x: unknown): boolean;
export function reduced_QMARK_(x: unknown): x is Reduced<unknown>;
export function realized_QMARK_(x: Delay<unknown> | LazySeq<unknown>): boolean;
export function distinct_QMARK_(x: unknown, ...more: unknown[]): boolean;
export function contains_QMARK_(coll: unknown, k: unknown): boolean;
export function empty_QMARK_(coll: Seqable): boolean;
export function satisfies_QMARK_(protocol: Protocol | symbol, x: unknown): boolean;

// ---------------------------------------------------------------------------
// Maps and associative collections

/**
 * (get m k) and (get m k not-found). Returns not-found (undefined by default)
 * when the key is missing or its value is undefined, so a key the map's type
 * lacks reads as the not-found. An array index with a nil or omitted not-found
 * is typed as present, which is unsound like TypeScript's indexed access.
 */
export function get<T, const K, D = undefined>(coll: T, key: K, otherwise?: D): Lookup<T, K, Uninferred<D>>;

/** Like (get m k), but throws when the key is missing. */
export function req_BANG_<T, const K>(m: T, k: K & KeyCheck<T, K>): Exclude<Lookup<T, K>, undefined>;

export function get_in<T, const P extends readonly unknown[], D = undefined>(m: T, path: P, otherwise?: D): GetIn<T, P, Uninferred<D>>;

export function assoc<T, const K, V>(m: T, k: K, v: V): Assoc<T, K, V>;
export function assoc<T, const K1, V1, const K2, V2>(m: T, k1: K1, v1: V1, k2: K2, v2: V2): Assoc<Assoc<T, K1, V1>, K2, V2>;
export function assoc(m: any, k: any, v: any, ...kvs: any[]): any;

/** Mutating assoc on a Map, array or object; returns m. */
export function assoc_BANG_<T extends object>(m: T, k: unknown, v: unknown, ...kvs: unknown[]): T;

/** Missing or nil levels become maps (js/Maps under a js/Map root); a false, 0 or "" level throws. */
export function assoc_in<T, const P extends readonly unknown[], V>(m: T, path: P, v: V): AssocIn<T, P, V>;
/** Mutating assoc-in; returns m. Levels are created as in assoc-in, and a false, 0 or "" level throws. */
export function assoc_in_BANG_<T extends object>(m: T, path: readonly unknown[], v: unknown): T;

export function update<T, const K>(m: T, k: K, f: IFnColl, ...args: unknown[]): Assoc<T, K, any>;
export function update<T, const K, A extends unknown[], R>(m: T, k: K, f: (v: UpdateArg<Lookup<T, K>>, ...args: A) => R, ...args: A): Assoc<T, K, R>;
export function update_in<T, const P extends readonly unknown[]>(m: T, path: P, f: IFnColl, ...args: unknown[]): AssocIn<T, P, any>;
export function update_in<T, const P extends readonly unknown[], A extends unknown[], R>(
  m: T,
  path: P,
  f: (v: UpdateArg<GetIn<T, P, undefined>>, ...args: A) => R,
  ...args: A
): AssocIn<T, P, R>;
/** Mutating update; returns m. */
export function update_BANG_<T extends object, const K, A extends unknown[]>(m: T, k: K, f: (v: UpdateArg<Lookup<T, K>>, ...args: A) => unknown, ...args: A): T;

/** Returns undefined for a nil map. */
export function dissoc<T extends object | Nil, const Ks extends unknown[]>(m: T, ...ks: Ks): Dissoc<T, Ks[number]>;
export function dissoc_BANG_<T extends object>(m: T, ...ks: unknown[]): T;

/** Returns nil when every map is nil. Later maps win. */
export function merge(): null;
export function merge<Ms extends unknown[]>(...maps: Ms): Merge<Ms>;
export function merge_with<V>(f: (a: V, b: V) => V, ...maps: ({ [k: string]: V } | Nil)[]): { [k: string]: V } | null;
export function merge_with(f: AnyFn, ...maps: unknown[]): any;

/** Keys whose value is undefined are left out, and so is a key the map's type lacks. */
export function select_keys<K, V>(m: MapLike<K, V>, ks: Iterable<K> | Nil): Map<K, V>;
export function select_keys<T, const Ks extends readonly unknown[]>(m: T, ks: Ks): SelectKeys<T, Ks[number]>;

type SelectKeys<T, K> = unknown extends T
  ? { [k: string]: any }
  : [NonNullable<T>] extends [never]
    ? {}
    : string extends keyof NonNullable<T>
      ? { [P in K & PropertyKey]?: Exclude<NonNullable<T>[P & keyof NonNullable<T>], undefined> }
      : Nil extends T
        ? Partial<SelectKnownKeys<NonNullable<T>, K>>
        : SelectKnownKeys<NonNullable<T>, K>;

type SelectKnownKeys<T, K> = Simplify<
  { [P in K & keyof T as undefined extends T[P] ? never : P]: T[P] } & {
    [P in K & keyof T as undefined extends T[P] ? P : never]?: Exclude<T[P], undefined>;
  }
>;

/** Map entries hold the key and value; undefined when the key is missing. */
export function find<T, const K>(m: T, k: K): MapEntry<K, Exclude<Lookup<T, K>, undefined>> | undefined;
export function key<K>(entry: readonly [K, unknown]): K;
export function val<V>(entry: readonly [unknown, V]): V;

// An untyped map matches no overload exactly and takes the first, nil precedes a Map that may be nil so (keys nil) is nil, and the last overload is not generic so (map keys ms) passes.
/** nil for a nil or empty map. */
export function keys<K>(m: MapLike<K, unknown>): K[] | null;
export function keys(m: Nil): null;
export function keys<K>(m: MapLike<K, unknown> | Nil): K[] | null;
export function keys(m: ObjectMap | Nil): string[] | null;
export function js_keys<K>(m: MapLike<K, unknown>): K[];
export function js_keys(m: Nil): string[];
export function js_keys<K>(m: MapLike<K, unknown> | Nil): K[];
export function js_keys(m: ObjectMap | Nil): string[];
/** nil for a nil or empty map. */
export function vals(m: Nil): null;
export function vals<V>(m: MapLike<unknown, V> | Nil): V[] | null;
export function vals<T extends object>(m: (T & ObjectMap) | Nil): T[keyof T][] | null;

// In update-keys and update-vals, a Map that may be nil comes after the object overload, which gives nil for nil.
/** A js/Map, sorted map or vector gives a js/Map, and nil gives nil. */
export function update_keys<K, V, K2>(m: MapLike<K, V>, f: (k: K) => K2): Map<K2, V>;
export function update_keys<V, K2>(m: readonly V[] & { readonly [TYPE_TAG]?: never }, f: (k: number) => K2): Map<K2, V>;
export function update_keys<T extends ObjectMap | Nil>(m: T, f: (k: string) => PropertyKey): UpdateKeys<T>;
export function update_keys<K, V, K2>(m: MapLike<K, V> | Nil, f: (k: K) => K2): Map<K2, V> | null;
/** A js/Map or sorted map gives a js/Map, a vector gives a vector, and nil gives nil. */
export function update_vals<K, V, R>(m: MapLike<K, V>, f: (v: V) => R): Map<K, R>;
export function update_vals<T extends ObjectMap | (readonly unknown[] & { readonly [TYPE_TAG]?: never }) | Nil, R>(
  m: T,
  f: (v: MapVal<NonNullable<T>>) => R
): UpdateVals<T, R>;
export function update_vals<K, V, R>(m: MapLike<K, V> | Nil, f: (v: V) => R): Map<K, R> | null;

/** The result of (update-keys T f). */
type UpdateKeys<T> = unknown extends T ? { [k: string]: any } : T extends Nil ? null : { [k: string]: T[keyof T] };

/** The result of (update-vals T f), where f returns R. */
type UpdateVals<T, R> = unknown extends T ? { [k: string]: R } : T extends Nil ? null : { [P in keyof T]: R };

export function reduce_kv<T, A>(f: (acc: Widen<Uninferred<A>>, k: MapKey<NonNullable<T>>, v: MapVal<NonNullable<T>>) => WidenStep<A>, init: A, m: T): Widen<A>;
export function reduce_kv<T, A>(f: (acc: A, k: MapKey<NonNullable<T>>, v: MapVal<NonNullable<T>>) => A | Reduced<A>, init: A, m: T): A;

/** A map with only the non-nil values of m, or nil if there are none. */
export function some_vals<T extends object>(m: T | Nil): { [P in keyof T]?: NonNullable<T[P]> } | null;

/**
 * Turns a seq of alternating keys and values (keyword arguments) into a map,
 * and returns a single trailing element as is. Compiled map destructuring
 * calls it only for sequential values, so for a map, set, string or other
 * non-sequential value the result type is never, which leaves the type of a
 * destructured map unchanged.
 */
export function seq_to_map_for_destructuring<T>(s: T): SeqToMap<T>;

type SeqToMap<T> = unknown extends T
  ? any
  : T extends string | MapLike<unknown, unknown> | SetLike<unknown>
    ? never
    : T extends Iterable<unknown>
      ? { [k: string]: any }
      : never;

export function hash_map(...kvs: unknown[]): { [k: string]: any };
export function array_map(...kvs: unknown[]): { [k: string]: any };
export function js_obj(...kvs: unknown[]): { [k: string]: any };
export function zipmap<V extends Seqable>(keys: Seqable, vals: V): { [k: string]: Item<V> };
export function sorted_map(...kvs: unknown[]): SortedMap<any, any>;
export function sorted_map_by(cmp: (a: any, b: any) => number | boolean, ...kvs: unknown[]): SortedMap<any, any>;

// ---------------------------------------------------------------------------
// Collections

/** Single argument: returns coll unchanged. Onto nil: a list. */
export function conj(): [];
export function conj<T, Xs extends unknown[]>(coll: T, ...xs: Xs): Conj<T, Xs[number], List<Xs[number]>>;
/** Mutating conj; returns coll. Onto nil: a new array. */
export function conj_BANG_(): [];
export function conj_BANG_<E>(coll: E[], ...xs: E[]): E[];
export function conj_BANG_<E>(coll: Set<E>, ...xs: E[]): Set<E>;
export function conj_BANG_<K, V>(coll: Map<K, V>, ...xs: (readonly [K, V] | ReadonlyMap<K, V>)[]): Map<K, V>;
export function conj_BANG_<X>(coll: Nil, ...xs: X[]): X[];
export function conj_BANG_<T extends object>(coll: T, ...xs: unknown[]): T;

export function disj<T extends SetLike<unknown> | Nil>(s: T, ...xs: unknown[]): T;
export function disj_BANG_<T extends SetLike<unknown>>(s: T, ...xs: unknown[]): T;

/** (into to from) and (into to xform from). Into nil: a vector. */
export function into(): [];
export function into<T>(to: T): T;
export function into<T, E, R>(to: T, xform: Transducer<E, R>, from: Coll<E>): Conj<T, R, R[]>;
export function into<T, M extends object, R>(to: T, xform: Transducer<Entry<M>, R>, from: M): Conj<T, R, R[]>;
export function into<T, C extends Seqable>(to: T, from: C): Conj<T, Item<C>, Item<C>[]>;

export function empty<T>(coll: T): Empty<T>;
export function not_empty<T>(x: T): T | null;

export function count(coll: Seqable): number;
export function bounded_count(n: number, coll: Seqable): number;

export function vector<T extends unknown[]>(...xs: T): T;
export function array<T extends unknown[]>(...xs: T): T;
export function vec<C extends Seqable>(coll: C): Item<C>[];
export function subvec<E>(v: readonly E[], start: number, end?: number): E[];
export function list<T>(...xs: T[]): List<T>;
export function list_STAR_(...args: unknown[]): List<any>;
export function set<C extends Seqable>(coll: C): Set<Item<C>>;
export function hash_set<T>(...xs: T[]): Set<T>;
export function sorted_set<T>(...xs: T[]): SortedSet<T>;
export function sorted_set_by<T>(cmp: (a: T, b: T) => number | boolean, ...xs: T[]): SortedSet<T>;
export function subseq<T>(sc: Iterable<T>, test: AnyFn, key: unknown): T[];
export function subseq<T>(sc: Iterable<T>, startTest: AnyFn, startKey: unknown, endTest: AnyFn, endKey: unknown): T[];

/** A list peeks at its front, a vector at its end. A vector's last element is typed as present, as with indexed access. */
export function peek<E>(coll: List<E>): E | undefined;
export function peek<E>(coll: readonly E[]): E;
export function peek(coll: Nil): null;
export function peek(coll: unknown): any;
/** A list pops its front (giving a seq), a vector its end. */
export function pop<E>(coll: List<E>): LazySeq<E>;
export function pop<E>(coll: readonly E[]): E[];
export function pop(coll: Nil): null;
export function pop(coll: unknown): any;
export function pop_BANG_<E>(v: E[]): E[];

export function transient$<T>(x: T): T;
export function persistent_BANG_<T>(x: T): T;

export function alength(arr: ArrayLike<unknown>): number;
export function aset<V>(arr: object, idx: PropertyKey, val: V): V;
export function aset(arr: object, ...idxsAndVal: unknown[]): unknown;
export function aclone<T>(arr: Iterable<T>): T[];
export function int_array(sizeOrSeq: number | Seqable, initValOrSeq?: unknown): any[];
export function long_array(sizeOrSeq: number | Seqable, initValOrSeq?: unknown): any[];
export function float_array(sizeOrSeq: number | Seqable, initValOrSeq?: unknown): any[];
export function double_array(sizeOrSeq: number | Seqable, initValOrSeq?: unknown): any[];
export function object_array(sizeOrSeq: number | Seqable, initValOrSeq?: unknown): any[];
export function into_array<C extends Seqable>(aseq: C): Item<C>[];
export function into_array<C extends Seqable>(type: unknown, aseq: C): Item<C>[];
export function to_array<C extends Seqable>(aseq: C): Item<C>[];

// ---------------------------------------------------------------------------
// Sequences

/** nil for nil, a string's characters, a map's entries; the collection itself when it is already a seq. */
export function seq<T extends Seqable>(coll: T): Seq<T>;
/** Iterates a seqable: nil as nothing, an object as [key, value] entries. */
export function iterable<T extends Seqable>(coll: T): Iterable<Item<T>>;
export function _iterator<T>(coll: Iterable<T>): Iterator<T>;
export function es6_iterator<T>(coll: Iterable<T>): Iterator<T>;

/** undefined for nil or an empty collection. An array's element is typed as present, as with indexed access. */
export function first<T extends Seqable>(coll: T): First<T>;
export function second<T extends Seqable>(coll: T): Second<T>;
export function ffirst<T extends Seqable>(coll: T): First<First<T>>;
export function fnext<T extends Seqable>(coll: T): Item<T> | undefined;
export function nfirst<T extends Seqable>(coll: T): Next<First<T>>;
export function last<T extends Seqable>(coll: T): T extends readonly unknown[] ? T[number] : Item<T> | undefined;
/** Always a LazySeq, empty for nil or an empty collection. */
export function rest<T extends Seqable>(coll: T): LazySeq<Item<T>>;
/** nil when nothing is left. */
export function next<T extends Seqable>(coll: T): Next<T>;
export function nnext<T extends Seqable>(coll: T): Next<Next<T>>;
export function nthnext<T extends Seqable>(coll: T, n: number): Seq<T> | Next<T>;
export function nthrest<T extends Seqable>(coll: T, n: number): T | LazySeq<Item<T>>;
/**
 * Throws when idx is out of bounds and there is no not-found value, and returns
 * nil for a nil coll. With a nil not-found, as in vector destructuring, an
 * index is typed as present, which is unsound like TypeScript's indexed access.
 */
export function nth<T extends Seqable, I extends number, D = never>(coll: T, idx: I, notFound?: D): Nth<T, I, Uninferred<D>>;
export function rand_nth<C extends Seqable>(coll: C): Item<C>;

export function cons<X, C extends Seqable>(x: X, coll: C): Cons<X | Item<C>>;
/** f is a zero-argument generator function. */
export function lazy<T>(f: () => Iterator<T, unknown, any>): LazySeq<T>;
export function concat<Cs extends Seqable[]>(...colls: Cs): LazySeq<Item<Cs[number]>>;

// Iterable signatures infer E from the collection so nested calls keep it; the last signature is loose because TypeScript uses it for a function passed as a value.

export function map(f: AnyFn | IFnColl, c1: Seqable, c2: Seqable, c3: Seqable, c4: Seqable, ...colls: Seqable[]): LazySeq<any>;
export function map<A, B>(f: (x: A) => B): Transducer<A, B>;
export function map(f: IFnColl): Transducer<any, any>;
export function map<E1, E2, R>(f: (x: E1, y: E2) => R, c1: Coll<E1>, c2: Coll<E2>): LazySeq<R>;
export function map<E1, E2, E3, R>(f: (x: E1, y: E2, z: E3) => R, c1: Coll<E1>, c2: Coll<E2>, c3: Coll<E3>): LazySeq<R>;
export function map<E, R>(f: (x: E) => R, coll: Coll<E>): LazySeq<R>;
export function map<T extends object, R>(f: (x: Entry<T>) => R, coll: T): LazySeq<R>;
export function map<E, K extends string>(k: K, coll: Coll<E>): LazySeq<Lookup<E, K>>;
export function map(f: IFnColl, coll: Seqable): LazySeq<any>;

export function mapv(f: AnyFn | IFnColl, c1: Seqable, c2: Seqable, c3: Seqable, c4: Seqable, ...colls: Seqable[]): any[];
export function mapv<E1, E2, R>(f: (x: E1, y: E2) => R, c1: Coll<E1>, c2: Coll<E2>): R[];
export function mapv<E1, E2, E3, R>(f: (x: E1, y: E2, z: E3) => R, c1: Coll<E1>, c2: Coll<E2>, c3: Coll<E3>): R[];
export function mapv<E, R>(f: (x: E) => R, coll: Coll<E>): R[];
export function mapv<T extends object, R>(f: (x: Entry<T>) => R, coll: T): R[];
export function mapv<E, K extends string>(k: K, coll: Coll<E>): Lookup<E, K>[];
export function mapv(f: IFnColl, coll: Seqable): any[];

export function map_indexed<A, B>(f: (i: number, x: A) => B): Transducer<A, B>;
export function map_indexed<E, R>(f: (i: number, x: E) => R, coll: Coll<E>): LazySeq<R>;
export function map_indexed<T extends object, R>(f: (i: number, x: Entry<T>) => R, coll: T): LazySeq<R>;
/** Drops nil results only: false is kept. */
export function keep_indexed<A, B>(f: (i: number, x: A) => B): Transducer<A, NonNullable<B>>;
export function keep_indexed(f: IFnColl): Transducer<any, any>;
export function keep_indexed<E, R>(f: (i: number, x: E) => R, coll: Coll<E>): LazySeq<NonNullable<R>>;
export function keep_indexed<T extends object, R>(f: (i: number, x: Entry<T>) => R, coll: T): LazySeq<NonNullable<R>>;
export function mapcat<A, R extends Seqable>(f: (x: A) => R): Transducer<A, Item<R>>;
export function mapcat<E, R extends Seqable>(f: (x: E) => R, coll: Coll<E>): LazySeq<Item<R>>;
export function mapcat<T extends object, R extends Seqable>(f: (x: Entry<T>) => R, coll: T): LazySeq<Item<R>>;
export function mapcat(f: AnyFn | IFnColl, ...colls: Seqable[]): LazySeq<any>;

export function filter<A, S extends A>(pred: (x: A) => x is S): Transducer<A, S>;
export function filter<A>(pred: (x: A) => unknown): Transducer<A, A>;
export function filter(pred: IFnColl): Transducer<any, any>;
export function filter<E, S extends E>(pred: (x: E) => x is S, coll: Coll<E>): LazySeq<S>;
export function filter<E>(pred: (x: E) => unknown, coll: Coll<E>): LazySeq<E>;
export function filter<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): LazySeq<Entry<T>>;
export function filter<E>(pred: IFnColl, coll: Coll<E>): LazySeq<E>;
export function filterv<E, S extends E>(pred: (x: E) => x is S, coll: Coll<E>): S[];
export function filterv<E>(pred: (x: E) => unknown, coll: Coll<E>): E[];
export function filterv<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): Entry<T>[];
export function filterv<E>(pred: IFnColl, coll: Coll<E>): E[];
export function remove<A>(pred: ((x: A) => unknown) | IFnColl): Transducer<A, A>;
export function remove<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): LazySeq<E>;
export function remove<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): LazySeq<Entry<T>>;
/** Drops nil results only: false is kept. */
export function keep<A, B>(f: (x: A) => B): Transducer<A, NonNullable<B>>;
export function keep(f: IFnColl): Transducer<any, any>;
export function keep<E, R>(f: (x: E) => R, coll: Coll<E>): LazySeq<NonNullable<R>>;
export function keep<T extends object, R>(f: (x: Entry<T>) => R, coll: T): LazySeq<NonNullable<R>>;
export function keep(f: IFnColl, coll: Seqable): LazySeq<any>;
export function random_sample<A>(prob: number): Transducer<A, A>;
export function random_sample<C extends Seqable>(prob: number, coll: C): LazySeq<Item<C>>;

/**
 * (reduce f init coll) and (reduce f coll). An empty literal init (nil, [],
 * #{}) types the accumulator loosely so it can grow.
 */
export function reduce<E, A>(f: (acc: Widen<Uninferred<A>>, x: E) => WidenStep<A>, init: A, coll: Coll<E>): Widen<A>;
export function reduce<T extends object, A>(f: (acc: Widen<Uninferred<A>>, x: Entry<T>) => WidenStep<A>, init: A, coll: T): Widen<A>;
export function reduce<E, A>(f: (acc: A, x: E) => A | Reduced<A>, init: A, coll: Coll<E>): A;
export function reduce<T extends object, A>(f: (acc: A, x: Entry<T>) => A | Reduced<A>, init: A, coll: T): A;
export function reduce<E>(f: (acc: E, x: E) => E | Reduced<E>, coll: Coll<E>): E;
export function reduce<T extends object>(f: (acc: Entry<T>, x: Entry<T>) => Entry<T> | Reduced<Entry<T>>, coll: T): Entry<T>;
/** (reduce get m ks) is (get-in m ks). */
export function reduce<T, const P extends readonly unknown[]>(f: typeof get, init: T, coll: P): GetIn<T, P, undefined>;
export function reductions<E, A>(f: (acc: Widen<Uninferred<A>>, x: E) => WidenStep<A>, init: A, coll: Coll<E>): LazySeq<Widen<A>>;
export function reductions<E, A>(f: (acc: A, x: E) => A | Reduced<A>, init: A, coll: Coll<E>): LazySeq<A>;
export function reductions<E>(f: (acc: E, x: E) => E | Reduced<E>, coll: Coll<E>): LazySeq<E>;
export function reduced<T>(x: T): Reduced<T>;
export function unreduced<T>(x: T): T extends Reduced<infer V> ? V : T;
export function ensure_reduced<T>(x: T): T extends Reduced<unknown> ? T : Reduced<T>;
export function transduce<E, B, R>(xform: Transducer<E, B>, f: ReducingFn<R, B>, init: R, coll: Coll<E>): R;
export function transduce<T extends object, B, R>(xform: Transducer<Entry<T>, B>, f: ReducingFn<R, B>, init: R, coll: T): R;
export function transduce<E, B, R>(xform: Transducer<E, B>, f: ReducingFn<R, B> & (() => R), coll: Coll<E>): R;
export function transduce<T extends object, B, R>(xform: Transducer<Entry<T>, B>, f: ReducingFn<R, B> & (() => R), coll: T): R;
export function eduction<E, R>(xform: Transducer<E, R>, coll: Coll<E>): Eduction<R>;
export function eduction(...xformsAndColl: unknown[]): Eduction<any>;
/** The cat transducer: concatenates the collections it receives. Its output items are typed any. */
export function cat<R>(rf: ReducingFn<R, any>): ReducingFn<R, Seqable>;

export function take<A>(n: number): Transducer<A, A>;
export function take<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>>;
/** nil when n <= 0 or coll is empty. */
export function take_last<C extends Seqable>(n: number, coll: C): Item<C>[] | null;
export function take_while<A>(pred: ((x: A) => unknown) | IFnColl): Transducer<A, A>;
export function take_while<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): LazySeq<E>;
export function take_while<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): LazySeq<Entry<T>>;
export function take_nth<A>(n: number): Transducer<A, A>;
export function take_nth<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>>;
export function drop<A>(n: number): Transducer<A, A>;
export function drop<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>>;
export function drop_while<A>(pred: ((x: A) => unknown) | IFnColl): Transducer<A, A>;
export function drop_while<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): LazySeq<E>;
export function drop_while<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): LazySeq<Entry<T>>;
export function drop_last<C extends Seqable>(coll: C): LazySeq<Item<C>>;
export function drop_last<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>>;
/** nil when fewer than two elements. */
export function butlast<C extends Seqable>(coll: C): Item<C>[] | null;
export function split_at<C extends Seqable>(n: number, coll: C): [LazySeq<Item<C>>, LazySeq<Item<C>>];
export function split_with<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): [LazySeq<E>, LazySeq<E>];
export function split_with<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): [LazySeq<Entry<T>>, LazySeq<Entry<T>>];
export function distinct<A>(): Transducer<A, A>;
export function distinct<C extends Seqable>(coll: C): LazySeq<Item<C>>;
export function dedupe<A>(): Transducer<A, A>;
export function dedupe<C extends Seqable>(coll: C): LazySeq<Item<C>>;
export function interpose<A, S>(sep: S): Transducer<A, A | S>;
export function interpose<S, C extends Seqable>(sep: S, coll: C): LazySeq<S | Item<C>>;
export function interleave<Cs extends Seqable[]>(...colls: Cs): LazySeq<Item<Cs[number]>>;
export function partition<C extends Seqable>(n: number, step: number, coll: C): LazySeq<Item<C>[]>;
export function partition<C extends Seqable, P extends Seqable>(n: number, step: number, pad: P, coll: C): LazySeq<(Item<C> | Item<P>)[]>;
export function partition<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>[]>;
export function partitionv<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>[]>;
export function partitionv<C extends Seqable>(n: number, step: number, coll: C): LazySeq<Item<C>[]>;
export function partitionv<C extends Seqable, P extends Seqable>(n: number, step: number, pad: P, coll: C): LazySeq<(Item<C> | Item<P>)[]>;
export function partition_all<A>(n: number): Transducer<A, A[]>;
export function partition_all<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>[]>;
export function partition_all<C extends Seqable>(n: number, step: number, coll: C): LazySeq<Item<C>[]>;
export function partitionv_all<A>(n: number): Transducer<A, A[]>;
export function partitionv_all<C extends Seqable>(n: number, coll: C): LazySeq<Item<C>[]>;
export function partitionv_all<C extends Seqable>(n: number, step: number, coll: C): LazySeq<Item<C>[]>;
/** Starts a new partition when f's result changes, compared with =. */
export function partition_by<A>(f: ((x: A) => unknown) | IFnColl): Transducer<A, A[]>;
export function partition_by<E>(f: ((x: E) => unknown) | IFnColl, coll: Coll<E>): LazySeq<E[]>;
export function partition_by<T extends object>(f: (x: Entry<T>) => unknown, coll: T): LazySeq<Entry<T>[]>;

export function range(): LazySeq<number>;
export function range(start: number, end: number | undefined, step?: number): LazySeq<number>;
export function range(end: number): LazySeq<number>;
export function repeat<T>(x: T): LazySeq<T>;
export function repeat<T>(n: number, x: T): LazySeq<T>;
export function repeatedly<T>(f: () => T): LazySeq<T>;
export function repeatedly<T>(n: number, f: () => T): LazySeq<T>;
export function iterate<T>(f: (x: T) => T, x: T): LazySeq<T>;
export function cycle<C extends Seqable>(coll: C): LazySeq<Item<C>>;
export function tree_seq<T>(isBranch: (node: T) => unknown, children: (node: T) => Seqable, root: T): LazySeq<T>;
export function flatten(x: unknown): LazySeq<any>;

export function reverse<C extends Seqable>(coll: C): Item<C>[];
/** Reverses a vector or a sorted collection, and throws on anything else. nil for an empty collection. */
export function rseq<C extends (readonly unknown[] & { readonly [TYPE_TAG]?: never }) | SortedSet<unknown> | SortedMap<unknown, unknown>>(
  coll: C
): Item<C>[] | null;
export function shuffle<C extends Seqable>(coll: C): Item<C>[];
/** The comparator may return a number or a boolean, as `<` does. */
export function sort<E>(comp: (a: E, b: E) => number | boolean, coll: Coll<E>): E[];
export function sort<T extends object>(comp: (a: Entry<T>, b: Entry<T>) => number | boolean, coll: T): Entry<T>[];
export function sort<C extends Seqable>(coll: C): Item<C>[];
/** The comparator may return a number or a boolean. */
export function sort_by<E, K>(keyfn: (x: E) => K, coll: Coll<E>): E[];
export function sort_by<E, K>(keyfn: (x: E) => K, comp: (a: K, b: K) => number | boolean, coll: Coll<E>): E[];
export function sort_by<T extends object, K>(keyfn: (x: Entry<T>) => K, coll: T): Entry<T>[];
export function sort_by<T extends object, K>(keyfn: (x: Entry<T>) => K, comp: (a: K, b: K) => number | boolean, coll: T): Entry<T>[];
export function sort_by<E>(keyfn: IFnColl, comp: (a: any, b: any) => number | boolean, coll: Coll<E>): E[];
export function sort_by<E>(keyfn: IFnColl, coll: Coll<E>): E[];
export function group_by<E>(f: ((x: E) => unknown) | IFnColl, coll: Coll<E>): { [k: string]: E[] };
export function group_by<T extends object>(f: (x: Entry<T>) => unknown, coll: T): { [k: string]: Entry<T>[] };
export function frequencies(coll: Seqable): { [k: string]: number };

/** The first truthy result of pred, or undefined. */
export function some<E, R>(pred: (x: E) => R, coll: Coll<E>): Truthy<R> | undefined;
export function some<T extends object, R>(pred: (x: Entry<T>) => R, coll: T): Truthy<R> | undefined;
export function some<V>(pred: MapLike<any, V>, coll: Seqable): V | undefined;
export function some<E>(pred: SetLike<E>, coll: Seqable): E | undefined;
export function some(pred: IFnColl, coll: Seqable): any;
export function every_QMARK_<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): boolean;
export function every_QMARK_<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): boolean;
export function not_every_QMARK_<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): boolean;
export function not_every_QMARK_<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): boolean;
export function not_any_QMARK_<E>(pred: ((x: E) => unknown) | IFnColl, coll: Coll<E>): boolean;
export function not_any_QMARK_<T extends object>(pred: (x: Entry<T>) => unknown, coll: T): boolean;
export function replace<V, C extends readonly unknown[]>(smap: { [k: string]: V } | readonly V[], coll: C): (Item<C> | V)[];
export function replace<V, C extends Seqable>(smap: { [k: string]: V } | readonly V[], coll: C): LazySeq<Item<C> | V>;

/** Realizes a lazy seq for its side effects. */
export function dorun(coll: Seqable): null;
/** Realizes a lazy seq and returns it. */
export function doall<T>(coll: T): T;
export function run_BANG_<E>(proc: (x: E) => unknown, coll: Coll<E>): void;
export function run_BANG_<T extends object>(proc: (x: Entry<T>) => unknown, coll: T): void;

// ---------------------------------------------------------------------------
// Functions

export function identity<T>(x: T): T;
export function constantly<T>(x: T): (...args: unknown[]) => T;
export function complement<A extends unknown[]>(f: (...args: A) => unknown): (...args: A) => boolean;
export function complement(f: IFnColl): (...args: any[]) => boolean;

/** (comp f g h) applies h first. With no functions, identity. */
export function comp(): <T>(x: T) => T;
export function comp<F extends AnyFn>(f: F): F;
export function comp<A extends unknown[], B, R>(f: (b: B) => R, g: (...args: A) => B): (...args: A) => R;
export function comp<A extends unknown[], B, C, R>(f: (c: C) => R, g: (b: B) => C, h: (...args: A) => B): (...args: A) => R;
export function comp<A extends unknown[], B, C, D, R>(
  f: (d: D) => R,
  g: (c: C) => D,
  h: (b: B) => C,
  i: (...args: A) => B
): (...args: A) => R;
export function comp<A, B, C>(xf1: Transducer<A, B>, xf2: Transducer<B, C>): Transducer<A, C>;
export function comp<A, B, C, D>(xf1: Transducer<A, B>, xf2: Transducer<B, C>, xf3: Transducer<C, D>): Transducer<A, D>;
export function comp(...fs: (AnyFn | IFnColl)[]): (...args: any[]) => any;

export function partial<F extends AnyFn>(f: F): (...args: Parameters<F>) => ReturnType<F>;
export function partial<A0, Rest extends unknown[], R>(f: (a0: A0, ...rest: Rest) => R, a0: A0): (...rest: Rest) => R;
export function partial<A0, A1, Rest extends unknown[], R>(f: (a0: A0, a1: A1, ...rest: Rest) => R, a0: A0, a1: A1): (...rest: Rest) => R;
export function partial<A0, A1, A2, Rest extends unknown[], R>(
  f: (a0: A0, a1: A1, a2: A2, ...rest: Rest) => R,
  a0: A0,
  a1: A1,
  a2: A2
): (...rest: Rest) => R;
export function partial(f: AnyFn | IFnColl, ...args: unknown[]): (...args: any[]) => any;

/** (apply f args) and (apply f x y args): the last argument is a seqable of further arguments. */
export function apply<A extends unknown[], R>(f: (...args: A) => R, args: A): R;
export function apply<X, R>(f: (...args: X[]) => R, args: Iterable<X> | Nil): R;
export function apply<A0, X, R>(f: (a0: A0, ...args: X[]) => R, a0: A0, args: Iterable<X> | Nil): R;
export function apply<A0, A1, X, R>(f: (a0: A0, a1: A1, ...args: X[]) => R, a0: A0, a1: A1, args: Iterable<X> | Nil): R;
export function apply(f: AnyFn | IFnColl, ...args: unknown[]): any;

export function juxt<A extends unknown[], R1>(f1: (...args: A) => R1): (...args: A) => [R1];
export function juxt<A extends unknown[], R1, R2>(f1: (...args: A) => R1, f2: (...args: A) => R2): (...args: A) => [R1, R2];
export function juxt<A extends unknown[], R1, R2, R3>(
  f1: (...args: A) => R1,
  f2: (...args: A) => R2,
  f3: (...args: A) => R3
): (...args: A) => [R1, R2, R3];
export function juxt<A extends unknown[], R1, R2, R3, R4>(
  f1: (...args: A) => R1,
  f2: (...args: A) => R2,
  f3: (...args: A) => R3,
  f4: (...args: A) => R4
): (...args: A) => [R1, R2, R3, R4];
export function juxt(...fs: (AnyFn | IFnColl)[]): (...args: any[]) => any[];

/** Replaces nil arguments with the defaults. */
export function fnil<A0, Rest extends unknown[], R>(f: (a0: A0, ...rest: Rest) => R, d0: Uninferred<A0>): (a0: A0 | Nil, ...rest: Rest) => R;
export function fnil<A0, A1, Rest extends unknown[], R>(
  f: (a0: A0, a1: A1, ...rest: Rest) => R,
  d0: Uninferred<A0>,
  d1: Uninferred<A1>
): (a0: A0 | Nil, a1: A1 | Nil, ...rest: Rest) => R;
export function fnil(f: AnyFn | IFnColl, ...defaults: unknown[]): (...args: any[]) => any;

export function every_pred(...preds: (AnyFn | IFnColl)[]): (...args: any[]) => boolean;
export function some_fn(...fns: (AnyFn | IFnColl)[]): (...args: any[]) => any;
export function memoize<F extends AnyFn>(f: F): F;
export function trampoline(f: AnyFn, ...args: unknown[]): any;
export function min_key<T>(k: ((x: T) => number) | IFnColl, x: T, ...more: T[]): T;
export function max_key<T>(k: ((x: T) => number) | IFnColl, x: T, ...more: T[]): T;

// ---------------------------------------------------------------------------
// Atoms, volatiles, delays

/** Options: "meta" and "validator" as alternating keys and values. */
export function atom<T>(init: T, ...opts: unknown[]): Atom<OpenMap<Widen<T>>>;
export function deref<T>(ref: IDerefable<T>): T;
export function deref(ref: object): any;
export function reset_BANG_<T>(atm: Atom<T>, v: Uninferred<T>): T;
export function swap_BANG_<T, const A extends unknown[]>(atm: Atom<T>, f: (v: Uninferred<T>, ...args: A) => Uninferred<T>, ...args: A): T;
export function swap_vals_BANG_<T, const A extends unknown[]>(
  atm: Atom<T>,
  f: (v: Uninferred<T>, ...args: A) => Uninferred<T>,
  ...args: A
): [T, T];
export function reset_vals_BANG_<T>(atm: Atom<T>, v: Uninferred<T>): [T, T];
export function compare_and_set_BANG_<T>(atm: Atom<T>, oldv: unknown, newv: Uninferred<T>): boolean;
export function add_watch<T>(atm: Atom<T>, key: unknown, f: (key: any, ref: Atom<T>, oldVal: T, newVal: T) => unknown): Atom<T>;
export function add_watch<R extends object>(ref: R, key: unknown, f: AnyFn): R;
export function remove_watch<R extends object>(ref: R, key: unknown): R;
export function get_validator<T>(atm: Atom<T>): ((v: T) => unknown) | null;
export function set_validator_BANG_<T>(atm: Atom<T>, f: ((v: T) => unknown) | Nil): null;
export function volatile_BANG_<T>(x: T): Volatile<OpenMap<Widen<T>>>;
export function vreset_BANG_<T>(vol: Volatile<T>, v: Uninferred<T>): T;
/** Derefs a Delay; returns anything else unchanged. */
export function force<T>(x: T): T extends Delay<infer V> ? V : T;

// ---------------------------------------------------------------------------
// Strings, keywords, regexes

/** Concatenates the arguments; nil becomes "". */
export function str(...xs: unknown[]): string;
/** The part of a keyword or symbol after its "/". Throws for a non-string. */
export function name(x: string): string;
/** The part of a keyword or symbol before its "/", or nil. */
export function namespace(x: string): string | null;
/** Keywords are strings: (keyword x) returns x unchanged. */
export function keyword<T>(name: T): T;
export function keyword(ns: string | Nil, name: string): string;
/** Symbols are strings: (symbol x) returns x unchanged. */
export function symbol<T>(name: T): T;
export function symbol(ns: string | Nil, name: string): string;
export function subs(s: string, start: number, end?: number): string;
export function char$(x: string | number): string;
export function re_pattern(s: string | RegExp): RegExp;
// A match is a string for a regex without groups and an array otherwise; the type of a RegExp does not say which.
/** nil when s does not match entirely. */
export function re_matches(re: RegExp, s: string): any;
/** nil when there is no match. */
export function re_find(re: RegExp, s: string): any;
export function re_seq(re: RegExp, s: string): LazySeq<any>;
/** nil when s is not an integer. Throws for a non-string. */
export function parse_long(s: string): number | null;
/** nil when s is not a number. Throws for a non-string. */
export function parse_double(s: string): number | null;
/** nil unless s is "true" or "false". Throws for a non-string. */
export function parse_boolean(s: string): boolean | null;
export function uuid(s: string): UUID;
export function random_uuid(): UUID;
/** nil when s is not a UUID. Throws for a non-string. */
export function parse_uuid(s: string): UUID | null;

// ---------------------------------------------------------------------------
// Printing

export function print(...xs: unknown[]): void;
export function println(...xs: unknown[]): void;
export function pr(...xs: unknown[]): void;
export function prn(...xs: unknown[]): void;
export function print_str(...xs: unknown[]): string;
export function println_str(...xs: unknown[]): string;
export function pr_str(...xs: unknown[]): string;
export function prn_str(...xs: unknown[]): string;
export const _STAR_print_newline_STAR_: { val: boolean };
export const _STAR_print_fn_STAR_: { val: (s: string) => void };
export const _STAR_print_err_fn_STAR_: { val: (s: string) => void };

// ---------------------------------------------------------------------------
// Errors, metadata, types

export function ex_info<D>(message: string, data: D, cause?: unknown): ExceptionInfo<D>;
export function ex_data<D>(e: ExceptionInfo<D>): D;
export function ex_data(e: unknown): any;
export function ex_message(e: unknown): string | null;
export function ex_cause(e: unknown): any;
export function missing_protocol(proto: string, obj: unknown): Error;
export function meta(x: unknown): any;
export function with_meta<T>(x: T, m: unknown): T;
export function vary_meta<T, A extends unknown[]>(x: T, f: (m: any, ...args: A) => unknown, ...args: A): T;
/** The constructor of x, false for nil. */
export function type(x: unknown): Function | false | undefined;
export function clj__GT_js(x: unknown): any;

// ---------------------------------------------------------------------------
// Deprecated

/** @deprecated Does nothing: lazy values are cached. */
export function warn_on_lazy_reusage_BANG_(): void;

// ---------------------------------------------------------------------------
// Protocols: each protocol object holds its marker symbol, each method slot is a symbol a type stores its implementation under.

export const PROTOCOL_SENTINEL: object;
export const __protocol_satisfies: { [k: string]: unknown };

export const IIterable: unique symbol;
export const IIterable__iterator: typeof Symbol.iterator;
export const IAtom: Protocol;
export const IDeref: Protocol;
export const IDeref__deref: unique symbol;
export const ISeqable: Protocol;
export const ISeqable__seq: unique symbol;
export const ILookup: Protocol;
export const ILookup__lookup: unique symbol;
export const IAssociative: Protocol;
export const IAssociative__assoc: unique symbol;
export const IAssociative__contains_key_QMARK_: unique symbol;
export const IMap: Protocol;
export const IMap__dissoc: unique symbol;
export const ICounted: Protocol;
export const ICounted__count: unique symbol;
export const IKVReduce: Protocol;
export const IKVReduce__kv_reduce: unique symbol;
export const ICollection: Protocol;
export const ICollection__conj: unique symbol;
export const IEmptyableCollection: Protocol;
export const IEmptyableCollection__empty: unique symbol;
export const IEquiv: Protocol;
export const IEquiv__equiv: unique symbol;
export const ISet: Protocol;
export const ISet__disjoin: unique symbol;
export const IEditableCollection: Protocol;
export const IEditableCollection__as_transient: unique symbol;
export const ITransientCollection: Protocol;
export const ITransientCollection__conj_BANG_: unique symbol;
export const ITransientCollection__persistent_BANG_: unique symbol;
export const ITransientAssociative: Protocol;
export const ITransientAssociative__assoc_BANG_: unique symbol;
export const ITransientMap: Protocol;
export const ITransientMap__dissoc_BANG_: unique symbol;
export const ITransientSet: Protocol;
export const ITransientSet__disjoin_BANG_: unique symbol;
export const IMeta: Protocol;
export const IMeta__meta: unique symbol;
export const IWithMeta: Protocol;
export const IWithMeta__with_meta: unique symbol;
export const IHash: Protocol;
export const IHash__hash: unique symbol;
export const IWriter: Protocol;
export const IWriter__write: unique symbol;
export const IPrintWithWriter: Protocol;
export const IPrintWithWriter__pr_writer: unique symbol;
export const IStack: Protocol;
export const IStack__peek: unique symbol;
export const IStack__pop: unique symbol;
export const IIndexed: Protocol;
export const IIndexed__nth: unique symbol;
export const ITransientVector: Protocol;
export const ITransientVector__pop_BANG_: unique symbol;
export const IVector: Protocol;
export const IEncodeJS: Protocol;
export const IEncodeJS__clj__GT_js: unique symbol;
export const IRecord: Protocol;
export const IReset: Protocol;
export const IReset__reset_BANG_: unique symbol;
export const ISwap: Protocol;
export const ISwap__swap_BANG_: unique symbol;
export const IWatchable: Protocol;
export const IWatchable__add_watch: unique symbol;
export const IWatchable__remove_watch: unique symbol;
export const IWatchable__notify_watches: unique symbol;

// Protocol dispatch: call the implementation in the slot, or the one extended to nil.
export function _deref(o: any): any;
export function _seq(o: any): any;
export function _lookup(o: any, k: unknown, notFound?: unknown): any;
export function _assoc(o: any, k: unknown, v: unknown): any;
export function _contains_key_QMARK_(o: any, k: unknown): any;
export function _dissoc(o: any, k: unknown): any;
export function _count(o: any): any;
export function _kv_reduce(o: any, f: AnyFn, init: unknown): any;
export function _conj(o: any, x: unknown): any;
export function _empty(o: any): any;
export function _equiv(o: any, other: unknown): any;
export function _disjoin(o: any, x: unknown): any;
export function _as_transient(o: any): any;
export function _conj_BANG_(o: any, x: unknown): any;
export function _persistent_BANG_(o: any): any;
export function _assoc_BANG_(o: any, k: unknown, v: unknown): any;
export function _dissoc_BANG_(o: any, k: unknown): any;
export function _disjoin_BANG_(o: any, x: unknown): any;
export function _reset_BANG_(o: any, v: unknown): any;
export function _swap_BANG_(o: any, f: AnyFn, ...args: unknown[]): any;
export function _add_watch(o: any, k: unknown, f: AnyFn): any;
export function _remove_watch(o: any, k: unknown): any;
export function _notify_watches(o: any, oldv: unknown, newv: unknown): any;
export function _write(writer: any, s: string): any;
export function write_all(writer: any, ...ss: string[]): void;

export {};
