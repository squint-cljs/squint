(ns tasks
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p :refer [shell]]
   [babashka.wait :as wait]
   [cheshire.core :as json]
   [node-repl-tests]
   [node-cli-tests]
   [compile-time-tests]
   [clojure.string :as str]))

(def test-config
  '{:compiler-options {:load-tests true}
    :modules {:squint_tests {:init-fn squint.compiler-test/init
                             :depends-on #{:compiler :cljs.pprint :node}}}})

(defn shadow-extra-test-config []
  (merge-with
   merge
   test-config))

(defn bump-core-vars []
  (let [core-vars (:out (shell {:out :string}
                               "node --input-type=module -e 'import * as squint from \"squint-cljs/core.js\";console.log(JSON.stringify(Object.keys(squint)))'"))
        ;; Drop names starting with "__" — convention for
        ;; exported-but-private helpers (e.g. __toFn) that other runtime
        ;; modules import but user CLJS shouldn't resolve as a core var.
        parsed (into (sorted-set)
                     (comp (remove #(str/starts-with? % "__"))
                           (map symbol))
                     (json/parse-string core-vars))]
    (spit "resources/squint/core.edn" (with-out-str
                                        ((requiring-resolve 'clojure.pprint/pprint)
                                         parsed)))))

(def ^:private lib-modules
  ;; mirrors library-imports in compiler_common for the :squint target
  '{"src/squint/string.js" [squint.string clojure.string]
    "src/squint/set.js" [squint.set clojure.set]
    "src/squint/math.js" [squint.math clojure.math cljs.math]
    "src/squint/walk.js" [squint.walk clojure.walk cljs.walk]
    "src/squint/test.js" [squint.test cljs.test clojure.test]
    "src/squint/edn.js" [squint.edn clojure.edn cljs.reader]})

(defn bump-lib-vars []
  (let [entries (for [[path nses] lib-modules
                      :let [out (:out (shell {:out :string}
                                             (str "node --input-type=module -e 'import * as m from \"./" path "\";console.log(JSON.stringify(Object.keys(m)))'")))
                            vars (into (sorted-set)
                                       (comp (remove #(str/starts-with? % "__"))
                                             (map symbol))
                                       (json/parse-string out))]
                      ns* nses]
                  [ns* vars])]
    (spit "resources/squint/lib_vars.edn"
          (with-out-str
            ((requiring-resolve 'clojure.pprint/pprint)
             (into (sorted-map) entries))))))

(defn- compile-runtime
  "Compiles the .cljs source of a runtime module, with the compile options
  opts, to the .js file next to it, so it ships in the npm package and is
  available to local tests. Skips the compile when the .js file is already
  newer than source and the files in deps — avoids reshuffling gensym-numbered
  locals on unchanged sources, which would otherwise produce a noisy diff on
  every build. Delete the .js file (or touch source) to force a rebuild."
  [source deps & opts]
  (let [target (str/replace source #"\.cljs$" ".js")]
    (if (or (not (fs/exists? target))
            (seq (fs/modified-since target (cons source deps))))
      (apply shell "node" "node_cli.js" "compile" "--extension" "js" (concat opts [source]))
      (println "[bb]" (fs/file-name target) "up to date — skipping recompile"))))

(defn compile-test-runtime
  "Pre-compile the cljs.test runtime from its .cljs source."
  []
  (compile-runtime "src/squint/test.cljs" ["src/squint/internal/test.cljc"]))

(defn compile-walk-runtime
  "Compiles clojure.walk from walk.cljs with :jsdoc, so walk.js carries the
  JSDoc of walk.cljs's type tags, which tsc generates walk.d.ts from."
  []
  (compile-runtime "src/squint/walk.cljs" [] "--jsdoc"))

(def ^:private declared-modules
  "The runtime modules besides src/squint/core.js that tsc generates a .d.ts
  file for, from their JSDoc."
  ["core.js" "string.js"
   "src/squint/string.js" "src/squint/set.js" "src/squint/math.js" "src/squint/walk.js"
   "src/squint/multi.js" "src/squint/record.js" "src/squint/html.js" "src/squint/edn.js"
   "src/squint/test.js"])

(defn- emit-declarations
  "Runs tsc on modules, which writes the .d.ts file of each next to it. A .d.ts
  file left from an earlier run is deleted first: tsc reads it in place of its
  module, and refuses to overwrite it."
  [modules]
  (run! #(fs/delete-if-exists (str/replace % #"\.js$" ".d.ts")) modules)
  (let [dir (fs/file ".work" "declarations")]
    (fs/create-dirs dir)
    (spit (fs/file dir "tsconfig.json")
          (json/generate-string {:compilerOptions {:allowJs true :declaration true :emitDeclarationOnly true
                                                   :strict true :module "nodenext" :target "es2022"
                                                   :lib ["es2022" "dom"] :types []
                                                   :rootDir "../.." :declarationDir "../.."}
                                 :files (map #(str "../../" %) modules)}))
    (shell "npx tsc -p" (str dir))))

(defn- patch-core-declarations
  "Adds to tsc's src/squint/core.d.ts the two things JSDoc can't express.
  LazySeq extends a class that defclass returns, so tsc emits its base
  without LazySeq's type argument. List, Reduced, Volatile and Eduction are
  classes core.js doesn't export, so tsc emits them as local classes, which
  the types of core's exports name; they are exported as types. Throws when
  tsc's output no longer has the shape either change expects."
  []
  (let [path "src/squint/core.d.ts"
        replace-once (fn [s match replacement]
                       (let [match-count (count (re-seq (re-pattern (java.util.regex.Pattern/quote match)) s))]
                         (when-not (= 1 match-count)
                           (throw (ex-info (str "Expected one " (pr-str match) " in " path ", found " match-count) {})))
                         (str/replace s match replacement)))]
    (spit path (-> (slurp path)
                   (replace-once "extends LazySeq_base {" "extends LazySeq_base<T> {")
                   (replace-once "\nexport {};\n" "\nexport type { List, Reduced, Volatile, Eduction };\n")))))

(defn generate-declarations
  "Generates the .d.ts files of the runtime modules with tsc, from the JSDoc
  in their sources. core.d.ts comes first, so that the other modules'
  declarations name core's types through it, as users of core see them: tsc
  can't name a class that core.js doesn't export, such as List."
  []
  (emit-declarations ["src/squint/core.js"])
  (patch-core-declarations)
  (emit-declarations declared-modules))

(defn build-squint-npm-package []
  (fs/create-dirs ".work")
  (fs/delete-tree "lib")
  (fs/delete-tree ".shadow-cljs")
  (bump-core-vars)
  (bump-lib-vars)
  (spit ".work/config-merge.edn" "{}")
  (shell "npx shadow-cljs --config-merge .work/config-merge.edn release squint")
  (compile-test-runtime)
  (compile-walk-runtime)
  (generate-declarations))

(defn- bump-release!
  "Increments the patch version in package.json.
  Replaces the ## Unreleased heading in CHANGELOG.md with the new version.
  Commits, tags v<version> and pushes the tag.
  Throws if CHANGELOG.md has no ## Unreleased heading."
  []
  (let [pkg (slurp "package.json")
        old (second (re-find #"\"version\":\s*\"([^\"]+)\"" pkg))
        [major minor patch] (str/split old #"\.")
        new (str major "." minor "." (inc (parse-long patch)))
        changelog (slurp "CHANGELOG.md")]
    (when-not (str/includes? changelog "## Unreleased")
      (throw (ex-info "CHANGELOG.md has no ## Unreleased heading" {})))
    (spit "package.json" (str/replace-first pkg
                                            (str "\"version\": \"" old "\"")
                                            (str "\"version\": \"" new "\"")))
    (spit "CHANGELOG.md" (str/replace-first changelog "## Unreleased" (str "## " new)))
    (shell "git add package.json CHANGELOG.md")
    (shell "git commit -m" (str "v" new))
    (shell "git tag" (str "v" new))
    (shell "git push --tags")))

(defn publish
  "Publishes to npm and Clojars, then pushes."
  {:org.babashka/cli {:spec {:bump {:coerce :boolean
                                    :desc "Bump the patch version and release the Unreleased changelog section first"}}
                      :restrict true}}
  [{:keys [bump]}]
  (when bump
    (bump-release!))
  (build-squint-npm-package)
  (run! fs/delete (fs/glob "lib" "*.map"))
  (shell "npx esbuild src/squint/core.js --minify --format=iife --global-name=squint.core --outfile=lib/squint.core.umd.js")
  (shell "npm publish")
  (shell "clojure -T:build deploy")
  (shell "git push"))

;; the same list playground/bb.edn init copies into public/public/src/squint
(def ^:private runtime-js-files
  ["core.js" "string.js" "set.js" "html.js" "math.js" "multi.js" "record.js"
   "test.js" "edn.js"])

(defn- refresh-playground-runtime
  "The playground serves its own copies of the runtime .js files (made by
  playground init). Refresh a copy so a running playground picks up edits."
  [file]
  (let [target (fs/file "playground" "public" "public" "src" "squint")]
    (when (fs/exists? target)
      (fs/copy (fs/file "src" "squint" file) target {:replace-existing true})
      (println "[runtime-js] refreshed playground copy of" file))))

(defn- watch-core-vars
  "core.edn is generated from core.js exports (bump-core-vars) and inlined into
  compiler.cljc at compile time via edn-resource. shadow does not track that
  dependency, so adding a core var would otherwise need a dev restart. Polls
  the runtime .js files; on change refreshes the playground copy, and for
  core.js regenerates core.edn and, if it changed, touches compiler.cljc so
  shadow recompiles and re-inlines the fresh vars."
  []
  (let [compiler "src/squint/compiler.cljc"
        mtimes (fn []
                 (into {}
                       (map (fn [f] [f (fs/last-modified-time (fs/file "src" "squint" f))]))
                       runtime-js-files))]
    (println "[core-vars] watching src/squint runtime js files")
    (loop [prev (mtimes)]
      (Thread/sleep 1000)
      (let [cur (mtimes)]
        (doseq [f runtime-js-files
                :when (not= (prev f) (cur f))]
          (refresh-playground-runtime f)
          (when (= "core.js" f)
            (println "[core-vars] core.js changed; regenerating core.edn")
            (let [before (slurp "resources/squint/core.edn")]
              (bump-core-vars)
              (when (not= before (slurp "resources/squint/core.edn"))
                (println "[core-vars] core.edn updated; touching compiler.cljc")
                (fs/set-last-modified-time compiler (System/currentTimeMillis))))))
        (recur cur)))))

(defn watch-squint []
  (fs/create-dirs ".work")
  (fs/delete-tree ".shadow-cljs/builds/squint/dev/ana/squint")
  (spit ".work/config-merge.edn" (shadow-extra-test-config))
  (bump-core-vars)
  (future (watch-core-vars))
  (shell "npx shadow-cljs --aliases :dev --config-merge .work/config-merge.edn watch squint"))

(defn wait-for-cli
  "Blocks until lib/cli.js exists."
  []
  (when-not (fs/exists? "lib/cli.js")
    (println "[dev] waiting for lib/cli.js")
    (wait/wait-for-path "lib/cli.js")))

(defn- compile-e2e []
  ;; compile the squint e2e harnesses (browser_repl_test, nrepl_node_test,
  ;; shared nrepl_client) once; the mjs is the same across vite versions
  (shell "node" "node_cli.js" "compile"
         "--paths" "e2e"
         "--output-dir" "e2e"
         "--extension" "mjs"))

(defn- nrepl-node-e2e []
  ;; nREPL server on the node path (local eval, no browser transport - how
  ;; `squint nrepl-server` runs): info/eldoc/complete incl. js/ completion
  (shell "node" "e2e/nrepl_node_test.mjs"))

(defn- browser-repl-sweep [vite]
  (doseq [v vite]
    (println "[browser-repl-test] installing" (str "vite@" v) "in the example")
    (shell {:dir "examples/browser-repl"} "npm" "install" (str "vite@" v))
    (shell "node" "e2e/browser_repl_test.mjs")))

(defn e2e
  "squint's own e2e tests (not example code). Lives in e2e/. One group:
  - node nREPL server path (no browser);
  - browser REPL: spawns `vite dev` against examples/browser-repl (isolated
    ports) + headless playwright browser + nREPL client.

  :vite - one or more vite majors (or full versions) to sweep for the browser
  test, each installed into the example before its run, so CI can cover all
  supported versions (`bb test:e2e --vite 5 --vite 6 --vite 7 --vite 8`).
  Default [\"8\"] (the newest we support). Always installed, so a run is
  deterministic regardless of what a prior run left in the example."
  {:org.babashka/cli {:coerce {:vite []}}}
  [{:keys [vite] :or {vite ["8"]}}]
  (compile-e2e)
  (nrepl-node-e2e)
  (browser-repl-sweep vite))

(defn test-project [_]
  (let [dir "test-project"]
    (fs/delete-tree (fs/path dir "lib"))
    ;; dummy invocation
    (shell {:dir dir} (fs/which "npx") "squint" "compile")
    (let [output (:out (shell {:dir dir :out :string} "node lib/main.mjs"))]
      (println output)
      (assert (str/includes? output "macros2/debug 10"))
      (assert (str/includes? output "macros2/debug 6"))
      (assert (str/includes? output "macros/debug 10"))
      (assert (str/includes? output "macros/debug 6"))
      (assert (str/includes? output "also 10"))
      (assert (str/includes? output "my-other-src 1 2"))
      (assert (str/includes? output "json!"))
      (assert (str/includes? output "{ a: 1 }"))
      (assert (str/includes? output "\"emit!\""))
      (assert (str/includes? output "qualified test: 142"))
      (assert (str/includes? output "refer-only qualified: 242"))
      (assert (str/includes? output "real-debug: 42"))
      (assert (str/includes? output "transitive-rt: debug: 42"))
      ;; :deps with :local/root resolves to a source dir added to :paths
      (assert (str/includes? output "greetlib hello deps"))
      ;; {:squint/compile-time true} extraction: macros expand and run,
      ;; exercising aliasing to core (str) and to a local ns (ct-helper), a bare
      ;; same-ns ref, :refer, a marked expansion helper, and a .cljs variant
      (assert (str/includes? output "ct-shout: HI-!!"))
      (assert (str/includes? output "ct-shout-refer: HO-!!"))
      (assert (str/includes? output "ct-formatted: ct-helper: 5"))
      (assert (str/includes? output "ct-doubled: 42"))
      (assert (str/includes? output "ct-tripled: 42"))
      (assert (str/includes? output "ct-const-upper: HI"))
      (assert (str/includes? output "ct-const-slug: hello-world"))
      (assert (str/includes? output "ct-cljs-yell: HEY"))
      (assert (str/includes? output "ct-cljs-runtime: 42"))
      ;; a macro used in the ns that defines it (self :require-macros) expands:
      ;; the macro's own def must not shadow the lookup or trigger a rename
      (assert (str/includes? output "self-require-macros: 42 8"))
      ;; protocol from another ns: deftype, extend-type and reify dispatch (#955)
      (assert (str/includes? output "proto-deftype: square 2"))
      (assert (str/includes? output "proto-extend-type: circle 3"))
      (assert (str/includes? output "proto-reify: reified"))
      (assert (str/includes? output "data-reader: point 1 2"))
      (assert (str/includes? output "data-reader-override: inst 2026"))
      (assert (str/includes? output "clj-only-macros: hello")))
    (assert (not (str/includes? (slurp "test-project/lib/macros_self.mjs") "G__")))
    ;; a defmacro is compile-time only: no runtime var, no export, and a :refer
    ;; of it emits no runtime import (main.mjs above would fail to run otherwise)
    (assert (zero? (count (re-seq #"with_add_100|debug"
                                  (slurp "test-project/lib/macros.mjs")))))
    ;; compile-time forms (macros and marked helpers) are never emitted
    (assert (zero? (count (re-seq #"shout|formatted|doubled|tripled|slugify|const_upper|const_slug"
                                  (slurp "test-project/lib/compile_time.mjs")))))
    (assert (fs/exists? "test-project/lib/greetlib/core.mjs"))
    (assert (fs/exists? "test-project/lib/foo.json"))
    (assert (fs/exists? "test-project/lib/baz.css"))
    (assert (not (fs/exists? "test-project/lib/bar.json")))
    (assert (not (fs/exists? "test-project/lib/data_readers.mjs")))))

(defn test-run [_]
  (let [dir "test-project"
        out (:out (shell {:dir dir :out :string} (fs/which "npx") "squint" "run" "script.cljs"))]
    (assert (str/includes? out "dude"))))

(defn test-cljs-test [_]
  ;; Compiled with test-resources as the working dir so the :require-macros
  ;; companion (cljs_test_smoke_macros.cljc) resolves on the default path.
  (let [dir "test-resources"
        out-file (str dir "/cljs_test_smoke.mjs")
        macros-out (str dir "/cljs_test_smoke_macros.mjs")]
    (shell {:dir dir} "node" "../node_cli.js" "compile" "cljs_test_smoke.cljs")
    (let [out (:out (shell {:dir dir :out :string} "node" "cljs_test_smoke.mjs"))]
      (fs/delete out-file)
      (when (fs/exists? macros-out) (fs/delete macros-out))
      (assert (str/includes? out "Ran 13 tests containing 27 assertions") out)
      (assert (str/includes? out "1 failures, 0 errors") out)
      ;; :begin-test-ns must fire for each ns visited by run-tests
      (assert (str/includes? out "Testing ns.a") out)
      (assert (str/includes? out "Testing ns.b") out)
      ;; (run-tests 'synthetic.ns) macro must compile to a string lookup
      (assert (str/includes? out "Testing synthetic.ns") out))))

(def annotated-libs
  "The libraries in src/squint whose exports carry the JSDoc that tsc
  generates their .d.ts files from. walk.js gets it from walk.cljs's tags."
  ["core" "string" "set" "math" "walk"])

(defn- jsdoc-above?
  "True when the lines before index i, past // comments, end with a JSDoc
  block."
  [lines i]
  (some-> (->> (take i lines) reverse (remove #(str/starts-with? (str/trim %) "//")) first)
          str/trimr
          (str/ends-with? "*/")))

(defn- unannotated-exports
  "The names of the exports in the JavaScript source src that have no JSDoc:
  an `export function`, `class` or `const` without a JSDoc block directly
  above it, or, in compiled code, an exported var without JSDoc in its line.
  An `export const x = y;` alias and a Symbol.for const need none, because
  tsc infers their types."
  [src]
  (let [lines (vec (str/split-lines src))
        exported-vars (set (some->> (re-find #"(?m)^export \{(.*)\}" src) second (re-seq #"[\w$]+")))]
    (keep-indexed
     (fn [i line]
       (if-let [[_ export-name] (re-find #"^export (?:function|class|const) ([\w$]+)" line)]
         (when-not (or (jsdoc-above? lines i)
                       (re-find #"^export const [\w$]+ = [\w$]+;$" line)
                       (str/includes? line "Symbol.for("))
           export-name)
         (when-let [[_ export-name] (re-find #"^var ([\w$]+) = " line)]
           (when (and (exported-vars export-name) (not (str/includes? line "/**")))
             export-name))))
     lines)))

(defn check-annotated-exports
  "Fails when an export of a library in annotated-libs has no JSDoc, listing
  each such export."
  []
  (let [missing (for [lib annotated-libs
                      export-name (unannotated-exports (slurp (str "src/squint/" lib ".js")))]
                  (str lib "/" export-name))]
    (when (seq missing)
      (throw (ex-info (str "Exports without JSDoc: " (str/join ", " missing)) {})))))

(defn- check-compiled
  "Compiles the .cljs files in dir with the compile options opts, type-checks
  the output with the tsconfig.json in dir, and deletes the output."
  [dir & opts]
  (let [sources (map fs/file-name (fs/glob dir "*.cljs"))]
    (apply shell {:dir dir} "node" (str (fs/absolutize "node_cli.js")) "compile" (concat opts sources))
    (try
      (shell "npx tsc -p" dir)
      (finally
        (doseq [f (fs/glob dir "*.mjs")]
          (fs/delete f))))))

(defn test-types
  "Checks that each export of the annotated libraries has JSDoc, generates the
  .d.ts declarations from it, and type-checks the type tests in test/types,
  compiled with :jsdoc, and the untyped code in test/types/untyped against the
  declarations."
  [_]
  (check-annotated-exports)
  (generate-declarations)
  (check-compiled "test/types" "--jsdoc")
  (check-compiled "test/types/untyped"))

(defn test-squint []
  (fs/create-dirs ".work")
  (spit ".work/config-merge.edn" (shadow-extra-test-config))
  (bump-core-vars)
  (shell "npx shadow-cljs --config-merge .work/config-merge.edn compile squint")
  (compile-test-runtime)
  (compile-walk-runtime)
  (shell "node --expose-gc lib/squint_tests.js")
  (node-repl-tests/run-tests {})
  (node-cli-tests/run-tests {})
  (compile-time-tests/run-tests {})
  (test-project {})
  (test-run {})
  (test-cljs-test {})
  (test-types {}))

(defn clojure-mode-test []
  (let [dir "libtests"]
    (fs/delete-tree dir)
    (fs/create-dir dir)
    (shell {:dir dir} "git clone https://github.com/nextjournal/clojure-mode")
    (let [dir (fs/path dir "clojure-mode")
          shell (partial p/shell {:dir dir})
          squint-local (fs/path dir "node_modules/squint-cljs")]
      (fs/create-dirs dir)
      (shell "yarn install")
      (fs/delete-tree squint-local)
      (fs/create-dirs squint-local)
      (run! #(fs/copy % squint-local) (fs/glob "." "*.{js,json}"))
      (prn :lib (fs/absolutize "lib") :squint-local (fs/absolutize (fs/path squint-local "lib")))
      (fs/copy-tree "lib" (fs/path squint-local "lib"))
      (fs/copy-tree "src" (fs/path squint-local "src"))
      (shell "node_modules/squint-cljs/node_cli.js" "compile")
      (shell "node dist/nextjournal/clojure_mode_tests.mjs")
      (println "clojure-mode tests successful!"))))

(defn eucalypt-test []
  (let [dir "libtests"]
    (fs/delete-tree dir)
    (fs/create-dir dir)
    (shell {:dir dir} "git clone https://github.com/chr15m/eucalypt")
    (let [dir (fs/path dir "eucalypt")
          shell (partial p/shell {:dir dir})
          squint-local (fs/path dir "node_modules/squint-cljs")]
      (fs/create-dirs dir)
      ;; eucalypt dev deps have a vitest peer conflict
      (shell "npm install --legacy-peer-deps")
      (fs/delete-tree squint-local)
      (fs/create-dirs squint-local)
      (run! #(fs/copy % squint-local) (fs/glob "." "*.{js,json}"))
      (fs/copy-tree "lib" (fs/path squint-local "lib"))
      (fs/copy-tree "src" (fs/path squint-local "src"))
      (shell "npm run test")
      (println "eucalypt tests successful!"))))

(defn- clone-with-retries [dir url]
  (loop [attempt 1]
    (let [{:keys [exit]} (shell {:dir dir :continue true} "git clone --depth 1" url)]
      (when-not (zero? exit)
        (when (= 3 attempt)
          (throw (ex-info (str "Failed to clone " url) {:attempts attempt})))
        (println "Clone failed, retrying in 10 seconds")
        (fs/delete-tree (fs/path dir (fs/file-name url)))
        (Thread/sleep 10000)
        (recur (inc attempt))))))

(defn replicant-test []
  (let [dir "libtests"]
    (fs/delete-tree dir)
    (fs/create-dir dir)
    (clone-with-retries dir "https://codeberg.org/cjohansen/replicant")
    (let [dir (fs/path dir "replicant")
          shell (partial p/shell {:dir dir})
          squint-local (fs/path dir "node_modules/squint-cljs")]
      (fs/create-dirs dir)
      (shell "npm install")
      (fs/delete-tree squint-local)
      (fs/create-dirs squint-local)
      (run! #(fs/copy % squint-local) (fs/glob "." "*.{js,json}"))
      (fs/copy-tree "lib" (fs/path squint-local "lib"))
      (fs/copy-tree "src" (fs/path squint-local "src"))
      (shell "npm run test")
      (println "replicant tests successful!"))))

(defn babashka-cli-test []
  (let [dir "libtests"]
    (fs/delete-tree dir)
    (fs/create-dir dir)
    (shell {:dir dir} "git clone https://github.com/babashka/cli")
    (let [dir (fs/path dir "cli")
          shell (partial p/shell {:dir dir})
          squint-local (fs/path dir "node_modules/squint-cljs")]
      (fs/create-dirs dir)
      (shell "npm install")
      (fs/delete-tree squint-local)
      (fs/create-dirs squint-local)
      (run! #(fs/copy % squint-local) (fs/glob "." "*.{js,json}"))
      (fs/copy-tree "lib" (fs/path squint-local "lib"))
      (fs/copy-tree "src" (fs/path squint-local "src"))
      (shell "node_modules/.bin/squint" "compile")
      (shell "node" ".squint-out/babashka/run_tests.mjs")
      (println "babashka.cli tests successful!"))))

(defn reagami-test []
  (let [dir "libtests"]
    (fs/delete-tree dir)
    (fs/create-dir dir)
    (shell {:dir dir} "git clone https://github.com/borkdude/reagami")
    (let [dir (fs/path dir "reagami")
          shell (partial p/shell {:dir dir})
          squint-local (fs/path dir "node_modules/squint-cljs")]
      (fs/create-dirs dir)
      (shell "npm install --legacy-peer-deps")
      (fs/delete-tree squint-local)
      (fs/create-dirs squint-local)
      (run! #(fs/copy % squint-local) (fs/glob "." "*.{js,json}"))
      (fs/copy-tree "lib" (fs/path squint-local "lib"))
      (fs/copy-tree "src" (fs/path squint-local "src"))
      (shell "node_modules/.bin/squint" "compile")
      (shell "node" "lib/run_tests.mjs")
      (println "reagami tests successful!"))))

(defn libtests []
  #_(build-squint-npm-package)
  (eucalypt-test)
  (clojure-mode-test)
  (replicant-test)
  (reagami-test)
  (babashka-cli-test))

(defn- baseline-package
  "Npm-packs squint-cljs@version (default: latest published) into .work and
  returns the unpacked package dir."
  [version]
  (let [version (or version
                    (str/trim (:out (shell {:out :string} "npm view squint-cljs version"))))
        dir (fs/path ".work" (str "baseline-" version))]
    (when-not (fs/exists? dir)
      (fs/create-dirs ".work")
      (shell {:dir ".work"} "npm" "pack" (str "squint-cljs@" version))
      (shell {:dir ".work"} "tar" "xzf" (str "squint-cljs-" version ".tgz"))
      (fs/move (fs/path ".work" "package") dir))
    dir))

(defn- install-squint
  "Replaces node_modules/squint-cljs in dir with the squint package at
  squint-dir, mirroring reagami-test."
  [dir squint-dir]
  (let [target (fs/path dir "node_modules/squint-cljs")]
    (fs/delete-tree target)
    (fs/create-dirs target)
    (run! #(fs/copy % target) (fs/glob squint-dir "*.{js,json}"))
    (fs/copy-tree (fs/path squint-dir "lib") (fs/path target "lib"))
    (fs/copy-tree (fs/path squint-dir "src") (fs/path target "src"))))

(defn- reagami-bundle-size
  "Compiles the reagami checkout in dir with the squint package at squint-dir,
  bundles a minimal app with reagami's own esbuild and returns gzip bytes.
  Uses reagami's esbuild on purpose: this repo's devDep is newer and shakes
  unannotated Symbols, hiding what consumers on older bundlers see."
  [dir squint-dir]
  (install-squint dir squint-dir)
  (shell {:dir dir} "node_modules/.bin/squint" "compile")
  (spit (str (fs/path dir "size_entry.mjs"))
        "import { render } from './reagami.mjs';\nrender(document.body, ['div', 'hello']);\n")
  (shell {:dir dir} "node_modules/.bin/esbuild" "size_entry.mjs"
         "--bundle" "--minify" "--format=iife" "--outfile=size_bundle.js" "--log-level=error")
  (-> (shell {:dir dir :out :string}
             "bash" "-c" "gzip -9 -c size_bundle.js | wc -c")
      :out str/trim parse-long))

(defn size-check
  "Compiles and bundles reagami against a released squint baseline (default:
  the latest published) and against this checkout, and compares gzipped bundle
  size. Fails when the current bundle exceeds baseline * threshold. Options:
  --baseline <npm version>, --threshold X."
  [{:keys [baseline threshold]
    :or {threshold 1.02}}]
  (let [squint-baseline (baseline-package baseline)
        reagami (fs/path ".work" "size-reagami")]
    (when-not (fs/exists? reagami)
      (shell "git" "clone" "--depth" "1" "https://github.com/borkdude/reagami" (str reagami)))
    (shell {:dir reagami} "npm" "install" "--legacy-peer-deps")
    (let [before (reagami-bundle-size reagami squint-baseline)
          after (reagami-bundle-size reagami ".")
          ratio (double (/ after before))]
      (println "reagami bundle gzip bytes:" before "->" after
               (format "(ratio %.3f, threshold %s)" ratio threshold))
      (when (> ratio threshold)
        (println "SIZE REGRESSION: bundle grew beyond the threshold")
        (System/exit 1)))))
