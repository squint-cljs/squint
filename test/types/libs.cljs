(ns libs
  "clojure.string and clojure.set."
  (:require ["./expect.js" :as e]
            [clojure.string :as str]
            ["squint-cljs/string.js" :as root-str]
            [clojure.set :as set])
  (:require-types ["squint-cljs/core.js" :as core]))

(defn strings [^string s ^"string | null" maybe]
  (e/same ^string (e/type) (root-str/join [1 2]))
  ;; a regex with groups passes [match g1 ...] to a replacement fn
  (str/replace s #"(\d)" (fn [m] (e/same ^"any" (e/type) m) ""))
  ;; a string match also passes the offset
  (str/replace s "b" (fn [m ^number i] (str m i)))
  (js* "// @ts-expect-error: upper-case takes a string")
  (str/upper-case maybe))

(defn sets [^"Set<number>" a ^"Set<string>" b ^"{a: number, b: string}" m]
  (e/same ^"Set<number | string>" (e/type) (set/union a b))
  ;; union returns the larger set, the first on a tie, so (union nil #{}) is nil as in ClojureScript
  (e/same ^"Set<number>" (e/type) (set/union a nil))
  (e/same ^"Set<number> | null" (e/type) (set/union nil a))
  ;; a sorted set stays sorted
  (e/same ^"core.SortedSet<number>" (e/type) (set/union (sorted-set 1) (sorted-set 2)))
  (e/same ^"{x: number, b: string}" (e/type) (set/rename-keys m {:a :x})))
