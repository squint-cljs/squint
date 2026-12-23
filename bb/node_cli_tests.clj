(ns node-cli-tests
  "Sanity checks on cli error processing and squint.edn default handling"
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p]
   [cheshire.core :as json]
   [clojure.test :as t :refer [deftest is]]
   [clojure.string :as str]))

(def test-dir ".work/cli-test")

(t/use-fixtures :each (fn [f]
                        (when (fs/exists? test-dir)
                          (fs/delete-tree test-dir))
                        (fs/create-dirs test-dir)
                        (f)))

(defn squint-edn [cfg]
  (spit (fs/file test-dir "squint.edn") (pr-str cfg)))

(defn squint
  [& args]
  (apply p/shell {:continue true
                  :dir test-dir
                  :out :string
                  :err :string} ;; errors go to stderr (babashka.cli standard)
         (into ["node" "../../node_cli.js"] args)))

(deftest cmd-with-no-args-test
  (let [{:keys [exit err]} (squint "repl" "foo")]
    (is (= 1 exit))
    (is (str/includes? err "Error: Must specify no args, found: foo"))))

(deftest cmd-with-one-arg-test
  (let [{:keys [exit err]} (squint "run")]
    (is (= 1 exit))
    (is (str/includes? err "Error: Must specify a single <file>")))

  (let [{:keys [exit err]} (squint "run" "too" "many" "args")]
    (is (= 1 exit))
    (is (str/includes? err "Error: Must specify a single <file>, found: too many args"))))

(deftest unrecognized-opt-test
  (let [{:keys [exit err]} (squint "compile" "--wtf")]
    (is (= 1 exit))
    (is (str/includes? err "Unknown option: --wtf")))
  (let [{:keys [exit err]} (squint "compile" "-wtf")]
    (is (= 1 exit))
    (is (str/includes? err "Unknown option: -w"))))

(deftest opt-with-no-value-test
  (let [{:keys [exit err]} (squint "compile" "--paths")]
    (is (= 1 exit))
    (is (str/includes? err "Missing value for option --paths"))))

(deftest compile-is-assumed-when-not-specified-test
  ;; help alone brings up all cmds help
  (let [{:keys [exit out]} (squint "--help")]
    (is (= 0 exit))
    (is (str/includes? out "Usage: squint [options] <command>")))
  ;; if anything else not matching another cmd is specified, assume compile
  (let [{:keys [exit out]} (squint "some-file" "--help")]
    (is (= 0 exit))
    (is (str/includes? out "Usage: squint compile"))))

(deftest eval-test
  ;; -e is our only command-less command, so deserves sanity tests
  (let [{:keys [exit out]} (squint "-e" "(+ 1 2 3)" "--repl")]
    (is (= 0 exit))
    (is (= "6" (str/trim out))))
  (let [{:keys [exit out]} (squint "-e" "--help")]
    (is (= 0 exit))
    (is (str/includes? out "Usage: squint eval")))
  (let [{:keys [exit err]} (squint "-e")]
    (is (= 1 exit))
    (is (str/includes? err "Missing value for option -e"))))

(deftest no-files-processed-test
  (let [{:keys [exit out err]} (squint "compile" "wontfind")]
    (is (= 1 exit))
    (is (str/includes? err "Error: Compile processed no files"))
    (is (re-find #"Compiled sources: 0" out))
    (is (not (re-find #"Copied resources:" out))))
  (let [{:keys [exit out err]} (squint "compile" "wontfind" "--copy-resources" :foo)]
    (is (= 1 exit))
    (is (str/includes? err "Error: Compile processed no files"))
    (is (re-find #"Compiled sources: 0" out))
    (is (re-find #"Copied resources: 0" out))))

(deftest squint-edn-only-test
  (fs/copy-tree "test-project" test-dir)
  (fs/delete-tree (fs/file test-dir "lib"))
  (squint-edn {:paths ["src" "src-other"
                       "resources"]
               :output-dir "lib"
               :copy-resources #{"foo\\.json"  "test\\.json" :css}})
  (let [{:keys [exit out]} (squint "compile")]
    (is (= 0 exit))
    (doseq [s ["Compiled sources: 14"
               "Copied resources: 3"]]
      (is (str/includes? out s)))
    (doseq [f ["lib/foo.json"
               "lib/baz.css"
               "lib/main.mjs"]]
      (is (fs/exists? (str (fs/file test-dir f)))))
    (is (not (fs/exists? (str (fs/file test-dir "lib/bar.json")))))))

(deftest squint-edn-with-some-command-line-overrides-test
  (fs/copy-tree "test-project" test-dir)
  (fs/delete-tree (fs/file test-dir "lib"))
  (squint-edn {:paths ["src" "src-other"
                       "resources"]
               :output-dir "lib"
               :copy-resources #{"foo\\.json" "test\\.json" :css}})
  (let [{:keys [exit out]} (squint "compile"
                                   "--paths" "src" "--paths" "resources"
                                   "--output-dir" "other-lib")]
    (is (= 0 exit))
    (doseq [s ["Compiled sources: 13"
               "Copied resources: 3"]]
      (is (str/includes? out s)))
    (doseq [f ["other-lib/foo.json"
               "other-lib/baz.css"
               "other-lib/main.mjs"]]
      (is (fs/exists? (str (fs/file test-dir f)))))
    (is (not (fs/exists? (str (fs/file test-dir "other-lib/bar.json")))))))

(deftest squint-edn-with-all-command-line-overrides-test
  (fs/copy-tree "test-project" test-dir)
  (fs/delete-tree (fs/file test-dir "lib"))
  (squint-edn {:paths ["src" "src-other"
                       "resources"]
               :output-dir "lib"
               :copy-resources #{"foo\\.json" "test\\.json" :css}})
  (let [{:keys [exit out]} (squint "compile"
                                   "--paths" "src" "--paths" "resources"
                                   "--output-dir" "other-lib"
                                   "--copy-resources" "bar\\.json" "--copy-resources" ":css"
                                   "--extension" ".js")]
    (is (= 0 exit))
    (doseq [s ["Compiled sources: 13"
               "Copied resources: 2"]]
      (is (str/includes? out s)))
    (doseq [f ["other-lib/bar.json"
               "other-lib/baz.css"
               "other-lib/main.js"]]
      (is (fs/exists? (str (fs/file test-dir f)))))
    (is (not (fs/exists? (str (fs/file test-dir "other-lib/foo.json")))))))

(deftest compile-error-reports-location-test
  (fs/create-dirs (fs/file test-dir "src"))
  (spit (fs/file test-dir "src/bad.cljs") "(ns bad)\n(defn f [)\n")
  (let [{:keys [exit err]} (squint "compile" "src/bad.cljs")]
    (is (= 1 exit))
    (is (re-find #"Error while compiling .*bad\.cljs:2:\d+" err))
    (is (str/includes? err "Unmatched delimiter"))
    ;; friendly line only, no raw ExceptionInfo or node stack dump
    (is (not (str/includes? err "ExceptionInfo")))
    (is (not (str/includes? err "cljs-runtime")))))

(deftest compile-error-reports-transitive-macro-location-test
  (fs/create-dirs (fs/file test-dir "src"))
  (spit (fs/file test-dir "src/badmac.cljc")
        "(ns badmac)\n(defmacro m [x] (list 'inc x))\n(defn boom [ )\n")
  (spit (fs/file test-dir "src/main.cljs")
        "(ns main (:require [badmac :refer [m]]))\n(m 1)\n")
  (let [{:keys [exit err]} (squint "compile" "src/main.cljs")]
    (is (= 1 exit))
    ;; the failure is inside the transitively loaded macro ns, not the compiled file
    (is (re-find #"Error while compiling .*main\.cljs \(loading .*badmac\.cljc:3:\d+\)" err))
    (is (str/includes? err "Unmatched delimiter"))))

(def ^:private base64-chars
  "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/")

(defn- decode-vlq [s]
  (loop [cs (seq s) shift 0 acc 0 out []]
    (if-let [c (first cs)]
      (let [d (str/index-of base64-chars c)
            acc (+ acc (bit-shift-left (bit-and d 31) shift))]
        (if (pos? (bit-and d 32))
          (recur (rest cs) (+ shift 5) acc out)
          (recur (rest cs) 0 0 (conj out (if (odd? acc) (- (quot acc 2)) (quot acc 2))))))
      out)))

(defn- decode-mappings [mappings]
  (let [state (volatile! [0 0 0])]
    (vec (mapcat (fn [gl line]
                   (let [gc (volatile! 0)]
                     (for [seg (remove str/blank? (str/split line #","))
                           :let [[dgc _ dsl dsc] (decode-vlq seg)
                                 [_ sl sc] @state]]
                       (do (vswap! gc + dgc)
                           (vreset! state [0 (+ sl dsl) (+ sc dsc)])
                           [gl @gc (+ sl dsl) (+ sc dsc)]))))
                 (range) (str/split mappings #";" -1)))))

(defn- gen-pos [js s]
  (when-let [i (str/index-of js s)]
    (let [before (subs js 0 i)]
      [(count (filter #{\newline} before))
       (- i (inc (or (str/last-index-of before "\n") -1)))])))

(deftest compile-source-map-test
  (fs/create-dirs (fs/file test-dir "src"))
  (spit (fs/file test-dir "src/app.cljs") "(ns app)\n(defn f [x]\n  (g x))\n")
  (let [{:keys [exit]} (squint "compile" "--source-map" "--output-dir" "out" "src/app.cljs")
        js-file (fs/file test-dir "out/src/app.mjs")
        js (slurp js-file)
        sm (json/parse-string (slurp (str js-file ".map")))]
    (is (zero? exit))
    (t/testing "the JS ends with a sourceMappingURL comment"
      (is (str/ends-with? js "\n//# sourceMappingURL=app.mjs.map\n")))
    (t/testing "sources is relative to the JS file"
      (is (= ["../../src/app.cljs"] (get sm "sources"))))
    (t/testing "the call (g x) maps to line 3, column 3"
      (is (some #{(conj (gen-pos js "g(x)") 2 2)} (decode-mappings (get sm "mappings"))))))
  (t/testing "a compile without --source-map removes the old map"
    (squint "compile" "--output-dir" "out" "src/app.cljs")
    (is (not (fs/exists? (fs/file test-dir "out/src/app.mjs.map"))))
    (is (not (str/includes? (slurp (fs/file test-dir "out/src/app.mjs")) "sourceMappingURL")))))

(defn- spit-src [f s]
  (let [f (fs/file test-dir f)]
    (fs/create-dirs (fs/parent f))
    (spit f s)))

(def vite-plugin-script
  "Drives the vite plugin's startup, build and watcher without vite."
  "import { appendFileSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import squint from '../../vite.js';
const command = process.argv[2];
const plugin = squint({ nreplPort: 0 });
plugin.configResolved({ root: process.cwd(), command, build: {} });
if (command === 'build') {
  await plugin.buildStart();
} else {
  const on = {};
  await plugin.configureServer({
    watcher: { add() {}, on: (event, f) => (on[event] = f) },
    middlewares: { use() {} },
    ws: { on() {}, send() {} },
  });
  appendFileSync('src/plain.js', '// changed\\n');
  await on.change('src/plain.js');
  const out = resolve('out/plain.js');
  const served = plugin.transform(readFileSync(out, 'utf8'), out);
  console.log('transformed:', served !== undefined);
}
process.exit(0);
")

(deftest vite-plugin-copy-resources-test
  (doseq [[command paths] [["build" ["src"]] ["serve" ["src"]] ["build" ["."]]]]
    (fs/delete-tree test-dir)
    (fs/create-dirs test-dir)
    (squint-edn {:paths paths :output-dir "out" :extension "js"
                 :copy-resources [:js "\\.txt$"]})
    (spit-src "src/app.cljs" "(ns app)\n(prn 1)")
    (spit-src "src/plain.js" "export const x = 1;\n")
    (spit-src "src/notes.txt" "notes")
    (spit-src "src/data.json" "{}")
    (spit-src "vite_plugin.mjs" vite-plugin-script)
    ;; a second run must not copy the output dir into itself
    (dotimes [_ 2]
      (let [{:keys [exit out err]} (p/shell {:continue true :dir test-dir
                                             :out :string :err :string}
                                            "node" "vite_plugin.mjs" command)
            out-dir (if (= ["."] paths) "out/src" "out")
            exists? #(fs/exists? (fs/file test-dir %))]
        (is (zero? exit) (str out err))
        (is (exists? (str out-dir "/app.js")))
        (is (exists? (str out-dir "/plain.js")))
        (is (exists? (str out-dir "/notes.txt")))
        (is (not (exists? (str out-dir "/data.json"))))
        (is (not (exists? "out/out")))
        (when (= "serve" command)
          (is (str/includes? (slurp (fs/file test-dir "out/plain.js")) "// changed"))
          (is (str/includes? out "transformed: false") out))))))

(deftest data-readers-unqualified-var-test
  (squint-edn {:paths ["src"]})
  (spit-src "src/data_readers.cljc" "{my/tag reader}")
  (spit-src "src/app.cljs" "(ns app)\n(prn #my/tag 1)")
  (let [{:keys [exit out err]} (squint "compile")]
    (is (= 1 exit))
    (is (str/includes? (str out err) "Reader var for tag my/tag must be a qualified symbol"))))

(deftest data-readers-conflicting-tag-test
  (squint-edn {:paths ["src" "src2"]})
  (spit-src "src/data_readers.cljc" "{my/tag readers/a}")
  (spit-src "src2/data_readers.cljc" "{my/tag readers/b}")
  (spit-src "src/app.cljs" "(ns app)\n(prn #my/tag 1)")
  (let [{:keys [exit out err]} (squint "compile")]
    (is (= 1 exit))
    (is (str/includes? (str out err) "Conflicting data reader mapping for tag my/tag"))))

(deftest run-compiles-required-namespaces-test
  (squint-edn {:paths ["src"]})
  (spit-src "src/app/main.cljs" "(ns app.main (:require [app.util :as u]))\n(prn (u/f 1))")
  (spit-src "src/app/util.cljs" "(ns app.util (:require [app.helper :as h]))\n(defn f [x] (h/g x))")
  (spit-src "src/app/helper.cljs" "(ns app.helper)\n(defn g [x] (inc x))")
  (let [{:keys [exit out err]} (squint "run" "src/app/main.cljs")]
    (is (zero? exit) err)
    (is (= "2\n" out)))
  (spit-src "src/app/helper.cljs" "(ns app.helper)\n(defn g [x] (+ x 10))")
  (let [{:keys [exit out err]} (squint "run" "src/app/main.cljs")]
    (is (zero? exit) err)
    (is (= "11\n" out))))

(deftest run-skips-as-alias-namespaces-test
  (squint-edn {:paths ["src"]})
  (spit-src "src/app/main.cljs" "(ns app.main (:require [app.bad :as-alias bad]))\n(prn ::bad/x)")
  (spit-src "src/app/bad.cljs" "(ns app.bad)\n(defn f [)\n")
  (let [{:keys [exit out err]} (squint "run" "src/app/main.cljs")]
    (is (zero? exit) err)
    (is (= "\"app.bad/x\"\n" out))
    (is (not (fs/exists? (fs/file test-dir "app/bad.mjs"))))))

(deftest run-reports-compile-error-in-required-namespace-test
  (squint-edn {:paths ["src"]})
  (spit-src "src/app/main.cljs" "(ns app.main (:require [app.util :as u]))\n(prn (u/f 1))")
  (spit-src "src/app/util.cljs" "(ns app.util (:require [app.helper :as h]))\n(defn f [x] (h/g x))")
  (spit-src "src/app/helper.cljs" "(ns app.helper)\n(defn g [)\n")
  (let [{:keys [exit out err]} (squint "run" "src/app/main.cljs")]
    (is (= 1 exit))
    (is (re-find #"Error while compiling .*util\.cljs \(loading .*helper\.cljs:2:\d+\)" err))
    (is (= 1 (count (re-seq #"Error while compiling" err))))
    (is (= "" out))))

(defn run-tests [_]
  (let [{:keys [fail error]}
        (t/run-tests 'node-cli-tests)]
    (when (pos? (+ fail error))
      (throw (ex-info "Tests failed" {:babashka/exit 1})))))
