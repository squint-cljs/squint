// Types for squint's clojure.walk (walk.js). Walking rebuilds collections (a seq comes back as a vector), so most results are any.

export function walk<R>(inner: (x: any) => unknown, outer: (x: any) => R, form: unknown): R;
export function postwalk<R>(f: (x: any) => R, form: unknown): R;
export function prewalk(f: (x: any) => unknown, form: unknown): any;
/** smap is a map or set of the forms to replace. */
export function postwalk_replace(smap: object, form: unknown): any;
/** smap is a map or set of the forms to replace. */
export function prewalk_replace(smap: object, form: unknown): any;
export function postwalk_demo(form: unknown): any;
export function prewalk_demo(form: unknown): any;
/** Keywords are strings, so this replaces each map key with its name: "a/b" becomes "b". */
export function keywordize_keys(m: unknown): any;
/** Replaces each map key with its name: "a/b" becomes "b". */
export function stringify_keys(m: unknown): any;
