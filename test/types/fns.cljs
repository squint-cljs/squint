(ns fns
  "Higher-order functions."
  (:require ["./expect.js" :as e])
  (:require-types ["squint-cljs/core.js" :as core]))

(defn composing [^"number[]" xs]
  (e/same ^"(n: number) => number" (e/type) (comp inc inc))
  (e/same ^"(...rest: number[]) => number" (e/type) (partial + 1))
  (e/same ^number (e/type) (apply + xs))
  (e/same ^"(n: number) => [number, string]" (e/type) (juxt inc str))
  (e/same ^"(a0: number | null | undefined) => number" (e/type) (fnil inc 0))
  (js* "// @ts-expect-error: inc takes a number")
  ((comp inc inc) "a"))

;; a set is a function of its elements
(defn set-fn [^"number[]" xs]
  (e/same ^"core.LazySeq<number>" (e/type) (filter #{1 2} xs)))
