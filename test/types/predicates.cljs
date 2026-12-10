(ns predicates
  "Truthiness and type predicates narrow their argument."
  (:require ["./expect.js" :as e]))

(defn describe [^"string | number | null" x]
  (cond (nil? x) "nil"
        (string? x) (.toUpperCase x)
        :else (.toFixed x 2)))

;; "" is truthy, so only false and nil reach the else branch
(defn or-default [^"string | false | null" s]
  (if s
    (.toUpperCase s)
    (e/same ^"false | null" (e/type) s)))
