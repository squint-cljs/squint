import * as squint_core from 'squint-cljs/core.js';
var walk = /** @template R @returns {R} */ function (/** @type {(x: any) => unknown} */ inner, /** @type {(x: any) => R} */ outer, /** @type {unknown} */ form) {
if (squint_core.list_QMARK_(form)) {
return outer(squint_core.with_meta(squint_core.apply(squint_core.list, squint_core.map(inner, form)), squint_core.meta(form)))} else {
if (squint_core.map_QMARK_(form)) {
return outer(squint_core.into(squint_core.empty(form), squint_core.map(inner, form)))} else {
if (squint_core.vector_QMARK_(form)) {
return outer(squint_core.into(squint_core.empty(form), squint_core.map(inner, form)))} else {
if (squint_core.set_QMARK_(form)) {
return outer(squint_core.into(squint_core.empty(form), squint_core.map(inner, form)))} else {
if (((squint_core.seq_QMARK_(form)) && (!squint_core.string_QMARK_(form)))) {
return outer(squint_core.with_meta(squint_core.vec(squint_core.map(inner, form)), squint_core.meta(form)))} else {
return outer(form)}}}}};

};
var postwalk = /** @template R @returns {R} */ function (/** @type {(x: any) => R} */ f, /** @type {unknown} */ form) {
return walk((function (x) {
return postwalk(f, x);

}), f, form);

};
var prewalk = /** @returns {any} */ function (/** @type {(x: any) => unknown} */ f, /** @type {unknown} */ form) {
return walk((function (x) {
return prewalk(f, x);

}), squint_core.identity, f(form));

};
var postwalk_replace = /** @returns {any} */ function (/** @type {object} */ smap, /** @type {unknown} */ form) {
return postwalk((function (x) {
if (squint_core.contains_QMARK_(smap, x)) {
return squint_core.get(smap, x)} else {
return x};

}), form);

};
var prewalk_replace = /** @returns {any} */ function (/** @type {object} */ smap, /** @type {unknown} */ form) {
return prewalk((function (x) {
if (squint_core.contains_QMARK_(smap, x)) {
return squint_core.get(smap, x)} else {
return x};

}), form);

};
var postwalk_demo = /** @returns {any} */ function (/** @type {unknown} */ form) {
return postwalk((function (x) {
squint_core.println("Walked:", squint_core.pr_str(x));
return x;

}), form);

};
var prewalk_demo = /** @returns {any} */ function (/** @type {unknown} */ form) {
return prewalk((function (x) {
squint_core.println("Walked:", squint_core.pr_str(x));
return x;

}), form);

};
var keywordize_keys = /** @returns {any} */ function (/** @type {unknown} */ m) {
return postwalk((function (x) {
if (squint_core.map_QMARK_(x)) {
return squint_core.into(squint_core.empty(x), squint_core.map((function (p__1) {
const vec___1_4 = p__1;
const k_5 = squint_core.nth(vec___1_4, 0, null);
const v_6 = squint_core.nth(vec___1_4, 1, null);
return [squint_core.name(k_5), v_6];

}), x))} else {
return x};

}), m);

};
var stringify_keys = /** @returns {any} */ function (/** @type {unknown} */ m) {
return postwalk((function (x) {
if (squint_core.map_QMARK_(x)) {
return squint_core.into(squint_core.empty(x), squint_core.map((function (p__2) {
const vec___1_4 = p__2;
const k_5 = squint_core.nth(vec___1_4, 0, null);
const v_6 = squint_core.nth(vec___1_4, 1, null);
return [squint_core.name(k_5), v_6];

}), x))} else {
return x};

}), m);

};

export { stringify_keys, postwalk_demo, postwalk, walk, postwalk_replace, prewalk, keywordize_keys, prewalk_demo, prewalk_replace }
