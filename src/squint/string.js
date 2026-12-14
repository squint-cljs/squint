/*eslint no-unused-vars: ["error", { "varsIgnorePattern": "^_", "argsIgnorePattern": "^_", "destructuredArrayIgnorePattern": "^_"}]*/

import { get, iterable, string_QMARK_ } from './core.js';

/** @import { Nil, Seqable } from './core.js' */
/**
 * True for nil, "" and whitespace; false for anything that is not a string.
 * @param {unknown} s
 * @returns {boolean}
 */
export function blank_QMARK_(s) {
  if (s == null) return true;
  // a non-string is not blank, like CLJS
  if (typeof s !== 'string') return false;
  if (s.length === 0) return true;
  if (s.trimStart().length === 0) return true;
  return false;
}

/**
 * Replaces each character that is a key of cmap with its value. cmap is a map, not a function.
 * @param {string} s
 * @param {{ [ch: string]: unknown; } | ReadonlyMap<string, unknown> | Nil} cmap
 * @returns {string}
 */
export function escape(s, cmap) {
  let buffer = '';
  const length = s.length;
  for (let i = 0; i < length; i++) {
    const ch = s.charAt(i);
    const replacement = get(cmap, ch);
    buffer += replacement != null ? String(replacement) : ch;
  }
  return buffer;
}

/**
 * (join coll) and (join sep coll). A nil coll gives "" and nil elements join as "".
 * @overload
 * @param {Seqable} coll
 * @returns {string}
 */
/**
 * @overload
 * @param {unknown} sep
 * @param {Seqable} coll
 * @returns {string}
 */
export function join(sep, coll) {
  if (arguments.length === 1) {
    coll = sep;
    sep = '';
  }
  if (coll instanceof Array) {
    return coll.join(sep);
  }
  let ret = '';
  let addSep = false;
  for (const o of iterable(coll)) {
    if (addSep) ret += sep;
    if (o != null) ret += o;
    addSep = true;
  }
  return ret;
}

/**
 * @param {string} s
 * @returns {string}
 */
export function trim(s) {
  return s.trim();
}

/**
 * @param {string} s
 * @returns {string}
 */
export function triml(s) {
  return s.trimStart();
}

/**
 * @param {string} s
 * @returns {string}
 */
export function trimr(s) {
  return s.trimEnd();
}

function discardTrailingIfNeeded(limit, v) {
  if ((limit == null || limit === 0) && v.length > 1) {
    for (;;)
    if (v[v.length - 1] === "") {
      v.pop();
    } else break;
  }
  return v;
}

/**
 * A positive limit caps the number of parts; without one, trailing empty strings are dropped.
 * @param {string} s
 * @param {string | RegExp} re
 * @param {number} [limit]
 * @returns {string[]}
 */
export function split(s, re, limit) {
  // Clojure's limit caps the number of splits and keeps the remainder, unlike
  // JS String.prototype.split which truncates the result. Only a positive
  // limit changes behaviour; <1 (or unset) does a full split, with trailing
  // empties discarded when the limit is 0 / unset.
  if (limit == null || limit < 1) {
    return discardTrailingIfNeeded(limit, s.split(re));
  }
  const parts = [];
  let rem = s;
  while (limit > 1) {
    const m = rem.match(re);
    if (m == null) break;
    const idx = m.index;
    parts.push(rem.substring(0, idx));
    rem = rem.substring(idx + m[0].length);
    limit--;
  }
  parts.push(rem);
  return parts;
}

/**
 * @param {string} s
 * @param {string} substr
 * @returns {boolean}
 */
export function starts_with_QMARK_(s, substr) {
  return s.startsWith(substr);
}

/**
 * @param {string} s
 * @param {string} substr
 * @returns {boolean}
 */
export function ends_with_QMARK_(s, substr) {
  return s.endsWith(substr);
}

const escapeRegex = function(s) {
  return s.replace(/([-()\[\]{}+?*.$\^|,:#<!\\])/g, '\\$1').replace(/\x08/g, '\\x08');
};

const replaceAll = function(s, re, replacement) {
  var flags = "g";
  if (re.ignoreCase) {
    flags += "i";
  }
  if (re.multiline) {
    flags += "m";
  }
  if (re.unicode) {
    flags += "u";
  }
  const r = new RegExp(re.source, flags);
  return s.replace(r, replacement);
};

const replaceWith = function(f) {
  return (...args) => {
    // args: match, groups..., offset, string, and a named-groups object if any
    const end = args.length - (typeof args[args.length - 1] === 'string' ? 2 : 3);
    return end === 1 ? f(args[0]) : f(args.slice(0, end));
  };
};

/**
 * Replaces every match. A replacement function receives the match, its offset and s.
 * @overload
 * @param {string} s
 * @param {string} match
 * @param {string | ((match: string, offset: number, s: string) => unknown)} replacement
 * @returns {string}
 */
/**
 * Replaces every match. A replacement function receives the match string, or
 * [match group1 ...] when the regex has groups; a RegExp type does not say which.
 * @overload
 * @param {string} s
 * @param {RegExp} match
 * @param {string | ((match: any) => unknown)} replacement
 * @returns {string}
 */
export function replace(s, match, replacement) {
  if (string_QMARK_(match)) {
    return s.replace(new RegExp(escapeRegex(match), "g"), replacement);
  }
  if (match instanceof RegExp) {
    if (string_QMARK_(replacement)) {
      return replaceAll(s, match, replacement);
    }
    else {
      return replaceAll(s, match, replaceWith(replacement));
    }
  }
  throw `Invalid match arg: ${match}`;
}

/**
 * Replaces the first match. A replacement function receives the match, its offset and s.
 * @overload
 * @param {string} s
 * @param {string} match
 * @param {string | ((match: string, offset: number, s: string) => unknown)} replacement
 * @returns {string}
 */
/**
 * Replaces the first match. A replacement function receives the match string,
 * or [match group1 ...] when the regex has groups; a RegExp type does not say which.
 * @overload
 * @param {string} s
 * @param {RegExp} match
 * @param {string | ((match: any) => unknown)} replacement
 * @returns {string}
 */
export function replace_first(s, match, replacement) {
  if (match instanceof RegExp && typeof replacement === 'function') {
    return s.replace(match, replaceWith(replacement));
  }
  return s.replace(match, replacement);
}

/**
 * @param {string} s
 * @returns {string[]}
 */
export function split_lines(s) {
  return split(s, /\n|\r\n/);
}

/**
 * nil when value does not occur.
 * @param {string} s
 * @param {string} value
 * @param {number} [from]
 * @returns {number | null}
 */
export function index_of(s, value, from) {
  const res = s.indexOf(value, from);
  if (res < 0) {
    return null;
  }
  return res;
}

/**
 * nil when value does not occur.
 * @param {string} s
 * @param {string} value
 * @param {number} [from]
 * @returns {number | null}
 */
export function last_index_of(s, value, from) {
  const res = s.lastIndexOf(value, from);
  if (res < 0) {
    return null;
  }
  return res;
}

/**
 * @param {string} s
 * @returns {string}
 */
export function lower_case(s) {
  return s.toLowerCase();
}

/**
 * @param {string} s
 * @returns {string}
 */
export function upper_case(s) {
  return s.toUpperCase();
}

/**
 * @param {string} s
 * @returns {string}
 */
export function capitalize(s) {
  if (s.length === 0) return s;
  if (s.length === 1) return s.toUpperCase();
  return s.charAt(0).toUpperCase() + s.slice(1).toLowerCase();
}

/**
 * @param {string} s
 * @returns {string}
 */
export function reverse(s) {
  return [...s].reverse().join('');
}

/**
 * @param {string} s
 * @param {string} substr
 * @returns {boolean}
 */
export function includes_QMARK_(s, substr) {
  return s.indexOf(substr) != -1;
}
