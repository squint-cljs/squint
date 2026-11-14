# Source maps API

Use `squint.compiler.source-map` to build source maps for JavaScript compiled in memory.

## Compile with a map

Pass `:source-map` to `squint.compiler/compile*`:

```clojure
(require '[squint.compiler :as squint])

(squint/compile* "(defn f [x]\n  (inc x))" {:source-map true})
```

The result has two extra keys:

- `:source-map-json`: a source map v3 JSON string for `:javascript`.
- `:source-map-segments`: the mappings as a vector of segments.

`:source-map` is `true` or a map with these keys:

- `:file`: the name of the generated file.
- `:source`: the path of the source, or `""` if absent.
- `:source-content`: the source text, or the string passed to `compile*` if
  absent, or nil if `compile*` gets forms.

To map forms passed to `compile*`, give them `:line` and `:column` metadata.

## Segments

A segment is `[gen-line gen-col src-line src-col]`, 0-based. An optional fifth
element is an index into `:sources`, or 0 if absent. Keep segments sorted by
generated position.

## Encode

Use `encode` to turn segments into a v3 JSON string:

```clojure
(require '[squint.compiler.source-map :as sm])

(sm/encode [[0 0 0 0] [1 4 2 3 1]]
           {:file "bundle.js"
            :sources ["src/a.cljs" "src/b.cljs"]
            :sources-content [nil "(ns b)"]})
```

Write `nil` in `:sources-content` for a source without text.

Use `shift-segments` to move segments past the text that precedes their
JavaScript:

```clojure
(sm/shift-segments [[0 0 0 0]] "var x = 1;\n")
;;=> [[1 0 0 0]]
```

## Decode

Use `decode-mappings` to turn a v3 `mappings` string back into segments, each with its source index, and `segment-at` to find the last segment at or before a generated line and column:

```clojure
(sm/decode-mappings "AAAA;ACAA,IAEG")
;;=> [[0 0 0 0 0] [1 0 0 0 1] [1 4 2 3 1]]

(sm/segment-at (sm/decode-mappings "AAAA;ACAA,IAEG") 1 6)
;;=> [1 4 2 3 1]
```

## Bundle

Concatenate compiled units into one file with one map:

```clojure
(require '[squint.compiler :as squint]
         '[squint.compiler.source-map :as sm])

(defn bundle [files]
  (loop [i 0 js "import * as squint_core from 'squint-cljs/core.js';\n" segments []]
    (if (< i (count files))
      (let [{:keys [javascript source-map-segments]}
            (squint/compile* (slurp (nth files i))
                             {:source-map true :elide-imports true :elide-exports true})
            segs (sm/shift-segments (mapv #(conj % i) source-map-segments) js)]
        (recur (inc i) (str js javascript) (into segments segs)))
      {:js (str js "//# sourceMappingURL=bundle.mjs.map\n")
       :map (sm/encode segments {:file "bundle.mjs"
                                 :sources files
                                 :sources-content (mapv slurp files)})})))

(let [{:keys [js map]} (bundle ["src/a.cljs" "src/b.cljs"])]
  (spit "bundle.mjs" js)
  (spit "bundle.mjs.map" map))
```

Keep top-level names distinct across files. The bundle has one scope.

Serve `bundle.mjs.map` next to `bundle.mjs`.
