(ns seqs
  "Sequence functions over typed collections."
  (:require ["./expect.js" :as e])
  (:require-types ["squint-cljs/core.js" :as core]
                  ["./types.js" :as t]))

(defn mapping [^"number[]" xs ^"t.Person[]" people]
  (e/same ^"core.LazySeq<number>" (e/type) (map inc xs))
  (e/same ^"string[]" (e/type) (mapv :name people))
  (e/same ^"core.LazySeq<[number, t.Person]>" (e/type) (map vector xs people))
  (js* "// @ts-expect-error: the elements are numbers")
  (map name xs))

(defn filtering [^"(number | null)[]" xs ^"number[]" ns]
  (e/same ^"core.LazySeq<number>" (e/type) (filter some? xs))
  ;; keep drops nil and keeps false
  (e/same ^"core.LazySeq<boolean>" (e/type) (keep (fn [x] (when (pos? x) (odd? x))) ns)))

(defn reducing [^"number[]" xs]
  (e/same ^number (e/type) (reduce + 0 xs))
  ;; an empty literal accumulator can grow
  (e/same ^"any[]" (e/type) (reduce (fn [acc x] (conj acc x)) [] xs))
  (js* "// @ts-expect-error: the accumulator is a number, not a string")
  (reduce (fn [acc x] (str acc x)) 0 xs))

(defn firsts [^"number[]" xs ^"[string, boolean]" pair]
  (e/same ^number (e/type) (first xs))
  (e/same ^boolean (e/type) (second pair))
  (e/same ^"number[] | null" (e/type) (next xs))
  ;; an index read omits nil, like TypeScript's indexed access
  (e/same ^number (e/type) (get xs 0)))

(defn building [^"number[]" xs ^"string[]" ys]
  (e/same ^"(string | number)[]" (e/type) (into xs ys))
  (e/same ^"core.List<number>" (e/type) (conj nil 1))
  ;; a boolean comparator sorts like a number-returning one
  (e/same ^"number[]" (e/type) (sort > xs))
  (js* "// @ts-expect-error: rseq reverses only vectors and sorted collections")
  (rseq (list 1 2)))

;; sorted collections keep their kind
(defn sorted-kinds [^"core.SortedSet<number>" ss ^"core.SortedMap<string, number>" sm]
  (e/same ^"core.SortedSet<number>" (e/type) (conj ss 4))
  (e/same ^"core.SortedSet<number>" (e/type) (empty ss))
  (e/same ^"core.SortedMap<string, number>" (e/type) (merge sm {:b 2})))

(defn transducers [^"number[]" xs]
  (e/same ^"number[]" (e/type) (into [] (comp (map inc) (filter even?)) xs))
  (e/same ^"number[]" (e/type) (into nil (map inc) xs))
  (e/same ^number (e/type) (transduce (map inc) + 0 xs)))

(defn iteration [^"number[]" xs ^"any" ys]
  (doseq [x xs]
    (e/same ^number (e/type) x))
  ;; nested calls keep their element types, also on untyped input
  (e/same ^number (e/type) (->> ys (map inc) (filter even?) (reduce +))))
