(ns runtime
  "Code that imports the runtime modules besides core, string, set, walk and math."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]))

(defmulti area :shape)

(derive ::square ::shape)

(parents ::square)

(defn page [] #html [:div "hello"])

(deftest adds (is (= 2 (+ 1 1))))

(defn parse [^string s] (edn/read-string s))
