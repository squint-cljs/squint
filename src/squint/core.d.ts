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
export function ifn_QMARK_(x: unknown): x is (...args: any[]) => any;
export function array_QMARK_(x: unknown): x is any[];
export function double_QMARK_(x: unknown): x is number;
export function float_QMARK_(x: unknown): x is number;
export function false_QMARK_(x: unknown): x is false;
export function true_QMARK_(x: unknown): x is true;
export function ident_QMARK_(x: unknown): x is string;
export function keyword_QMARK_(x: unknown): x is string;
export function symbol_QMARK_(x: unknown): x is string;
export function inst_QMARK_(x: unknown): x is Date;
export function regexp_QMARK_(x: unknown): x is RegExp;
export function any_QMARK_(x: unknown): true;
export function var_QMARK_(x: unknown): false;
export function associative_QMARK_(x: unknown): boolean;
export function char_QMARK_(x: unknown): boolean;
export function coll_QMARK_(x: unknown): boolean;
export function counted_QMARK_(x: unknown): boolean;
export function int_QMARK_(x: unknown): boolean;
export function integer_QMARK_(x: unknown): boolean;
export function nat_int_QMARK_(x: unknown): boolean;
export function pos_int_QMARK_(x: unknown): boolean;
export function neg_int_QMARK_(x: unknown): boolean;
export function list_QMARK_(x: unknown): boolean;
export function map_entry_QMARK_(x: unknown): boolean;
export function map_QMARK_(x: unknown): boolean;
export function object_QMARK_(x: unknown): boolean;
export function qualified_ident_QMARK_(x: unknown): boolean;
export function qualified_keyword_QMARK_(x: unknown): boolean;
export function qualified_symbol_QMARK_(x: unknown): boolean;
export function simple_ident_QMARK_(x: unknown): boolean;
export function simple_keyword_QMARK_(x: unknown): boolean;
export function simple_symbol_QMARK_(x: unknown): boolean;
export function record_QMARK_(x: unknown): boolean;
export function reduced_QMARK_(x: unknown): boolean;
export function reversible_QMARK_(x: unknown): boolean;
export function seq_QMARK_(x: unknown): boolean;
export function seqable_QMARK_(x: unknown): boolean;
export function sequential_QMARK_(x: unknown): boolean;
export function set_QMARK_(x: unknown): boolean;
export function sorted_QMARK_(x: unknown): boolean;
export function uuid_QMARK_(x: unknown): boolean;
export function vector_QMARK_(x: unknown): boolean;

export function contains_QMARK_(coll: unknown, k: unknown): boolean;
export function distinct_QMARK_(x: unknown, ...more: unknown[]): boolean;
export function empty_QMARK_(coll: unknown): boolean;
export function even_QMARK_(x: number): boolean;
export function odd_QMARK_(x: number): boolean;
export function pos_QMARK_(x: number): boolean;
export function neg_QMARK_(x: number): boolean;
export function zero_QMARK_(x: number): boolean;
export function NaN_QMARK_(x: unknown): boolean;
export function every_QMARK_(pred: unknown, coll: unknown): boolean;
export function not_every_QMARK_(pred: unknown, coll: unknown): boolean;
export function not_any_QMARK_(pred: unknown, coll: unknown): boolean;
export function identical_QMARK_(x: unknown, y: unknown): boolean;
export function keyword_identical_QMARK_(x: unknown, y: unknown): boolean;
export function realized_QMARK_(x: unknown): boolean;
export function satisfies_QMARK_(protocol: unknown, x: unknown): boolean;
export function not(x: unknown): boolean;
export function _EQ_(x: unknown, ...more: unknown[]): boolean;
export function not_EQ_(x: unknown, ...more: unknown[]): boolean;
export function equiv(x: unknown, y: unknown): boolean;
export function _LT_(x: unknown, ...more: unknown[]): boolean;
export function _LT__EQ_(x: unknown, ...more: unknown[]): boolean;
export function _GT_(x: unknown, ...more: unknown[]): boolean;
export function _GT__EQ_(x: unknown, ...more: unknown[]): boolean;

export function inc(x: number): number;
export function dec(x: number): number;
export function abs(x: number): number;
export function mod(x: number, y: number): number;
export function quot(x: number, y: number): number;
export function rem(x: number, y: number): number;
export function max(x: number, ...more: number[]): number;
export function min(x: number, ...more: number[]): number;
export function _PLUS_(...xs: number[]): number;
export function _STAR_(...xs: number[]): number;
export function _SLASH_(x: number, ...more: number[]): number;
export function rand(n?: number): number;
export function rand_int(n: number): number;
export function num<T>(x: T): T;
export function byte$<T>(x: T): T;
export function short$<T>(x: T): T;
export function double$<T>(x: T): T;
export function float$<T>(x: T): T;
export function long$(x: number): number;
export function boolean$(x: unknown): boolean;
export function char$(x: string | number): string;
export function unchecked_int(x: number): number;
export function unchecked_add_int(x: number, y: number): number;
export function unchecked_inc_int(x: number): number;
export function unchecked_dec_int(x: number): number;
export function system_time(): number;
export function hash(x: unknown): number;
export function hash_ordered_coll(coll: Iterable<unknown>): number;
export function hash_unordered_coll(coll: Iterable<unknown>): number;
export function compare(x: unknown, y: unknown): number;
export function count(coll: unknown): number;
export function bounded_count(n: number, coll: unknown): number;

export function subs(s: string, start: number, end?: number): string;
export function name(x: string): string;
export function namespace(x: string): string | null;
export function keyword<S extends string>(name: S): S;
export function keyword(ns: string | Nil, name: string): string;
export function symbol<S extends string>(name: S): S;
export function symbol(ns: string | Nil, name: string): string;
export function parse_boolean(s: string): boolean | null;
export function parse_double(s: string): number | null;
export function parse_long(s: string): number | null;
export function re_pattern(s: string | RegExp): RegExp;
export function re_find(re: RegExp, s: string): string | (string | undefined)[] | null;
export function re_matches(re: RegExp, s: string): string | (string | undefined)[] | null;
export function re_seq(re: RegExp, s: string): Iterable<string | (string | undefined)[]>;
export function pr(...xs: unknown[]): void;
export function prn(...xs: unknown[]): void;
export function print(...xs: unknown[]): void;
export function println(...xs: unknown[]): void;
export function pr_str(...xs: unknown[]): string;
export function prn_str(...xs: unknown[]): string;
export function print_str(...xs: unknown[]): string;
export function println_str(...xs: unknown[]): string;
export function ex_info(message: string, data?: unknown, cause?: unknown): Error;
export function ex_message(e: unknown): string | null;
export function ex_data(e: unknown): any;
export function ex_cause(e: unknown): any;
export function js_keys(o: unknown): string[];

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

type IsAny<T> = 0 extends 1 & T ? true : false;
type Elem<C> = IsAny<C> extends true ? any
  : C extends Nil ? never
  : C extends Iterable<infer T> ? T
  : C extends object ? [keyof C & string, C[keyof C]]
  : never;

export function vector<A extends unknown[]>(...xs: A): A[number][];
export function array<A extends unknown[]>(...xs: A): A[number][];
export function vec<C>(xs: C): Elem<C>[];
export function to_array<C>(xs: C): Elem<C>[];
export function list<A extends unknown[]>(...xs: A): A[number][];
export function hash_set<A extends unknown[]>(...xs: A): Set<A[number]>;
export function set<C>(xs: C): Set<Elem<C>>;
export function hash_map(): {};
export function hash_map<K extends PropertyKey, V>(k: K, v: V): { [P in K]: V };
export function hash_map(...kvs: unknown[]): { [k: string]: any };
export function array_map(): {};
export function array_map<K extends PropertyKey, V>(k: K, v: V): { [P in K]: V };
export function array_map(...kvs: unknown[]): { [k: string]: any };
export function js_obj(...kvs: unknown[]): { [k: string]: any };
export function range(end?: number): Iterable<number>;
export function range(start: number, end: number, step?: number): Iterable<number>;
export function repeat<T>(x: T): Iterable<T>;
export function repeat<T>(n: number, x: T): Iterable<T>;
export function repeatedly<T>(f: () => T): Iterable<T>;
export function repeatedly<T>(n: number, f: () => T): Iterable<T>;
export function iterate<T>(f: (x: T) => T, x: T): Iterable<T>;
export function aclone<T>(xs: Iterable<T>): T[];
export function alength(xs: { length: number }): number;

export function conj(): never[];
export function conj<C>(coll: C): C;
export function conj<T, U>(coll: T[], ...xs: U[]): (T | U)[];
export function conj<T, U>(coll: Set<T>, ...xs: U[]): Set<T | U>;
export function conj<U>(coll: Nil, ...xs: U[]): U[];
export function conj(coll: any, ...xs: any[]): any;
export function cons<T, C>(x: T, coll: C): Iterable<T | Elem<C>>;
type Empty<C> = IsAny<C> extends true ? any
  : C extends readonly (infer T)[] ? T[]
  : C extends Set<infer T> ? Set<T>
  : C extends Map<infer K, infer V> ? Map<K, V>
  : C extends Nil ? null
  : C extends object ? Partial<C> | null
  : null;
export function empty<C>(coll: C): Empty<C>;

declare const brand: unique symbol;
export interface Atom<T> { readonly [brand]: ['atom', T] }
export interface Volatile<T> { readonly [brand]: ['volatile', T] }
export interface Delay<T> { readonly [brand]: ['delay', T] }
export interface Reduced<T> { readonly [brand]: ['reduced', T] }
type Derefable<T> = Atom<T> | Volatile<T> | Delay<T> | Reduced<T>;
type Deref<R> = IsAny<R> extends true ? any : R extends Derefable<infer T> ? T : any;

export function atom<T>(x: T, ...opts: unknown[]): Atom<T>;
export function deref<R>(r: R): Deref<R>;
// an Atom<T> takes and gives T, a custom IReset or ISwap type anything
type AtomVal<A> = IsAny<A> extends true ? any : A extends Atom<infer T> ? T : any;
export function reset_BANG_<A>(a: A, v: AtomVal<A>): AtomVal<A>;
// f's result is not checked: TypeScript types an overloaded f such as assoc by its last signature
export function swap_BANG_<A>(a: A, f: (x: AtomVal<A>, ...args: any[]) => unknown, ...args: unknown[]): AtomVal<A>;
export function swap_vals_BANG_<A>(a: A, f: (x: AtomVal<A>, ...args: any[]) => unknown, ...args: unknown[]): [AtomVal<A>, AtomVal<A>];
export function reset_vals_BANG_<A>(a: A, v: AtomVal<A>): [AtomVal<A>, AtomVal<A>];
export function compare_and_set_BANG_<A>(a: A, oldv: AtomVal<A>, newv: AtomVal<A>): boolean;
export function add_watch<A>(a: A, key: unknown, f: (key: any, ref: A, oldv: any, newv: any) => unknown): A;
export function remove_watch<A>(a: A, key: unknown): A;
export function volatile_BANG_<T>(x: T): Volatile<T>;
export function vreset_BANG_<T>(v: Volatile<T>, x: T): T;
export function force<X>(x: X): IsAny<X> extends true ? any : X extends Delay<infer T> ? T : X;
export function reduced<T>(x: T): Reduced<T>;
export function unreduced<X>(x: X): IsAny<X> extends true ? any : X extends Reduced<infer T> ? T : X;
export function ensure_reduced<X>(x: X): IsAny<X> extends true ? any : X extends Reduced<any> ? X : Reduced<X>;

export function meta(x: unknown): any;
export function with_meta<T>(x: T, m: unknown): T;
export function vary_meta<T>(x: T, f: (m: any, ...args: any[]) => unknown, ...args: unknown[]): T;

export function transient$<T>(x: T): T;
export function persistent_BANG_<T>(x: T): T;
export function assoc_BANG_<K, V>(m: Map<K, V>, k: K, v: V): Map<K, V>;
export function assoc_BANG_<T>(a: T[], i: number, v: T): T[];
export function assoc_BANG_<T extends object, K extends PropertyKey, V>(m: T, k: K, v: V): Assoc<T, K, V>;
export function assoc_BANG_(m: any, ...kvs: any[]): any;
export function conj_BANG_<T, U>(coll: T[], ...xs: U[]): (T | U)[];
export function conj_BANG_<T, U>(coll: Set<T>, ...xs: U[]): Set<T | U>;
export function conj_BANG_(coll: any, ...xs: any[]): any;
export function dissoc_BANG_<K, V>(m: Map<K, V>, ...ks: K[]): Map<K, V>;
export function dissoc_BANG_<T extends object, K extends keyof T>(m: T, ...ks: K[]): Simplify<Omit<T, K>>;
export function disj_BANG_<T>(s: Set<T>, ...xs: unknown[]): Set<T>;
export function pop_BANG_<T>(v: T[]): T[];
