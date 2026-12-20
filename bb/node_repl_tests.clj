(ns node-repl-tests
  (:require
   [babashka.fs :as fs]
   [babashka.process :as p :refer [process]]
   [clojure.string :as str]
   [clojure.test :as t :refer [deftest is]]))

(defn repl-process
  [input dir opts]
  (process (into ["node" (str (fs/absolutize "node_cli.js")) "repl"] (:cmd opts))
           (merge {:dir (or dir ".")
                   :out :string
                   :in input
                   :err :inherit}
                  opts)))

(defn repl
  ([input] (repl input nil))
  ([input dir] (repl input dir nil))
  ([input dir opts]
   (-> (repl-process input dir opts)
       p/check)))

(deftest repl-test
  (is (str/includes? (:out (repl "1")) "1\n"))
  (is (str/includes? (:out (repl "\"foo\"")) "foo"))
  (is (str/includes? (:out (repl ":foo")) "foo"))
  (is (str/includes? (str/trim (:out (repl "[1 2 3]"))) "[1 2 3]"))
  (is (str/includes? (:out (repl "(+ 1 2 3)")) "6\n"))
  (is (str/includes? (:out (repl "(ns foo-bar (:require [\"fs\" :as fs])) (fs/existsSync \".\")")) "true"))
  (is (str/includes? (:out (repl "(defn foo [x] x) (foo 1)")) "1"))
  (is (str/includes? (:out (repl "\"foo\"")) "foo"))
  (is (str/includes? (:out (repl "(ns foo (:require [\"playwright$default\" :as pw])) (let [chrome pw/chromium] (when (some? chrome) :success))")) "success"))
  (is (str/includes? (:out (repl "(require '[\"playwright$default\" :as pw]) (let [chrome pw/chromium] (when (some? chrome) :success))")) "success"))
  (is (str/includes? (:out (repl "(loop [] 1)")) "1"))
  (is (str/includes? (:out (repl "(defn ^:async foo [] (let [x (await (js/Promise.resolve 10))] (str \"the-answer\"(inc x)))) (foo)")) "the-answer11"))
  (is (str/includes? (:out (repl "(defclass Foo (constructor [_]) Object (toString [_] \"3\")) (str (new Foo))")) "3")))

(deftest use-alias-as-object-test
  (is (str/includes? (:out (repl "(ns foo (:require [\"node:util\" :as util])) ((.-inspect util) {:a 1})")) "{ a: 1 }")))

(deftest refer-test
  (is (str/includes? (:out (repl "(ns foo (:require [\"fs\" :refer [existsSync]])) (existsSync \"README.md\")")) "true")))

(deftest repl-api-test
  (let [out (:out (p/shell {:out :string} "node test-resources/js_api.mjs"))]
    (is (= ["1" "1" "6"]  (str/split-lines out)))))

(deftest eval-syntax-error-test
  ;; a form compiling to unparseable JS must not take down the REPL process
  (let [out (:out (repl "js/import.meta.url\n(str \"still\" \"-alive\")"))]
    (is (str/includes? out "SyntaxError"))
    (is (str/includes? out "still-alive"))))

(deftest eval-error-message-test
  (let [out (:out (repl "(foo-bar 1)\n(throw {:a 1})"))]
    (is (str/includes? out "ReferenceError: foo_bar is not defined"))
    (is (str/includes? out "{:a 1}"))))

(deftest repl-namespace-global-test
  (is (str/includes? (:out (repl "(ns foo.bar) (def x 1) (ns other.ns) (= 1 foo.bar/x)")) "true")))

(defn run-tests [_]
  (let [{:keys [fail error]}
        (t/run-tests 'node-repl-tests)]
    (when (pos? (+ fail error))
      (throw (ex-info "Tests failed" {:babashka/exit 1})))))
