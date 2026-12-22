# TypeScript

To type check squint code, add TypeScript types as `:ts` metadata and run `tsc`
on the compiled output. The compiler writes the types as JSDoc comments.

For a working setup, see [`examples/ts-types`](../examples/ts-types).

## Setup

Install TypeScript 5.5 or later:

```sh
npm install --save-dev typescript
```

`tsconfig.json`:

```json
{
  "compilerOptions": {
    "allowJs": true,
    "checkJs": true,
    "noEmit": true,
    "strict": true,
    "target": "es2022",
    "module": "esnext",
    "moduleResolution": "bundler"
  },
  "include": ["demo.mjs"]
}
```

Compile, then check:

```sh
npx squint compile demo.cljs
npx tsc -p .
```

## Params and return values

To type a param, put `:ts` on the param. To type the return value, put `:ts` on
the arg vector. The value is a string with any TypeScript type.

```clojure
(ns demo)

(defn greet ^{:ts "string"} [^{:ts "{name: string}"} user]
  (str "Hello " (:name user)))

(greet {:name 42})
```

```
demo.mjs(6,9): error TS2322: Type 'number' is not assignable to type 'string'.
```

## Vars

To type a var, put `:ts` on its name:

```clojure
(def ^{:ts "number"} port 8080)
```

To type a whole function, put `:ts` in the `defn` attribute map. Use this for
functions with destructured params, rest params or multiple arities.

```clojure
(defn full-name {:ts "(user: {first: string, last: string}) => string"}
  [{:keys [first last]}]
  (str first " " last))
```

For multiple arities, write one signature per arity:

```clojure
(defn add {:ts "{(a: number): number, (a: number, b: number): number}"}
  ([^{:ts "number"} a] a)
  ([^{:ts "number"} a ^{:ts "number"} b] (+ a b)))
```

With multiple arities or rest params, the type in the attribute map applies to
callers only. To check the bodies of multiple arities, also type the params.

## Named types

To name a type, declare it in a `.d.ts` file:

```ts
// types.d.ts
export type User = { name: string; title?: string | null };
```

Require the file with a `.js` extension and `:as-alias`, then use the alias in
the type string:

```clojure
(ns app
  (:require ["./types.js" :as-alias t]))

(defn title [^{:ts "t.User"} user]
  (:title user))
```

The require is only used for types and is left out of the compiled imports.
In a type string, write an alias `my-types` as `my_types`.

## Types for TypeScript callers

To type a compiled file for TypeScript callers only, write a declaration file
next to it. Name it `lib.d.mts` for `lib.mjs`, or `lib.d.ts` for `lib.js`.

```ts
// lib.d.mts
export function shout(s: string): string;
```

TypeScript does not compare the declaration file with the squint code. Update it
when the code changes.

## Limitations

- A `:ts` type on a `let` binding is ignored.
- In strict mode, a function with rest params reports TS7053 in the compiled
  code. An untyped rest param also reports TS7006.
- Part of `squint.core` is typed as `any`, as are the other built-in namespaces
  except `clojure.string`.
- The `tsc` command reports positions in the compiled file. To print positions
  in the source file, see `check.mjs` in the example.
