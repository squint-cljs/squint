(ns untyped.libs
  "Untyped code using clojure.string, clojure.set, clojure.walk and
  clojure.math, whose compiled output type-checks against the declarations."
  (:require [clojure.string :as str]
            [clojure.set :as set]
            [clojure.walk :as walk]
            [clojure.math :as math]))

(defn slug [s]
  (-> s str/trim str/lower-case (str/replace #"\s+" "-")))

(defn tags [a b]
  {:all (set/union a b)
   :only-a (set/difference a b)})

(defn keywordized [m] (walk/keywordize-keys m))

(defn hyp [a b] (math/sqrt (+ (math/pow a 2) (math/pow b 2))))
