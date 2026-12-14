(ns jsdoc
  "Checks that tsc reads a JSDoc comment at each position squint emits one
  under :jsdoc. A value whose type tsc would infer comes from js/JSON.parse,
  which returns any, so each check depends on its comment."
  (:require-types ["./types.js" :as t]))

(defn ^number parse [^string s] (js/JSON.parse s))

(defn ^{:template [T]} ident [^T x] x)

(defn multi
  ([^number a] a)
  ([^number a ^number b] (+ a b)))

;; the facade of a variadic fn type-checks under strict
(defn sum [^number x & ^"number[]" xs] x)

(defn functions []
  (js* "// @ts-expect-error: parse takes a string")
  (parse 1)
  (js* "// @ts-expect-error: parse returns a number")
  (.toUpperCase (parse "1"))
  (js* "// @ts-expect-error: ident returns its argument's type")
  (.toUpperCase (ident 1))
  (js* "// @ts-expect-error: multi takes one or two arguments")
  (multi 1 2 3))

(def ^:dynamic ^number *depth* (js/JSON.parse "0"))

(defn vars []
  (js* "// @ts-expect-error: *depth* is a number")
  (set! *depth* "a"))

(defclass Counter
  (field ^string label)
  Object
  (^number size [this] (js/JSON.parse label)))

(defn classes []
  (let [c (Counter.)]
    (js* "// @ts-expect-error: label is a string")
    (.toFixed (.-label c))
    (js* "// @ts-expect-error: size returns a number")
    (.toUpperCase (.size c))))

(defn imports [^t/Person p]
  (js* "// @ts-expect-error: a Person's name is a string")
  (.toFixed (.-name p)))

;; the code squint generates for protocols and types type-checks under strict
(defprotocol IShape
  (area [^any this]))

(deftype Square [^number side]
  IShape
  (area [^any this] (* side side)))

(defrecord Circle [^number r]
  IShape
  (area [^any this] (* 3 r r)))

(extend-type nil
  IShape
  (area [^any this] 0))

(defprotocol ILength
  (len [^string this]))

(extend-type string
  ILength
  (len [^string this] (.-length this)))

(defn ^number protocols [^number n]
  (+ (area (Square. n)) (area (->Circle n)) (area (reify IShape (area [^any this] n))) (area nil) (len "a")))
