// Types for squint's clojure.string (string.js). Nil is null or undefined.

type Nil = null | undefined;
type Seqable = object | string | null | undefined;

/** True for nil, "" and whitespace; false for anything that is not a string. */
export function blank_QMARK_(s: unknown): boolean;
/** Replaces each character that is a key of cmap with its value. cmap is a map, not a function. */
export function escape(s: string, cmap: { [ch: string]: unknown } | ReadonlyMap<string, unknown> | Nil): string;
/** (join coll) and (join sep coll). A nil coll gives "" and nil elements join as "". */
export function join(coll: Seqable): string;
export function join(sep: unknown, coll: Seqable): string;
export function trim(s: string): string;
export function triml(s: string): string;
export function trimr(s: string): string;
/** A positive limit caps the number of parts; without one, trailing empty strings are dropped. */
export function split(s: string, re: string | RegExp, limit?: number): string[];
export function split_lines(s: string): string[];
export function starts_with_QMARK_(s: string, substr: string): boolean;
export function ends_with_QMARK_(s: string, substr: string): boolean;
export function includes_QMARK_(s: string, substr: string): boolean;
/** Replaces every match. A replacement function receives the match, its offset and s. */
export function replace(s: string, match: string, replacement: string | ((match: string, offset: number, s: string) => unknown)): string;
/**
 * Replaces every match. A replacement function receives the match string, or
 * [match group1 ...] when the regex has groups; a RegExp type does not say which.
 */
export function replace(s: string, match: RegExp, replacement: string | ((match: any) => unknown)): string;
/** Replaces the first match. A replacement function receives the match, its offset and s. */
export function replace_first(
  s: string,
  match: string,
  replacement: string | ((match: string, offset: number, s: string) => unknown)
): string;
/**
 * Replaces the first match. A replacement function receives the match string,
 * or [match group1 ...] when the regex has groups; a RegExp type does not say which.
 */
export function replace_first(s: string, match: RegExp, replacement: string | ((match: any) => unknown)): string;
/** nil when value does not occur. */
export function index_of(s: string, value: string, from?: number): number | null;
/** nil when value does not occur. */
export function last_index_of(s: string, value: string, from?: number): number | null;
export function lower_case(s: string): string;
export function upper_case(s: string): string;
export function capitalize(s: string): string;
export function reverse(s: string): string;

export {};
