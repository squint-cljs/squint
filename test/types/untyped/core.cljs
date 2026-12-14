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

(defn extra [] (inc (:extra @state)))

(defn pick [] (select-keys {:a 1 :b 2} [:a :z]))

(defn pair [] (let [{:keys [a b]} {:a 1}] [a b]))

(defn head [] (inc (first [1 2 3])))

(defn second-item [] ((partial nth [:a :b :c]) 1))

(defn sort-tags [post] (update post :tags sort))

(defn port [] (inc (reduce get {:db {:port 5432}} [:db :port])))

(defn key-nums [m] (map inc (keys m)))
