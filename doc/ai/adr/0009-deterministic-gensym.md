# ADR 0009: Gensym counter per top-level form

Status: Accepted

## Context

The compiler env carries a `:gensym` fn backed by a counter. The counter
restarts at 0 for each top-level form (`transpile-form-node` in
`src/squint/compiler.cljc`). A form therefore compiles to the same JS no matter
which forms come before it.

A name made by this counter is unique only within its form. Two forms that
both call `((:gensym env))` get the same name, e.g. `G__1`.

A def that shadows a `:require` alias or a `:refer` must be renamed, because
`import * as b` and `var b` cannot share a module scope. The rename used the
counter, so two such defs in one file both became `G__1`:

```clojure
(ns a.main (:require [a.b :as b] [a.c :as c]))
(defn b [] (b/f))
(defn c [] (c/g))
```

```js
var G__1 = function () { return b.f(); };
var G__1 = function () { return c.g(); };
export { G__1 as b, G__1 as c }
```

## Decision

Keep the counter per top-level form.

Name a module-level binding from its source name, not from the counter. A def
that shadows an alias or refer `b` becomes `G__b`:

```js
var G__b = function () { return b.f(); };
var G__c = function () { return c.g(); };
export { G__b as b, G__c as c }
```

`G__b` cannot collide with a counter name `G__1`, because a munged var name is
never all digits. Distinct vars get distinct names. A redefinition of the same
var gets the same name.

The `G__` prefix is reserved by convention only. A user var named `G__b` in
the same ns collides with the rename of `b`. This risk is accepted.

## Rejected

One counter for the whole compile. It fixes the collision, but adding a form
shifts the names in every later form.

## Review rule

A name from `(:gensym env)` is local to one top-level form. Use it for locals,
temps and IIFE params. Do not use it for a binding at module scope, an export,
or any name another top-level form refers to.

Exception: `["a$default" :refer [z]]` emits `import default$_1 from 'a'`
from the counter. The ns form emits every import, so these names are distinct.

Top-level `let` bindings use `clojure.core/gensym` (`emit-let` in
`src/squint/compiler_common.cljc`). That counter is global to the compiler
process, so it is unique across forms but not stable across compiles.
