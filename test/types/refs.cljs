(ns refs
  "Atoms and delays."
  (:require ["./expect.js" :as e])
  (:require-types ["squint-cljs/core.js" :as core]
                  ["./types.js" :as t]))

(defn counter []
  (let [a (atom 0)]
    (swap! a + 10)
    (e/same ^number (e/type) @a)
    (js* "// @ts-expect-error: the atom holds a number")
    (reset! a "five")))

(defn store [^"core.Atom<t.State>" state]
  (swap! state update :count inc)
  (e/same ^t/State (e/type) @state))

;; an empty literal can grow
(defn empty-atom []
  (let [coll (atom [])]
    (swap! coll conj 1)
    (e/same ^"any[]" (e/type) @coll)))

;; a key added later to a map in an atom reads as unknown
(defn open-atom []
  (let [state (atom {:count 0})]
    (swap! state assoc :added 5)
    (e/same ^number (e/type) (get @state :count))
    (e/same ^"unknown" (e/type) (get @state :added))))

(defn delays []
  (e/same ^string (e/type) @(delay "computed")))
