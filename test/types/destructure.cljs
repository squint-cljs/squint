(ns destructure
  "Destructuring of typed parameters."
  (:require ["./expect.js" :as e])
  (:require-types ["./types.js" :as t]))

(defn greet [^t/Profile {:keys [name nick] :or {nick "anon"} :as m}]
  (e/same ^t/Profile (e/type) m)
  (e/same ^string (e/type) name)
  (e/same ^string (e/type) nick))

;; keyword arguments destructure as a map of unknown shape
(defn kw-args [& ^"unknown[]" {:keys [verbose] :as opts}]
  (e/same ^"{[k: string]: any} | null" (e/type) opts))

(defn pair [^"[number, string]" [a b]]
  (e/same ^number (e/type) a)
  (e/same ^string (e/type) b))

;; an array's elements are not nilable, as in TypeScript's const [x, y] = point
(defn point [^"number[]" [x y]]
  (e/same ^number (e/type) x))
