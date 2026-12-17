// POC: types for part of core.js. See doc/dev/ts-core-types.md.
export * from './core_untyped.js';

type Nil = null | undefined;
type Simplify<T> = { [K in keyof T]: T[K] } & {};
type OptKeys<T> = { [K in keyof T]-?: {} extends Pick<T, K> ? K : never }[keyof T];
type ReqKeys<T> = Exclude<keyof T, OptKeys<T>>;
type Seqable<T> = Iterable<T> | Nil;
type Transducer = (rf: (...args: any[]) => any) => (...args: any[]) => any;

export function truth_<T>(x: T): x is Exclude<T, null | undefined | false>;
export function nil_QMARK_(x: unknown): x is null | undefined;
export function some_QMARK_<T>(x: T): x is NonNullable<T>;
export function string_QMARK_(x: unknown): x is string;
export function number_QMARK_(x: unknown): x is number;
export function boolean_QMARK_(x: unknown): x is boolean;
export function fn_QMARK_(x: unknown): x is (...args: any[]) => any;

export function str(...xs: any[]): string;

export function get<K, V>(m: Map<K, V> | Nil, k: K): V | undefined;
export function get<K, V, D>(m: Map<K, V> | Nil, k: K, notFound: D): V | D;
export function get<T>(s: Set<T> | Nil, k: T): T | undefined;
export function get<T>(a: readonly T[] | Nil, i: number): T | undefined;
export function get<T, D>(a: readonly T[] | Nil, i: number, notFound: D): T | D;
export function get<T extends object, K extends keyof T>(m: T, k: K): T[K];
export function get<T extends object, K extends keyof T>(m: T | Nil, k: K): T[K] | undefined;
export function get<T extends object, K extends keyof T, D>(m: T | Nil, k: K, notFound: D): Exclude<T[K], undefined> | D;

type Assoc<T, K extends PropertyKey, V> = Simplify<Omit<T, K> & { [P in K]: V }>;
export function assoc<K extends PropertyKey, V>(m: Nil, k: K, v: V): { [P in K]: V };
export function assoc<K, V>(m: Map<K, V>, k: K, v: V): Map<K, V>;
export function assoc<T>(a: readonly T[], i: number, v: T): T[];
export function assoc<T extends object, K extends PropertyKey, V>(m: T, k: K, v: V): Assoc<T, K, V>;
export function assoc<T extends object, K extends PropertyKey, V>(m: T | Nil, k: K, v: V): Assoc<T, K, V> | { [P in K]: V };
export function assoc<T extends object, K1 extends PropertyKey, V1, K2 extends PropertyKey, V2>(
  m: T, k1: K1, v1: V1, k2: K2, v2: V2): Assoc<Assoc<T, K1, V1>, K2, V2>;
export function assoc<T extends object, K1 extends PropertyKey, V1, K2 extends PropertyKey, V2>(
  m: T | Nil, k1: K1, v1: V1, k2: K2, v2: V2): Assoc<Assoc<T, K1, V1>, K2, V2> | Assoc<{ [P in K1]: V1 }, K2, V2>;

export function dissoc(m: Nil, ...ks: unknown[]): undefined;
export function dissoc<K, V>(m: Map<K, V>, ...ks: K[]): Map<K, V>;
export function dissoc<T extends object, K extends keyof T>(m: T, ...ks: K[]): Simplify<Omit<T, K>>;

type SelectKeys<T, K extends keyof T> = Simplify<
  { [P in K as undefined extends T[P] ? never : P]: T[P] } &
  { [P in K as undefined extends T[P] ? P : never]?: Exclude<T[P], undefined> }>;
export function select_keys(m: Nil, ks: Seqable<unknown>): {};
export function select_keys<K, V>(m: Map<K, V>, ks: Seqable<K>): Map<K, V>;
export function select_keys<T extends object, K extends keyof T>(m: T, ks: Seqable<K>): SelectKeys<T, K>;
export function select_keys<T extends object, K extends keyof T>(m: T | Nil, ks: Seqable<K>): Partial<SelectKeys<T, K>>;

type Merge<A, B> = Simplify<
  Pick<A, Exclude<keyof A, keyof B>> &
  Pick<B, ReqKeys<B>> &
  { [K in OptKeys<B> & ReqKeys<A>]: A[K] | B[K] } &
  { [K in Exclude<OptKeys<B>, ReqKeys<A>>]?: (K extends keyof A ? A[K] : never) | B[K] }>;
export function merge(): null;
export function merge<A extends object>(a: A): A;
export function merge<A extends object, B extends object>(a: A, b: B): Merge<A, B>;
export function merge<A extends object, B extends object, C extends object>(a: A, b: B, c: C): Merge<Merge<A, B>, C>;
export function merge(...ms: any[]): any;

type First<C> = 0 extends 1 & C ? any
  : C extends Nil ? undefined
  : C extends Iterable<infer T> ? T | undefined
  : C extends object ? [keyof C & string, C[keyof C]] | undefined
  : never;
export function first<C>(xs: C): First<C>;

export function map(f: (...args: any[]) => any): Transducer;
export function map<T, K extends keyof T>(k: K, xs: Seqable<T>): Iterable<T[K] | undefined>;
export function map<T, R>(f: (x: T) => R, xs: Seqable<T>): Iterable<R>;
export function map<T, U, R>(f: (x: T, y: U) => R, xs: Seqable<T>, ys: Seqable<U>): Iterable<R>;

export function filter(pred: (x: any) => unknown): Transducer;
export function filter<T, S extends T>(pred: (x: T) => x is S, xs: Seqable<T>): Iterable<S>;
export function filter<T, K extends keyof T>(k: K, xs: Seqable<T>): Iterable<T>;
export function filter<T>(pred: (x: T) => unknown, xs: Seqable<T>): Iterable<T>;
