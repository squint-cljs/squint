import * as core from './core.js';
import {
  ICounted__count,
  IAssociative__contains_key_QMARK_,
  ICollection__conj,
  ISet__disjoin,
  IEditableCollection__as_transient,
  ITransientCollection__conj_BANG_,
  ITransientCollection__persistent_BANG_,
  ITransientSet__disjoin_BANG_,
} from './core.js';

/** @import { Nil, SetLike, Simplify, SortedMap, SortedSet } from './core.js' */
/**
 * @template S
 * @typedef {unknown extends S ? any : S extends Iterable<infer E> ? E : never} SetItem
 */
/**
 * The set a result is built from S: a sorted set stays sorted. Nil adds nothing.
 * @template S
 * @template E
 * @typedef {unknown extends S ? any : S extends Nil ? never : S extends SortedSet<unknown> ? SortedSet<E> : Set<E>} SetOf
 */
/**
 * null when S may be nil.
 * @template S
 * @typedef {unknown extends S ? never : [ Extract<S, Nil> ] extends [ never ] ? never : null} NilOf
 */
/**
 * @template T
 * @template KM
 * @typedef {unknown extends T ? any : Simplify<{ [P in keyof T as P extends keyof KM ? (KM[P] extends PropertyKey ? KM[P] : P) : P]: T[P]; }>} RenameKeys
 */
function _bubble_max_key(k, coll) {
  const max = core.max_key(k, ...coll);
  return [max, ...coll.filter(x => x !== max)];
}

// a js/Set or set-like with reference .has/.add (SortedSet); a persistent
// set from squint.immutable dispatches through core instead
function jsSetLike(x) {
  return x instanceof Set || (x != null && typeof x.has === 'function' && typeof x.add === 'function');
}

// the persistent paths dispatch through the slot symbols directly: the
// symbols are tiny consts, where the core wrapper fns (count, conj!, ...)
// drag their whole dispatch chains into js-Set-only bundles
function setSize(x) {
  if (x == null) return 0;
  return typeof x.size === 'number' ? x.size : x[ICounted__count](x);
}

function setHas(x, e) {
  if (x == null) return false;
  return jsSetLike(x) ? x.has(e) : x[IAssociative__contains_key_QMARK_](x, e);
}

function setLike(x, xs) {
  return core.sorted_QMARK_(x) ? new x.constructor(xs, x._cmp) : new Set(xs);
}

// fold elements into a copy of target, preserving its type: js/Set mutates a
// copy, a protocol set goes through its transient when it has one and folds
// persistent -conj otherwise (a set type need not implement transients)
function addAll(target, elems) {
  if (jsSetLike(target)) {
    const res = setLike(target, target);
    for (const e of elems) res.add(e);
    return res;
  }
  const es = core.iterable(elems);
  if (target[IEditableCollection__as_transient] !== undefined) {
    let t = target[IEditableCollection__as_transient](target);
    for (const e of es) t = t[ITransientCollection__conj_BANG_](t, e);
    return t[ITransientCollection__persistent_BANG_](t);
  }
  let res = target;
  for (const e of es) res = res[ICollection__conj](res, e);
  return res;
}

// remove each elem for which pred is true, preserving the set's type
function removeWhere(xset, pred) {
  const es = core.iterable(xset);
  if (xset[IEditableCollection__as_transient] !== undefined) {
    let t = xset[IEditableCollection__as_transient](xset);
    for (const e of es) {
      if (pred(e)) t = t[ITransientSet__disjoin_BANG_](t, e);
    }
    return t[ITransientCollection__persistent_BANG_](t);
  }
  let res = xset;
  for (const e of es) {
    if (pred(e)) res = res[ISet__disjoin](res, e);
  }
  return res;
}

function _intersection2(x, y) {
  if (setSize(x) > setSize(y)) {
    const tmp = y;
    y = x;
    x = tmp;
  }
  if (x == null) return null;
  if (jsSetLike(x)) {
    const res = setLike(x, null);
    for (const elem of x) {
      if (setHas(y, elem)) {
        res.add(elem);
      }
    }
    return res;
  }
  // protocol set: disj the non-members, keeping the type and sharing
  return removeWhere(x, (elem) => !setHas(y, elem));
}

/**
 * nil with no sets, the set itself with one. The result has the kind of the
 * smaller set (the first on a tie), and is nil when that set is nil.
 * @template {[] | [unknown] | [SetLike<unknown> | Nil, ...(SetLike<unknown> | Nil)[]]} Ss
 * @param {Ss} xs
 * @returns {Ss extends [] ? null : Ss extends [infer S] ? S : SetOf<Ss[number], SetItem<Ss[0]>> | NilOf<Ss[number]>}
 */
export function intersection(...xs) {
  switch (xs.length) {
    case 0: return null;
    case 1: return xs[0];
    case 2: return _intersection2(xs[0], xs[1]);
    default: return _bubble_max_key((x) => 0 - setSize(x), xs).reduce(_intersection2);
  }
}

function _difference2(x, y) {
  if (x == null || y == null) return x;
  if (jsSetLike(x)) {
    const res = setLike(x, null);
    for (const elem of x) {
      if (!setHas(y, elem)) {
        res.add(elem);
      }
    }
    return res;
  }
  const ys = core.iterable(y);
  if (x[IEditableCollection__as_transient] !== undefined) {
    let t = x[IEditableCollection__as_transient](x);
    for (const elem of ys) t = t[ITransientSet__disjoin_BANG_](t, elem);
    return t[ITransientCollection__persistent_BANG_](t);
  }
  let res = x;
  for (const elem of ys) res = res[ISet__disjoin](res, elem);
  return res;
}

/**
 * nil with no sets, the set itself with one. The result has the kind of the first set, and is nil when it is nil.
 * @overload
 * @returns {null}
 */
/**
 * @template S
 * @overload
 * @param {S} s
 * @returns {S}
 */
/**
 * @template {SetLike<unknown> | Nil} S3
 * @overload
 * @param {S3} s
 * @param {...(SetLike<unknown> | Nil)} sets
 * @returns {SetOf<S3, SetItem<S3>> | NilOf<S3>}
 */
export function difference(...xs) {
  switch (xs.length) {
    case 0: return null;
    case 1: return xs[0];
    case 2: return _difference2(xs[0], xs[1]);
    default: return xs.reduce(_difference2);
  }
}

function _union2(x, y) {
  const xn = setSize(x), yn = setSize(y);
  if (xn < yn) {
    const tmp = y;
    y = x;
    x = tmp;
  }
  if (xn === 0 || yn === 0) return x;
  return addAll(x, y);
}

/**
 * nil with no sets, the set itself with one. The result has the kind of the
 * larger set (the first on a tie), and is nil when that set is nil, as in
 * ClojureScript, where (union nil #{}) is nil.
 * @template {[] | [unknown] | (SetLike<unknown> | Nil)[]} Ss
 * @param {Ss} xs
 * @returns {Ss extends [] ? null : Ss extends [infer S] ? S : Ss extends [infer A, unknown] ? SetOf<Ss[number], SetItem<Ss[number]>> | NilOf<A> : SetOf<Ss[number], SetItem<Ss[number]>> | NilOf<Ss[number]>}
 */
export function union(...xs) {
  switch (xs.length) {
    case 0: return null;
    case 1: return xs[0];
    case 2: return _union2(xs[0], xs[1]);
    default: return _bubble_max_key((x) => setSize(x), xs).reduce(_union2);
  }
}

function _subset_QMARK_2(x, y) {
  for (const elem of core.iterable(x)) {
    if (!setHas(y, elem)) {
      return false;
    }
  }
  return true;
}

/**
 * @param {SetLike<unknown> | Nil} x
 * @param {SetLike<unknown> | Nil} y
 * @returns {boolean}
 */
export function subset_QMARK_(x, y) {
  if (setSize(x) > setSize(y)) {
    return false;
  }
  return _subset_QMARK_2(x, y);
}

/**
 * @param {SetLike<unknown> | Nil} x
 * @param {SetLike<unknown> | Nil} y
 * @returns {boolean}
 */
export function superset_QMARK_(x, y) {
  if (setSize(x) < setSize(y)) {
    return false;
  }
  return _subset_QMARK_2(y, x);
}

/**
 * nil for a nil set; a sorted set stays sorted.
 * @template {SetLike<unknown> | Nil} X
 * @template {SetItem<X>} S
 * @overload
 * @param {(x: SetItem<X>) => x is S} pred
 * @param {X} xset
 * @returns {SetOf<X, S> | NilOf<X>}
 */
/**
 * @template {SetLike<unknown> | Nil} X
 * @overload
 * @param {(x: SetItem<X>) => unknown} pred
 * @param {X} xset
 * @returns {SetOf<X, SetItem<X>> | NilOf<X>}
 */
export function select(pred, xset) {
  if (xset == null) {
    return null;
  }
  if (jsSetLike(xset)) {
    const res = setLike(xset, null);
    for (const elem of xset) {
      if (core.truth_(pred(elem))) {
        res.add(elem);
      }
    }
    return res;
  }
  return removeWhere(xset, (elem) => !core.truth_(pred(elem)));
}

// true when m is an immutable slot-map: mutate-in-place helpers would corrupt it
function slotMap(m) {
  return m != null && m[core.IAssociative__assoc] !== undefined;
}

/**
 * An empty or nil kmap leaves the keys as they are.
 * @template {object} T
 * @template {{ [k: string]: string; } | Nil} const KM
 * @param {T} map
 * @param {KM} kmap
 * @returns {RenameKeys<T, KM>}
 */
export function rename_keys(map, kmap) {
  const ks = core.keys(kmap) ?? [];
  let without = core.dissoc(map, ...ks);
  if (slotMap(without)) {
    return ks.reduce((m, k) => {
      if (core.contains_QMARK_(map, k)) {
        return core.assoc(m, core.get(kmap, k), core.get(map, k));
      }
      return m;
    }, without);
  }
  if (without === map) {
    without = {...map};
  }
  return ks.reduce((m, k) => {
    const newKey = core.get(kmap, k);
    if (core.contains_QMARK_(map, k)) {
      return core.assoc_BANG_(m, newKey, core.get(map, k));
    }
    return m;
  }, without);
}

/**
 * @template {object} T
 * @template {{ [k: string]: string; } | Nil} const KM
 * @param {Iterable<T>} xrel
 * @param {KM} kmap
 * @returns {Set<RenameKeys<T, KM>>}
 */
export function rename(xrel, kmap) {
  return into_set_like(xrel, core.map(x => rename_keys(x, kmap), xrel));
}

/**
 * @template {object} T
 * @template {readonly (keyof T)[]} const Ks
 * @overload
 * @param {Iterable<T>} xrel
 * @param {Ks} ks
 * @returns {Set<Pick<T, Ks[number]>>}
 */
export function project(xrel, ...ks) {
  return into_set_like(xrel, core.map(x => core.select_keys(x, ...ks), xrel));
}

// an empty set of the same kind as rel (a persistent set stays persistent),
// filled from elems
function into_set_like(rel, elems) {
  const empty = rel != null && !jsSetLike(rel) && rel[ISet__disjoin] !== undefined
    ? core.empty(rel)
    : new Set();
  return addAll(empty, elems);
}

/**
 * A js/Map or sorted map gives a js/Map.
 * @template K
 * @template V
 * @overload
 * @param {ReadonlyMap<K, V> | SortedMap<K, V>} m
 * @returns {Map<V, K>}
 */
/**
 * @template {object} T
 * @overload
 * @param {T} m
 * @returns {{ [k: string]: Extract<keyof T, string>; }}
 */
/**
 * @overload
 * @param {Nil} m
 * @returns {{}}
 */
export function map_invert(xmap) {
  if (xmap == null) {
    return {};
  }
  const empty = core.sorted_QMARK_(xmap) ? new Map() : core.empty(xmap);
  if (slotMap(empty)) {
    return core.reduce_kv((m, k, v) => core.assoc(m, v, k), empty, xmap);
  }
  return core.reduce_kv((m, k, v) => core.assoc_BANG_(m, v, k), empty, xmap);
}

/**
 * The natural join on shared keys, or the join on kmap's keys to its values.
 * @template {object} A
 * @template {object} B
 * @param {Iterable<A>} xrel
 * @param {Iterable<B>} yrel
 * @param {{ [k: string]: string; }} [kmap]
 * @returns {Set<Simplify<Omit<B, keyof A> & A>>}
 */
export function join(xrel, yrel, kmap) {
  if (kmap === undefined) {  // natural join
    if (core.seq(xrel) && core.seq(yrel)) {
      const ks = intersection(core.set(core.keys(core.first(xrel))), core.set(core.keys(core.first(yrel))));
      const [r, s] = core.count(xrel) <= core.count(yrel) ? [xrel, yrel] : [yrel, xrel];
      const select = core.juxt(...ks);
      const idx = core.group_by(select, r);
      return core.reduce((ret, x) => {
        const found = core.get(idx, select(x));
        return found ? core.reduce((acc, y) => acc.add(core.merge(y, x)), ret, found) : ret;
      }, new Set(), s);
    } else {
      return new Set();
    }
  } else { // arbitrary key mapping
    const [r, s, k] = core.count(xrel) <= core.count(yrel) ? [xrel, yrel, map_invert(kmap)] : [yrel, xrel, kmap];
    const idx = core.group_by(core.juxt(...core.vals(k)), r);
    const select = core.juxt(...core.keys(k));
    return core.reduce((ret, x) => {
      const found = core.get(idx, select(x));
      return found ? core.reduce((acc, y) => acc.add(core.merge(y, x)), ret, found) : ret;
    }, new Set(), s);
  }
}
