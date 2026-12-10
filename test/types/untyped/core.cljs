(ns untyped.core
  "Untyped code using clojure.core, whose compiled output type-checks against
  the declarations.")

(defn describe [{:keys [name age] :or {age 0} :as person}]
  (str name " (" age ") " (count (:tags person))))

(defn kw-args [x & {:keys [verbose]}]
  (when verbose (println x))
  x)

(defn first-two [[a b & more]]
  [a b (count more)])

(defn index-by [f coll]
  (reduce (fn [acc x] (assoc acc (f x) x)) {} coll))

(defn grow [m]
  (-> m
      (assoc :seen true)
      (update :count (fnil inc 0))
      (update-in [:stats :hits] (fnil + 0) 1)
      (dissoc :tmp)
      (merge {:done false})))

(def state (atom {:count 0 :items []}))

(defn add-item! [item]
  (swap! state update :items conj item)
  (:count @state))

(defn evens [xs]
  (->> xs (filter even?) (map inc) (into [])))
