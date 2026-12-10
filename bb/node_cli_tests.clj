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

(deftest check-maps-tsc-diagnostics-to-source-test
  (spit-src "src/app.cljs"
            (str "(ns app)\n"
                 "(js* \"/** @param {number} x */\")\n"
                 "(defn inc2 [x]\n  (+ x 2))\n"
                 "(inc2 \"foo\")\n"
                 "(js* \"/** @returns {number} */\")\n"
                 "(defn label []\n  \"s\")\n"))
  ;; JS without a source map: its diagnostics pass through unchanged, with a hint on stderr
  (spit-src "out/plain.mjs" "/** @type {number} */\nexport const n = \"s\";\n")
  (spit-src "tsconfig.json"
            (json/generate-string {:compilerOptions {:allowJs true :checkJs true :noEmit true
                                                     :module "nodenext" :target "es2022"}
                                   :include ["out/**/*.mjs"]}))
  ;; without the squint-cljs import tsc would also check this checkout's core.js
  (is (zero? (:exit (squint "compile" "--source-map" "--elide-imports" "--output-dir" "out" "src/app.cljs"))))
  (let [{:keys [exit out err]} (squint "check")]
    (t/testing "exits with tsc's exit code"
      (is (= 2 exit)))
    (t/testing "a diagnostic in compiled JS names the .cljs line of the form"
      (is (str/includes? out (str "src/app.cljs:5:1 - error TS2345: Argument of type 'string'"
                                  " is not assignable to parameter of type 'number'."))))
    (t/testing "an error about a returned literal names the line of its defn"
      (is (str/includes? out "src/app.cljs:7:1 - error TS2322: Type 'string' is not assignable to type 'number'.")))
    (t/testing "a diagnostic in a file without a source map is unchanged, with a hint on stderr"
      (is (re-find #"(?m)^out/plain\.mjs\(2,14\): error TS2322: " out))
      (is (not (str/blank? err)))))
  (t/testing "--project and arguments after -- go to tsc"
    (let [{:keys [exit out]} (squint "check" "--project" "tsconfig.json" "--" "--checkJs" "false")]
      (is (zero? exit))
      (is (str/blank? out)))))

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

(defn run-tests [_]
  (let [{:keys [fail error]}
        (t/run-tests 'node-cli-tests)]
    (when (pos? (+ fail error))
      (throw (ex-info "Tests failed" {:babashka/exit 1})))))
