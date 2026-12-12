(ns maps
  "Map functions on typed maps."
  (:require ["./expect.js" :as e])
  (:require-types ["squint-cljs/core.js" :as core]
                  ["./types.js" :as t]))

(defn lookups [^t/Profile m ^string k]
  (e/same ^string (e/type) (get m :name))
  (e/same ^string (e/type) (get m :nick "anon"))
  (e/same ^"string | undefined" (e/type) (get-in m [:address :city]))
  ;; a key held in a variable may be any key
  (e/same ^"string | number | {city: string, zip?: string} | undefined" (e/type) (get m k))
  (js* "// @ts-expect-error: Profile has no email")
  (req! m :email))

;; a lookup without a not-found keeps nil where a type is expected
(defn ^string returned-lookup [^t/Profile m]
  (js* "// @ts-expect-error: nick may be missing")
  (get m :nick))

(defn changes [^t/Profile m]
  (e/same ^t/Profile (e/type) (assoc m :age 41))
  (e/same ^"{name: string, age: number, nick?: string, address?: {city: string, zip?: string}, admin: boolean}" (e/type) (assoc m :admin true))
  (e/same ^"{name: string, age: number, address?: {city: string, zip?: string}}" (e/type) (dissoc m :nick))
  (e/same ^t/Profile (e/type) (update m :age inc))
  (e/same ^"{name: string, nick?: string}" (e/type) (select-keys m [:name :nick]))
  (js* "// @ts-expect-error: inc takes a number, name is a string")
  (update m :name inc)
  (js* "// @ts-expect-error: a set is not a map")
  (update-vals #{1 2} str))

;; a map that may be nil adds optional keys
(defn merging [^"{a: number} | null" a ^"{b: string} | undefined" b]
  (e/same ^"{a?: number, b?: string} | null" (e/type) (merge a b)))

;; assoc-in creates a missing level as a map, or as a js/Map under a js/Map root
(defn assoc-in-levels [^t/Profile m ^"Map<string, Map<string, number>>" jm]
  (e/same ^"{city: string} | {city: string, zip?: string}" (e/type) (.-address (assoc-in m [:address :city] "Oslo")))
  (e/same ^"{a: number}[]" (e/type) (assoc-in [] [0 :a] 1))
  (e/same ^"Map<string, Map<string, number> | Map<\"b\", number>>" (e/type) (assoc-in jm [:a :b] 1)))

(defn entries [^"{a: number}" m ^"Record<string, number>" scores]
  ;; a map seqs as [key value] entries
  (e/same ^"[string, number] | undefined" (e/type) (first m))
  ;; any key of an index signature may be missing
  (e/same ^"number | undefined" (e/type) (get scores :alice))
  ;; update-keys of a vector gives a js/Map
  (e/same ^"Map<string, number>" (e/type) (update-keys [1 2] str))
  ;; vals passed to map keeps its types
  (e/same ^"core.LazySeq<number[] | null>" (e/type) (map vals [{:a 1} {:a 2}]))
  (js* "// @ts-expect-error: a vector is not a map")
  (keys [1 2]))
