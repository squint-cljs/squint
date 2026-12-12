(ns squint.compiler-test
  (:require
   ["child_process" :as process]
   ["fs" :as fs]
   ["node:util" :as util]
   [clojure.string :as str]
   [clojure.test :as t :refer [async deftest is testing]]
   [clojure.walk :as walk]
   [promesa.core :as p]
   [squint.compiler :as squint]
   [squint.compiler.source-map :as sm]
   [squint.dce-test]
   [squint.destructure-test]
   [squint.edn-test]
   [squint.html-test]
   [squint.jsx-test]
   [squint.lazy-memory-test]
   [squint.math-test]
   [squint.multi-test]
   [squint.string-test]
   [squint.symbol-registry-test]
   [squint.walk-test]
   [squint.test-utils :refer [eq js! jss! jsv!]]))

(deftest return-test
  (is (str/includes? (jss! '(do (def x (do 1 2 nil))))
                     "return"))
  (is (str/includes? (jss! '(do (def x (do 1 2 "foo"))))
                     "return"))
  (is (str/includes? (jss! '(do (def x (do 1 2 :foo))))
                     "return"))
  (is (str/includes? (jss! "(do (def x (do 1 2 \"hello\")))")
                     "return"))
  (let [s (jss! "(do (def x (do 1 2 [1 2 3])) x)")]
    (is (eq #js [1 2 3] (js/eval s))))
  (let [s (jss! "(do (def x (do 1 2 {:x 1 :y 2})) x)")]
    (is (eq #js {:x 1 :y 2} (js/eval s))))
  (let [s (jss! "(do (def x (do 1 2 #js {:x 1 :y 2})) x)")]
    (is (eq (str #js {:x 1 :y 2}) (str (js/eval s))))))

(deftest pure-iife-test
  ;; multi-arity and variadic fns emit a `var f = (() => {...})()` IIFE; the
  ;; @__PURE__ annotation lets a bundler drop it when f is unused. See
  ;; squint.dce-test for the bundling check.
  (is (str/includes? (jss! '(defn foo [& xs] xs)) "/* @__PURE__ */"))
  (is (str/includes? (jss! '(defn foo ([a] a) ([a b] b))) "/* @__PURE__ */"))
  ;; single fixed-arity fns and plain lets are not IIFE-wrapped, no annotation
  (is (not (str/includes? (jss! '(defn foo [a] a)) "@__PURE__")))
  (is (not (str/includes? (jss! '(let [a 1] a)) "@__PURE__"))))

(deftest do-test
  (let [[v s] (js! '(do 1 2 3))]
    (is (= 3 v))
    (is (not (str/includes? s "function"))))
  (let [[v s] (js! '(do 1 2 3 (do 4 5 6)))]
    (is (= 6 v))
    (is (not (str/includes? s "function"))))
  (let [[v s] (js! '(do (def x (do 4 5 6))
                        x))]
    (is (= 6 v))
    (is (str/includes? s "() =>")))
  (let [[v s] (js! '(let [x (do 4 5 6)]
                      x))]
    (is (= 6 v))
    (is (str/includes? s "() => "))))

(deftest let-test
  (is (= 3 (jsv! '(let [x (do 1 2 3)] x))))
  (is (= 3 (jsv! '(let [x 1 x (+ x 2)] x))))
  (let [s (jss! '(let [x 1 x (let [x (+ x 1)]
                               x)] x))]
    (is (= 2 (js/eval s))))
  (is (= 7 (jsv! '(let [{:keys [a b]} {:a 1 :b (+ 1 2 3)}]
                    (+ a b)))))
  (is (= 8 (jsv!
            '(+ 1
                (let [{:keys [a b]} {:a 1 :b (+ 1 2 3)}]
                  (+ a b)))))))

(deftest let-interop-test
  (is (= "f" (jsv! '(let [x "foo"]
                      (.substring x 0 1)))))
  (is (= 3 (jsv! '(let [x "foo"]
                    (.-length x))))))

(deftest let-shadow-test
  (is (= 1 (jsv! '(let [name 1]
                    name))))
  (is (= 1 (jsv! '(let [name (fn [] 1)]
                    (name)))))
  (let [s (jss! '(let [name (fn [_] 1)]
                   (vec (map name [1 2 3]))))]
    (is (eq #js [1 1 1]
            (js/eval s))))
  (let [s (jss! '(let [name (fn [_] 1)
                       name (fn [_] 2)]
                   (vec (map name [1 2 3]))))]
    (is (eq #js [2 2 2]
            (js/eval s)))))

(deftest local-shadows-core-macro-test
  (testing "a `let` binding named `str` is called as a function"
    (is (= 2 (jsv! '(let [str (fn [x] (inc x))]
                      (str 1))))))
  (testing "a parameter named `when` is called as a function"
    (is (= 2 (jsv! '((fn [when] (when 1)) inc)))))
  (testing "`str` outside the binding expands as the macro"
    (is (= "1" (jsv! '(do (let [str (fn [x] (inc x))] (str 1))
                          (str 1)))))))

(deftest destructure-test
  (let [s (jss! "(let [^js {:keys [a b c]} #js {:a 1 :b 2 :c 3}]
                   (+ a b c))")]
    (is (= 6 (js/eval s))))
  (is (true? (jsv! "(let [[x & xs] [1 2 3]]
                   (= [1 [2 3]] [x xs]))")))
  (testing "a symbol map key looks up the value of the local"
    (is (= 1 (jsv! "(let [k \"a\" {v k} {\"a\" 1}] v)")))
    (is (= "x" (jsv! "(let [m \"decode\" {{:keys [name]} m} {\"decode\" {:name \"x\"}}] name)")))
    (is (= 2 (jsv! "(let [f (fn [k {v k}] v)] (f :b {:b 2}))"))))
  (testing "a quoted symbol map key looks up its name"
    (is (= 1 (jsv! "(let [k \"b\" {v 'k} {\"k\" 1}] v)")))))

(deftest fn-test
  (let [s (jss! '(let [f (fn [x] x)]
                   f))]
    (is (= 1 ((js/eval s) 1))))
  (let [s (jss! '(let [f (fn [x] 1 2 x)]
                   f))]
    (is (= 1 ((js/eval s) 1))))
  (let [s (jss! '(let [f (fn [x] 1 2 (+ 1 x))]
                   f))]
    (is (= 2 ((js/eval s) 1))))
  (let [s (jss! '(let [f (fn [x] 1 2 (do 1 x))]
                   f))]
    (is (= 1 ((js/eval s) 1))))
  (is (= 1 (jsv! '(do (defn foo [] (fn [x] x)) ((foo) 1))))))

(deftest jss!-test
  (is (not (str/includes? (jss! '(def x 1) {:repl false}) "globalThis")))
  (is (str/includes? (jss! '(def x 1) {:repl true}) "globalThis")))

(deftest fn-varargs-test
  (doseq [repl [true false]]
    (testing "vararg fixed arity"
      (is (nil? (jsv! '(let [f (fn foo [x y & zs] zs)] (f 1 2)) {:repl repl}))))
    (testing "vararg vararg arity"
      (is (true? (jsv! '(let [f (fn foo [x y & zs] zs)] (= [3 4] (f 1 2 3 4))) {:repl repl}))))
    (testing "multi vararg fixed arity"
      (is (eq 1 (jsv! '(let [f (fn foo
                                 ([y] 1)
                                 ([y & zs] zs))]
                         (f 1))
                      {:repl repl}))))
    (testing "multi vararg vararg arity"
      (is (true? (jsv! '(let [f (fn foo
                                   ([y] 1)
                                   ([y & zs] zs))]
                           (= [2] (f 1 2))) {:repl repl}))))))

(deftest fn-multi-arity-test
  (is (= 1 (jsv! '(let [f (fn foo ([x] x) ([x y] y))] (f 1)))))
  (is (= 2 (jsv! '(let [f (fn foo ([x] x) ([x y] y))] (f 1 2)))))
  (is (= 2 (jsv! '(let [f (fn foo-bar ([x] x) ([x y] y))] (f 1 2))))))

(deftest fn-multi-varargs-test
  (is (= 1 (jsv! '(let [f (fn foo ([x] x) ([x y & zs] zs))] (f 1)))))
  (is (true? (jsv! '(let [f (fn foo ([x] x) ([x y & zs] zs))] (= '(3 4) (f 1 2 3 4))))))
  (is (nil? (jsv! '(let [f (fn foo ([x] x) ([x y & zs] zs))] (f 1 2))))))

(deftest defn-test
  (let [s (jss! '(do (defn f [x] x) f))]
    (is (= 1 ((js/eval s) 1))))
  (let [s (jss! '(do (defn f [x] (let [y 1] (+ x y))) f))]
    (is (= 2 ((js/eval s) 1))))
  (let [s (jss! '(do (defn foo [x]
                       (dissoc! x :foo))
                     (foo {:a 1 :foo :bar})))]
    (is (eq {:a 1} (js/eval s))))
  (let [s (jss! "(do (defn f [^js {:keys [a b c]}] (+ a b c)) f)")]
    (is (= 6 ((js/eval s) #js {:a 1 :b 2 :c 3}))))
  (let [s (jss! '(do (defn quux [x]
                       (if (= 1 1)
                         1
                         2))
                     (quux 1)))]
    (is (= 1 (js/eval s)))))

(deftest defn-multi-arity-test
  (is (= 1 (jsv! '(do
                    (defn foo ([x] x) ([x y] y))
                    (foo 1)))))
  (is (= 2 (jsv! '(do
                    (defn foo ([x] 1) ([x y] y))
                    (foo 1 2))))))

(deftest defn-recur-test
  (let [s (jss! '(do (defn quux [x]
                       (if (> x 0)
                         (recur (dec x))
                         x))
                     (quux 1)))]
    (is (zero? (js/eval s)))))

(deftest defn-varargs-test
  (let [s (jss! '(do (defn foo [x & args] args) (= '(2 3) (foo 1 2 3))))]
    (is (true? (js/eval s)))))

(deftest defn-multi-varargs-test
  (is (true? (js/eval
              (jss! '(do (defn foo
                           ([x] x)
                           ([x y & args]
                            [x y args]))
                         (= [1 [1 2 '(3 4)]] [(foo 1) (foo 1 2 3 4)])))))))

(deftest loop-test
  (let [s (jss! '(loop [x 1] (+ 1 2 x)))]
    (is (= 4 (js/eval s))))
  (let [s (jss! '(loop [x 10]
                   (if (> x 0)
                     (recur (dec x))
                     x)))]
    (is (zero? (js/eval s)))))

(deftest if-test
  (is (true? (jsv! "(if 0 true false)")))
  (let [s (jss! "[(if false true false)]")]
    (is (false? (first (js/eval s)))))
  (let [s (jss! "(let [x (if (inc 1) (inc 2) (inc 3))]
                   x)")]
    (is (= 3 (js/eval s))))
  (let [s (jss! "(let [x (do 1 (if (inc 1) (inc 2) (inc 3)))]
                   x)")]
    (is (= 3 (js/eval s))))
  (is (eq #js {:a 1} (jsv! "{:a (or 1 (cond true (prn :yes)) 2)}")))
  (is (let [v (jsv! "(let [x false] (if x 1 nil))" {:context :expr})]
        (and (nil? v)
             (not (undefined? v))))))

(deftest if-truthy-literal-test
  (is (= "1;\n" (jss! "(if :else 1 nil)"))))

(deftest zero?-test
  (is (str/includes? (jss! "(if (zero? x) 1 2)") "== 0"))
  (is (not (str/includes? (jss! "(if (zero? x) 1 2)") "truth_")))
  (is (false? (jsv! "(zero? \"0\")"))))

(deftest even?-odd?-test
  (is (true? (jsv! '(even? 4))))
  (is (false? (jsv! '(even? 3))))
  (is (true? (jsv! '(odd? 3))))
  (testing "throws on a non-integer, like CLJS"
    (is (thrown? js/Error (jsv! '(even? 1.5))))
    (is (thrown? js/Error (jsv! '(even? nil))))
    (is (thrown? js/Error (jsv! '(odd? ##NaN))))
    (is (thrown? js/Error (jsv! '(odd? ##Inf))))))

(deftest pos-int?-test
  (is (true? (jsv! "(pos-int? 100)")))
  (is (false? (jsv! "(pos-int? 0)")))
  (is (false? (jsv! "(pos-int? -4)")))
  (is (false? (jsv! "(pos-int? 0.3)")))
  (is (false? (jsv! "(pos-int? :some-keyword)")))
  (is (false? (jsv! "(pos-int? [4])"))))

(deftest double?-test
  ;; every JS number is a double in CLJS, including whole numbers
  (is (true? (jsv! "(double? 1.5)")))
  (is (true? (jsv! "(double? 1)")))
  (is (false? (jsv! "(double? \"x\")")))
  (is (false? (jsv! "(double? :k)")))
  (is (false? (jsv! "(double? nil)"))))

(deftest nat-int?-test
  (is (true? (jsv! "(nat-int? 100)")))
  (is (true? (jsv! "(nat-int? 0)")))
  (is (false? (jsv! "(nat-int? -4)")))
  (is (false? (jsv! "(nat-int? 0.3)")))
  (is (false? (jsv! "(nat-int? :some-keyword)")))
  (is (false? (jsv! "(nat-int? [4])"))))

(deftest neg-int?-test
  (is (false? (jsv! "(neg-int? 100)")))
  (is (false? (jsv! "(neg-int? 0)")))
  (is (true? (jsv! "(neg-int? -4)")))
  (is (false? (jsv! "(neg-int? 0.3)")))
  (is (false? (jsv! "(neg-int? :some-keyword)")))
  (is (false? (jsv! "(neg-int? [-4])"))))

(deftest parse-long-test
  (is (= 42 (jsv! "(parse-long \"42\")")))
  (is (= -42 (jsv! "(parse-long \"-42\")")))
  (is (= 9007199254740991 (jsv! "(parse-long \"9007199254740991\")")))
  (is (nil? (jsv! "(parse-long \"99999999999999999999\")")))
  (is (nil? (jsv! "(parse-long \"9007199254740992\")")))
  (is (nil? (jsv! "(parse-long \"foo\")"))))

(deftest parse-double-test
  (is (= 3.14 (jsv! "(parse-double \"3.14\")")))
  (is (= -2.5 (jsv! "(parse-double \"-2.5\")")))
  (is (= 1500.0 (jsv! "(parse-double \"1.5e3\")")))
  ;; leading/trailing whitespace is trimmed, matching Clojure
  (is (= 3.14 (jsv! "(parse-double \"  3.14  \")")))
  (is (= 1.5 (jsv! "(parse-double \"\\t1.5\\n\")")))
  (is (jsv! "(.isNaN js/Number (parse-double \"  NaN \"))"))
  (is (= ##Inf (jsv! "(parse-double \"Infinity\")")))
  (is (nil? (jsv! "(parse-double \"abc\")"))))

(deftest no-truth-check-test
  (let [inputs ["(if (zero? 0) 1 2)" "(when (< 1 2) 1)"
                #_"(when (= 1 1) 1)"
                "(let [x (zero? 0)] (when x 1))"
                "(if (neg? 1) 0 1)" "(if (not 1) 0 1)"
                "(if \"foo\" 1 2)" "(if :foo 1 2)"
                "(let [x nil] (if (nil? x) 1 2))"
                "(let [x (zero? 0) y x] (if y 1 2))"
                "(if (coercive-boolean (range 0 1)) 1 2)"
                "(if (even? 2) 1 2)" "(if (boolean 0) 1 2)"
                "(let [x (string? \"a\")] (if x 1 2))"
                "(if (or (= 1 2) (boolean 1)) 1 2)"
                "(if (and (map? {}) (vector? [])) 1 2)"
                "(if (not (empty? [])) 2 1)"
                "(if (contains? {:a 1} :a) 1 2)"]]
    (doseq [input inputs]
      (let [js (jss! input)]
        (is (not (str/includes? js "truth_")) (str "contains truth check: " input "\n" js))
        (is (eq 1 (js/eval js))))))
  (testing "contains? returns true for a truthy -contains-key? result"
    (is (true? (jsv! "(deftype Box [] IAssociative (-contains-key? [_ k] (when (= k :a) k))) (contains? (->Box) :a)")))
    (is (false? (jsv! "(deftype Box [] IAssociative (-contains-key? [_ k] (when (= k :a) k))) (contains? (->Box) :b)")))))

(deftest empty-string-truthy-test
  (doseq [input ["(if (str nil) 1 2)" "(if (str) 1 2)" "(when (str nil) 1)"
                 "(if (subs \"abc\" 0 0) 1 2)" "(if (name \"\") 1 2)"
                 "(let [x (str nil)] (if x 1 2))"]]
    (is (eq 1 (jsv! input)) input)))

(deftest doseq-test
  (let [s (jss! '(let [a []]
                   (doseq [x [1 2 3]]
                     (.push a x))
                   a))]
    (is (eq [1 2 3] (js/eval s))))
  (let [s (jss! '(let [a []]
                   (doseq [x [1 2 3]
                           y [4 5 6]]
                     (.push a [x y]))
                   a))]
    (is (eq [[1 4] [1 5] [1 6] [2 4] [2 5] [2 6] [3 4] [3 5] [3 6]]
            (js/eval s))))
  (let [s (jss! '(let [a []]
                   (doseq [x [1 2 3 4 5 6]
                           :when (even? x)]
                     (.push a x))
                   a))]
    (is (eq [2 4 6]
            (js/eval s))))
  (let [s (jss! '(let [a []]
                   (doseq [x [1 2 3]
                           y [4 5 6]
                           :when (< (+ x y) 8)]
                     (.push a [x y]))
                   a))]
    (is (eq [[1 4] [1 5] [1 6] [2 4] [2 5] [3 4]]
            (js/eval s))))
  (let [s (jss! '(let [a []]
                   (doseq [x [1 2 3]
                           y [4 5 6]
                           :let [z (+ x y)]]
                     (.push a z))
                   a))]
    (is (eq [5 6 7 6 7 8 7 8 9]
            (js/eval s))))
  (let [s (jss! '(let [a []]
                   (doseq [x (range 3) y (range 3) :while (not= x y)]
                     (.push a [x y]))
                   a))]
    (is (eq [[1 0] [2 0] [2 1]]
            (js/eval s))))
  ;; https://clojuredocs.org/clojure.core/for#example-542692d3c026201cdc326fa9
  (testing ":while placement"
    (let [s (jss! '(let [a []]
                     (doseq [x [1 2 3]
                             y [1 2 3]
                             :while (<= x y)
                             z [1 2 3]]
                       (.push a [x y z]))
                     a))]
      (is (eq [[1 1 1] [1 1 2] [1 1 3]
               [1 2 1] [1 2 2] [1 2 3]
               [1 3 1] [1 3 2] [1 3 3]]
              (js/eval s))))
    (let [s (jss! '(let [a []]
                     (doseq [x [1 2 3]
                             y [1 2 3]
                             z [1 2 3]
                             :while (<= x y)]
                       (.push a [x y z]))
                     a))]
      (is (eq [[1 1 1] [1 1 2] [1 1 3]
               [1 2 1] [1 2 2] [1 2 3]
               [1 3 1] [1 3 2] [1 3 3]
               [2 2 1] [2 2 2] [2 2 3]
               [2 3 1] [2 3 2] [2 3 3]
               [3 3 1] [3 3 2] [3 3 3]]
              (js/eval s)))))
  (testing "return position in function"
    (let [f (jsv! '(do (defn foo [x a] (doseq [i x] (swap! a conj i))) foo))]
      (is f)
      (let [a (jsv! '(atom []))
            d (jsv! 'deref)]
        (f [1 2 3] a)
        (is (eq #js [1 2 3] (d a)))))
    (let [f (jsv! '(do (def a {}) (doseq [i [1 2 3]] (set! (.-foo a) (+ (or (.-foo a) 0) i))) a))]
      (is (= 6 (aget f "foo")))))
  (testing "iterate over object"
    (let [r (jsv! '(do
                     (def a (atom []))
                     (doseq [[k v] {:a 1 :b 2}]
                       (swap! a conj [k v]))
                     @a))]
      (is (eq #js [#js ["a" 1] #js ["b" 2]] r))))
  (testing "clash with core var"
    (is (eq #js [#js ["a" 1] #js ["b" 2]]
            (jsv! '(do
                     (def a (atom []))
                     (doseq [_ {:a 1 :b 2}]
                       (swap! a conj _))
                     @a)))))
  (testing "in expr position"
    (is (true? (jsv! '(let [x (doseq [i [1 2 3]] i)]
                        (nil? x)))))))

;; TODO:
(deftest for-test
  (let [s (jss! '(vec (for [x [1 2 3] y [4 5 6]] [x y])))]
    (is (eq '([1 4] [1 5] [1 6] [2 4] [2 5] [2 6] [3 4] [3 5] [3 6])
            (js/eval s))))
  (let [s (jss! '(vec (for [x [1 2 3 4 5 6] :when (even? x)] x)))]
    (is (eq '[2 4 6] (js/eval s))))
  (let [s (jss! '(vec (for [x [1 2 3]
                            y [4 5 6]
                            :when (< (+ x y) 8)]
                        [x y])))]
    (is (eq [[1 4] [1 5] [1 6] [2 4] [2 5] [3 4]]
            (js/eval s))))
  (let [s (jss! '(vec (for [x (range 3) y (range 3) :while (not= x y)]
                        [x y])))]
    (is (eq [[1 0] [2 0] [2 1]]
            (js/eval s))))
  ;; https://clojuredocs.org/clojure.core/for#example-542692d3c026201cdc326fa9
  (testing ":while placement"
    (let [s (jss! '(vec
                    (for [x [1 2 3]
                          y [1 2 3]
                          :while (<= x y)
                          z [1 2 3]]
                      [x y z])))]
      (is (eq [[1 1 1] [1 1 2] [1 1 3]
               [1 2 1] [1 2 2] [1 2 3]
               [1 3 1] [1 3 2] [1 3 3]]
              (js/eval s))))
    (let [s (jss! '(vec
                    (for [x [1 2 3]
                          y [1 2 3]
                          z [1 2 3]
                          :while (<= x y)]
                      [x y z])))]
      (is (eq [[1 1 1] [1 1 2] [1 1 3]
               [1 2 1] [1 2 2] [1 2 3]
               [1 3 1] [1 3 2] [1 3 3]
               [2 2 1] [2 2 2] [2 2 3]
               [2 3 1] [2 3 2] [2 3 3]
               [3 3 1] [3 3 2] [3 3 3]]
              (js/eval s)))))
  (let [s (jss! '(vec (for [x (range 3) y (range 3)
                            :let [z (+ x y)]]
                        z)))]
    (is (eq [0 1 2 1 2 3 2 3 4]
            (js/eval s))))
  (let [s (jss! '(vec (for [x (range 3)
                            :let [x' (inc x)]
                            y (range 3)
                            :let [y' (inc y)
                                  z (+ x' y')]]
                        (let [z' (inc z)]
                          (inc z')))))]
    (is (eq [4 5 6 5 6 7 6 7 8]
            (js/eval s))))
  (testing "return position in function"
    (let [f (jsv! '(do (defn foo [x] (for [i x] i)) foo))]
      (is f)
      (is (= [1 2 3] (vec (f [1 2 3]))))))
  (testing "iterate over object"
    (let [r (jsv! '(vec (for [[k v] {:a 1 :b 2}]
                          [k v])))]
      (is (eq #js [#js ["a" 1] #js ["b" 2]] r))))
  (testing "clash with core var"
    (let [r (jsv! '(vec (for [_ {:a 1 :b 2}]
                          _)))]
      (is (eq #js [#js ["a" 1] #js ["b" 2]] r))))
  (testing "repl-mode"
    (let [s (jss! "(vec (for [x [1 2 3]]
                           x))"
                  {:repl true})]
      (is (str/includes? s "globalThis"))
      (is (eq [1 2 3] (js/eval s)))))
  ;; TODO: this test doesn't belong to for-test?
  (testing "js* and code value as template"
    (is (eq {:a 1} (jsv! '(let [x (or {:a 1} {})] x)))))
  (testing "yield* should be wrapped in parens"
    (is (eq "((1))" (jsv! "(defn crash-me []
  (for [_y (range 1)]
    (for [_x (range 1)]
      (let [alive? true
            n 3]
        (cond
          (and alive? (or (= n 2) (= n 3))) 1
          (and (not alive?) (= n 3)) 1
          :else 0)))))
     (pr-str (crash-me))")))))

(deftest Math-test
  (let [expr '(Math/sqrt 3.14)]
    (is (eq (Math/sqrt 3.14) (jsv! (str expr))))
    (testing "repl-mode"
      (let [s (jss! (str expr) {:repl true})]
        (is (str/includes? s "globalThis.user"))
        (is (not (str/includes? s "globalThis.user.Math")))
        (is (eq (Math/sqrt 3.14) (js/eval s)))))))

(deftest regex-test
  (is (eq '("foo")
          (jsv! '(.match "foo foo" #"foo")))))

(deftest new-test
  (is (eq "hello" (jsv! '(str (js/String. "hello")))))
  (testing "new with a call as its class constructs the call's result"
    (is (= 0 (jsv! '(do (defn klass [] js/Date) (.getTime (new (klass) 0))))))
    (is (= 1 (jsv! "(defn get-ns [] #js {:Foo js/Date}) (.getTime (new (.-Foo (get-ns)) 1))")))))

(deftest name-test
  (is (= "foo" (jsv! '(name :foo))))
  (is (= "foo" (jsv! '(name "foo"))))
  ;; keywords are strings in squint; name/namespace both treat "/" as the ns
  ;; separator (so they round-trip), unlike Clojure string `name`
  (is (= "bar" (jsv! '(name :foo/bar))))
  (is (= "foo" (jsv! '(namespace :foo/bar))))
  (is (nil? (jsv! '(namespace :foo))))
  ;; a leading "/" is not a namespace separator: namespace and name use the
  ;; same threshold so (str (namespace x) "/" (name x)) round-trips
  (is (nil? (jsv! '(namespace "/one"))))
  (is (= "/one" (jsv! '(name "/one"))))
  (is (= "https:" (jsv! '(namespace "https://example.org/all"))))
  (is (= "/example.org/all" (jsv! '(name "https://example.org/all"))))
  (is (thrown? js/Error (jsv! '(name 42))))
  (is (thrown? js/Error (jsv! '(name nil)))))

(deftest quote-test
  (is (eq '{x 1} (jsv! (list 'quote '{x 1}))))
  ;; squint has no symbol type; quoted symbols compile to strings of their name
  (is (= "foo" (jsv! '(quote foo))))
  (is (= "foo/bar" (jsv! '(quote foo/bar)))))

(deftest syntax-quote-ns-test
  ;; syntax-quote resolves symbols against the current ns + aliases (read time)
  (is (str/includes? (jss! "(ns my.app (:require [clojure.string :as s])) `s/join")
                     "clojure.string/join"))
  (is (str/includes? (jss! "(ns my.app) `foo") "my.app/foo"))
  ;; a plain-quoted symbol is left unresolved
  (is (str/includes? (jss! "(ns my.app (:require [clojure.string :as s])) 's/join")
                     "s/join")))

(deftest local-shadows-alias-test
  ;; a local binding that shadows a :require alias must not break qualified refs:
  ;; the qualified call resolves to the collision-proof full-ns import alias, not
  ;; the shadowed short alias
  ;; param shadows the alias
  (let [s (jss! "(ns app (:require [clojure.string :as s])) (defn f [s] (s/upper-case s))")]
    (is (str/includes? s "clojure_DOT_string.upper_case"))
    (is (not (str/includes? s "(s.upper_case"))))
  ;; let binding shadows the alias
  (let [s (jss! "(ns app (:require [clojure.string :as s])) (defn f [x] (let [s x] (s/upper-case s)))")]
    (is (str/includes? s "clojure_DOT_string.upper_case"))
    (is (not (str/includes? s "(s.upper_case")))))

(deftest refer-named-like-alias-test
  (let [s (squint/compile-string "(ns app (:refer-clojure :exclude [str])
                   (:require [clojure.string :as str] [my.util :refer [str]]))
                 (str (str/upper-case \"a\"))")]
    (is (not (str/includes? s "import * as str ")))
    (is (str/includes? s "import { str }"))
    (is (str/includes? s "str(clojure_DOT_string.upper_case("))))

(deftest exception-info-test
  (is (true? (jsv! "(instance? ExceptionInfo (ex-info \"a\" {}))")))
  (is (true? (jsv! "(instance? cljs.core/ExceptionInfo (ex-info \"a\" {}))")))
  (is (false? (jsv! "(instance? ExceptionInfo (js/Error. \"a\"))"))))

(deftest extend-via-metadata-test
  ;; a protocol declared :extend-via-metadata dispatches to an impl stored on the
  ;; receiver's metadata, keyed by the (syntax-quote-resolved) fully-qualified
  ;; method name
  (is (= "via-meta"
         (jsv! "(ns my.app)
(defprotocol IFoo :extend-via-metadata true (foo [_]))
(foo (with-meta {} {`foo (fn [_] :via-meta)}))")))
  ;; the metadata fallback pins get+meta, so it is only emitted on opt-in. A
  ;; plain protocol dispatches straight to the slot, no get/meta (DCE).
  (is (str/includes? (jss! '(defprotocol IFoo :extend-via-metadata true (foo [_])))
                     "meta"))
  (is (not (str/includes? (jss! '(defprotocol IBar (bar [_]))) "meta"))))

(deftest keyword-pred-test
  ;; keywords are strings in squint, so keyword? is string?
  (is (jsv! '(keyword? :foo)))
  (is (jsv! '(keyword? "foo")))
  (is (not (jsv! '(keyword? 1))))
  (is (jsv! '(simple-keyword? :foo)))
  (is (not (jsv! '(simple-keyword? :foo/bar))))
  (is (jsv! '(qualified-keyword? :foo/bar)))
  (is (not (jsv! '(qualified-keyword? :foo)))))

(deftest map-entry-pred-test
  (is (jsv! '(map-entry? (first {:a 1}))))
  (is (jsv! '(reduce (fn [_ e] (reduced (map-entry? e))) nil {:a 1})))
  (is (not (jsv! '(map-entry? [1 2]))))
  (is (not (jsv! '(map-entry? "ab")))))

(deftest unchecked-int-test
  (is (= 3 (jsv! '(unchecked-int 3.7))))
  (is (= -3 (jsv! '(unchecked-int -3.7))))
  (is (= 4 (jsv! '(unchecked-inc-int 3))))
  (is (= 2 (jsv! '(unchecked-dec-int 3))))
  (is (= 7 (jsv! '(unchecked-add-int 3 4)))))

(deftest keyword-symbol-fn-test
  ;; keywords/symbols are strings in squint
  (is (= "foo" (jsv! '(keyword "foo"))))
  (is (= "a/b" (jsv! '(keyword "a" "b"))))
  (is (jsv! '(symbol? 'foo)))
  (is (not (jsv! '(symbol? 1))))
  (is (= "foo" (jsv! '(symbol "foo"))))
  (is (= "a/b" (jsv! '(symbol "a" "b"))))
  (is (= "foo" (jsv! '(namespace :foo/bar))))
  (is (nil? (jsv! '(namespace :foo)))))

(deftest var-pred-test
  ;; squint has no first-class vars, so var? is always false
  (is (false? (jsv! '(var? 1))))
  (is (false? (jsv! '(var? "x")))))

(deftest reify-test
  ;; reify implements protocols on an anonymous object, closing over locals
  (is (eq [10 15]
          (jsv! '(do (defprotocol IFoo (foo [_]) (bar [_ x]))
                     (let [n 10
                           r (reify IFoo (foo [_] n) (bar [_ x] (+ x n)))]
                       [(foo r) (bar r 5)])))))
  (is (jsv! '(do (defprotocol IFoo (foo [_]))
                 (satisfies? IFoo (reify IFoo (foo [_] 1)))))))

(deftest binding-test
  ;; dynamic vars (earmuffed) compile to a box; binding sets and restores it,
  ;; visible across function calls
  (is (eq [1 2 1]
          (jsv! '(do (def ^:dynamic *x* 1)
                     (defn getx [] *x*)
                     [(getx) (binding [*x* 2] (getx)) (getx)]))))
  ;; set! mutates the dynamic var
  (is (= 5 (jsv! '(do (def ^:dynamic *y* 0) (set! *y* 5) *y*))))
  ;; restored even when the body throws
  (is (= 1 (jsv! '(do (def ^:dynamic *x* 1)
                      (try (binding [*x* 2] (throw (js/Error. "boom"))) (catch :default _ nil))
                      *x*))))
  ;; compiles to a box read via .val
  (let [s (jss! "(def ^:dynamic *x* 1) *x*")]
    (is (str/includes? s "{val: 1}"))
    (is (str/includes? s "_STAR_x_STAR_.val")))
  ;; cross-ns: a dynamic var referenced/bound via an alias mutates the imported
  ;; box's .value (the import binding itself is never reassigned, so this is
  ;; ESM-safe across separately-compiled modules)
  (let [s (jss! "(ns app (:require [other.ns :as d])) (binding [d/*x* 9] (d/*x*))")]
    (is (str/includes? s "d._STAR_x_STAR_.val = 9"))
    (is (str/includes? s "d._STAR_x_STAR_.val"))))

(deftest cross-module-dynvar-test
  (testing "dynamic var imported from another module binds through its .val box"
    (is (= {:my :env} (binding [t/*current-env* {:my :env}] (t/get-current-env))))))

(deftest print-fn-test
  ;; println/prn print through *print-fn*; the newline is a separate *print-fn*
  ;; call gated by *print-newline* (default false, since console.log adds one).
  ;; String input so jsv! uses the full compile-string path (transpile-form
  ;; mishandles a fn-valued binding).
  (is (= "hi"
         (jsv! "(let [a (atom \"\")]
                  (binding [*print-fn* (fn [s] (swap! a str s))]
                    (println \"hi\")
                    @a))"))
      "default *print-newline* false: no extra newline")
  (is (= "hi\n"
         (jsv! "(let [a (atom \"\")]
                  (binding [*print-newline* true *print-fn* (fn [s] (swap! a str s))]
                    (println \"hi\")
                    @a))"))
      "*print-newline* true: newline emitted through *print-fn*")
  (is (= "a [b]"
         (jsv! "(let [a (atom \"\")]
                  (binding [*print-fn* (fn [s] (swap! a str s))]
                    (println \"a\" [\"b\"])
                    @a))"))
      "println is non-readable: strings unquoted, nested too")
  (is (= "[1 2]"
         (jsv! "(let [a (atom \"\")]
                  (binding [*print-fn* (fn [s] (swap! a str s))]
                    (prn [1 2])
                    @a))"))
      "prn is readable"))

(deftest print-test
  (is (= "ab" (jsv! "(with-out-str (print \"a\") (print \"b\"))")))
  (is (= "a [b]" (jsv! "(with-out-str (print \"a\" [\"b\"]))")))
  (is (= "\"a\"" (jsv! "(with-out-str (pr \"a\"))"))))

(deftest with-out-str-test
  (is (= "hi\n" (jsv! "(with-out-str (println \"hi\"))")))
  (is (= "[1 2]\n" (jsv! "(with-out-str (prn [1 2]))")))
  (is (= "a\nb\n" (jsv! "(with-out-str (println \"a\") (println \"b\"))"))))

(deftest case-test
  (is (= 2 (jsv! '(case 1 1 2 3 4))))
  (is (= 5 (jsv! '(case 6 1 2 3 4 (inc 4)))))
  (is (= 2 (jsv! '(case 1 :foo :bar 1 2))))
  (is (= "bar" (jsv! '(case :foo :foo :bar))))
  (let [s (jss! '(let [x (case 1 1 2 3 4)]
                   (inc x)))]
    (is (= 3 (js/eval s))))
  (let [s (jss! '(do (defn foo []
                       (case 1 1 2 3 4))
                     (foo)))]
    (is (= 2 (js/eval s))))
  (is (eq :yes (jsv! '(do (defn foo [x y]
                            (case [1 2] :yes))
                           (foo 1 2))))))

(deftest dot-test
  (let [s (jss! "(do (def x (.-x #js {:x 1})) x)")]
    (is (= 1 (js/eval s))))
  (let [s (jss! "(do (def x (. #js {:x 1} -x)) x)")]
    (is (= 1 (js/eval s))))
  (let [s (jss! "(do (def x (.x #js {:x (fn [] 1)})) x)")]
    (is (= 1 (js/eval s))))
  (let [s (jss! "(do (def x (.x #js {:x (fn [x] x)} 1)) x)")]
    (is (= 1 (js/eval s))))
  (let [s (jss! "(do (def x (. #js {:x (fn [x] x)} x 1)) x)")]
    (is (= 1 (js/eval s))))
  (let [s (jss! "(do (def x (. #js {:x (fn [x] x)} (x 1))) x)")]
    (is (= 1 (js/eval s))))
  (let [s (jss! "(.goto #js {:goto (fn [x] [:hello x])} 10)")]
    (is (eq [:hello 10] (js/eval s)))))

(deftest dotdot-test
  (let [s (jss! "(.. #js {:foo #js {:bar 2}} -foo -bar)")]
    (is (= 2 (js/eval s)))))

#_(js-delete js/require.cache (js/require.resolve "/tmp/debug.js"))
#_(js/require "/tmp/debug.js")

#_(deftest backtick-test
    (is (= '(assoc {} :foo :bar) (jsv! "`(assoc {} :foo :bar)"))))

#_(deftest munged-core-name-test
    (is (jsv! '(boolean 1))))


(deftest defprotocol-extend-type-string-test
  (is (eq "foo" (jsv! '(do (defprotocol IFoo (foo [_] "docstring"))
                           (extend-type string IFoo (foo [_] :foo)) (foo "bar"))))))

(deftest defprotocol-extend-protocol-test
  (is (eq ["dudedude" 1]
          (jsv! '(do (defprotocol Identity (i [this]))
                     (extend-protocol Identity string (i [s] (str s s))
                                      object (i [s] s))
                     [(i "dude") (i 1)])))))

(deftest defprotocol-extend-protocol-empty-body-test
  (is (eq nil
          (jsv! '(do (defprotocol Identity (i [this]))
                     (extend-protocol Identity string (i [s]))
                     (i "dude"))))))

(deftest defprotocol-extend-protocol-nil
  (is (eq ["nil" "boolean" "string" true]
          (jsv! '(do (defprotocol Identity (i [this]))
                     (extend-protocol Identity nil (i [s] "nil"))
                     (extend-protocol Identity boolean (i [s] "boolean"))
                     (extend-protocol Identity string (i [s] "string"))
                     [(i nil) (i false) (i "")
                      (satisfies? Identity nil)
                      ]))))
  (is (let [js (jss! "(require '[\"my-protocols\" :as p])

(extend-protocol p/MyProtocol nil (my-foo [_] :nil))")]
        (is (str/includes? js "p.my_foo[null] =")))))

(deftest cross-ns-extend-type-test
  (testing "qualified protocol keys the impl by its slot Symbol"
    (let [js (jss! "(ns qux (:require [foo])) (deftype T []) (extend-type T foo/Bar (baz [_] :ok))")]
      (is (str/includes? js "T.prototype[foo.Bar_baz]"))))
  (testing "aliased protocol"
    (let [js (jss! "(ns qux (:require [foo :as f])) (deftype T []) (extend-type T f/Bar (baz [_] :ok))")]
      (is (str/includes? js "T.prototype[f.Bar_baz]"))))
  (testing "refer'd protocol resolves the slot via its source ns"
    (let [js (jss! "(ns qux (:require [foo :refer [Bar]])) (deftype T []) (extend-type T Bar (baz [_] :ok))")]
      (is (str/includes? js "T.prototype[foo.Bar_baz]"))))
  (testing "reify on a refer'd protocol"
    (let [js (jss! "(ns qux (:require [foo :refer [Bar]])) (reify Bar (baz [_] :ok))")]
      (is (str/includes? js "[foo.Bar_baz]")))))

(deftest deftype-test
  (is (= 1 (jsv! '(do (deftype Foo [x]) (.-x (->Foo 1))))))
  (is (eq [:foo :bar]
          (jsv! '(do
                   (defprotocol IFoo (foo [_]) (bar [_]))
                   (deftype Foo [x] IFoo (foo [_] :foo)
                            (bar [_] :bar))
                   (let [x (->Foo 1)]
                     [(foo x) (bar x)])))))
  (is (eq [:foo 2 2]
          (jsv! '(do (defprotocol IFoo (foo [_]) (bar [_]))
                     (deftype Foo [^:mutable x my-y]
                       IFoo
                       (foo [_] [:foo x my-y])
                       (bar [_] :bar))
                     (def x  (->Foo 1 2))
                     (set! (.-x x) 2)
                     (foo x)))))
  (is (eq [:bar 1 2]
          (jsv! '(do (defprotocol IFoo (foo [_]) (bar [_] [_ a b]))
                     (deftype Foo []
                       IFoo
                       (foo [_] :foo)
                       (bar [_] [:bar])
                       (bar [_ a b] [:bar a b]))
                     (bar (->Foo) 1 2))))))

(deftest satisfies?-test
  #_#_(is (jsv! '(do (defprotocol IFoo)
                     (satisfies? (reify IFoo)))))
  (is (jsv! '(do (defprotocol IFoo (-foo [_]))
                 (satisfies? (reify IFoo
                               (-foo [_] "bar"))))))
  (is (jsv! '(do (defprotocol IFoo)
                 (deftype Foo [] IFoo)
                 (satisfies? IFoo (->Foo)))))
  (is (jsv! '(do (defprotocol IFoo (-foo [_]))
                 (deftype Foo [] IFoo (-foo [_] "bar"))
                 (satisfies? IFoo (->Foo)))))
  (is (jsv! '(do (defprotocol IFoo)
                 (extend-type number IFoo)
                 (satisfies? IFoo 1))))
  (is (jsv! '(do (defprotocol IFoo)
                 (extend-type string IFoo)
                 (satisfies? IFoo "bar")))))

(deftest implements?-test
  (is (jsv! '(do (defprotocol IFoo (-foo [_]))
                 (implements? IFoo (reify IFoo (-foo [_] 1))))))
  (is (jsv! '(do (defprotocol IFoo (-foo [_]))
                 (deftype Foo [] IFoo (-foo [_] 1))
                 (implements? IFoo (->Foo)))))
  (is (not (jsv! '(do (defprotocol IFoo (-foo [_]))
                      (implements? IFoo {})))))
  (is (not (jsv! '(do (defprotocol IFoo (-foo [_]))
                      (implements? IFoo nil)))))
  (testing "satisfies? and implements? return booleans"
    (is (eq [true false false true]
            (jsv! "(defprotocol IFoo (-foo [_])) (deftype Foo [] IFoo (-foo [_] 1))
                   [(satisfies? IFoo (->Foo)) (satisfies? IFoo {}) (satisfies? IFoo nil) (implements? IFoo (->Foo))]")))
    (is (eq [true false]
            (jsv! "(defprotocol IBoolTest (-foo [_])) (extend-type nil IBoolTest (-foo [_] 1))
                   [(satisfies? IBoolTest nil) (implements? IBoolTest 1)]")))))

(deftest ns-qualified-ref-test
  (doseq [repl [false true]
          :let [opts {:repl repl}]]
    (testing "a current ns qualified symbol refers to the var"
      (is (= 1 (jsv! "(ns repro) (def x 1) (let [x 2] repro/x)" opts))))
    (testing "a dotted symbol with the current ns as prefix refers to the var"
      (is (= 1 (jsv! "(ns repro) (def x 1) repro.x" opts)))
      (is (jsv! "(ns repro) (defprotocol P (-p [_])) (satisfies? repro.P (reify P (-p [_] 1)))" opts))
      (is (jsv! "(ns my.repro) (defprotocol P (-p [_])) (implements? my.repro.P (reify P (-p [_] 1)))" opts)))
    (testing "a dotted symbol with a required ns as prefix emits the module member"
      (let [s (jss! "(ns repro (:require [foo.bar :as fb] [baz.qux])) [foo.bar.x baz.qux.y]" opts)]
        (is (str/includes? s "foo_DOT_bar.x"))
        (is (str/includes? s "baz_DOT_qux.y"))))
    (testing "a dotted symbol with an unknown prefix stays a JS path"
      (is (str/includes? (jss! "(ns repro) js/Math.PI" opts) "Math.PI"))
      (is (str/includes? (jss! "(ns repro) (defn f [o] o.foo.bar)" opts) "o.foo.bar")))
    (testing "a dotted symbol with a local as first segment is property access"
      (is (= 2 (jsv! "(ns o.foo) (def bar 1) (let [o #js {:foo #js {:bar 2}}] o.foo.bar)" opts))))
    (testing "a var qualified symbol is property access on the var"
      (is (= 1 (jsv! "(ns repro) (def Bar #js {:a #js {:b 1}}) Bar/a.b" opts)))
      (is (= 1 (jsv! "(ns repro) (def Bar #js {:a 1}) Bar/a" opts)))
      (is (str/includes? (jss! "(ns repro (:require [\"x\" :refer [Foo]])) Foo/bar.baz" opts)
                         (str (when repl "globalThis.repro.") "Foo.bar.baz"))))
    (testing "an alias with dots takes precedence over the ns split"
      (is (str/includes? (jss! "(ns repro (:require [\"x\" :as foo] [\"y\" :as foo.bar])) (foo.bar)" opts) "foo_DOT_bar()")))))

(deftest eval-name-test
  (doseq [repl [false true]
          :let [opts {:repl repl}]]
    (testing "eval as a var, local or param name emits eval$"
      (is (str/includes? (jss! "(def eval inc)" opts) "eval$ = "))
      (is (= 2 (jsv! "(def eval inc) (eval 1)" opts)))
      (is (= 2 (jsv! "(let [f (fn [eval] (eval 1))] (f inc))" opts))))
    (testing "js/eval emits eval"
      (is (= 2 (jsv! "(js/eval \"1 + 1\")" opts))))))

(deftest object-method-test
  (testing "an Object method takes only the arguments after this"
    (is (eq ["1x2cm" true]
            (jsv! '(do (deftype Rect [w h]
                         Object
                         (describe [_ unit] (str w "x" h unit))
                         (self? [this] (identical? this (.-me this))))
                       (let [r (->Rect 1 2)]
                         (set! (.-me r) r)
                         [(.describe r "cm") (.self? r)])))))
    (is (= 1 (jsv! '(do (defrecord R [a] Object (get-a [_] a)) (.get-a (->R 1))))))
    (is (= 2 (jsv! '(.hi (reify Object (hi [_ x] (inc x))) 1))))
    (is (eq [0 7] (jsv! '(do (deftype T [])
                             (extend-type T Object (ar ([_] 0) ([_ x] x)))
                             [(.ar (T.)) (.ar (T.) 7)])))))
  (testing "an Object method with a dash in its name is called by its munged name"
    (is (= 2 (jsv! '(do (deftype Rect [w] Object (half-width [_] (/ w 2)))
                        (.half-width (->Rect 4)))))))
  (testing "recur in an Object method rebinds the arguments after this"
    (is (= "done" (jsv! '(do (deftype C [] Object (count-down [_ n] (if (pos? n) (recur (dec n)) :done)))
                             (.count-down (C.) 3)))))))

(deftest reify-map?-test
  (doseq [repl [false true]
          :let [opts {:repl repl}]]
    (testing "a reify object is not map?"
      (is (false? (jsv! "(ns reify-map-test) (defprotocol P (-p [_])) (map? (reify P (-p [_] 1)))" opts)))
      (is (false? (jsv! "(ns reify-map-test) (map? (reify Object (toString [_] \"x\")))" opts))))
    (testing "a reify implementing IMap is map?"
      (is (true? (jsv! "(ns reify-map-test) (map? (reify IMap (-dissoc [_ k] nil)))" opts))))
    (testing "each reify site gets its own class"
      (is (false? (jsv! "(ns reify-map-test) (def a (reify Object)) (def b (reify Object)) (identical? (.-constructor a) (.-constructor b))" opts))))
    (testing "reify carries form metadata"
      (is (eq {:k 1} (jsv! "(ns reify-map-test) (meta ^{:k 1} (reify Object))" opts)))
      (is (eq {:k 2} (jsv! "(ns reify-map-test) (let [v 2] (meta ^{:k v} (reify Object)))" opts)))
      (is (nil? (jsv! "(ns reify-map-test) (meta (reify Object))" opts)))
      (is (false? (jsv! "(ns reify-map-test) (map? ^{:k 1} (reify Object))" opts)))
      (is (= 1 (jsv! "(ns reify-map-test) (defprotocol P (-p [_])) (-p ^{:k 1} (reify P (-p [_] 1)))" opts))))
    (testing "reify methods close over locals per call"
      (is (eq [1 2] (jsv! "(ns reify-map-test) (defprotocol P (-p [_])) (defn f [x] (reify P (-p [_] x))) [(-p (f 1)) (-p (f 2))]" opts))))))

(deftest reify-fields-test
  (doseq [repl [false true]
          :let [opts {:repl repl}]]
    (testing "reify captures the locals its methods use"
      (is (eq [3 4] (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]) (-q [_ y]))
                            (defn f [x z] (reify P (-p [_] x) (-q [_ y] (+ x y))))
                            [(-p (f 3 0)) (-q (f 1 0) 3)]" opts)))
      (is (= 6 (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                       (let [g (fn [a] (* 2 a))] (-p (reify P (-p [_] (g 3)))))" opts))))
    (testing "a nested reify captures a field of the outer reify"
      (is (= 5 (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                       (defn f [x] (reify P (-p [_] (reify P (-p [_] x)))))
                       (-p (-p (f 5)))" opts))))
    (testing "the first method param is the reify object"
      (is (true? (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                         (let [r (reify P (-p [this] this))] (identical? r (-p r)))" opts))))
    (testing "recur in a deftype method rebinds the params after this"
      (is (= 10 (jsv! "(ns reify-fields-test) (defprotocol P (-p [_ n acc]))
                        (deftype T [] P (-p [_ n acc] (if (zero? n) acc (recur (dec n) (+ acc n)))))
                        (-p (->T) 4 0)" opts))))
    (testing "recur in a multi-arity method rebinds the params after this"
      (is (= "ok" (jsv! "(ns reify-fields-test) (defprotocol Q2 (-q2 [_] [_ n]))
                          (-q2 (reify Q2 (-q2 [_] 0) (-q2 [_ n] (if (pos? n) (recur (dec n)) :ok))) 3)" opts))))
    (testing "recur in a method may pass the target object first"
      (is (= 0 (jsv! "(ns reify-fields-test) (defprotocol Q (-q [_ n]))
                       (-q (reify Q (-q [this n] (if (pos? n) (recur this (dec n)) n))) 3)" opts)))
      (is (= 0 (jsv! "(ns reify-fields-test) (defprotocol Q (-q [_ n]))
                       (-q (reify Q (-q [this n] (if (pos? n) (recur (dec n)) n))) 3)" opts))))
    (testing "reify captures the name of an enclosing named fn"
      (is (true? (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                         (let [g (fn me [] (reify P (-p [_] me)))] (fn? (-p (g))))" opts)))
      (is (= "done" (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                            (def g (fn self [n] (reify P (-p [_] (if (pos? n) (-p (self (dec n))) :done)))))
                            (-p (g 3))" opts))))
    (testing "reify captures the name of an enclosing multi-arity fn"
      (is (true? (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                         (fn? (-p ((fn me ([] (reify P (-p [_] me))) ([x] x)))))" opts))))
    (testing "locals that munge to the same name stay distinct"
      (is (eq [1 2] (jsv! "(ns reify-fields-test) (defprotocol P (-p [_]))
                            (let [foo-bar 1 foo_bar 2] (-p (reify P (-p [_] [foo-bar foo_bar]))))" opts))))
    (testing "recur works in a reify method"
      (is (= 10 (jsv! "(ns reify-fields-test) (defprotocol P (-p [_ n acc]))
                        (-p (reify P (-p [_ n acc] (if (zero? n) acc (recur (dec n) (+ acc n))))) 4 0)" opts))))
    (testing "Object methods live on the prototype without a marker key"
      (is (= "r" (jsv! "(ns reify-fields-test) (str (reify Object (toString [_] \"r\")))" opts)))
      (is (eq ["toString"] (jsv! "(ns reify-fields-test) (deftype T [] Object (toString [_] \"t\")) (js/Object.keys (.-prototype T))" opts))))))

(deftest reify-expr-context-test
  (testing "reify in :expr context compiles to one expression"
    (let [s (squint/compile-string "(fn [] (reify Object))" {:context :expr :elide-imports true})]
      (is (not (str/starts-with? s "var ")))
      (let [f ((js/Function. (str "return " s)))]
        (is (fn? f))
        (is (identical? (.-constructor (f)) (.-constructor (f))))))))

(deftest reify-class-names-test
  (let [src "(def a (reify Object)) (def b (reify Object))"]
    (testing "reify class names count up per compile unit"
      (dotimes [_ 2]
        (let [s (jss! src)]
          (is (str/includes? s "function squint$hoist$0_init()"))
          (is (str/includes? s "function squint$hoist$1_init()")))))))

(deftest keyword-identical?-test
  (is (true? (jsv! "(keyword-identical? :a :a)")))
  (is (true? (jsv! "(keyword-identical? :a/b (keyword \"a\" \"b\"))")))
  (is (false? (jsv! "(keyword-identical? :a :b)")))
  (is (eq [true false] (jsv! "(mapv (partial keyword-identical? :a) [:a :b])"))))

(deftest copy-keeps-prototype-test
  (testing "with-meta keeps protocol methods"
    (is (= 1 (jsv! "(defprotocol P (-p [_])) (deftype T [a] P (-p [_] a)) (-p (with-meta (->T 1) {}))")))
    (is (= 1 (jsv! "(defprotocol P (-p [_])) (defrecord R [a] P (-p [_] a)) (-p (with-meta (->R 1) {:k 1}))")))
    (is (eq {:k 1} (jsv! "(defprotocol P (-p [_])) (defrecord R [a] P (-p [_] a)) (meta (with-meta (->R 1) {:k 1}))")))
    (is (false? (jsv! "(map? (with-meta (reify Object) {:k 1}))"))))
  (testing "assoc on a deftype instance returns the same type"
    (is (= 1 (jsv! "(defprotocol P (-p [_])) (deftype T [a] P (-p [_] a)) (-p (assoc (->T 1) :b 2))")))
    (is (false? (jsv! "(deftype T [a]) (map? (assoc (->T 1) :b 2))"))))
  (testing "assoc and with-meta on a plain object return a plain object"
    (is (true? (jsv! "(object? (assoc {:a 1} :b 2))")))
    (is (true? (jsv! "(object? (with-meta {:a 1} {:k 1}))")))))

(deftest eduction-test
  (testing "eduction composes xforms left to right"
    (is (eq [3 5] (jsv! "(vec (eduction (map inc) (filter odd?) [1 2 3 4 5]))")))
    (is (eq [1 2] (jsv! "(vec (eduction [1 2]))"))))
  (testing "eduction is reducible and honors reduced"
    (is (= 9 (jsv! "(reduce + 0 (eduction (map inc) [1 2 3]))")))
    (is (= 3 (jsv! "(reduce (fn [a x] (if (= x 3) (reduced a) (+ a x))) 0 (eduction (map inc) [0 1 2 3]))")))
    (is (eq [1 2] (jsv! "(into [] (take 2) (eduction (map inc) (range)))"))))
  (testing "eduction stops early and flushes stateful xforms"
    (is (eq [0 1] (jsv! "(vec (eduction (take 2) (range)))")))
    (is (eq [[1 2] [3]] (jsv! "(vec (eduction (partition-all 2) [1 2 3]))"))))
  (testing "eduction is a seqable, sequential collection"
    (is (nil? (jsv! "(seq (eduction (filter odd?) [2 4]))")))
    (is (= 2 (jsv! "(first (eduction (map inc) [1 2]))")))
    (is (= 3 (jsv! "(count (eduction (map inc) [1 2 3]))")))
    (is (true? (jsv! "(sequential? (eduction [1]))"))))
  (testing "eduction reruns its xform on each reduction"
    (is (= 4 (jsv! "(let [n (atom 0) e (eduction (map #(do (swap! n inc) %)) [1 2])] (vec e) (vec e) @n)"))))
  (testing "eduction prints as a seq"
    (is (= "(2, 3)" (jsv! "(pr-str (eduction (map inc) [1 2]))")))))

(deftest set-test
  (is (eq (js/Set. #js [1 2 3]) (jsv! #{1 2 3})))
  (is (eq (js/Set. [1 2 3]) (jsv! '(set [1 2 3]))))
  (is (eq (js/Set. [#js ["a" 1] #js ["b" 2]])
          (jsv! '(set {:a 1 :b 2}))))
  (is (eq (js/Set. [#js ["a" 1] #js ["b" 2]])
          (jsv! '(set (js/Map. [[:a 1] [:b 2]])))))
  (is (eq (js/Set.) (jsv! '(set))))
  (is (eq (js/Set.) (jsv! '(set nil)))))

(deftest disj-test
  (is (eq (js/Set. #js [1 3]) (jsv! '(disj #{1 2 3} 2))))
  (is (nil? (jsv! '(disj nil 1)))))

(deftest set?-test
  (is (true? (jsv! '(set? #{}))))
  (is (true? (jsv! '(set? (set [])))))
  (is (true? (jsv! '(set? #{1 2 3}))))
  (is (true? (jsv! '(set? (set [1 2 3])))))
  (is (false? (jsv! '(set? 9))))
  (is (false? (jsv! '(set? []))))
  (is (false? (jsv! '(set? {}))))
  (is (false? (jsv! '(set? [1]))))
  (is (false? (jsv! '(set? {:a 3}))))
  (is (true? (jsv! '(set? (sorted-set 1 2 3))))))

(deftest await-test
  (async done
    (->
     (.then (jsv! '(do (defn ^:async foo []
                         (await (js/Promise.resolve :hello)))

                       (defn ^:async bar []
                         (let [x (await (foo))]
                           x))

                       (bar)))
            (fn [v]
              (is (= "hello" v))))
     (.catch (fn [err]
               (is false (.-message err))))
     (.finally #(done)))))

(defn- run-await-doseq
  "Evaluates body inside an async fn, with async generators nums (1 2) and
  pairs ([1 2] [10 20]) and an atom acc in scope. body is a placeholder in
  the quoted template below."
  [body]
  (jsv! (walk/postwalk-replace
         {'body body}
         '(do (defn ^:async ^:gen nums []
                (js-yield (await (js/Promise.resolve 1)))
                (js-yield 2))
              (defn ^:async ^:gen pairs []
                (js-yield (await (js/Promise.resolve [1 2])))
                (js-yield [10 20]))
              (defn ^:async run []
                (let [acc (atom 0)]
                  body))
              (run)))))

(deftest doseq-await-test
  (testing "^:await on a binding makes only that loop for await"
    (let [js (jss! "(doseq [^:await x xs y [1 2]] (prn x y))")]
      (is (= 1 (count (re-seq #"for await \(let" js))))
      (is (= 1 (count (re-seq #"for \(let" js))))))
  (testing "^:await on the binding vector makes every loop for await"
    (let [js (jss! "(doseq ^:await [x xs y ys] (prn x y))")]
      (is (= 2 (count (re-seq #"for await \(let" js))))))
  (async done
    (-> (p/do
          (testing "^:await on the binding vector"
            (p/let [v (run-await-doseq '(do (doseq ^:await [x (nums)]
                                              (swap! acc + x))
                                            @acc))]
              (is (= 3 v))))
          (testing "^:await binding nested with a non-await binding"
            (p/let [v (run-await-doseq '(do (doseq [^:await x (nums)
                                                    y [1 2]]
                                              (swap! acc + (* x y)))
                                            @acc))]
              (is (= 9 v))))
          (testing "destructuring an ^:await binding"
            (p/let [v (run-await-doseq '(do (doseq [^:await [p q] (pairs)]
                                              (swap! acc + p q))
                                            @acc))]
              (is (= 33 v))))
          (testing "nil coll"
            (p/let [v (run-await-doseq '(do (doseq [^:await x nil]
                                              (swap! acc inc))
                                            @acc))]
              (is (= 0 v))))
          (testing "coll in a local"
            (p/let [v (run-await-doseq '(let [xs [1 2]
                                              ys nil]
                                          (doseq [^:await x xs]
                                            (swap! acc + x))
                                          (doseq [^:await y ys]
                                            (swap! acc inc))
                                          @acc))]
              (is (= 3 v))))
          (testing "map coll under the binding vector shorthand"
            (p/let [v (run-await-doseq '(do (doseq ^:await [x (nums)
                                                            [_ n] {:a 10}]
                                              (swap! acc + x n))
                                            @acc))]
              (is (= 23 v))))
          (testing ":when next to an ^:await binding"
            (p/let [v (run-await-doseq '(do (doseq [^:await x (nums)
                                                    :when (odd? x)]
                                              (swap! acc + x))
                                            @acc))]
              (is (= 1 v))))
          (testing ":while next to an ^:await binding"
            (p/let [v (run-await-doseq '(do (doseq [^:await x (nums)
                                                    :while (< x 2)]
                                              (swap! acc + x))
                                            @acc))]
              (is (= 1 v))))
          (testing "doseq in expression position"
            (p/let [v (run-await-doseq '(let [r (doseq [^:await x (nums)]
                                                  (swap! acc + x))]
                                          [(nil? r) @acc]))]
              (is (eq [true 3] v)))))
        (p/catch (fn [err]
                   (is false (.-message err))))
        (p/finally done))))

(deftest top-level-await-test
  (is (str/includes? (jss! "(await 1)") "await")))

(deftest legacy-await-spellings-test
  (testing "js-await and js/await are kept as aliases for await"
    (is (str/includes? (jss! "(js-await 1)") "await"))
    (is (str/includes? (jss! "(js/await 1)") "await"))))

(deftest await-variadic-test
  (async done
    (->
     (.then (jsv! '(do (defn ^:async foo [& xs] (await 10))
                       (defn ^:async bar [x & xs] (await 20))
                       (defn ^:async baz
                         ([x] (baz x 1 2 3))
                         ([x & xs]
                          (let [x (await (foo x))
                                y (await (apply bar xs))]
                            (+ x y))))

                       (baz 1)))
            (fn [v]
              (is (= 30 v))))
     (.catch (fn [err]
               (is false (.-message err))))
     (.finally #(done)))))

(deftest async-await-anon-fn-test
  (is (instance? js/Promise (jsv! "((fn ^:async foo [] (await {})))")))
  (is (instance? js/Promise (jsv! "((^:async fn [] (await {})))"))))

(deftest native-js-array-test
  (let [s (jss! "(let [x 2
                       x #js [1 2 x]]
                   x)")
        x (js/eval s)]
    (is (array? x))
    (is (= [1 2 2] (js->clj x))))
  (is (= 1 (jsv! "(aget  #js [1 2 3] 0)"))))

(deftest keyword-call-test
  (is (= "bar" (jsv! '(:foo {:foo :bar}))))
  (is (= "bar" (jsv! '(:foo nil :bar))))
  (is (= "bar" (jsv! '(let [{:keys [foo] :or {foo :bar}} nil]
                        foo)))))

(deftest coll?-test
  (is (true? (jsv! '(coll? [1]))))
  (is (true? (jsv! '(coll? {:a 1}))))
  (is (true? (jsv! '(coll? #{1}))))
  (is (true? (jsv! '(coll? (list 1)))))
  (is (false? (jsv! '(coll? (fn [] 1)))))
  (is (false? (jsv! '(coll? inc))))
  (is (false? (jsv! '(coll? "s"))))
  (is (false? (jsv! '(coll? 1)))))

(deftest coll-call-test
  (is (= "bar" (jsv! '({:foo :bar} :foo))))
  (is (= "the-default" (jsv! '({:foo :bar} :default :the-default))))
  (is (= "foo" (jsv! '(#{:foo :bar} :foo))))
  (is (= "the-default" (jsv! '(#{:foo :bar} :dude :the-default)))))

(deftest coll-call-binding-test
  ;; a set or map literal bound to a local is callable as a function
  (is (= 2 (jsv! '(let [s #{1 2 3}] (s 2)))))
  (is (nil? (jsv! '(let [s #{1 2 3}] (s 9)))))
  (is (= 1 (jsv! '(let [m {:a 1 :b 2}] (m :a)))))
  (is (= "d" (jsv! '(let [m {:a 1}] (m :z :d)))))
  ;; tag carries through aliasing
  (is (= 2 (jsv! '(let [a #{1 2} b a] (b 2)))))
  ;; a set or map literal bound to a var is callable as a function
  (is (= "foo" (jsv! "(def s #{:foo :bar}) (s :foo)")))
  (is (nil? (jsv! "(def s #{:foo :bar}) (s :nope)")))
  (is (= 1 (jsv! "(def m {:a 1 :b 2}) (m :a)")))
  (is (= "d" (jsv! "(def m {:a 1}) (m :z :d)")))
  ;; a def with a docstring still tags the init collection
  (is (= 1 (jsv! "(def m \"doc\" {:a 1}) (m :a)")))
  ;; a vector literal bound to a local is callable: index lookup
  (is (= 20 (jsv! '(let [v [10 20 30]] (v 1)))))
  ;; a collection-returning core fn makes its binding callable
  (is (= 2 (jsv! '(let [s (set [1 2 3])] (s 2)))))
  (is (nil? (jsv! '(let [s (set [1 2 3])] (s 9)))))
  (is (= 2 (jsv! '(let [m (zipmap [:a :b] [1 2])] (m :b)))))
  (is (= 1 (jsv! "(def planned (set [1 2])) (planned 1)")))
  (is (= 1 (jsv! "(def m (select-keys {:a 1 :b 2} [:a])) (m :a)")))
  ;; provable colls emit get, not a direct call
  (is (str/includes? (jss! '(let [s #{1 2}] (s 1))) "get("))
  (is (str/includes? (jss! "(def m {:a 1}) (m :a)") "get("))
  (is (str/includes? (jss! '(let [s (set [1 2])] (s 1))) "get(")))

(deftest keyword-call-binding-test
  ;; a keyword bound to a local or var is callable as a function: (k m) is
  ;; (get m k), arguments swapped relative to a collection callee
  (is (= 1 (jsv! '(let [k :a] (k {:a 1 :b 2})))))
  (is (= "d" (jsv! '(let [k :z] (k {:a 1} :d)))))
  (is (= 1 (jsv! '(let [m {:a 1} k :a] (k m)))))
  (is (= 42 (jsv! "(def kk :x) (kk {:x 42})")))
  ;; a string-returning core fn makes its binding callable as a key
  (is (= 9 (jsv! '(let [k (name :foo/bar)] (k {"bar" 9}))))))

(deftest minus-single-arg-test
  (is (= -10 (jsv! '(- 10))))
  (is (= -11 (jsv! '(- 10 21)))))

(deftest namespace-keywords
  (is (eq #js {"foo/bar" "baz"} (jsv! {:foo/bar :baz})))
  (is (eq "hello/world" (jsv! "(ns hello) ::world"))))

(deftest pr-str-test
  (doseq [coll [#{"a" "b" "c"} {:a 1 :b 2}]]
    (is (eq (pr-str coll) (jsv! `(pr-str ~coll)))))
  (is (eq "#js/Map {\"a\" 1}" (jsv! "(pr-str #js/Map {:a 1})")))
  (is (eq "nil" (jsv! "(pr-str js/undefined)")))
  ;; Infinity / -Infinity / NaN print as ##Inf / ##-Inf / ##NaN, like CLJS
  (is (eq "##Inf" (jsv! "(pr-str js/Infinity)")))
  (is (eq "##-Inf" (jsv! "(pr-str (/ -1.0 0))")))
  (is (eq "##NaN" (jsv! "(pr-str js/NaN)")))
  (is (eq "[##Inf ##NaN]" (jsv! "(pr-str [js/Infinity js/NaN])")))
  ;; shared (DAG) references are not circular, each occurrence prints in full
  (is (eq "{:x [\"a\" \"b\"], :y [\"a\" \"b\"]}"
          (jsv! "(let [shared [:a \"b\"]] (pr-str {:x shared :y shared}))")))
  (is (eq "[[\"a\" \"b\"] [\"a\" \"b\"]]"
          (jsv! "(let [shared [:a \"b\"]] (pr-str [shared shared]))")))
  ;; genuine cycles are still reported
  (is (eq "[1 2 #object[circular]]"
          (jsv! "(let [a #js [1 2]] (.push a a) (pr-str a))")))
  ;; str is unaffected
  (is (eq "Infinity" (jsv! "(str js/Infinity)"))))

(deftest str-test
  (is (eq "123" (jsv! '(str 1 2 3))))
  (is (eq "foobarbaz", (jsv! '(str "foo" "bar" "baz"))))
  (is (eq "1barfirst,second[object Object]"
          (jsv! '(str 1 "bar" [:first :second] {"hello" "goodbye"}))))
  (let [s (jss! `(let [x# {:toString (fn [] "toString")
                           :valueOf (fn [] "valueOf")}]
                   (str nil ::foo ~js/undefined true false 1 2 x# "multiline

with `backticks`")))]
    #_(println :s s)
    (testing "only variables cause ??'' checks"
      (is (= 1 (count (re-seq #"\?\?''" s)))))
    (is (eq "squint.compiler-test/footruefalse12toStringmultiline\n\nwith `backticks`"
            (js/eval s)))
    #_(js/process.exit)))

(deftest str-numeric-infix-no-nullish-test
  (testing "str must not wrap known-numeric infix expressions in ??''
            (esbuild flags this as suspicious-nullish-coalescing) and
            must still produce the number's string representation"
    (doseq [[form expected] [['(let [n 5] (str "max=" (dec n))) "max=4"]
                             ['(let [n 5] (str (inc n))) "6"]
                             ['(let [a 5 b 6] (str (+ a b))) "11"]
                             ['(let [a 5 b 6] (str (- a b))) "-1"]
                             ['(let [a 5 b 6] (str (* a b))) "30"]
                             ['(let [a 5 b 6] (str (/ a b))) "0.8333333333333334"]
                             ['(let [a 5 b 6] (str (bit-and a b))) "4"]
                             ['(let [a 5 b 6] (str (bit-or a b))) "7"]
                             ['(let [n 5] (str "five " (dec n) " three")) "five 4 three"]]]
      (let [s (jss! form)]
        (is (zero? (count (re-seq #"\?\?''" s)))
            (str "expected no ??'' in compiled output for " (pr-str form)
                 "\n--- compiled ---\n" s)))
      (let [v (jsv! form)]
        (is (string? v)
            (str "expected string result for " (pr-str form) ", got " (pr-str v)))
        (is (= expected v)
            (str "wrong runtime value for " (pr-str form)))))))

(deftest comp-test
  (is (eq "0" (jsv! '((comp) "0")))
      "0-arity is identity")
  (is (eq 4 (jsv! '((comp inc) 3)))
      "1-arity")
  (is (eq "0123" (jsv! '((comp #(str % "3") #(str % "2") #(str % "1"))
                         "0")))
      "order"))

(deftest conj-test
  (testing "corner cases"
    (is (eq [], (jsv! '(conj))))
    (is (true? (jsv! '(vector? (conj)))))
    (is (true? (jsv! '(nil? (conj nil)))))
    (is (eq [2 1] (jsv! '(conj nil 1 2)))))
  (testing "arrays"
    (is (eq [1 2 3 4] (jsv! '(conj [1 2 3 4]))))
    (is (eq [1 2 3 4] (jsv! '(conj [1 2 3] 4))))
    (is (eq [1 2 3 4] (jsv! '(conj [1 2] 3 4)))))
  (testing "lists"
    (is (eq '(1 2 3 4) (jsv! '(conj '(1 2 3 4)))))
    (is (eq '(1 2 3 4) (jsv! '(conj '(2 3 4) 1))))
    (is (eq '(1 2 3 4) (jsv! '(conj '(3 4) 2 1)))))
  (testing "sets"
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(conj #{1 2 3 4}))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(conj #{1 2 3} 4))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(conj #{1 2} 3 4)))))
  (testing "objects"
    (is (eq #js {:a "b" :c "d"} (jsv! '(conj {:a "b" :c "d"}))))
    (is (eq #js {:a "b" :c "d" :e "f"} (jsv! '(conj {:a "b" :c "d"} {:e "f"}))))
    (is (eq #js {"1" 2 "3" 4} (jsv! '(conj {"1" 2} ["3" 4]))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(conj {"1" 2} ["3" 4] ["5" 6])))))
  (testing "maps"
    (is (eq (js/Map. #js [#js ["a" "b"] #js ["c" "d"]])
            (jsv! '(conj (js/Map. [["a" "b"] ["c" "d"]])))))
    (is (eq (js/Map. #js [#js ["a" "b"] #js ["c" "d"]])
            (jsv! '(conj (js/Map. [["a" "b"]]) {:c "d"}))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(conj (js/Map. [[1 2]]) [3 4]))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(conj (js/Map. [[1 2]]) [3 4] [5 6])))))
  (testing "lazy iterable"
    (is (eq [0 1 2 3 4 5]
            (vec (jsv! '(conj (map inc [4])
                              0 1 2 3 4))))))
  (testing "other types"
    (is (= "foo" (jsv! '(conj "foo"))))
    (is (thrown? js/Error (jsv! '(conj "foo" 1))))))

(deftest conj!-test
  (testing "corner cases"
    (is (eq [], (jsv! '(conj!))))
    (is (eq [1 2], (jsv! '(conj! nil 1 2)))))
  (testing "arrays"
    (is (eq [1 2 3 4] (jsv! '(conj! [1 2 3 4]))))
    (is (eq [1 2 3 4] (jsv! '(conj! [1 2 3] 4))))
    (is (eq [1 2 3 4] (jsv! '(let [x [1 2 3]]
                               (conj! x 4)
                               x))))
    (is (eq [1 2 3 4] (jsv! '(conj! [1 2] 3 4))))
    (is (eq [1 2 3 4] (jsv! '(let [x [1 2]]
                               (conj! x 3 4)
                               x)))))
  (testing "lists"
    (is (eq '(1 2 3 4) (jsv! '(conj '(1 2 3 4)))))
    (is (eq '(1 2 3 4) (jsv! '(conj '(2 3 4) 1))))
    (is (eq '(1 2 3 4) (jsv! '(let [x '(2 3 4)]
                                (conj! x 1)
                                x))))
    (is (eq '(1 2 3 4) (jsv! '(conj! '(3 4) 2 1))))
    (is (eq '(1 2 3 4) (jsv! '(let [x '(3 4)]
                                (conj! x 2 1)
                                x)))))
  (testing "sets"
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(conj! #{1 2 3 4}))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(conj! #{1 2 3} 4))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(let [x #{1 2 3}]
                                             (conj! x 4)
                                             x))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(conj! #{1 2} 3 4))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(let [x #{1 2}]
                                             (conj! x 3 4)
                                             x)))))
  (testing "objects"
    (is (eq #js {:a "b" :c "d"} (jsv! '(conj! {:a "b" :c "d"}))))
    (is (eq #js {"1" 2 "3" 4} (jsv! '(conj! {"1" 2} ["3" 4]))))
    (is (eq #js {"1" 2 "3" 4} (jsv! '(let [x {"1" 2}]
                                       (conj! x ["3" 4])
                                       x))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(conj! {"1" 2} ["3" 4] ["5" 6]))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(let [x {"1" 2}]
                                             (conj! x ["3" 4] ["5" 6])
                                             x)))))
  (testing "maps"
    (is (eq (js/Map. #js [#js ["a" "b"] #js ["c" "d"]])
            (jsv! '(conj! (js/Map. [["a" "b"] ["c" "d"]])))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(conj! (js/Map. [[1 2]]) [3 4]))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(let [x (js/Map. [[1 2]])]
                     (conj! x [3 4])))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(conj! (js/Map. [[1 2]]) [3 4] [5 6]))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(let [x (js/Map. [[1 2]])]
                     (conj! x [3 4] [5 6])
                     x)))))
  (testing "single arg returns the coll itself, like CLJS"
    (is (true? (jsv! '(let [m {}] (identical? m (conj! m))))))))

(deftest disj-meta-test
  (testing "disj preserves metadata"
    (is (eq {:m 1} (jsv! '(meta (disj (with-meta #{1 2 3} {:m 1}) 1 2 3))))))
  (testing "membership of compound elements is by reference, only = is deep"
    (is (false? (jsv! '(contains? #{[1 2]} [1 2]))))
    (is (true? (jsv! '(let [v [1 2]] (contains? #{v} v)))))))

(deftest contains?-test
  (testing "corner cases"
    (is (false? (jsv! '(contains? nil nil))))
    (is (false? (jsv! '(contains? 1 nil))))
    (is (false? (jsv! '(contains? 1 1))))
    (is (false? (jsv! '(contains? "foo" "foo"))))
    (is (false? (jsv! '(contains? "foo" nil)))))
  (testing "arrays"
    (is (true? (jsv! '(contains? [1 2 3] 0))))
    (is (true? (jsv! '(contains? [1 2 3] 1))))
    (is (true? (jsv! '(contains? [1 2 3] 2))))
    (is (false? (jsv! '(contains? [1 2 3] 3)))))
  (testing "sets"
    (is (false? (jsv! '(contains? #{1 2 3} 0))))
    (is (true? (jsv! '(contains? #{1 2 3} 1))))
    (is (true? (jsv! '(contains? #{1 2 3} 2))))
    (is (true? (jsv! '(contains? #{1 2 3} 3))))
    (is (true? (jsv! '(contains? #{1 2 3 nil} nil)))))
  (testing "objects"
    (is (true? (jsv! '(contains? {:a 1} :a))))
    (is (false? (jsv! '(contains? {:a 1} :b)))))
  (testing "maps"
    (is (true? (jsv! '(contains? (js/Map. [[:a 1]]) :a))))
    (is (false? (jsv! '(contains? (js/Map. [[:a 1]]) :b)))))
  (testing "strings are indexed by integer"
    (is (true? (jsv! '(contains? "abc" 0))))
    (is (true? (jsv! '(contains? "abc" 2))))
    (is (false? (jsv! '(contains? "abc" 3))))
    (is (false? (jsv! '(contains? "abc" -1))))
    (is (false? (jsv! '(contains? "abc" 1.5))))
    (is (false? (jsv! '(contains? "abc" "a"))))))

(deftest hash-map-test
  (is (eq {} (jsv! '(hash-map))))
  (is (eq {:a 1 :b 2} (jsv! '(hash-map :a 1 :b 2))))
  (is (eq {:x 10} (jsv! '(array-map :x 10))))
  (is (true? (jsv! '(= {:a 1 :b 2} (hash-map :a 1 :b 2)))))
  (is (eq {:a 1 :b 2} (jsv! '(apply hash-map [:a 1 :b 2])))))

(deftest refer-shadows-core-tag-test
  (testing "a :refer that shadows a tagged-return core fn disables get inlining"
    (is (str/includes?
         (jss! "(ns foo (:require [\"my-maps\" :refer [hash-map]])) (get (hash-map 1 2) 1)")
         "squint_core.get"))
    (is (str/includes?
         (jss! "(ns foo (:refer-clojure :exclude [hash-map]) (:require [\"my-maps\" :refer [hash-map]])) (get (hash-map 1 2) 1)")
         "squint_core.get"))
    (is (str/includes?
         (jss! "(ns foo (:require [\"my-maps\" :refer [hash-map]])) (def m (hash-map 1 2)) (get m 1)")
         "squint_core.get")))
  (testing ":refer-clojure :exclude alone disables the core var"
    (is (not (str/includes?
              (jss! "(ns foo (:refer-clojure :exclude [hash-map])) (defn hash-map [] 1) (get (hash-map) 1)")
              "squint_core.hash_map"))))
  (testing "core hash-map keeps the property-access fast path"
    (is (str/includes? (jss! "(get (hash-map :a 1) :a)") "[\"a\"]"))
    (is (str/includes? (jss! "(let [m {:a 1}] (get m :a))") "[\"a\"]"))))

(deftest assoc-test
  (testing "arrays"
    (is (eq [1 2 8 4] (jsv! '(assoc [1 2 3 4] 2 8))))
    (is (eq [6 2 8 4] (jsv! '(assoc [1 2 3 4] 2 8 0 6)))))
  (testing "objects"
    (is (eq #js {"1" 2 "3" 4} (jsv! '(assoc {"1" 2} "3" 4))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(assoc {"1" 2} "3" 4 "5" 6)))))
  (testing "object-tagged binding with a dynamic key uses a computed property"
    (is (eq #js {"a" 1 "k7" 99}
            (jsv! '(let [m {:a 1} k :k7] (assoc m k 99)))))
    (is (eq #js {"a" 1 "x" 5 "y" 6}
            (jsv! '(let [m {:a 1} k :x v 5] (assoc m k v :y 6))))))
  (testing "object-literal spread fast path preserves metadata"
    (is (eq {:x 9} (jsv! '(let [m ^{:x 9} {:a 1}] (meta (assoc m :b 2)))))))
  (testing "a vector index is validated, like CLJS"
    (is (eq [9 0] (jsv! '(assoc [9] 1 0))))
    (is (eq [9 0 5] (jsv! '(assoc [9] 1 0 2 5))))
    (is (thrown? js/Error (jsv! '(assoc [] 1 0))))
    (is (thrown? js/Error (jsv! '(assoc [] -1 0))))
    (is (thrown? js/Error (jsv! '(assoc [] :a 1)))))
  (testing "assoc on false throws, only nil puns to an empty map"
    (is (eq #js {"a" 1} (jsv! '(assoc nil :a 1))))
    (is (thrown? js/Error (jsv! '(assoc false :a 1)))))
  (testing "maps"
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(assoc (js/Map. [[1 2]]) 3 4))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(assoc (js/Map. [[1 2]]) 3 4 5 6)))))
  (testing "other types"
    (is (thrown? js/Error (jsv! '(assoc! "foo" 1 2))))))

(deftest iife-yield-test
  (is (= 2 (jsv! "(defn ^:gen g [] (assoc {:a 1} :b (js-yield 1))) (let [it (g)] (.next it) (:b (.-value (.next it 2))))")))
  (is (= 2 (jsv! "(defn ^:gen g [] (get {:a 1} :b (js-yield 1))) (let [it (g)] (.next it) (.-value (.next it 2)))"))))

(deftest assoc-bang-index-test
  (testing "assoc! validates a vector index, like assoc"
    (is (eq [9 0] (jsv! "(assoc! [9] 1 0)")))
    (is (thrown? js/Error (jsv! "(assoc! [] 1 0)")))
    (is (thrown? js/Error (jsv! "(assoc! [] -1 0)")))
    (is (thrown? js/Error (jsv! "(assoc! [0 1 2] 4 4)")))))

(deftest assoc-arity-test
  (testing "assoc without a value throws, like Clojure"
    (is (thrown? js/Error (jsv! "(apply assoc {} [:a])")))
    (is (thrown? js/Error (jsv! "(apply assoc! {} [:a])")))
    (is (thrown? js/Error (jsv! "(apply assoc {:a 1} [:b 2 :c])"))))
  (testing "assoc with an even argument count fails at compile time"
    (is (thrown? js/Error (squint/compile-string "(assoc {} :b)")))
    (is (thrown? js/Error (squint/compile-string "(assoc! {} :b)")))))

(deftest assoc!-test
  (testing "arrays"
    (is (eq [1 2 8 4] (jsv! '(assoc! [1 2 3 4] 2 8))))
    (is (eq [1 2 8 4] (jsv! '(let [x [1 2 3 4]]
                               (assoc! x 2 8)
                               x))))
    (is (eq [6 2 8 4] (jsv! '(assoc! [1 2 3 4] 2 8 0 6))))
    (is (eq [6 2 8 4] (jsv! '(let [x [1 2 3 4]]
                               (assoc! x 2 8 0 6)
                               x)))))
  (testing "objects"
    (is (eq #js {"1" 2 "3" 4} (jsv! '(assoc! {"1" 2} "3" 4))))
    (is (eq #js {"1" 2 "3" 4} (jsv! '(let [x {"1" 2}]
                                       (assoc! x "3" 4)
                                       x))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(assoc! {"1" 2} "3" 4 "5" 6))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(let [x {"1" 2}]
                                             (assoc! x "3" 4 "5" 6)
                                             x)))))
  (testing "maps"
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(assoc! (js/Map. [[1 2]]) 3 4))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(let [x (js/Map. [[1 2]])]
                     (assoc! x 3 4)
                     x))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(assoc! (js/Map. [[1 2]]) 3 4 5 6))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(let [x (js/Map. [[1 2]])]
                     (assoc! x 3 4 5 6)
                     x)))))
  (testing "other types"
    (is (thrown? js/Error (jsv! '(assoc! "foo" 1 2)))))
  (testing "a non-plain object is associative"
    (is (eq 1 (jsv! '(let [o (js/eval "class Foo { }; new Foo()")]
                       (assoc! o :foo 1)
                       (get o :foo)))))
    (is (eq 1 (jsv! '(let [o (js/Object.create nil)]
                       (assoc! o :foo 1)
                       (get o :foo)))))))

(deftest assoc-in-test
  (testing "happy path"
    (is (eq #js {"1" 3}
            (jsv! '(assoc-in nil ["1"] 3))))
    (is (eq #js {"1" 3}
            (jsv! '(assoc-in {"1" 2} ["1"] 3))))
    (is (eq #js {"1" #js [(js/Map. #js [#js [8 9]])]}
            (jsv! '(assoc-in {"1" [(js/Map. [[8 5]])]}
                             ["1" 0 8]
                             9))))
    (is (eq true (jsv! '(let [x (js/Map. [[8 5]])
                              y [x]
                              z {"1" y}
                              z* (assoc-in z ["1" 0 8] 9)
                              y* (get z* "1")
                              x* (get y* 0)]
                          (and (not= x y*)
                               (not= y y*)
                               (not= z z*))))))
    (is (eq {:foo {:bar :baz}} (jsv! (assoc-in {} [:foo :bar] :baz)))))
  (testing "invalid data in path"
    (is (thrown? js/Error (jsv! '(assoc-in "foo" [0] 2))))
    (is (eq #js {"0" #js {"1" 2}, "1" "foo"} (jsv! '(assoc-in {"1" "foo"} [0 1] 2)))))
  (testing "nil levels become maps"
    (is (eq #js {:a #js {:b 1}} (jsv! '(assoc-in {:a nil} [:a :b] 1))))
    (is (eq #js [#js {:a 1}] (jsv! '(assoc-in [] [0 :a] 1))))
    (is (eq true (jsv! '(instance? js/Map (get (assoc-in (js/Map.) [:a :b] 1) :a))))))
  (testing "0 and false levels and a false root throw"
    (is (thrown? js/Error (jsv! '(assoc-in {:a 0} [:a :b] 1))))
    (is (thrown? js/Error (jsv! '(assoc-in {:a false} [:a :b] 1))))
    (is (thrown? js/Error (jsv! '(assoc-in false [:a] 1))))))

(deftest assoc-in!-test
  (testing "happy path"
    (is (eq #js {"1" 3}
            (jsv! '(let [x {"1" 2}]
                     (assoc-in! x ["1"] 3)
                     x))))
    (is (eq true (jsv! '(let [x (js/Map. [[8 5]])
                              y [x]
                              z {"1" y}
                              z* z]
                          (assoc-in! z ["1" 0 8] 9)
                          (and (= x (get (get z "1") 0))
                               (= y (get z "1"))
                               (= z z*)))))))
  (is (eq #js {"0" #js {"1" 2}, "1" "foo"} (jsv! '(assoc-in! {"1" "foo"} [0 1] 2))))
  (testing "invalid data in path"
    (is (thrown? js/Error (jsv! '(assoc-in! "foo" [0] 2)))))
  (testing "nil levels become maps"
    (is (eq #js {:a #js {:b 1}} (jsv! '(assoc-in! {:a nil} [:a :b] 1))))
    (is (eq #js [#js {:a 1}] (jsv! '(assoc-in! [] [0 :a] 1))))
    (is (eq true (jsv! '(instance? js/Map (get (assoc-in! (js/Map.) [:a :b] 1) :a))))))
  (testing "immutable in the middle"
    (is (eq #js {:a #js {:b 3}} (jsv! '(assoc-in! (doto {:a {:b 2}} (js/Object.freeze)) [:a :b] 3))))))

(deftest get-test
  (testing "corner cases"
    (is (nil? (jsv! '(get nil nil))))
    (is (nil? (jsv! '(get nil 0))))
    (is (nil? (jsv! '(get 1 nil))))
    (is (nil? (jsv! '(get "1" nil))))
    (is (nil? (jsv! '(get true nil))))
    (is (nil? (jsv! '(get :foo nil)))))
  (testing "maps"
    (is (eq nil (jsv! '(get (js/Map. [["my-key" 1]]) nil))))
    (is (eq 1 (jsv! '(get (js/Map. [["my-key" 1]]) "my-key"))))
    (is (identical? js/undefined (jsv! '(get (js/Map. [["my-key" 1]]) "bad-key"))))
    (is (eq 3 (jsv! '(get (js/Map. [["my-key" 1]]) "bad-key" 3))))
    (is (identical? nil (jsv! '(get (js/Map. [[:my-key nil]]) :my-key)))))
  (testing "arrays"
    (is (eq nil (jsv! '(get ["val1" "val2" "val3"] nil))))
    (is (eq "val2" (jsv! '(get ["val1" "val2" "val3"] 1))))
    (is (identical? js/undefined (jsv! '(get ["val1" "val2" "val3"] 10))))
    (is (eq "val2" (jsv! '(get ["val1" "val2" "val3"] 10 "val2"))))
    (is (identical? nil (jsv! '(get [nil] 0)))))
  (testing "sets"
    (is (eq nil (jsv! '(get #{1 2 3} 0))))
    (is (eq nil (jsv! '(get #{1 2 3 nil} nil))))
    (is (eq 1 (jsv! '(get #{1 2 3} 1))))
    (is (eq 2 (jsv! '(get #{1 2 3} 2))))
    (is (eq 3 (jsv! '(get #{1 2 3} 3)))))
  (testing "objects"
    (is (eq nil (jsv! '(get {"my-key" 1} nil))))
    (is (eq 1 (jsv! '(get {"my-key" 1} "my-key"))))
    (is (identical? js/undefined (jsv! '(get {"my-key" 1} "bad-key"))))
    (is (eq 3 (jsv! '(get {"my-key" 1} "bad-key" 3))))
    (is (identical? nil (jsv! '(get {"my-key" nil} "my-key")))))
  (testing "arbitrary get method"
    (is (eq 1 (jsv! '(get (js/eval "class Foo { get() { return 1;} }; new Foo()") :foo))))))

(deftest first-test
  (is (nil? (jsv! '(first nil))))
  (is (nil? (jsv! '(first []))))
  (is (nil? (jsv! '(first #{}))))
  (is (nil? (jsv! '(first {}))))
  (is (nil? (jsv! '(first (js/Map. [])))))
  (is (= 1 (jsv! '(first [1 2 3]))))
  (is (= 1 (jsv! '(first #{1 2 3}))))
  (is (eq #js [1 2] (jsv! '(first (js/Map. [[1 2] [3 4]])))))
  (is (eq "a" (jsv! '(first "abc"))))
  ;; keywords are translated to strings
  (is (eq "a" (jsv! '(first :abd)))))

(deftest ffirst-test
  (is (= "f" (jsv! '(ffirst ["foo"]))))
  (is (= "f" (jsv! '(ffirst "foo")))))

(deftest rest-test
  (is (eq () (jsv! '(vec (rest nil)))))
  (is (eq () (jsv! '(vec (rest [])))))
  (is (eq () (jsv! '(vec (rest #{})))))
  (is (eq () (jsv! '(vec (rest {})))))
  (is (eq () (jsv! '(vec (rest (js/Map. []))))))
  (is (eq #js [2 3] (jsv! '(vec (rest [1 2 3])))))
  (is (eq #{2 3} (jsv! '(vec (rest #{1 2 3})))))
  (is (eq #js [#js [3 4]] (jsv! '(vec (rest (js/Map. [[1 2] [3 4]]))))))
  (is (eq '("b" "c") (jsv! '(vec (rest "abc")))))
  (is (= 1 (jsv! '(first (rest (range))))) "infinite rest"))


(deftest last-test
  (is (nil? (jsv! '(last nil))))
  (is (nil? (jsv! '(last []))))
  (is (nil? (jsv! '(last {}))))
  (is (nil? (jsv! '(last #{}))))
  (is (nil? (jsv! '(last (js/Map.)))))
  (is (nil? (jsv! '(last (map inc nil)))) "lazy iterable")
  (is (= 4 (jsv! '(last [1 2 3 4]))))
  (is (eq ["d" 4] (jsv! '(last {:a 1 :b 2 :c 3 :d 4}))))
  (is (#{1 2 3 4} (jsv! '(last #{1 2 3 4}))))
  (is (eq ["d" 4] (jsv! '(last (js/Map. [[:a 1] [:b 2] [:c 3] [:d 4]])))))
  (is (= 4 (jsv! '(last (range 5))))))

(deftest reduce-test
  (testing "no val"
    (is (= 10 (jsv! '(reduce + (range 5)))))
    (is (= 3 (jsv! '(reduce #(if (< %2 3)
                               (+ %1 %2)
                               (reduced %1))
                            (range 5))))
        "reduced early")
    (is (= 6 (jsv! '(reduce #(if (< %2 4)
                               (+ %1 %2)
                               (reduced %1))
                            (range 5))))
        "reduced last el")
    (is (= 0 (jsv! '(reduce #(reduced %1)
                            (range 5))))
        "reduced first el"))
  (testing "val"
    (is (= 15 (jsv! '(reduce #(+ %1 %2) 5 (range 5)))))
    (is (= 8 (jsv! '(reduce #(if (< %2 3)
                               (+ %1 %2)
                               (reduced %1))
                            5
                            (range 5))))
        "reduced early")
    (is (= 11 (jsv! '(reduce #(if (< %2 4)
                                (+ %1 %2)
                                (reduced %1))
                             5
                             (range 5))))
        "reduced last el")
    (is (= 5 (jsv! '(reduce #(reduced %1)
                            5
                            (range 5))))
        "reduced first el")
    (is (= 5 (jsv! '(reduce #(+ %2 %1) (reduced 5) (range 5))))
        "reduced val"))
  (testing "sets"
    (is (= 10 (jsv! '(reduce #(+ %1 %2) #{1 2 3 4})))))
  (testing "maps"
    (is (= 10 (jsv! '(reduce #(+ %1 (second %2))
                             0
                             (js/Map. [[:a 1] [:b 2] [:c 3] [:d 4]]))))))
  (testing "objects"
    (is (= 10 (jsv! '(reduce #(+ %1 (second %2))
                             0
                             (js/Object.entries {:a 1 :b 2 :c 3 :d 4})))))
    (is (= 10 (jsv! '(reduce #(+ %1 %2)
                             0
                             (js/Object.values {:a 1 :b 2 :c 3 :d 4})))))
    (is (= 10 (jsv! '(reduce #(+ %1 (second %2))
                             0
                             {:a 1 :b 2 :c 3 :d 4})))))
  (testing "empty coll"
    (is (= 0 (jsv! '(reduce + []))))))

(deftest reduced-test
  (is (jsv! '(reduced? (reduced 5))))
  (is (= 4 (jsv! '(deref (reduced 4))))))

(deftest reductions-test
  (testing "lazy"
    (is (eq (vec (take 10 (reductions + (range))))
            (jsv! `(vec (take 10 (reductions + (range))))))
        "Returns a lazy sequence"))
  (testing "no val"
    (is (eq (vec (reductions + [1 1 1 1])) (jsv! '(vec (reductions + [1 1 1 1])))))
    (is (eq (vec (reductions #(if (< %2 3)
                                (+ %1 %2)
                                (reduced %1))
                             (range 5)))
            (jsv! '(vec (reductions #(if (< %2 3)
                                       (+ %1 %2)
                                       (reduced %1))
                                    (range 5)))))
        "reduced early")
    (is (eq (reduce #(if (< %2 4)
                       (+ %1 %2)
                       (reduced %1))
                    (range 5))
            (jsv! '(reduce #(if (< %2 4)
                              (+ %1 %2)
                              (reduced %1))
                           (range 5))))
        "reduced last el")
    (is (eq (vec (reductions (fn [x _] (reduced x))
                             (range 5)))
            (jsv! '(vec (reductions (fn [x _] (reduced x))
                                    (range 5)))))
        "reduced first el"))
  (testing "val"
    (is (eq (vec (reductions conj [] '(1 2 3)))
            (jsv! '(vec (reductions conj [] '(1 2 3)))))))
  (testing "sets"
    (is (eq (vec (reductions #(+ %1 %2) #{1 2 3 4}))
            (jsv! '(vec (reductions #(+ %1 %2) #{1 2 3 4}))))))
  (testing "maps"
    (is (eq (vec (reductions #(+ %1 (second %2))
                             0
                             {:a 1, :b 2, :c 3, :d 4}))
            (jsv! '(vec (reductions #(+ %1 (second %2))
                                    0
                                    (js/Map. [[:a 1] [:b 2] [:c 3] [:d 4]])))))))
  (testing "objects"
    (is (eq (vec (reductions #(+ %1 (second %2))
                             0
                             {:a 1, :b 2, :c 3, :d 4}))
            (jsv! '(vec (reductions #(+ %1 (second %2))
                                    0
                                    (js/Object.entries {:a 1, :b 2, :c 3, :d 4}))))))
    (is (eq (vec (reductions #(+ %1 %2)
                             0
                             (vals {:a 1 :b 2 :c 3 :d 4})))
            (jsv! '(vec (reductions #(+ %1 %2)
                                    0
                                    (js/Object.values {:a 1 :b 2 :c 3 :d 4}))))))
    (is (eq (vec (reductions #(+ %1 (second %2))
                             0
                             {:a 1, :b 2, :c 3, :d 4}))
            (jsv! '(vec (reductions #(+ %1 (second %2))
                                    0
                                    {:a 1 :b 2 :c 3 :d 4}))))))
  (testing "empty coll"
    (is (eq (vec (reductions + '())) (jsv! '(vec (reductions + '())))))
    (is (eq (vec (reductions + [])) (jsv! '(vec (reductions + []))))))
  (testing "composability"
    ;; https://clojuredocs.org/clojure.core/reductions#example-58bdd686e4b01f4add58fe6b
    (is (eq (vec (take 3 (as-> (repeat {:height 50}) posts
                           (map #(assoc %1 :offset %2)
                                posts
                                (reductions + 0 (map :height posts))))))
            (jsv! '(vec (take 3 (as-> (repeat {:height 50}) posts
                                  (map #(assoc %1 :offset %2)
                                       posts
                                       (reductions + 0 (map :height posts))))))))))
  (testing "lazy-reusage"
    (is (= 100 (jsv! '(do (def a (atom []))
                          (defn spy [x] (swap! a conj x) x)
                          (vec (reductions + (map spy (range 100))))
                          (count @a)))))
    (is (eq (do
              (let [ xs (reductions + (range 3))]
                [(count xs) (count xs)]))
            (jsv! '(do
                     (let [ xs (reductions + (range 3))]
                       [(count xs) (count xs)])))))
    ;; chunked realization: taking 10 realizes a full 32-element chunk, like CLJS
    (is (eq 32
            (jsv! '(do (let [a (atom [])
                             spy (fn [x] (swap! a conj x) x)]
                         (doall (take 10 (reductions + (map spy (range)))))
                         (count @a)))))))
  (testing "stack consumptions"
    (is (= 49995000 (jsv! '(last (reductions + (range 10000))))))))

(deftest sequential?-test
  (testing "vectors, lists and seqs are sequential"
    (is (true? (jsv! '(sequential? [1 2]))))
    (is (true? (jsv! '(sequential? '(1 2)))))
    (is (true? (jsv! '(sequential? (range 3)))))
    (is (true? (jsv! '(sequential? (seq "ab")))))
    (is (true? (jsv! '(sequential? (cons 1 [2]))))))
  (testing "sets, maps, strings and scalars are not sequential"
    (is (false? (jsv! '(sequential? #{1 2}))))
    (is (false? (jsv! '(sequential? (sorted-set 1 2)))))
    (is (false? (jsv! '(sequential? {:a 1}))))
    (is (false? (jsv! '(sequential? "ab"))))
    (is (false? (jsv! '(sequential? :a))))
    (is (false? (jsv! '(sequential? 1))))
    (is (false? (jsv! '(sequential? nil))))))

(deftest iterable-rejects-opaque-instance-test
  (testing "a class instance without a native iterator or ISeqable is not iterable, and never leaks its fields"
    (is (thrown? js/Error (jsv! '(into [] (atom 1)))))
    (is (thrown? js/Error (jsv! '(reduce (fn [a _] a) 0 (atom 1)))))
    (is (thrown? js/Error (jsv! '(vec (remove nil? (js/Date.))))))
    (is (eq '([:a 1] [:b 2]) (jsv! '(seq {:a 1 :b 2}))))
    (is (= 1 (jsv! '(do (defrecord R [x]) (count (into [] (->R 1)))))))))

(deftest seq-test
  (is (eq '("a" "b" "c") (jsv! '(seq "abc"))))
  (is (eq '(1 2 3) (jsv! '(seq [1 2 3]))))
  (is (eq '([:a 1] [:b 2]) (jsv! '(seq {:a 1 :b 2}))))
  (is (eq '(1 2 3) (jsv! '(sort (seq #{1 2 3})))))
  (is (eq '(-2.5 1 3 4) (jsv! '(seq (sorted-set 3.0 1.0 -2.5 4.0)))))
  (is (eq '([1 2] [3 4]) (jsv! '(seq (js/Map. [[1 2] [3 4]])))))
  (testing "seq of a map is a non-map sequence, whatever the map representation"
    (is (false? (jsv! '(map? (seq {:a 1})))))
    (is (false? (jsv! '(map? (seq (sorted-map :a 1))))))
    (is (false? (jsv! '(map? (seq (js/Map. [[1 2]]))))))
    (is (eq '(:a :b :c) (jsv! '(vec (map key (seq (sorted-map :c 3 :a 1 :b 2))))))))
  (testing "empty"
    (is (nil? (jsv! '(seq nil))))
    (is (nil? (jsv! '(seq []))))
    (is (nil? (jsv! '(seq {}))))
    (is (nil? (jsv! '(seq #{}))))
    (is (nil? (jsv! '(seq (js/Map.)))))
    (is (nil? (jsv! '(seq (map inc []))))))
  (is (eq #js [0 2 4 6 8]
          (jsv! '(loop [evens []
                        nums (range 10)]
                   (if-some [x (first nums)]
                     (recur (if (case x
                                  (0 2 4 6 8 10) true
                                  false)
                              (conj evens x)
                              evens)
                            (rest nums))
                     evens))))))

(deftest cons-test
  (is (eq [0] (jsv! '(vec (cons 0 nil)))))
  (is (eq [0 1 2 3 4] (jsv! '(vec (cons 0 [1 2 3 4])))))
  (is (eq [0 1 2 3 4] (jsv! '(vec (cons 0 (map inc (range 4)))))))
  (is (.has (jsv! '(into #{} (cons 0 #{1 2 3 4}))) 0))
  (is (eq [0 [:a 1] [:b 2]] (jsv! '(vec (cons 0 {:a 1 :b 2})))))
  (is (eq [0 [:a 1] [:b 2]] (jsv! '(vec (cons 0 (js/Map. [[:a 1] [:b 2]]))))))
  (testing "compares equal to a vector or list of the same elements"
    (is (true? (jsv! '(= (cons 1 [2 3]) [1 2 3]))))
    (is (true? (jsv! "(= (cons 1 [2 3]) '(1 2 3))")))
    (is (false? (jsv! '(= (cons 1 [2 3]) [1 2]))))))

(deftest map-test
  (is (eq [1 2 3 4 5] (jsv! '(vec (map inc [0 1 2 3 4])))))
  (is (every? (set (jsv! '(map inc #{0 1 2 3 4})))
              [1 2 3 4 5]))
  (is (eq [[:a 1] [:b 2]]
          (jsv! '(vec (map #(vector (first %) (inc (second %)))
                           {:a 0 :b 1})))))
  (is (eq ["A" "B" "C"]
          (jsv! '(vec (map #(.toUpperCase %) "abc")))))
  (is (eq [[0 1] [1 2] [2 3] [3 4] [4 5]]
          (jsv! '(vec (map #(vector (first %) (inc (second %)))
                           (-> [[0 0] [1 1] [2 2] [3 3] [4 4]]
                               (js/Map.)))))))
  (testing "nil"
    (is (eq () (jsv! '(vec (map inc nil)))))
    (is (eq () (jsv! '(vec (map inc js/undefined))))))
  (testing "multiple colls"
    (is (eq [4 6] (jsv! '(vec (map + [1 2] [3 4])))))
    (testing "reusing seq"
      (is (eq [2 2] (jsv! '(let [sum (map + [1 2] [3 4])]
                             [(count sum) (count sum)])))))
    (is (eq [4 6] (jsv! '(vec (map + [1 2] [3 4])))))
    (is (eq ["1y" "2o"] (jsv! '(vec (map str [1 2] "yolo")))))
    (is (eq [[1 4 7] [2 5 8] [3 6 9]]
            (jsv! '(vec (apply map vector [[1 2 3] [4 5 6] [7 8 9]])))))
    (is (eq [[1,4],[2,5],[3,6]]
            (jsv! '(vec (map vector [1 2 3] [4 5 6 7 8 9])))))
    (is (eq []
            (jsv! '(vec (map vector nil nil nil))))))
  (testing "transducer"
    (is (eq (transduce (map inc) + 0 [1 2 3])
            (jsv! '(transduce (map inc) + 0 [1 2 3]))))))

(deftest mapv-test
  (is (true? (jsv! '(vector? (mapv inc [0 1 2 3 4])))))
  (is (eq ["A" "B" "C"]
          (jsv! '(mapv #(.toUpperCase %) "abc"))))
  (is (eq ["A" "B" "C"]
          (jsv! '(mapv :value [{:value "A"} {:value "B"} {:value "C"}]))))
  (testing "nil"
    (is (eq [] (jsv! '(mapv inc nil)))))
  (testing "multiple colls"
    (is (eq [4 6] (jsv! '(mapv + [1 2] [3 4]))))))

(deftest filter-test
  (is (eq [2 4 6 8] (jsv! '(vec (filter even? [1 2 3 4 5 6 7 8 9])))))
  (is (every? (set (jsv! '(vec (filter even? #{1 2 3 4 5 6 7 8 9}))))
              [2 4 6 8]))
  (is (eq [[:a 1]] (jsv! '(vec (filter #(= :a (first %)) {:a 1 :b 2})))))
  (testing "the transducer arity accepts a keyword or set as pred"
    (is (eq [{:a 1}] (jsv! '(into [] (filter :a) [{:a 1} {:b 2}]))))
    (is (eq [1 3] (jsv! '(into [] (filter #{1 3}) [1 2 3])))))
  (testing "nil"
    (is (eq () (jsv! '(vec (filter even? nil)))))
    (is (eq () (jsv! '(vec (filter even? js/undefined))))))
  (testing "truthiness"
    (is (eq [{:foo 0} {:foo ""}] (jsv! '(vec (filter :foo [{:foo 0} {:foo ""} {:foo false} {:foo nil}]))))))
  (testing "transducer"
    (is (eq #js [1 3 5 7 9] (jsv! '(into [] (filter odd?) (range 10)))))))

(deftest filterv-test
  (is (true? (jsv! '(vector? (filterv even? [1 2 3 4 5 6 7 8 9])))))
  (is (eq [[:a 1]] (jsv! '(filterv #(= :a (first %)) {:a 1 :b 2})))))

(deftest remove-test
  (is (eq [2 4 6 8] (jsv! '(vec (remove odd? [1 2 3 4 5 6 7 8 9])))))
  (is (every? (set (jsv! '(vec (remove odd? #{1 2 3 4 5 6 7 8 9}))))
              [2 4 6 8]))
  (is (eq [[:a 1]] (jsv! '(vec (remove #(not= :a (first %)) {:a 1 :b 2})))))
  (testing "nil"
    (is (eq () (jsv! '(vec (remove odd? nil)))))
    (is (eq () (jsv! '(vec (remove odd? js/undefined))))))
  (testing "transducer"
    (is (eq [2 4 6 8] (jsv! '(into [] (remove odd?) [1 2 3 4 5 6 7 8 9]))))))

(deftest map-indexed-test
  (is (eq [[0 0] [1 1] [2 2] [3 3] [4 4]]
          (jsv! '(vec (map-indexed vector [0 1 2 3 4])))))
  (is (= 20 (apply + (jsv! '(map-indexed + #{0 1 2 3 4})))))
  (is (eq [[0 :a 1] [1 :b 2]]
          (jsv! '(vec (map-indexed #(vector %1 (first %2) (inc (second %2)))
                                  {:a 0 :b 1})))))
  (is (eq [[0 "A"] [1 "B"] [2 "C"]]
          (jsv! '(vec (map-indexed #(vector %1 (.toUpperCase %2))
                                   "abc")))))
  (is (eq [[0 0 1] [1 1 2] [2 2 3] [3 3 4] [4 4 5]]
          (jsv! '(vec (map-indexed
                      #(vector %1 (first %2) (inc (second %2)))
                      (-> [[0 0] [1 1] [2 2] [3 3] [4 4]]
                          (js/Map.)))))))
  (testing "nil"
    (is (eq () (jsv! '(vec (map-indexed vector nil)))))
    (is (eq () (jsv! '(vec (map-indexed vector js/undefined))))))
  (testing "transducer"
    (is (eq [[0 10] [1 11] [2 12] [3 13] [4 14] [5 15] [6 16] [7 17] [8 18] [9 19]]
            (jsv! "(into [] (map-indexed vector) (range 10 20))")))))

(deftest complement-test
  (is (false? (jsv! '((complement (constantly true))))))
  (is (true? (jsv! '((complement (constantly false))))))
  (is (true? (jsv! '((complement (constantly false)) "with some" "args" 1 :a))))
  (is (true? (jsv! '(let [not-contains? (complement contains?)]
                       (not-contains? [2 3 4] 5)))))
  (is (false? (jsv! '(let [not-contains? (complement contains?)]
                        (not-contains? [2 3 4] 2)))))
  (is (true? (jsv! '(let [first-elem-not-1? (complement (fn [x] (= 1 (first x))))]
                       (first-elem-not-1? [2 3])))))
  (is (false? (jsv! '(let [first-elem-not-1? (complement (fn [x] (= 1 (first x))))]
                        (first-elem-not-1? [1 2]))))))

(deftest constantly-test
  (is (= "abc" (jsv! '((constantly "abc")))))
  (is (= 10 (jsv! '((constantly 10)))))
  (is (true? (jsv! '((constantly true)))))
  (is (nil? (jsv! '((constantly nil)))))
  (is (nil? (jsv! '((constantly nil) "with some" "args" 1 :a)))))

(deftest list?-test
  (is (true? (jsv! '(list? '(1 2 3 4)))))
  (is (true? (jsv! '(list? (list 1 2 3)))))
  (is (false? (jsv! '(list? nil))))
  (is (false? (jsv! '(list? [1 2 3]))))
  (is (false? (jsv! '(list? {:a :b}))))
  (is (false? (jsv! '(list? #{:a :b})))))

(deftest vector?-test
  (is (false? (jsv! '(vector? '(1 2 3 4)))))
  (is (false? (jsv! '(vector? nil))))
  (is (true? (jsv! '(vector? [1 2 3]))))
  (is (false? (jsv! '(vector? {:a :b}))))
  (is (false? (jsv! '(vector? #{:a :b})))))

(deftest vec-test
  (is (eq [] (jsv! '(vec))))
  (is (eq [] (jsv! '(vec []))))
  (is (eq [true [1]] (jsv! '(let [v (vec (conj nil 1))]
                              [(vector? v) v]))))
  (is (eq #js [0 1 2 3] (jsv! '(vec [0 1 2 3]))))
  (is (eq #js [0 1 2 3] (jsv! '(vec (range 4)))))
  (is (eq #{0 1 2 3} (jsv! '(vec #{0 1 2 3}))))
  (is (eq [["one" 1] ["two" 2]] (jsv! '(vec {:one 1 :two 2})))))

(deftest list-test
  (testing "creates a list of elements"
    (is (eq '(1 2 3) (jsv! '(list 1 2 3)))))
  (testing "accepts a single, numeric element in the list"
    (is (eq '(23) (jsv! '(list 23)))))
  (testing "creates an empty list"
    (is (eq '() (jsv! '(list))))
    (is (eq '() (jsv! "()")))
    (is (eq '() (jsv! "'()")))
    (is (eq '(1 2 3) (jsv! "'(1 2 3)")))))

(deftest instance-test
  (is (true? (jsv! '(instance? js/Array []))))
  (is (false? (jsv! '(instance? js/String []))))
  (is (true? (jsv! '(do (defn string? [x] (instance? js/String x)) (string? (new String "foo")))))))

(deftest concat-test
  (is (eq [] (jsv! '(vec (concat nil)))))
  (is (eq [1] (jsv! '(vec (concat nil [] [1])))))
  (is (eq [0 1 2 3 4 5 6 7 8 9] (jsv! '(vec (concat [0 1 2 3] [4 5 6] [7 8 9])))))
  (is (eq [["a" "b"] ["c" "d"] 2] (jsv! '(vec (concat {"a" "b" "c" "d"} [2])))))
  (testing "apply infinite seq to concat"
    (is (eq [1 2 3 1 2 3 1 2 3 1] (jsv! '(vec (take 10 (apply concat (repeat [1 2 3])))))))))

(deftest mapcat-test
  (is (eq [] (jsv! '(vec (mapcat identity nil)))))
  (is (eq [0 1 2 3 4 5 6 7 8 9] (jsv! '(vec (mapcat identity [[0 1 2 3] [4 5 6] [7 8 9]])))))
  (is (eq ["a" "b" "c" "d"] (jsv! '(vec (mapcat identity {"a" "b" "c" "d"})))))
  (testing "multiple colls"
    (is (eq ["a" 1 "b" 2] (jsv! '(vec (mapcat list [:a :b :c] [1 2]))))))
  (testing "transducer"
    (is (eq [1 1001 2 1002 3 1003] (jsv! '(into [] (mapcat (fn [x] [x (+ 1000 x)])) [1 2 3]))))))

(deftest laziness-test
  (is (eq ["right" "up" "left" "left" "down" "down" "right" "right" "right" "up" "up" "up" "left" "left" "left" "left" "down" "down" "down" "down"]
          (jsv! '(do (def directions
                       "Infite seq of directions through
                        spiral: :right :up :left :left :down, etc."
                       (let [dirs (cycle [[:right :up] [:left :down]])
                             amount (map inc (range))]
                         (mapcat (fn [[d1 d2] amount]
                                   (concat (repeat amount d1)
                                           (repeat amount d2)))
                                 dirs
                                 amount)))
                     (vec (take 20 directions)))))))

(deftest interleave-test
  (is (eq [] (jsv! '(vec (interleave)))))
  (is (eq [] (jsv! '(vec (interleave nil nil)))))
  (is (eq [] (jsv! '(vec (interleave [1 2] nil)))))
  (is (eq [] (jsv! '(vec (interleave [1 2 3] nil)))))
  (is (eq [] (jsv! '(vec (interleave [1 2 3] ["a" "b"] nil)))))
  (is (eq [1 "a" 2 "b"] (jsv! '(vec (interleave [1 2 3] ["a" "b"])))))
  (is (eq [1 "a" 2 "b" 3 "c"] (jsv! '(vec (interleave [1 2 3] ["a" "b" "c"])))))
  (is (eq [1 "a" 2 "b"] (jsv! '(vec (interleave [1 2] ["a" "b" "c"]))))))

(deftest interpose-test
  (is (eq [] (jsv! '(vec (interpose "," nil)))))
  (is (eq [1 ",", 2] (jsv! '(vec (interpose ",", [1 2])))))
  (is (eq [0 nil 1 nil 2] (jsv! '(vec (take 5 (interpose nil (range))))))))

(deftest select-keys-test
  (is (eq {:a 1 :b 2} (jsv! '(select-keys {:a 1 :b 2 :c 3} [:a :b]))))
  (let [m (jsv! '(select-keys (js/Map. [[:a 1] [:b 2] [:c 3]]) [:a :b]))]
    (is (instance? js/Map m))
    (is (= 1 (.get m "a")))
    (is (= 2 (.get m "b")))
    (is (not (.has m "c"))))
  (is (eq #js {} (jsv! '(select-keys nil []))))
  ;; nil-valued keys are kept (present), missing keys dropped
  (is (eq #js {:a nil :b 2} (jsv! '(select-keys {:a nil :b 2 :c 3} [:a :b :missing]))))
  (testing "nil ks gives an empty map, like CLJS"
    (is (eq {} (jsv! '(select-keys {:a 1} nil))))))

(deftest get-in-nil-path-test
  (is (eq {"a" 1} (jsv! '(get-in {:a 1} nil)))))

(deftest seq-fns-number-assert-test
  (testing "take, drop, take-last and drop-last assert a number count, like CLJS"
    (is (thrown? js/Error (jsv! '(take nil (range 3)))))
    (is (thrown? js/Error (jsv! '(into [] (take nil) (range 3)))))
    (is (thrown? js/Error (jsv! '(drop nil (range 3)))))
    (is (thrown? js/Error (jsv! '(drop-last nil (range 3)))))
    (is (thrown? js/Error (jsv! '(take-last nil (range 3)))))))

(deftest shape-throws-test
  (testing "non-collection arguments throw, like CLJS"
    (is (thrown? js/Error (jsv! '(nth [0 1 2] nil))))
    (is (thrown-with-msg? js/Error #"IStack.-pop" (jsv! '(pop {}))))
    (is (thrown-with-msg? js/Error #"IStack.-peek" (jsv! '(peek #{1}))))
    (is (thrown? js/Error (jsv! '(keys 0))))
    (is (thrown-with-msg? js/Error #"No value supplied for key" (jsv! '(hash-map :a))))
    (is (thrown? js/Error (jsv! '(seq (fn []))))))
  (testing "conj on a map takes entries or seqables of entries"
    (is (eq #js {"a" 0 "b" 1} (jsv! '(conj {:a 0} (list [:b 1])))))
    (is (thrown-with-msg? js/Error #"map entries" (jsv! '(conj {:a 0} (list :b 1)))))
    (is (thrown-with-msg? js/Error #"must be a pair" (jsv! '(conj {} []))))
    (is (thrown-with-msg? js/Error #"must be a pair" (jsv! '(merge {} [:foo]))))))

(deftest merge-non-coll-test
  (is (eq "foo" (jsv! '(merge "foo"))))
  (is (thrown? js/Error (jsv! '(merge "foo" {:a 1})))))

(deftest some-fn-test
  (is (false? (jsv! '((some-fn odd?) 2))))
  (is (true? (jsv! '((some-fn odd?) 2 3))))
  (is (= 0 (jsv! '((some-fn identity) 0))))
  (testing "some-fn accepts a keyword or set"
    (is (= 1 (jsv! '((some-fn :a) {:a 1}))))
    (is (= "x" (jsv! '((some-fn #{"x"}) "y" "x"))))))

(deftest cons-non-seqable-test
  (is (thrown? js/Error (jsv! '(cons 1 42))))
  (is (eq [1 "k"] (jsv! '(vec (cons 1 "k"))))))

(def ^:private foo-prelude
  "(defprotocol IGreet (-greet [x]))
   (defrecord Foo [a first-name] IGreet (-greet [this] (str \"hi \" first-name \" a=\" a)))
   (def f (->Foo 1 \"Rich\"))\n")

(defn- foo-rec [expr]
  (jsv! (str foo-prelude expr)))

(deftest defrecord-test
  (testing "fields are map entries"
    (is (= 1 (foo-rec "(:a f)")))
    (is (= "Rich" (foo-rec "(:first-name f)")))
    (is (= "nf" (foo-rec "(get f :zz :nf)")))
    (is (= 2 (foo-rec "(count f)")))
    (is (true? (foo-rec "(contains? f :a)")))
    (is (false? (foo-rec "(contains? f :zz)")))
    (is (eq ["a" "first-name"] (foo-rec "(vec (sort (keys f)))")))
    (is (eq ["a" 1] (foo-rec "(vec (find f :a))"))))
  (testing "protocol methods see bare fields, params shadow"
    (is (= "hi Rich a=1" (foo-rec "(-greet f)"))))
  (testing "value equality per type"
    (is (true? (foo-rec "(= f (->Foo 1 \"Rich\"))")))
    (is (false? (foo-rec "(= f (->Foo 2 \"Rich\"))")))
    (is (false? (foo-rec "(= f {:a 1 :first-name \"Rich\"})")))
    (is (false? (foo-rec "(= {:a 1 :first-name \"Rich\"} f)"))))
  (testing "assoc keeps the record type"
    (is (true? (foo-rec "(let [g (assoc f :a 5)] (and (record? g) (instance? Foo g) (= \"hi Rich a=5\" (-greet g))))")))
    (is (true? (foo-rec "(let [g (assoc f :extra 9)] (and (record? g) (= 9 (:extra g)) (not= g f)))"))))
  (testing "dissoc of a basis field demotes to a plain map"
    (is (true? (foo-rec "(let [g (dissoc f :a)] (and (not (record? g)) (map? g) (= \"Rich\" (:first-name g))))")))
    (is (true? (foo-rec "(let [g (dissoc (assoc f :extra 9) :extra)] (and (record? g) (= g f)))"))))
  (testing "factories"
    (is (true? (foo-rec "(let [g (map->Foo {:a 3 :first-name \"Bob\" :extra 7})] (and (record? g) (= 3 (:a g)) (= 7 (:extra g))))"))))
  (testing "conj, into, seq, reduce-kv"
    (is (true? (foo-rec "(record? (conj f [:b 2]))")))
    (is (= 2 (foo-rec "(:b (conj f [:b 2]))")))
    (is (= 1 (foo-rec "(:x (into f {:x 1}))")))
    (is (eq [["a" 1] ["first-name" "Rich"]] (foo-rec "(vec (sort-by first (map vec (seq f))))")))
    (is (eq ["a" "first-name"] (foo-rec "(vec (sort (reduce-kv (fn [acc k _] (conj acc k)) [] f)))"))))
  (testing "record? and the IRecord marker"
    (is (true? (foo-rec "(record? f)")))
    (is (false? (jsv! "(record? {})")))
    (is (false? (jsv! "(record? nil)")))
    (is (true? (foo-rec "(boolean (satisfies? IRecord f))"))))
  (testing "printing and empty"
    (is (= "#Foo{:a 1, :first-name \"Rich\"}" (foo-rec "(pr-str f)")))
    (is (nil? (foo-rec "(empty f)"))))
  (testing "merge and into keep the record type"
    (is (true? (foo-rec "(let [g (merge f {:b 2})] (and (record? g) (= 2 (:b g))))")))
    (is (true? (foo-rec "(let [g (into f {:b 2})] (and (record? g) (= 2 (:b g))))"))))
  (testing "munged field names keep their map keys"
    (is (true? (jsv! "(defrecord B [x-y]) (= 1 (:x-y (->B 1)))")))
    (is (= 1 (jsv! "(defrecord B [x-y]) (.-x-y (->B 1))")))
    (is (eq ["x-y"] (jsv! "(defrecord B [x-y]) (vec (keys (->B 1)))")))
    (is (true? (jsv! "(defrecord B [x-y]) (= (->B 1) (->B 1))")))
    (is (= 1 (jsv! "(defrecord B [x-y]) (.-x-y (assoc (->B 1) :other 2))")))))

(deftest record-js-interop-test
  (testing "JS iteration"
    (is (eq [["a" 1] ["b" 2]] (jsv! "(defrecord P [a b]) (vec (js/Array.from (->P 1 2)))"))))
  (testing "keys unpolluted"
    (is (eq ["a" "b"] (jsv! "(defrecord P [a b]) (vec (sort (keys (->P 1 2))))"))))
  (testing "count unaffected"
    (is (= 2 (jsv! "(defrecord P [a b]) (count (->P 1 2))"))))
  (testing "equality unaffected"
    (is (true? (jsv! "(defrecord P [a b]) (= (->P 1 2) (->P 1 2))"))))
  (testing "seq still works, now via the iterator"
    (is (true? (jsv! "(defrecord P [a b]) (boolean (seq (->P 1 2)))"))))
  (testing "printing unchanged"
    (is (= "#P{:a 1, :b 2}" (jsv! "(defrecord P [a b]) (pr-str (->P 1 2))")))))

(def ^:private my-map-prelude
  "(deftype MyMap [m]
     ILookup (-lookup [this k nf] (get m k nf))
     IAssociative (-assoc [this k v] (MyMap. (assoc m k v)))
                  (-contains-key? [this k] (contains? m k))
     IMap (-dissoc [this k] (MyMap. (dissoc m k)))
     ICounted (-count [this] (count m))
     IKVReduce (-kv-reduce [this f init] (reduce-kv f init m))
     ICollection (-conj [this x] (MyMap. (conj m x)))
     IEmptyableCollection (-empty [this] (MyMap. {}))
     IEquiv (-equiv [this other] (and (instance? MyMap other) (= m (.-m other))))
     ISeqable (-seq [this] (seq m)))
   (def x (MyMap. {:a 1 :b 2}))\n")

(defn- my-map [expr]
  (jsv! (str my-map-prelude expr)))

(deftest map-protocols-test
  (testing "a type implementing the map-facing protocols works with the core fns"
    (is (= 1 (my-map "(get x :a)")))
    (is (= "nf" (my-map "(get x :zz :nf)")))
    (is (= 2 (my-map "(:b x)")))
    (is (true? (my-map "(let [y (assoc x :c 3)] (and (instance? MyMap y) (= 3 (get y :c))))")))
    (is (= 4 (my-map "(get (assoc x :c 3 :d 4) :d)")))
    (is (true? (my-map "(contains? x :a)")))
    (is (false? (my-map "(contains? x :zz)")))
    (is (true? (my-map "(let [y (dissoc x :a)] (and (instance? MyMap y) (nil? (get y :a)) (= 1 (count y))))")))
    (is (= 2 (my-map "(count x)")))
    (is (= 3 (my-map "(reduce-kv (fn [acc _ v] (+ acc v)) 0 x)")))
    (is (= 5 (my-map "(get (conj x [:e 5]) :e)")))
    (is (= 0 (my-map "(count (empty x))")))
    (is (true? (my-map "(= x (MyMap. {:a 1 :b 2}))")))
    (is (false? (my-map "(= x (MyMap. {:a 9}))")))
    (is (false? (my-map "(= x {:a 1 :b 2})")))
    (is (eq ["a" "b"] (my-map "(vec (map first (seq x)))")))
    (is (true? (my-map "(boolean (satisfies? ILookup x))")))
    (is (false? (my-map "(boolean (satisfies? ILookup {}))"))))
  (testing "assoc-in and update-in walk through -lookup and rebuild through -assoc"
    (is (= 2 (my-map "(get-in (MyMap. {:x (MyMap. {:y 1})}) [:x :y :zz] 2)")))
    (is (= 99 (my-map "(get-in (assoc-in (MyMap. {:x (MyMap. {:y 1})}) [:x :y] 99) [:x :y])")))
    (is (true? (my-map "(instance? MyMap (get (assoc-in (MyMap. {:x (MyMap. {:y 1})}) [:x :y] 99) :x))")))
    (is (= 2 (my-map "(get-in (update-in (MyMap. {:x (MyMap. {:y 1})}) [:x :y] inc) [:x :y])"))))
  (testing "merge goes through -conj on an ICollection target"
    (is (= 3 (my-map "(count (merge x {:c 3}))")))
    (is (true? (my-map "(instance? MyMap (merge x {:c 3}))")))
    (is (= 3 (my-map "(get (merge-with + x {:b 1}) :b)"))))
  (testing "keys and vals go through -kv-reduce instead of Object.keys"
    (is (eq ["a" "b"] (my-map "(vec (sort (keys x)))")))
    (is (eq [1 2] (my-map "(vec (sort (vals x)))"))))
  (testing "update-keys and update-vals rebuild through -assoc"
    (is (= 2 (my-map "(get (update-vals x inc) :a)")))
    (is (true? (my-map "(instance? MyMap (update-vals x inc))")))
    (is (= 1 (my-map "(get (update-keys x (fn [k] (str k \"!\"))) \"a!\")"))))
  (testing "into reduces through -conj instead of mutating a copy"
    (is (= 3 (my-map "(count (into x {:c 3}))")))
    (is (true? (my-map "(instance? MyMap (into x {:c 3}))")))
    (is (= 3 (my-map "(count (into x (map identity) {:c 3}))"))))
  (testing "plain collections keep their behavior"
    (is (= 1 (jsv! "(get {:a 1} :a)")))
    (is (false? (jsv! "(= {:a 1} (js/Date.))")))
    (is (eq #js {"a" 1, "b" 2} (jsv! "(assoc {:a 1} :b 2)")))))

(def ^:private set-transient-prelude
  "(deftype MySet [s]
     ISet (-disjoin [this x] (MySet. (doto (js/Set. s) (.delete x))))
     ICounted (-count [this] (.-size s))
     IEditableCollection (-as-transient [this] (MySet. (js/Set. s)))
     ITransientSet (-disjoin! [this x] (.delete s x) this)
     ITransientCollection
     (-conj! [this x] (.add s x) this)
     (-persistent! [this] (MySet. s)))
   (deftype MyTMap [m]
     ICounted (-count [this] (.-size m))
     IEditableCollection (-as-transient [this] (MyTMap. (js/Map. m)))
     ITransientAssociative (-assoc! [this k v] (.set m k v) this)
     ITransientMap (-dissoc! [this k] (.delete m k) this)
     ITransientCollection (-persistent! [this] (MyTMap. m)))
   (def ms (MySet. (js/Set. #js [1 2 3])))
   (def mt (MyTMap. (doto (js/Map.) (.set :a 1) (.set :b 2))))\n")

(defn- set-transient [expr]
  (jsv! (str set-transient-prelude expr)))

(deftest set-transient-protocols-test
  (testing "ISet -disjoin through disj"
    (is (true? (set-transient "(let [d (disj ms 1)] (and (instance? MySet d) (= 2 (count d))))")))
    (is (true? (set-transient "(let [d (disj ms 1 2)] (and (instance? MySet d) (= 1 (count d))))")))
    (is (true? (set-transient "(identical? ms (disj ms))"))))
  (testing "IEditableCollection/ITransientCollection/ITransientSet roundtrip"
    (is (= 3 (set-transient "(-> (transient ms) (conj! 4) (disj! 1) persistent! count)")))
    (is (true? (set-transient "(instance? MySet (persistent! (transient ms)))"))))
  (testing "IEditableCollection/ITransientAssociative/ITransientMap roundtrip"
    (is (= 2 (set-transient "(-> (transient mt) (assoc! :c 3) (dissoc! :a) persistent! count)")))
    (is (true? (set-transient "(instance? MyTMap (persistent! (transient mt)))"))))
  (testing "plain collections keep their behavior"
    (is (eq (js/Set. #js [2]) (jsv! "(disj #{1 2} 1)")))
    (is (eq #js [1] (jsv! "(persistent! (conj! (transient []) 1))")))
    (is (eq #js {"a" 1} (jsv! "(persistent! (assoc! (transient {}) :a 1))")))))

(deftest ref-protocols-test
  (is (eq [true true true 5 2]
          (jsv! '[(satisfies? IReset (atom 1)) (satisfies? ISwap (atom 1))
                  (satisfies? IWatchable (atom 1)) (-reset! (atom 1) 5) (-swap! (atom 1) inc)])))
  (testing "a deftype ref implements the full atom interface"
    (is (eq [0 1 3 10 [3 10] 11]
            (jsv! '(do (deftype RAtom [^:mutable val ^:mutable watches]
                         IDeref (-deref [_] val)
                         IReset (-reset! [this new-val]
                                  (let [old val]
                                    (set! val new-val)
                                    (-notify-watches this old new-val)
                                    new-val))
                         ISwap
                         (-swap! [this f] (-reset! this (f val)))
                         (-swap! [this f a] (-reset! this (f val a)))
                         (-swap! [this f a b] (-reset! this (f val a b)))
                         (-swap! [this f a b xs] (-reset! this (apply f val a b xs)))
                         IWatchable
                         (-add-watch [this k f] (set! watches (assoc watches k f)) this)
                         (-remove-watch [this k] (set! watches (dissoc watches k)) this)
                         (-notify-watches [this oldv newv]
                           (doseq [[k f] watches] (f k this oldv newv))
                           this))
                       (let [a (->RAtom 0 {})
                             log (atom [])
                             v0 @a]
                         (add-watch a :w (fn [_ _ o n] (swap! log conj [o n])))
                         (let [v1 (swap! a inc)
                               v2 (swap! a + 2)
                               _ (swap! a + 1 2 3 -6)
                               v3 (reset! a 10)]
                           (remove-watch a :w)
                           (swap! a inc)
                           [v0 v1 v2 v3 (last @log) @a]))))))))

(deftest extend-base-types-protocol-test
  (is (eq ["nil-deref" "nil-deref" true]
          (jsv! '(do (extend-type nil IDeref (-deref [_] :nil-deref))
                     (let [res [(-deref nil) @nil (satisfies? IDeref nil)]]
                       (js-delete -deref "null")
                       (js-delete IDeref "null")
                       res)))))
  (testing "a base type extends through its prototype"
    (is (eq [42 true]
            (jsv! '(do (extend-type number IDeref (-deref [x] (* 2 x)))
                       (let [res [@21 (satisfies? IDeref 5)]]
                         (js-delete (.-prototype js/Number) IDeref__deref)
                         (js-delete (.-prototype js/Number) (.-__sym IDeref))
                         res))))))
  (testing "add-watch on nil via extension"
    (is (eq "nil-watched"
            (jsv! '(do (extend-type nil IWatchable (-add-watch [_ k f] :nil-watched))
                       (let [res (-add-watch nil :k identity)]
                         (js-delete -add-watch "null")
                         (js-delete IWatchable "null")
                         res)))))))

(deftest iseqable-protocol-test
  (is (eq [true true [1 2] [0 1 2]]
          (jsv! '(do (deftype Box [])
                     (extend-type Box ISeqable (-seq [_] (list 1 2)))
                     (let [b (->Box)]
                       [(seqable? b) (satisfies? ISeqable b) (vec b) (vec (cons 0 b))]))))))

(deftest partition-test
  (is (eq [[0 1 2 3] [4 5 6 7] [8 9 10 11] [12 13 14 15] [16 17 18 19]] (jsv! '(vec (partition 4 (range 20))))))
  (is (eq [[0 1 2 3] [4 5 6 7] [8 9 10 11] [12 13 14 15] [16 17 18 19]] (jsv! '(vec (partition 4 (range 22))))))
  (testing "step"
    (is (eq [[0 1 2 3] [6 7 8 9] [12 13 14 15]] (jsv! '(vec (partition 4 6 (range 20)))))))
  (testing "step < n"
    (is (eq [[0 1 2 3] [3 4 5 6] [6 7 8 9] [9 10 11 12] [12 13 14 15] [15 16 17 18]] (jsv! '(vec (partition 4 3 (range 20)))))))
  (testing "pad"
    (is (eq [[0 1 2] [6 7 8] [12 13 14] [18 19 "a"]] (jsv! '(vec (partition 3 6 ["a"] (range 20))))))
    (is (eq [[0 1 2 3] [6 7 8 9] [12 13 14 15] [18 19 "a"]] (jsv! '(vec (partition 4 6 ["a"] (range 20))))))
    (is (eq [[0 1 2 3] [6 7 8 9] [12 13 14 15] [18 19 "a" "b"]] (jsv! '(vec (partition 4 6 ["a" "b" "c" "d"] (range 20)))))))
  (testing "empty or nil pad still emits the final partial partition"
    (is (eq [[0 1 2] [3 4 5] [6 7 8] [9]] (jsv! '(vec (partition 3 3 [] (range 10))))))
    (is (eq [[0 1 2] [3 4 5] [6 7 8] [9]] (jsv! '(vec (partition 3 3 nil (range 10))))))
    (is (eq [[0 1 2] [3 4 5] [6 7 8]] (jsv! '(vec (partition 3 3 (range 10)))))))
  (testing "a non-array seqable pad is consumed for padding"
    (is (eq [[0 1 2] [3 4 5] [6 7 8] [9 "a" "b"]] (jsv! '(vec (partition 3 3 '(:a :b :c) (range 10))))))
    (is (eq [[0 1 2 3] [4 5 6 7] [8 "a" "b"]] (jsv! '(vec (partition 4 4 (map keyword ["a" "b"]) (range 9)))))))
  (testing "infinite seq"
    (is (eq [[0 1 2 3] [6 7 8 9] [12 13 14 15]] (jsv! '(vec (take 3 (partition 4 6 (range)))))))
    (is (eq [[0 1 2 3] [2 3 4 5] [4 5 6 7]] (jsv! '(vec (take 3 (partition 4 2 (range)))))))))

(deftest partition-all-test
  (is (eq [[0 1 2 3] [4 5 6 7] [8 9 10 11] [12 13 14 15] [16 17 18 19]] (jsv! '(vec (partition-all 4 (range 20))))))
  (is (eq [[0 1 2 3] [4 5 6 7] [8 9 10 11] [12 13 14 15] [16 17 18 19] [20 21]] (jsv! '(vec (partition-all 4 (range 22))))))
  (testing "step"
    (is (eq [[0 1 2 3] [6 7 8 9] [12 13 14 15] [18 19]] (jsv! '(vec (partition-all 4 6 (range 20)))))))
  (testing "step < n"
    (is (eq [[0 1 2 3] [3 4 5 6] [6 7 8 9] [9 10 11 12] [12 13 14 15] [15 16 17 18] [18 19]] (jsv! '(vec (partition-all 4 3 (range 20)))))))
  (testing "infinite seq"
    (is (eq [[0 1 2 3] [6 7 8 9] [12 13 14 15]] (jsv! '(vec (take 3 (partition-all 4 6 (range)))))))
    (is (eq [[0 1 2 3] [2 3 4 5] [4 5 6 7]] (jsv! '(vec (take 3 (partition-all 4 2 (range)))))))))

(deftest partition-by-test
  (is (eq [[0] [1] [2] [3] [4] [5] [6] [7] [8] [9]]
          (js->clj (jsv! '(vec (take 10 (partition-by odd? (range))))))))
  (is (eq [ [ 1, 1, 1 ], [ 2, 2 ], [ 3, 3 ] ]
          (jsv! '(vec (partition-by odd? [1 1 1 2 2 3 3])))))
  (is (eq #js [#js [1 1 1] #js [2 2 2] #js [3 3 3]]
          (jsv! "(into [] (partition-by odd?) [1 1 1 2 2 2 3 3 3])")))
  (testing "nil and empty colls return an empty seq"
    (is (eq [] (jsv! '(vec (partition-by odd? nil)))))
    (is (eq [] (jsv! '(vec (partition-by odd? []))))))
  (testing "keys compare with ="
    (is (eq [[1 3] [2 4]] (jsv! '(vec (partition-by (fn [x] [(odd? x)]) [1 3 2 4])))))
    (is (eq [[0] [false]] (jsv! '(vec (partition-by identity [0 false])))))
    (is (eq [[1 3] [2 4]] (jsv! '(into [] (partition-by (fn [x] [(odd? x)])) [1 3 2 4]))))
    (is (eq [[0] [false]] (jsv! '(into [] (partition-by identity) [0 false]))))
    (is (true? (jsv! '(= 1 (count (into [] (partition-by identity) [nil (:x {})]))))))))

(deftest merge-test
  (testing "corner cases"
    (is (eq [1] (jsv! '(merge [] 1))))
    (is (eq (js/Set. #js [1]) (jsv! '(merge #{} 1))))
    (is (eq '(1) (jsv! '(merge (list) 1))))
    (is (thrown? js/Error (jsv! '(merge 1 1)))))
  (testing "no truthy maps return nil"
    (is (true? (jsv! '(nil? (merge)))))
    (is (true? (jsv! '(nil? (merge nil)))))
    (is (true? (jsv! '(nil? (merge nil nil)))))
    (is (true? (jsv! '(nil? (merge false)))))
    (is (eq {} (jsv! '(merge {} nil)))))
  (is (eq {:a 1} (jsv! '(merge nil {:a 1}))))
  (is (eq {:a 1} (jsv! '(merge {:a 2} {:a 1}))))
  (is (eq {:a 1 :b 2} (jsv! '(merge {:a 1} {:b 2}))))
  (let [s (jsv! '(merge (js/Map.) {:a 1 :b 2}))]
    (is (instance? js/Map s))
    (doseq [k ["a" "b"]]
      (is (.has s k) (str "key: " k))))
  (is (true? (jsv! '(let [obj1 {:a 2}
                          obj2 (merge obj1 {:a 1})]
                      (not (identical? obj1 obj2)))))))

(deftest into-test
  (testing "corner cases"
    (is (eq [], (jsv! '(into))))
    (is (true? (jsv! '(vector? (into nil [1])))))
    (is (eq nil, (jsv! '(into nil))))      ; same as clojure, but clojureScript throws error for arity 1
    (is (eq [1 2] (jsv! '(into nil [1 2])))))
  (testing "arrays"
    (is (eq [1 2 3 4] (jsv! '(into [1 2 3 4]))))
    (is (eq [1 2 3 4] (jsv! '(into [1 2 3] [4]))))
    (is (eq [1 2 3 4] (jsv! '(into [1 2] [3 4])))))
  (testing "lists"
    (is (eq '(1 2 3 4) (jsv! '(into '(1 2 3 4)))))
    (is (eq '(1 2 3 4) (jsv! '(into '(2 3 4) [1]))))
    (is (eq '(1 2 3 4) (jsv! '(into '(3 4) '(2 1))))))
  (testing "sets"
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(into #{1 2 3 4}))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(into #{1 2 3} [4]))))
    (is (eq (js/Set. #js [1 2 3 4]) (jsv! '(into #{1 2} [3 4])))))
  (testing "objects"
    (is (eq #js {:a "b" :c "d"} (jsv! '(into {:a "b" :c "d"}))))
    (is (eq #js {"1" 2 "3" 4} (jsv! '(into {"1" 2} [["3" 4]]))))
    (is (eq #js {"1" 2 "3" 4 "5" 6} (jsv! '(into {"1" 2} '(["3" 4] ["5" 6]))))))
  (testing "maps"
    (is (eq (js/Map. #js [#js ["a" "b"] #js ["c" "d"]])
            (jsv! '(into (js/Map. [["a" "b"] ["c" "d"]])))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4]])
            (jsv! '(into (js/Map. [[1 2]]) [[3 4]]))))
    (is (eq (js/Map. #js [#js [1 2] #js [3 4] #js [5 6]])
            (jsv! '(into (js/Map. [[1 2]]) [[3 4] [5 6]])))))
  (testing "other types"
    (is (thrown? js/Error (jsv! '(into "foo" [])))))
  (testing "xform"
    (is (eq (into [] (map inc) [1 2 3])
            (jsv! '(into [] (map inc) [1 2 3]))))
    (is (eq (new js/Set (into #{} (map inc) [1 2 3]))
            (jsv! '(into #{} (map inc) [1 2 3])))))
  (testing "xform keeps undefined values as nil"
    (is (true? (jsv! '(= [1 nil] (into [] (map :a) [{:a 1} {:b 2}]))))))
  (testing "xform into nil returns a vector"
    (is (eq [2 3] (jsv! '(into nil (map inc) [1 2]))))
    (is (true? (jsv! '(vector? (into nil (map inc) [1 2])))))))

(deftest iterable-protocol
  (is (eq [true true [1 2 3 4 5]]
          (jsv! '(do (deftype Foo []
                       IIterable
                       (-iterator [_]
                         ;; -iterator must return a JS Iterator object,
                         ;; not another iterable
                         (-iterator [0 1 2 3 4])))
                     (let [foo (->Foo)]
                       [(seqable? foo)
                        (= foo (seq foo))
                        (vec (map inc (->Foo)))]))))))

(deftest repeat-test
  (is (eq [] (jsv! '(vec (interleave (repeat 1) [])))))
  (is (eq [1 "a" 1 "b"] (jsv! '(vec (interleave (repeat 1) ["a" "b"])))))
  (is (eq [1 "a" 1 "b" 1 "c"] (jsv! '(vec (interleave (repeat 1) ["a" "b" "c"])))))
  (is (eq [1 "a" 1 "b"] (jsv! '(vec (interleave (repeat 2 1) ["a" "b" "c"])))))
  (testing "satisfies IIterable"
    (is (true? (jsv! '(satisfies? IIterable (repeat 1))))))
  (testing "compares equal to a vector or list of the same elements"
    (is (true? (jsv! '(= (repeat 3 :x) [:x :x :x]))))
    (is (true? (jsv! "(= (repeat 3 :x) '(:x :x :x))")))
    (is (false? (jsv! '(= (repeat 3 :x) [:x :x])))))
  (testing "invalid arity"
    (is (thrown? js/Error (jsv! '(repeat))))))

(deftest take-test
  (is (eq [] (jsv! '(vec (take 1 nil)))))
  (is (eq [] (jsv! '(vec (take 0 (repeat 1))))))
  (is (eq [1 1 1] (jsv! '(vec (take 3 (repeat 1))))))
  (is (eq ["a" "b"] (jsv! '(vec (take 2 ["a" "b" "c"])))))
  (is (eq ["a" "b" "c"] (jsv! '(vec (take 5 ["a" "b" "c"])))))
  (is (eq [["a" 1] ["b" 2]] (jsv! '(vec (take 2 {"a" 1 "b" 2 "c" 3})))))
  ;; chunked realization: taking 2 realizes a full 32-element chunk, like CLJS
  (is (= 32
         (jsv! '(let [o {:count 0}
                      s (range)
                      s' (map (fn [x]
                                (assoc! o :count (inc (:count o)))
                                x)
                              s)
                      s'' (take 2 s')]
                  (vec s'')
                  (:count o)))))
  (is (eq [0 1 2] (jsv! "(into [] (take 3) (range))"))))

(deftest take-while-test
  (is (eq [2 4] (jsv! '(vec (take-while even? [2 4 5])))))
  (let [taken (jsv! '(take-while even? [1 1 1 2 3 4]))]
    (is (eq (take-while even? [1 1 1 2 3 4]) (vec taken)))
    ;; iterating over dropped second time, still works:
    (is (eq (take-while even? [1 1 1 2 3 4]) (vec taken))))
  (is (eq (take-while odd? nil) (vec (jsv! '(take-while odd? nil))))))

(deftest take-nth-test
  (is (eq ["a" "a" "a"] (jsv! '(vec (take 3 (take-nth 0 ["a" "b"]))))))
  (is (eq [1 4 7] (jsv! '(vec (take-nth 3 [1 2 3 4 5 6 7 8 9])))))
  (testing "a non-number count throws instead of looping"
    (is (thrown? js/Error (jsv! '(doall (take-nth nil [1 2 3])))))
    (is (thrown? js/Error (jsv! '(transduce (take-nth nil) conj [] [1 2 3])))))
  (testing "a count of 0 or less on an empty or nil coll returns an empty seq"
    (is (eq [] (jsv! '(vec (take 3 (take-nth 0 []))))))
    (is (eq [] (jsv! '(vec (take 3 (take-nth -1 nil))))))))

(deftest take-last-test
  (is (nil? (jsv! '(take-last 0 [1 2 3 4]))))
  (is (nil? (jsv! '(take-last 0 {:a 1 :b 2 :c 3 :d 4}))))
  (is (nil? (jsv! '(take-last -1 [1 2 3 4]))))
  (is (eq [3 4] (jsv! '(vec (take-last 2 [1 2 3 4])))))
  (is (eq [[:c 3] [:d 4]] (jsv! '(vec (take-last 2 {:a 1 :b 2 :c 3 :d 4})))))
  (is (eq [[:b 2] [:c 3] [:d 4]] (jsv! '(vec (take-last 3 {:a 1 :b 2 :c 3 :d 4})))))
  (is (eq [[:a 1] [:b 2] [:c 3] [:d 4]] (jsv! '(vec (take-last 4 {:a 1 :b 2 :c 3 :d 4})))))
  (is (eq [[:a 1] [:b 2] [:c 3] [:d 4]] (jsv! '(vec (take-last 5 {:a 1 :b 2 :c 3 :d 4})))))
  (is (eq [1 2 3 4] (jsv! '(vec (take-last 5 [1 2 3 4])))))
  (testing "empty or nil coll returns nil"
    (is (true? (jsv! '(nil? (take-last 2 nil)))))
    (is (true? (jsv! '(nil? (take-last 2 [])))))
    (is (true? (jsv! '(nil? (take-last 2 '()))))))
  (testing "a count above the max array length returns all elements"
    (is (eq [0 1 2] (jsv! '(vec (take-last ##Inf (range 3))))))
    (is (eq [0 1 2] (jsv! '(vec (take-last 1e10 (range 3))))))))

(deftest +-test
  (is (zero? (jsv! '(apply + []))))
  (is (= 1 (jsv! '(apply + [1]))))
  (is (= 6 (jsv! '(apply + [1 2 3]))))
  (is (= 6 (jsv! '(apply + (range 4))))))

(deftest partial-test
  (let [f (jsv! '(partial + 2))]
    (is (= 2 (f)))
    (is (= 3 (f 1)))
    (is (= 5 (f 1 1 1)))))

(deftest cycle-test
  (is (eq (take 10 (cycle [1 2 3])) (vec (jsv! '(take 10 (cycle [1 2 3]))))))
  (testing "nil and empty cycle to an empty seq, like CLJS"
    (is (eq #js [] (jsv! '(vec (cycle nil)))))
    (is (eq #js [] (jsv! '(vec (cycle []))))))
  (testing "a map cycles its entries and a non-iterable throws eagerly"
    (is (eq [["a" 1] ["a" 1]] (jsv! '(vec (take 2 (cycle {:a 1}))))))
    (is (thrown? js/Error (jsv! '(cycle 42)))))
  (testing "a one-shot iterator cycles via the cached first lap"
    (is (eq ["a" "b" "a" "b"]
            (jsv! '(vec (take 4 (cycle (.values (js/Map. [[1 "a"] [2 "b"]]))))))))))

(deftest nan?-test
  (is (true? (jsv! '(NaN? ##NaN))))
  (testing "coercing, like CLJS js/isNaN"
    (is (true? (jsv! '(NaN? "foo")))))
  (is (false? (jsv! '(NaN? 1)))))

(deftest nth-test
  (is (nil? (jsv! '(nth nil 1))))
  (is (eq :default (jsv! '(nth nil 1 :default))))
  (is (= 1 (jsv! '(nth [1 2 3] 0))))
  (is (eq :default (jsv! '(nth [1 2 3] 5 :default))))
  ;; in-bounds nil/undefined elements are found, not treated as missing
  (is (nil? (jsv! '(nth [1 nil 3] 1 :default))))
  ;; sparse array: in-bounds hole (undefined) is found (nil), oob is the default
  (is (nil? (jsv! '(nth (js/Array. 3) 0 :default))))
  (is (eq :default (jsv! '(nth (js/Array. 3) 5 :default))))
  ;; negative index falls back to the default
  (is (eq :default (jsv! '(nth [1 2 3] -1 :default))))
  ;; works on infinite lazy seqs without computing a length
  (is (= 5 (jsv! '(nth (range) 5))))
  ;; out of bounds without a default throws, like Clojure
  (is (thrown? js/Error (jsv! '(nth [1 2 3] 5))))
  (is (thrown? js/Error (jsv! '(nth [1 2 3] -1)))))

(deftest drop-test
  (let [dropped (jsv! '(drop 3 (range 6)))]
    (is (eq [3 4 5] (vec dropped)))
    ;; iterating over dropped second time, still works:
    (is (eq [3 4 5] (vec dropped))))
  (is (eq (drop 2 nil) (vec (jsv! '(drop 2 nil)))))
  (testing "##Inf and 1e300 counts return an empty seq"
    (is (eq [] (jsv! '(vec (drop ##Inf [1 2 3])))))
    (is (eq [] (jsv! '(vec (drop 1e300 (range 3))))))
    (is (eq [] (jsv! '(vec (drop-last ##Inf [1 2 3])))))
    (is (eq [[1 2 3] []] (jsv! '(mapv vec (split-at ##Inf [1 2 3])))))))

(deftest drop-while-test
  (let [dropped (jsv! '(drop-while odd? [1 1 1 2 3 4]))]
    (is (eq (drop-while odd? [1 1 1 2 3 4]) (vec dropped)))
    ;; iterating over dropped second time, still works:
    (is (eq (drop-while odd? [1 1 1 2 3 4]) (vec dropped))))
  (is (eq (drop-while odd? nil) (vec (jsv! '(drop-while odd? nil))))))

(deftest distinct-test
  (doseq [coll [[1 1 1 2 3 4 1] nil]]
    (is (eq (distinct coll) (vec (jsv! `(distinct ~coll)))))))

(deftest dedupe-test
  (doseq [coll [[1 1 2 2 2 3 1 1] [[1] [1] [2] [2]] [] nil]]
    (is (eq (dedupe coll) (vec (jsv! `(dedupe ~coll))))))
  (is (eq [1 2 1] (jsv! '(into [] (dedupe) [1 1 2 1 1]))))
  (is (eq [5 6 5] (jsv! '(transduce (dedupe) conj [] [5 5 6 6 5])))))

(deftest distinct?-test
  (is (true? (jsv! '(distinct? 1))))
  (is (true? (jsv! '(distinct? 1 2 3))))
  (is (false? (jsv! '(distinct? 1 2 1))))
  (is (false? (jsv! '(distinct? [1] [2] [1])))))

(deftest any?-test
  (is (true? (jsv! '(any? nil))))
  (is (true? (jsv! '(any? 1)))))

(deftest ifn?-test
  (is (true? (jsv! '(ifn? inc))))
  (is (false? (jsv! '(ifn? 1)))))

(deftest list*-test
  (is (eq '(1 2 3 4) (jsv! '(list* 1 2 [3 4]))))
  (is (eq '(1 2) (jsv! '(list* [1 2]))))
  (is (eq '(1) (jsv! '(list* 1 nil))))
  (is (eq '() (jsv! '(list* nil)))))

(deftest update-test
  (is (eq {:a 2} (jsv! '(update {:a 1} :a inc))))
  (is (eq {:a 3} (jsv! '(update {:a 1} :a + 2)))))

(deftest update-in-test
  (is (eq {:a {:b 2}} (jsv! '(update-in {:a {:b 1}} [:a :b] inc))))
  (is (eq {:a {:b 4}} (jsv! '(update-in {:a {:b 2}} [:a :b] + 2))))
  (is (eq (update-in {:a {:b {}}} [:a :b :c] (fnil inc 0))
          (jsv! (update-in {:a {:b {}}} [:a :b :c] (fnil inc 0))))))

(deftest fnil-test
  (is (eq [100] (jsv! '(vec ((fnil vector 100) nil)))))
  (is (eq [5] (jsv! '(vec ((fnil vector 100) 5)))))
  (testing "only nil is replaced, not other falsy values"
    (is (eq [false] (jsv! '(vec ((fnil vector 100) false)))))
    (is (eq [0] (jsv! '(vec ((fnil vector 100) 0))))))
  (testing "per-position defaults for higher arities"
    (is (eq [100 200] (jsv! '(vec ((fnil vector 100 200) nil nil)))))
    (is (eq [5 200] (jsv! '(vec ((fnil vector 100 200) 5 nil)))))
    (is (eq [100 5] (jsv! '(vec ((fnil vector 100 200) nil 5))))))
  (testing "extra args pass through"
    (is (eq [5 6 7] (jsv! '(vec ((fnil vector 100) 5 6 7)))))))

(deftest boolean-test
  (testing "only nil and false are falsy, unlike JS"
    (is (eq true (jsv! '(boolean 0))))
    (is (eq true (jsv! '(boolean ""))))
    (is (eq true (jsv! '(boolean ##NaN))))
    (is (eq true (jsv! '(boolean :k))))
    (is (eq false (jsv! '(boolean nil))))
    (is (eq false (jsv! '(boolean false))))
    (is (eq true (jsv! '(boolean true))))))

(deftest lazy-seq-instance-test
  (testing "every lazy seq is an instance of LazySeq"
    (is (eq true (jsv! '(instance? LazySeq (lazy-seq [1])))))
    (is (eq true (jsv! '(instance? LazySeq (concat [1] [2])))))
    (is (eq true (jsv! '(instance? LazySeq (map inc [1 2])))))
    (is (eq true (jsv! '(instance? LazySeq (range 3))))))
  (testing "non lazy values are not LazySeq instances"
    (is (eq false (jsv! '(instance? LazySeq [1 2]))))
    (is (eq false (jsv! '(instance? LazySeq nil))))
    (is (eq false (jsv! '(instance? LazySeq 5))))))

(deftest every?-test
  (is (true? (jsv! '(every? odd? nil))))
  (is (true? (jsv! '(every? odd? []))))
  (is (true? (jsv! '(every? odd? [1 3 5]))))
  (is (false? (jsv! '(every? odd? [1 3 6]))))
  (is (true? (jsv! '(every? str [1 3 6]))))
  (is (true? (jsv! '(every? str [0 1 3 6]))))
  (is (true? (jsv! '(every? identity [0 "" 3 6]))))
  (is (false? (jsv! '(every? identity [1 false]))))
  (is (false? (jsv! '(every? identity (map identity [1 nil]))))))

(deftest every-pred-test
  (is (true? (jsv! '((every-pred identity) 0 ""))))
  (is (false? (jsv! '((every-pred identity) 1 false))))
  (is (true? (jsv! '((every-pred :a) {:a 1}))))
  (is (false? (jsv! '((every-pred :a odd?) {:a 1} 2)))))

(deftest not-every?-test
  (is (false? (jsv! '(not-every? odd? []))))
  (is (false? (jsv! '(not-every? odd? [1 3 5])))))

(deftest keep-test
  (is (eq (keep #(when (odd? %) (inc %)) [1 2 3])
          (vec (jsv! '(keep #(when (odd? %) (inc %)) [1 2 3])))))
  (is (eq #js [false] (jsv! '(vec (keep identity [false nil])))))
  (is (eq #js [false] (jsv! '(into [] (keep identity) [false nil])))))

(deftest reverse-test
  (is (eq (reverse nil) (jsv! '(reverse nil))))
  (is (eq (reverse [1 2 3]) (jsv! '(reverse [1 2 3]))))
  (is (eq (reverse (range 10)) (jsv! '(reverse (range 10)))))
  (is (eq (let [x [1 2 3]]
            [x (reverse x)]) (jsv! '(let [x [1 2 3]]
                                      [x (reverse x)])))))

(deftest sort-test
  (is (eq (sort [3 10]) (jsv! '(sort [3 10]))))
  (is (eq (sort [4 2 3 1]) (jsv! '(sort [4 2 3 1]))))
  (is (eq (sort - [4 2 3 1]) (jsv! '(sort - [4 2 3 1]))))
  (is (eq (sort nil) (jsv! '(sort nil))))
  (is (eq (sort "zoob") (jsv! '(sort "zoob"))))
  (testing "sort accepts a boolean comparator"
    (is (eq [3 2 1] (jsv! '(sort > [1 3 2]))))
    (is (eq [1 2 3] (jsv! '(sort < [3 1 2]))))
    (is (eq ["a" "bb" "ccc"] (jsv! '(sort #(< (count %1) (count %2)) ["ccc" "a" "bb"]))))))

(deftest compare-test
  (testing "##NaN compares as 0 in both argument orders"
    (is (eq 0 (jsv! '(compare 1 ##NaN))))
    (is (eq 0 (jsv! '(compare ##NaN 1)))))
  (is (eq 0 (jsv! '(compare nil nil))))
  (is (eq -1 (jsv! '(compare nil 3))))
  (is (eq 1 (jsv! '(compare 3 nil))))
  (is (eq 0 (jsv! '(compare 3 3))))
  (is (eq -1 (jsv! '(compare 3 4))))
  (is (eq 1 (jsv! '(compare 4 3))))
  (is (eq 0 (jsv! '(compare "abc" "abc"))))
  (is (eq -1 (jsv! '(compare "abc" "xyz"))))
  (is (eq 1 (jsv! '(compare "xyz" "abc"))))
  (is (eq 1 (jsv! '(compare ["xyz"] ["abc"]))))
  (is (eq -1 (jsv! '(compare ["xyz"] ["abc" 3]))))
  (is (eq 1 (jsv! '(compare ["abc" 3] ["xyz"]))))
  (is (eq -1 (jsv! '(compare ["abc"] ["xyz"]))))
  (is (eq -1 (jsv! '(compare ["abc" 3] ["xyz" 2]))))
  (is (eq -1 (jsv! '(compare ["abc" 2] ["xyz" 3]))))
  (is (eq 1 (jsv! '(compare ["xyz" 2] ["abc" 3]))))
  (is (eq 1 (jsv! '(compare ["xyz" 3] ["abc" 2]))))
  (is (eq -1 (jsv! '(compare ["xyz" 2] ["xyz" 3]))))
  (is (eq 0 (jsv! '(compare ["xyz" 2] ["xyz" 2]))))
  (is (eq 1 (jsv! '(compare ["xyz" 3] ["xyz" 2]))))
  ;; booleans: false < true (CLJS), and sort must not throw
  (is (eq -1 (jsv! '(compare false true))))
  (is (eq 1 (jsv! '(compare true false))))
  (is (eq 0 (jsv! '(compare true true))))
  (is (eq 0 (jsv! '(compare false false))))
  (is (eq [false false true true] (jsv! '(sort [true false true false])))))

(deftest sort-by-test
  (is (eq (sort-by count ["aaa" "bb" "c"]) (jsv! '(sort-by count ["aaa" "bb" "c"]))))
  (is (eq (sort-by - [55445, 54093, 57505]) (jsv! '(sort-by - [55445, 54093, 57505]))))
  (is (eq [{:entity 100 :attribute "b"}
           {:entity 100 :attribute "c"}
           {:entity 119 :attribute "a"}]
          (jsv! '(sort-by (juxt :entity :attribute)
                          [{:entity 119 :attribute "a"}
                           {:entity 100 :attribute "c"}
                           {:entity 100 :attribute "b"}]))))
  (testing "sort-by accepts a boolean comparator"
    (is (eq ["ccc" "bb" "a"] (jsv! '(sort-by count > ["a" "ccc" "bb"]))))))

(deftest shuffle-test
  (let [shuffled (jsv! '(shuffle [1 2 3 4]))]
    (doseq [i shuffled]
      (is (contains? #{1 2 3 4} i))))
  (is (false? (jsv! '(= (vec (range 100)) (shuffle (range 100)))))))

(deftest some-test
  (is (= 1 (jsv! '(some #(when (odd? %) %) [2 1 2 1])))))

(deftest not-any?-test
  (is (true? (jsv! '(not-any? odd? [2 2 6 4]))))
  (is (true? (jsv! '(not-any? odd? [])))))

(deftest replacement-test
  (is (eq (replace {:a :b} [:a :a :c :c :a :c])
          (jsv! '(replace {:a :b} [:a :a :c :c :a :c]))))
  (is (instance? js/Array (jsv! '(replace {:a :b} [:a :a :c :c :a :c]))))
  (is (eq [:b :b] (vec (jsv! '(take 2 (replace {:a :b} (repeat :a))))))))

(deftest empty?-test
  (is (jsv! '(empty? [])))
  (is (not (jsv! '(empty? [1]))))
  (is (jsv! '(empty? {})))
  (is (not (jsv! '(empty? {:a 1}))))
  (is (jsv! '(empty? #{})))
  (is (not (jsv! '(empty? #{1})))))

(deftest repeatedly-test
  (is (every? #(< % 10)
              (take 10 (jsv! '(repeatedly #(rand-int 10))))))
  (is (every? #(< % 10)
              (jsv! '(repeatedly 5 #(rand-int 10)))))
  (is (empty? (jsv! '(repeatedly 0 +))))
  (is (= [0 0 0] (vec (jsv! '(repeatedly 3 +)))))
  (is (thrown? js/Error (jsv! '(repeatedly {} +)))))

(deftest rand-test
  (is (< 0 (jsv! '(rand)) 1 ))
  (is (< 0 (jsv! '(rand 5)) 5 )))

(deftest group-by-test
  (is (eq [1 3] (jsv! '(get (group-by odd? [1 2 3 4]) true))))
  (is (eq [2 4] (jsv! '(get (group-by odd? [1 2 3 4]) false))))
  (is (eq [[1 [1 2 3]]] (jsv! '(get (group-by second [[1 [1 2 3]] [2 [3 4 5]]]) [1 2 3]))))
  (is (eq #js [#js {:weight 1000, :name "John"} #js {:weight 1000, :name "Jim"}]
          (jsv! '(get (group-by
                       :weight
                       [{:weight 1000 :name :John} {:weight 1000 :name :Jim} {:weight 999 :name :Mary}]) 1000)))))

(deftest frequencies-test
  (is (eq 3 (jsv! '(get (frequencies [:a :a :b :b :b]) :b)))))

(deftest butlast-test
  (is (eq nil (jsv! '(butlast nil))))
  (is (eq nil (jsv! '(butlast []))))
  (is (eq nil (jsv! '(butlast [1]))))
  (is (eq [1] (jsv! '(butlast [1 2])))))

(deftest drop-last-test
  (is (eq [] (jsv! '(vec (drop-last nil)))))
  (is (eq [] (jsv! '(vec (drop-last [])))))
  (is (eq [] (jsv! '(vec (drop-last [1])))))
  (is (eq [1] (jsv! '(vec (drop-last 2 [1 2 3]))))))

(deftest split-at-test
  (is (eq [[1] [2 3]] (jsv! '(mapv vec (split-at 1 [1 2 3])))))
  (is (eq [[] []] (jsv! '(mapv vec (split-at 1 nil)))))
  (is (eq [[] [1 2 3]] (jsv! '(mapv vec (split-at 0 [1 2 3]))))))

(deftest map-literal-test
  (is (eq {} (jsv! '{})))
  (is (eq {"1" true} (jsv! '(do (def x 1) {x true}) {:context :expr})))
  (is (eq {"0,1" true} (jsv! '{[0 1] true} {:context :expr}))))

(deftest split-with-test
  (is (eq [[1] [2 3]] (jsv! '(mapv vec (split-with odd? [1 2 3])))))
  (is (eq [[] []] (jsv! '(mapv vec (split-with odd? nil)))))
  (is (eq [[0 2] [3 4]] (jsv! '(mapv vec (split-with even? [0 2 3 4]))))))

(deftest count-test
  (is (= 3 (jsv! '(count "foo"))))
  (is (= 0 (jsv! '(count nil))))
  (is (= 0 (jsv! '(count []))))
  (is (= 3 (jsv! '(count [1 2 3]))))
  (is (= 3 (jsv! '(count (take 3 (range))))))
  (testing "a map or record counts its entries, not a :length or :size key"
    (is (= 0 (jsv! '(count {}))))
    (is (= 2 (jsv! '(count {:length 5 :a 1}))))
    (is (= 1 (jsv! '(count {:size 3}))))
    (is (= 2 (jsv! '(do (defrecord Shirt [size color]) (count (->Shirt 5 :red))))))))

(deftest logic-return
  (is (= 2 (jsv! '(do (defn foo [a b] (and a b)) (foo 1 2)))))
  (is (= 1 (jsv! '(do (defn foo [a b] (or a b)) (foo 1 2))))))

(deftest logic-precedence
  (is (false? (jsv! '(and (or true false) false)))))

(deftest multiple-arity-infix
  (is (true? (jsv! '(> 5 4 3 2 1))))
  (is (true? (jsv! '(> 5 4 3))))
  (is (true? (jsv! '(> 5 4))))
  ;; I would say this is undefined in squint for now:
  #_(is (true? (jsv! '(> 5))))
  (is (eq (jsv! '(js-?? nil js/undefined 4)) 4)))

(deftest some?-test
  (is (jsv! '(some? 1)))
  (is (jsv! '(some? false)))
  (is (jsv! '(not (some? nil))))
  (is (jsv! '(not (some? js/undefined)))))


;;; begin ns / require related tests

(deftest ns-test
  (is (str/includes? (squint/compile-string (pr-str '(ns foo (:require ["./popup.css" ]))))
                     "import './popup.css'"))
  (is (re-find #"import.*'./popup.css'"
               (squint/compile-string (pr-str '(ns foo (:require ["./popup.css" :as pop]))))))
  (is (str/ends-with?
       (str/trim (squint/compile-string "(ns foo (:require [\"fs\" :refer [readFileSync]])) readFileSync" {:repl true}))
       "globalThis.foo.readFileSync;"))
  (is (str/ends-with?
       (str/trim (squint/compile-string "(ns foo (:require [\"some-js-lib\" :refer [atom]])) atom" {:repl true}))
       "foo.atom;"))
  (testing "clojure.core and cljs.core resolve via bare, refer, and alias"
    (is (= 2 (jsv! "(ns foo (:require clojure.core)) (inc 1)")))
    (is (= 2 (jsv! "(ns foo (:require [clojure.core :refer [inc]])) (inc 1)")))
    (is (= 2 (jsv! "(ns foo (:require [clojure.core :as c])) (c/inc 1)")))
    (is (= 3 (jsv! "(ns foo (:require [clojure.core :as c])) (c/-> 1 inc inc)")))
    (is (= 42 (jsv! "(ns foo (:require [cljs.core :as c])) (c/when true 42)")))))

(deftest symbol-require-generates-namespace-import-test
  (testing "bare symbol require generates namespace import"
    (let [s (squint/compile-string "(ns foo (:require [some-lib])) (some-lib/bar)")]
      (is (str/includes? s "import * as some_lib from"))
      (is (str/includes? s "some_lib.bar()"))))
  (testing "symbol require with :as also generates original-name import"
    (let [s (squint/compile-string "(ns foo (:require [some-ns :as s])) (some-ns/bar)")]
      (is (str/includes? s "import * as s from"))
      (is (str/includes? s "import * as some_ns from"))
      (is (str/includes? s "some_ns.bar()"))))
  (testing "symbol require with :refer generates namespace import"
    (let [s (squint/compile-string "(ns foo (:require [some-lib :refer [bar]])) (some-lib/baz)")]
      (is (str/includes? s "import * as some_lib from"))
      (is (str/includes? s "import { bar } from"))
      (is (str/includes? s "some_lib.baz()"))))
  (testing "string require does not generate namespace import"
    (let [s (squint/compile-string "(ns foo (:require [\"./styles.css\"]))")]
      (is (str/includes? s "import './styles.css'"))
      (is (not (str/includes? s "import * as styles")))))
  (testing "string require with :refer does not generate namespace import"
    (let [s (squint/compile-string "(ns foo (:require [\"some-js-lib\" :refer [widget]]))")]
      (is (str/includes? s "import { widget } from"))
      (is (not (str/includes? s "import * as some"))))))

(deftest def-shadowing-require-alias-test
  (testing "a def whose name shadows a require alias renames the var, keeping the alias"
    (let [s (squint/compile-string
             "(ns foo (:require [some-ns :as s])) (def s 1) (defn g [] (inc s)) (s/bar) s")]
      ;; the alias import is left intact (no collision with the var binding)
      (is (str/includes? s "import * as s from"))
      (is (not (str/includes? s "var s =")))
      ;; qualified refs keep using the alias, bare refs use the renamed var
      (is (str/includes? s "s.bar()"))
      ;; the renamed var is exported back under its real name
      (is (str/includes? s "export { G__s as s"))
      ;; the renamed var, not the alias, is what bare references and the fn body resolve to
      (is (str/includes? s "var G__s = 1"))
      (is (str/includes? s "(G__s + 1)"))))
  (testing "a def whose name shadows a :refer renames the var, keeping the refer import"
    (let [s (squint/compile-string
             "(ns foo (:require [some-ns :refer [join]])) (def join 1) (inc join)")]
      (is (str/includes? s "import { join } from"))
      (is (not (str/includes? s "var join =")))
      (is (str/includes? s "export { G__join as join"))
      (is (str/includes? s "var G__join = 1"))
      (is (str/includes? s "(G__join + 1)"))))
  (testing "two defs shadowing two aliases get distinct names"
    (let [s (squint/compile-string
             "(ns foo (:require [x.b :as b] [x.c :as c])) (defn b [] (b/f)) (defn c [] (c/g)) (b) (c)")]
      (is (str/includes? s "G__b()"))
      (is (str/includes? s "G__c()"))
      (is (str/includes? s "export { G__b as b, G__c as c }")))))

(deftest named-variadic-fn-munge-test
  (testing "a named variadic fn whose name munges (e.g. has !) emits valid JS and can self-recur"
    (let [s (squint/compile-string
             "(let [sum! (fn sum! [acc & xs] (if (seq xs) (apply sum! (+ acc (first xs)) (rest xs)) acc))] (sum! 0 1 2 3))")]
      ;; the self-reference in the variadic impl must use the munged name
      (is (not (str/includes? s "(sum!")))
      (is (str/includes? s "sum_BANG_")))
    (is (= 6 (jsv! '(let [sum! (fn sum! [acc & xs]
                                 (if (seq xs) (apply sum! (+ acc (first xs)) (rest xs)) acc))]
                      (sum! 0 1 2 3)))))))

(deftest variadic-native-rest-test
  ;; variadic fns use native JS rest params; empty rest is nil (CLJS-compat)
  (is (eq [1 nil] (jsv! '(let [foo (fn [x & xs] [x xs])] (foo 1)))))
  (is (true? (jsv! '(let [foo (fn [x & xs] [x xs])] (= [1 [2 3]] (foo 1 2 3))))))
  ;; apply does the fixed/rest split, passing the rest as a seq (no spread)
  (is (true? (jsv! '(let [foo (fn [x & xs] [x xs])] (= [1 [2 3]] (apply foo [1 2 3]))))))
  (is (true? (jsv! '(let [foo (fn [x & xs] [x xs])] (= [1 [2 3]] (apply foo 1 [2 3]))))))
  (is (eq [1 nil] (jsv! '(let [foo (fn [x & xs] [x xs])] (apply foo [1])))))
  ;; destructured FIXED params: the facade must pass values through to impl, not
  ;; splice the destructuring forms into the call (regression: replicant/clojure-mode)
  (is (true? (jsv! '(let [f (fn [{:keys [a b]} c & xs] [a b c xs])]
                      (= [1 2 3 [4 5]] (f {:a 1 :b 2} 3 4 5))))))
  (is (true? (jsv! '(let [f (fn [{:keys [a b]} c & xs] [a b c xs])]
                      (= [1 2 3 [4 5]] (apply f {:a 1 :b 2} 3 [4 5]))))))
  ;; concat uses the same VARIADIC hook; apply with prefix args must prepend them
  (is (eq [1 2 3 4] (jsv! '(vec (apply concat [1 2] [[3 4]])))))
  (is (eq [1 2 3 4] (jsv! '(vec (apply concat [[1 2] [3 4]])))))
  (is (eq [] (jsv! '(vec (apply concat [])))))
  ;; apply over a variadic fn stays lazy: an infinite seq must not be realized
  (is (= 0 (jsv! '(apply (fn [x & xs] x) (range)))))
  ;; only the consumed prefix of a lazy side-effecting seq is realized
  (is (jsv! '(let [a (atom 0)
                   s (map (fn [x] (swap! a inc) x) (range 1000000))]
               (apply (fn [x & xs] x) s)
               (< @a 1000000)))))

(deftest apply-multi-arity-test
  ;; apply over a multi-arity fn: existing tests only do direct calls. apply must
  ;; pick the right fixed arity by arg count, else the variadic, and stay lazy.
  (let [defs "(defn foo ([a] [:one a]) ([a b] [:two a b]) ([a b & r] [:var a b r]))"]
    (is (eq [:one 1] (jsv! (str defs " (apply foo [1])"))))
    (is (eq [:two 1 2] (jsv! (str defs " (apply foo [1 2])"))))
    (is (true? (jsv! (str defs " (= [:var 1 2 [3]] (apply foo [1 2 3]))"))))
    (is (true? (jsv! (str defs " (= [:var 1 2 [3]] (apply foo 1 [2 3]))")))))
  ;; lazy: apply over a multi-arity variadic must not realize an infinite coll
  (is (= 1 (jsv! '(do (defn h ([a] a) ([a & r] a)) (apply h 1 (range)))))))

(deftest sequential-equality-test
  (testing "vectors, lists and lazy seqs compare equal element-wise, like CLJS"
    (is (jsv! '(= (list 1 2 3) [1 2 3])))
    (is (jsv! '(= [1 2 3] (list 1 2 3))))
    (is (jsv! '(= (map inc [1 2 3]) [2 3 4])))
    (is (jsv! '(= (list 1 2 3) (list 1 2 3))))
    (is (jsv! '(not= (list 1 2) [1 2 3])))
    (is (jsv! '(not= (list 1 2 3) [1 2 4])))
    ;; two lazy seqs of the same type compare element-wise, not as objects
    (is (jsv! '(= (concat nil ["a"]) (concat nil ["a"]))))
    (is (jsv! '(not= (concat nil ["a"]) (concat nil ["b"]))))
    (is (jsv! '(= (map inc [1 2 3]) (map inc [1 2 3]))))
    (is (jsv! '(= {:classes (concat nil ["a"])} {:classes (concat nil ["a"])}))))
  (testing "non-sequential collections are not equal to sequentials"
    (is (jsv! '(not= #{1 2} [1 2])))
    (is (jsv! '(= #{1 2} #{2 1})))
    (is (jsv! '(= {:a 1} {:a 1}))))
  (testing "null and undefined are both nil and compare equal"
    (is (jsv! '(= js/undefined nil)))
    (is (jsv! '(= (keys nil) nil)))
    (is (jsv! '(= {:a (keys nil)} {:a nil})))
    (is (jsv! '(not= nil 5)))
    (is (jsv! '(not= 0 nil)))))

(deftest reader-metadata-test
  (testing "reader metadata on data literals and fns becomes runtime metadata"
    (is (eq {:foo true} (jsv! '(meta ^:foo [1 2]))))
    (is (eq {:foo true} (jsv! '(meta ^:foo {:a 1}))))
    (is (eq {:foo true} (jsv! '(meta ^:foo #{1 2}))))
    (is (eq {:foo true} (jsv! '(meta ^:foo (fn [])))))
    (is (true? (jsv! '(:a/b (meta ^:a/b [1]))))))
  (testing "a fn carrying metadata stays callable"
    (is (eq 42 (jsv! '(let [f ^:foo (fn [] 42)] (f))))))
  (testing "no metadata yields nil"
    (is (nil? (jsv! '(meta [1 2]))))
    (is (nil? (jsv! '(meta (fn []))))))
  (testing "compiler directives (:tag, :async, :gen) do not leak into runtime metadata"
    (is (nil? (jsv! '(meta ^object {}))))
    (is (nil? (jsv! '(meta ^js [1 2])))))
  (testing "^:=> and macro-generated fns compile without with_meta"
    (is (contains? (:used-core-vars (squint/compile* "(defn f [] ^:foo [1])")) "with_meta"))
    (is (not (contains? (:used-core-vars (squint/compile* "(defn f [] ^:=> (fn [x] x))")) "with_meta")))
    (is (not (contains? (:used-core-vars (squint/compile* "(defn f [] (assoc {} :a 1))")) "with_meta")))
    (is (not (contains? (:used-core-vars (squint/compile* "(defn f [k] (get {:a 1} (k) 0))")) "with_meta")))
    (is (nil? (jsv! '(meta ^:=> (fn [x] x)))))))

(deftest require-test
  (let [s (squint/compile-string "(ns test-namespace (:require [\"some-js-library\" :refer [existsSync] :rename {existsSync exists}])) (exists \"README.md\")")]
    (is (and
         (str/includes? s "existsSync as exists")
         (str/includes? s "exists(\"README.md\")"))))
  (let [s (squint/compile-string "(ns test-namespace (:require [\"some-js-library\" :refer [existsSync] :rename {existsSync foo-bar}])) (foo-bar \"README.md\")"
                                 {:repl true})]
    (println s)
    (is (and
         (str/includes? s "existsSync: foo_bar")
         (str/includes? s "globalThis.test_namespace.foo_bar(\"README.md\")")))
    (is (not (str/includes? s "foo-bar") )))
  (testing "alias + refer"
    (let [s (squint/compile-string "(ns foo (:require [\"node:fs\" :as \"fs\" :refer [existsSync]]))")]
      (is (and
           (str/includes? s "import * as fs from 'node:fs';")
           (str/includes? s "import { existsSync } from 'node:fs'"))))
    (let [s (squint/compile-string "(ns foo (:require [\"node:fs\" :as fs :refer [existsSync]]))"
                                   {:repl true})]
      (is (str/includes? s "var fs = await import('node:fs');
var { existsSync } = (await import('node:fs'));
globalThis.foo.existsSync = existsSync;
globalThis.foo.fs = fs;")))))

(deftest repl-require-test
  (testing "a library ns :as binds to the module's exports, not globalThis.<ns>"
    (let [s (squint/compile-string "(ns foo (:require [clojure.string :as str])) (str/join \",\" [1 2])"
                                   {:repl true})]
      (is (str/includes? s "var str = await import('squint-cljs/src/squint/string.js')"))
      (is (not (str/includes? s "globalThis.clojure.string")))))
  (testing "a bare [ns] require resolves like [ns :as ns] (registers the alias)"
    (let [bare (squint/compile-string "(ns foo (:require [bar])) (bar/baz)" {:repl true})]
      (is (str/includes? bare "var bar = globalThis.bar"))
      (is (str/includes? bare "globalThis.foo.bar = bar"))
      (is (str/includes? bare "globalThis.foo.bar.baz()"))))
  (testing "a bare dotted [some.ns] require imports once (no duplicate)"
    (let [s (squint/compile-string "(ns foo (:require [some.ns]))")
          n (count (re-seq #"import \* as some_DOT_ns " s))]
      (is (= 1 n))))
  (testing "a resolved local ns :as binds the alias to the live globalThis cell"
    (let [s (squint/compile-string "(ns foo.main (:require [foo.core :as fc])) (fc/x)"
                                   {:repl true
                                    :resolve-ns (fn [sym] (when (= 'foo.core sym) "./foo/core.js"))})]
      (is (str/includes? s "await import('./foo/core.js'); var fc = globalThis.foo.core"))
      (is (str/includes? s "var foo_DOT_core = globalThis.foo.core"))))
  (testing "a bare resolved local ns require binds the live cell too"
    (let [s (squint/compile-string "(ns foo.main (:require [foo.core])) (foo.core/x)"
                                   {:repl true
                                    :resolve-ns (fn [sym] (when (= 'foo.core sym) "./foo/core.js"))})]
      (is (str/includes? s "await import('./foo/core.js'); var foo_DOT_core = globalThis.foo.core"))))
  (testing "a local ns :refer resolves through the provider's live cell"
    (let [s (squint/compile-string "(ns foo.main (:require [foo.core :refer [render-game]])) (render-game 1)"
                                   {:repl true
                                    :resolve-ns (fn [sym] (when (= 'foo.core sym) "./foo/core.js"))})]
      (is (str/includes? s "globalThis.foo.core.render_game(1)")))
    (testing "with :rename"
      (let [s (squint/compile-string "(ns foo.main (:require [foo.core :refer [render-game] :rename {render-game rg}])) (rg 1)"
                                     {:repl true
                                      :resolve-ns (fn [sym] (when (= 'foo.core sym) "./foo/core.js"))})]
        (is (str/includes? s "globalThis.foo.core.render_game(1)"))))
    (testing "own def shadows the refer"
      (let [s (squint/compile-string "(ns foo.main (:require [foo.core :refer [render-game]])) (def render-game 1) render-game"
                                     {:repl true
                                      :resolve-ns (fn [sym] (when (= 'foo.core sym) "./foo/core.js"))})]
        (is (str/includes? s "globalThis.foo.main.render_game")))))
  (testing "test macros with a cljs.test require import squint's test module despite a catch-all :resolve-ns (#998)"
    (let [s (squint/compile-string "(ns foo (:require [cljs.test :refer [deftest is]])) (deftest bar (is (= 1 1)))"
                                   {:resolve-ns (fn [sym] (str "./" sym ".js"))})]
      (is (str/includes? s "import * as clojure_DOT_test from 'squint-cljs/src/squint/test.js'"))
      (is (not (str/includes? s "./clojure.test.js")))))
  (testing "a qualified ref to an unrequired local ns auto-imports via :resolve-ns"
    (let [s (squint/compile-string "(foo.core/x)"
                                   {:resolve-ns (fn [sym] (when (= 'foo.core sym) "./foo/core.js"))})]
      (is (str/includes? s "import * as foo_DOT_core from './foo/core.js'"))))
  (testing "a require registers only its own aliases: an earlier alias var is
            scoped to the IIFE of the eval that created it"
    (let [opts {:repl true :elide-exports true}
          first-eval (squint/compile-string* "(require '[\"lib-a\" :as a])" opts nil)
          js (:javascript (squint/compile-string* "(require '[\"lib-b\" :as b])" opts first-eval))]
      (is (str/includes? js "globalThis.user.b = b"))
      (is (not (str/includes? js "globalThis.user.a = a")))))
  (testing "a squint.core require binds no alias, so none is registered"
    (let [s (squint/compile-string "(ns foo (:require [squint.core :refer [defclass]]))"
                                   {:repl true})]
      (is (not (str/includes? s "squint_DOT_core"))))
    (testing "bare, and next to another require"
      (let [s (squint/compile-string "(ns foo (:require [squint.core] [\"lib-a\" :as a]))"
                                     {:repl true})]
        (is (not (str/includes? s "squint_DOT_core")))
        (is (str/includes? s "globalThis.foo.a = a"))))))

(deftest core-ns-alias-test
  (testing "a core ns binds no module, so its alias resolves to the core var"
    (doseq [opts [{} {:repl true}]]
      (testing "in call position"
        (is (str/includes? (squint/compile-string "(ns foo (:require [squint.core :as sc])) (sc/inc 1)" opts)
                           "(1 + 1)")))
      (testing "as a value"
        (let [s (squint/compile-string "(ns foo (:require [squint.core :as sc])) (map sc/inc [1 2])" opts)]
          (is (str/includes? s "squint_core.inc"))
          (is (not (str/includes? s "sc.inc")))))
      (testing "fully qualified as a value"
        (let [s (squint/compile-string "(ns foo (:require [squint.core])) (map squint.core/inc [1 2])" opts)]
          (is (str/includes? s "squint_core.inc"))
          (is (not (str/includes? s "squint.core.inc")))))
      (testing "a macro through the alias"
        (is (str/includes? (squint/compile-string "(ns foo (:require [squint.core :as sc])) (sc/defclass Bar (extends js/Object))" opts)
                           "class Bar$ extends Object")))))
  (testing "cljs.core keeps binding its alias to the module"
    (let [s (squint/compile-string "(ns foo (:require [cljs.core :as cc])) (map cc/inc [1 2])")]
      (is (str/includes? s "cc.inc")))))

(deftest let-shadow-rename-test
  ;; shadowed bindings rename with a _ separator; top-level renames append a
  ;; bare gensym number. Same-shape suffixes collided when the two counters
  ;; produced the same digits (seq__3 -> seq__37 from both).
  (let [js (squint/compile-string "(let [x 1] (let [x 2] (prn x)))" {:repl true})]
    (is (re-find #"let x\d+ = 1" js))
    (is (re-find #"const x_\d+ = 2" js))))

(deftest import-attributes-test
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json\" :with {:type :json}]))" {:elide-imports false})
                     "with {\"type\": \"json\"}"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json\" :with {:type :json}]))" {:elide-imports false
                                                                                       :repl true})
                     ", ({\"with\": ({\"type\": \"json\"})})"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json\" :as dude :with {:type :json}]))" {:elide-imports false})
                     "with {\"type\": \"json\"}"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json\" :as dude :with {:type :json}]))" {:elide-imports false
                                                                                       :repl true})
                     ", ({\"with\": ({\"type\": \"json\"})})"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json\" :refer [x] :with {:type :json}]))" {:elide-imports false})
                     "with {\"type\": \"json\"}"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json\" :refer [x] :with {:type :json}]))" {:elide-imports false
                                                                                                  :repl true})
                     ", ({\"with\": ({\"type\": \"json\"})})"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json$default\" :with {:type :json}]))" {:elide-imports false})
                     "with {\"type\": \"json\"}"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json$default\" :with {:type :json}]))" {:elide-imports false
                                                                                               :repl true})
                     ", ({\"with\": ({\"type\": \"json\"})})"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json$default\" :as dude :with {:type :json}]))" {:elide-imports false})
                     "with {\"type\": \"json\"}"))
  (is (str/includes? (jss! "(ns foo (:require [\"./foo.json$default\" :as dude :with {:type :json}]))" {:elide-imports false
                                                                                               :repl true})
                     ", ({\"with\": ({\"type\": \"json\"})})")))

(deftest default-require-test
  (let [js (squint/compile-string "(ns foo (:require [\"some-js-lib$default\" :as a :refer [atom]])) atom")]
    (is (str/includes? js "import default$_1 from 'some-js-lib'"))
    (is (str/includes? js "const { atom } = default$_1;")))
  (let [js (squint/compile-string "(ns foo (:require [\"some-js-lib$default\" :as a :refer [atom]])) atom" {:repl true})]
    (is (str/includes? js "var { atom } = (await import('some-js-lib')).default;"))))

(deftest ns-test-async
  (t/async done
    (let [js (squint/compile-string "(ns foo (:require [clojure.string :as str])) (str 1 2 3 (str/join \",\" [1 2 3]))" {:repl true
                                                                                                                         :context :return})]
      (-> (.then (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))
                 (fn [v]
                   (is (= "1231,2,3" v))))
          (.finally done)))))

(deftest global-ns-test
  (t/async done
    (-> (p/let [js (squint/compile-string "(ns foo.bar) (def x 1) (ns other.ns) foo.bar/x" {:repl true
                                                                                            :context :return
                                                                                            :elide-exports true})
                v (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))]
          (is (= 1 v)))
        (p/catch (fn [err] (is (throw err))))
        (p/finally done))))

(deftest require-with-kebab-case-alias-test
  (let [s (squint/compile-string "(ns test-namespace (:require [\"some-js-library$default\" :as some-js-lib])) (some-js-lib/some_fn)")]
    (is (str/includes? s "import some_js_lib from 'some-js-library';"))
    (is (str/includes? s "some_js_lib.some_fn();"))
    (is (not (str/includes? s "import * as some_js_lib"))))

  (let [s (squint/compile-string "(ns test-namespace (:require [\"some-js-library\" :as some-js-lib])) (some-js-lib/some_fn)")]
    (is (str/includes? s "import * as some_js_lib from 'some-js-library'"))
    (is (str/includes? s "some_js_lib.some_fn();")))

  (let [s (squint/compile-string "(ns test-namespace (:require [\"./local_file.mjs\" :as local-file])) (local-file/some_fn)")]
    (is (str/includes? s "import * as local_file from './local_file.mjs'"))
    (is (str/includes? s "local_file.some_fn();")))
  (let [s (squint/compile-string "(ns bar (:require [\"./foo.mjs\" #_#_:refer [foo-bar] :as foo-alias])) (prn foo-alias/foo-bar)")]
    (is (str/includes? s "import * as foo_alias from './foo.mjs'"))
    (is (str/includes? s "prn(foo_alias.foo_bar);")))
  (doseq [repl [false true]]
    (let [js (squint/compile-string "(require '[clojure.string :as str-ing]) (str-ing/join [1 2 3])" {:repl repl})]
      (is (not (str/includes? js "str-ing")))
      (is (str/includes? js "str_ing")))))

(deftest alias-with-dots-test
  (doseq [repl [false true]]
    (let [s (squint/compile-string "(ns test-namespace (:require [\"foo\" :as foo] [\"foo_bar\" :as foo.bar]))
(foo.bar)
(foo.bar/existsSync \"\")" {:repl repl})]
      (is (str/includes? s "foo_DOT_bar"))
      (is (not (str/includes? s "foo.bar"))))))

(deftest js-alias-reserved-member-test
  (doseq [repl [false true]]
    (let [s (squint/compile-string "(ns foo (:require [\"cytoscape\" :as cy] [\"highcharts$default\" :as hc] [my.other :as o])
  (:require-global [maplibregl.Map :as Map]))
(cy/default 1) (cy/class 2) (hc/new 3) (o/class 4) (Map/default 5)" {:repl repl})]
      (is (str/includes? s "cy.default(1)"))
      (is (str/includes? s "cy.class(2)"))
      (is (str/includes? s "hc.new(3)"))
      (is (str/includes? s "o.class$(4)"))
      (is (str/includes? s "Map.default(5)")))))

;;; end ns / require related tests

(deftest letfn-test
  (is (= 3 (jsv! '(letfn [(f [x] (g x)) (g [x] (inc x))] (f 2)))))
  (is (= 20 (jsv! '(do (defn foo [] (letfn [(g [x] (f x)) (f [x] (* 2 x))] (g 10))) (foo))))))

(deftest refer-clojure-exclude-test
  (is (= "yolo" (jsv! '(do (ns foo (:refer-clojure :exclude [assoc])) (defn assoc [m x y] :yolo) (assoc {} :foo :bar))))))

(deftest double-names-in-sig-test
  (is (= 2 (jsv! '(do (defn foo [x x] x) (foo 1 2))))))

(deftest try-catch-test
  (is (= 2 (jsv! '(try (assoc :foo 1 2) (catch :default _ 2)))))
  (is (= 2 (jsv! '(try (assoc :foo 1 2) (catch :default _ 2)))))
  (testing "a catch binding that needs munging is referred to by the same name (#1050)"
    (is (= "boom" (jsv! '(try (throw (js/Error. "boom"))
                              (catch :default abort-error (.-message abort-error))))))
    (is (= "boom" (jsv! '(try (throw (js/Error. "boom"))
                              (catch :default ok? (.-message ok?))))))
    (is (= "boom" (jsv! '(let [err! 1]
                           (try (throw (js/Error. "boom"))
                                (catch :default err! (.-message err!)))))))))

(deftest recur-across-try-test
  (testing "recur inside try reaches its loop, in return position"
    (is (= 3 (jsv! '(let [f (fn []
                              (loop [i 0]
                                (try (if (< i 3) (recur (inc i)) i)
                                     (catch :default _ :caught))))]
                      (f))))))
  (testing "and with the loop itself in expression position"
    (is (= "3" (jsv! '(str (loop [i 0]
                             (try (if (< i 3) (recur (inc i)) i)
                                  (catch :default _ :caught))))))))
  (testing "a finally clause runs on every recur, per JS continue semantics"
    (is (= 4 (jsv! '(let [n (atom 0)
                          f (fn []
                              (loop [i 0]
                                (try (if (< i 3) (recur (inc i)) i)
                                     (finally (swap! n inc)))))]
                      (f)
                      @n)))))
  (testing "recur from a catch clause"
    (is (= 3 (jsv! '(let [f (fn []
                              (loop [i 0]
                                (try (if (< i 3) (throw (js/Error. "again")) i)
                                     (catch :default _ (recur (inc i))))))]
                      (f)))))))

(deftest dissoc!-test
  (is (eq #js {"1" 2 "3" 4} (jsv! '(dissoc! {"1" 2 "3" 4}))))
  (is (eq #js {"1" 2 "3" 4} (jsv! '(let [x {"1" 2 "3" 4}]
                                     (dissoc! x)
                                     x))))
  (is (eq #js {"3" 4} (jsv! '(dissoc! {"1" 2 "3" 4} "1"))))
  (is (eq #js {"3" 4} (jsv! '(let [x {"1" 2 "3" 4}]
                               (dissoc! x "1")
                               x))))
  (is (eq #js {} (jsv! '(dissoc! {}))))
  (is (eq #js {} (jsv! '(let [x {"1" 2 "3" 4}]
                          (dissoc! x "1" "3")
                          x)))))

(deftest dissoc-test
  (is (eq nil (jsv! '(dissoc nil "1"))))
  (is (eq #js {"1" 2 "3" 4} (jsv! '(dissoc {"1" 2 "3" 4}))))
  (is (eq #js {"3" 4} (jsv! '(dissoc {"1" 2 "3" 4} "1"))))
  (is (eq #js {} (jsv! '(dissoc {"1" 2 "3" 4} "1" "3"))))
  (testing "a non-map throws, like CLJS"
    (is (thrown? js/Error (jsv! '(dissoc [] 0))))))

(deftest dissoc-identity-test
  (testing "returns the same coll when no removed key is present (cljs parity)"
    (is (true?  (jsv! '(let [m {"1" 2 "3" 4}] (identical? m (dissoc m "9"))))))
    (is (true?  (jsv! '(let [m {"1" 2 "3" 4}] (identical? m (dissoc m "9" "8"))))))
    (is (true?  (jsv! '(let [m (js/Map. [["1" 2]])] (identical? m (dissoc m "9")))))))
  (testing "copies (new coll) when a removed key is present"
    (is (false? (jsv! '(let [m {"1" 2 "3" 4}] (identical? m (dissoc m "1"))))))
    (is (false? (jsv! '(let [m (js/Map. [["1" 2]])] (identical? m (dissoc m "1"))))))))

(deftest js-obj-test
  (is (eq #js {} (jsv! '(js-obj))))
  (is (eq #js {:a 1} (jsv! '(js-obj :a 1))))
  (is (eq #js {:a 1 :b 2} (jsv! '(js-obj :a 1 :b 2)))))

(deftest empty-list-test
  (is (eq #js [] (jsv! "()"))))

(deftest and-or-test
  (is (eq true (jsv! '(and))))
  (is (eq nil (jsv! '(or))))
  (is (eq "0" (jsv! '(str (or 0 1)))))
  (is (eq "1" (jsv! '(str (and 0 1)))))
  (testing "or skips nil and false operands"
    (is (eq [0 "" 3] (jsv! "(let [f (fn [x] x) a 0 b \"\"] [(or a 1) (or b 1) (or (f nil) (f false) 3)])"))))
  (testing "and stops at nil and false operands"
    (is (eq [nil false 3] (jsv! "(let [f (fn [x] x) a 1 b 0] [(and a (f nil) 3) (and (f false) 3) (and b (f \"\") 3)])"))))
  (testing "a call operand runs once"
    (is (eq [5 1] (jsv! "(let [n (atom 0) f (fn [] (swap! n inc) nil)] [(or (f) 5) @n])")))
    (is (eq [5 1] (jsv! "(let [n (atom 0) f (fn [] (swap! n inc) 3)] [(and (f) 5) @n])"))))
  (testing "a dotted symbol operand runs a getter once"
    (is (eq [5 1] (jsv! "(let [n (atom 0)
                              o (js/Object.defineProperty #js {} \"p\" #js {:get (fn [] (swap! n inc) nil)})]
                          [(or o.p 5) @n])"))))
  (testing "a local operand compiles to an expression without a function"
    (doseq [input ["(let [x 1 y 2] (inc (or x y)))" "(let [x 1 y 2] (inc (and x y)))" "(let [x 1 y 2 z 3] (inc (or x (and y z))))"]]
      (let [js (jss! input)]
        (is (not (str/includes? js "=>")) js)
        (is (not (str/includes? js "const")) js))))
  (testing "a chain of boolean operands is boolean"
    (doseq [input ["(if (or (nil? x) (nil? y)) 1 2)" "(if (and (nil? x) (< 1 2) (nil? y)) 1 2)"]]
      (is (not (str/includes? (jss! input) "truth_")) input))
    (is (eq 2 (jsv! "(let [x 1 y 1] (if (or (nil? x) (nil? y)) 1 2))")))
    (is (eq 1 (jsv! "(let [x nil y 1] (if (and (nil? x) (< 1 2) (some? y)) 1 2))"))))
  (testing "a boolean operand before a number keeps the truth check"
    (is (str/includes? (jss! "(if (and (some? x) 0) 1 2)") "truth_"))
    (is (eq 1 (jsv! "(let [x 1] (if (and (some? x) 0) 1 2))"))))
  (testing "a let in a top-level or keeps its renamed local"
    (is (str/includes? (jss! "(def a1 5) (or (let [a 1] (+ a a1)) 2)") "const a_1 = 1"))
    (is (eq 6 (jsv! "(def a1 5) (or (let [a 1] (+ a a1)) 2)"))))
  (testing "a ~{} in an operand is left alone"
    (is (eq 2 (jsv! "(let [x \"~{}\"] (inc (or (= x \"~{}\") 0)))")))
    (is (eq 2 (jsv! "(let [x \"~{}\"] (inc (and (= x \"~{}\") 1)))"))))
  (testing "a global getter operand runs once"
    (is (eq [7 1] (jsv! "(let [n (atom 0)]
                          (js/Object.defineProperty js/globalThis \"g3\" #js {:get (fn [] (swap! n inc) (if (= 1 @n) 7 nil)) :configurable true})
                          [(or g3 42) @n])")))
    (is (eq [7 1] (jsv! "(let [n (atom 0)]
                          (js/Object.defineProperty js/globalThis \"g1\" #js {:get (fn [] (swap! n inc) (if (= 1 @n) 7 nil)) :configurable true})
                          [(or js/g1 42) @n])")))
    (is (eq [nil 1] (jsv! "(let [n (atom 0)]
                            (js/Object.defineProperty js/globalThis \"g2\" #js {:get (fn [] (swap! n inc) nil) :configurable true})
                            [(and js/g2 42) @n])"))))
  (testing "a deftype field operand runs a getter once"
    (is (eq 7 (jsv! "(deftype T [x] Object (foo [_] (or x 42)))
                     (let [t (->T nil) n (atom 0)]
                       (js/Object.defineProperty t \"x\" #js {:get (fn [] (swap! n inc) (if (= 1 @n) 7 nil))})
                       (.foo t))"))))
  (testing "a defrecord field operand runs a getter once"
    (is (eq 7 (jsv! "(defrecord R [x] Object (foo [_] (or x 42)))
                     (let [r (->R nil) n (atom 0)]
                       (js/Object.defineProperty r \"x\" #js {:get (fn [] (swap! n inc) (if (= 1 @n) 7 nil))})
                       (.foo r))"))))
  (testing "a defclass field operand runs a getter once"
    (is (eq 7 (jsv! "(defclass A
                       (field value)
                       (constructor [this]
                         (let [n (atom 0)]
                           (js/Object.defineProperty this \"value\" #js {:get (fn [] (swap! n inc) (if (= 1 @n) 7 nil)) :configurable true})))
                       Object
                       (foo [_] (or value 42)))
                     (.foo (A.))"))))
  (testing "a boolean-tagged assignment as first operand"
    (is (eq [2 true] (jsv! "(let [o #js {}] [(inc (or ^boolean (set! (.-a o) (nil? nil)) 5)) (.-a o)])")))
    (is (eq [2 false] (jsv! "(let [o #js {}] [(inc (or ^boolean (set! (.-a o) (nil? 1)) 1)) (.-a o)])")))
    (is (eq [2 true] (jsv! "(let [o #js {}] [(inc (and (coercive-boolean (set! (.-a o) true)) 1)) (.-a o)])"))))
  (testing "an assignment after a boolean operand"
    (is (eq [2 1] (jsv! "(let [o #js {}] [(inc (or (nil? 1) (set! (.-a o) 1))) (.-a o)])")))
    (is (eq [2 1] (jsv! "(let [o #js {}] [(inc (and (nil? nil) (set! (.-a o) 1))) (.-a o)])"))))
  (testing "a boolean operand compiles to || and &&"
    (is (str/includes? (jss! "(inc (or (nil? x) y))") "||"))
    (is (str/includes? (jss! "(inc (and (nil? x) y))") "&&")))
  (testing "or accepts recur in the last operand"
    (is (eq 4 (jsv! "(loop [i 0] (or (when (> i 3) i) (recur (inc i))))"))))
  (testing "and accepts recur after a boolean operand"
    (is (false? (jsv! "(loop [i 0] (and (< i 3) (recur (inc i))))")))
    (is (eq [false 3] (jsv! "(let [n (atom 0)] [(loop [i 0] (and (< i 3) (do (swap! n inc) true) (recur (inc i)))) @n])"))))
  (testing "or accepts recur after a boolean operand"
    (is (true? (jsv! "(loop [i 0] (or (> i 3) (recur (inc i))))")))))

(deftest fn-direct-invoke-test
  (is (eq 2 (jsv! '(#(inc %) 1)))))

(deftest empty-test
  (testing "non-collections and class instances give nil, like CLJS"
    (is (nil? (jsv! "(empty \"foo\")")))
    (is (nil? (jsv! "(empty 1)")))
    (is (nil? (jsv! "(empty nil)")))
    (is (nil? (jsv! "(empty inc)")))
    (is (nil? (jsv! "(empty (js/Date.))"))))
  (testing "collections still empty"
    (is (eq #js [] (jsv! "(empty [1 2])")))
    (is (eq #js {} (jsv! "(empty {:a 1})")))
    (is (eq #js {} (jsv! "(empty (js/Object.create nil))")))))

(deftest nested-def-not-exported-test
  (testing "a def or deftype inside a fn emits a function-scoped var and is not exported"
    (let [js (squint/compile-string "(ns foo) (defn f [] (def inner 1) inner) (defn g [] (deftype T [x]) (->T 1))")]
      (is (str/includes? js "export { f, g }"))))
  (testing "a def inside a top-level when is still exported"
    (let [js (squint/compile-string "(ns foo) (when true (deftype T [x]) (defn h [] (->T 1)))")]
      (is (str/includes? js "export { __GT_T, h }")))))

(defn wrap-async [s]
  (str/replace "(async function () {\n%s\n})()" "%s" s))

(deftest defclass-destructuring-test
  (testing "a method destructures its arguments"
    (is (eq [1 2 3] (jsv! "(defclass A Object (foo [_ {:keys [a]} [b c]] [a b c]))
                           (.foo (A.) {:a 1} [2 3])"))))
  (testing "a `^:js` map argument stays a JS destructuring pattern"
    (is (eq 1 (jsv! "(defclass A Object (foo [_ ^:js {:keys [a]}] a))
                     (.foo (A.) #js {:a 1})"))))
  (testing "an async method destructures its arguments"
    (is (re-find #"async foo\(p__\d+\)" (jss! "(defclass A Object (^:async foo [_ {:keys [a]}] (await a)))")))))

(deftest defclass-get-set-test
  (testing "getters and setters"
    (is (str/includes? (jss! "(defclass A Object (^:get x [this] 1))") "get x("))
    (is (str/includes? (jss! "(defclass A Object (^:set x [this v] v))") "set x("))
    (is (not (str/includes? (jss! "(defclass A Object (^:set x [this v] v))") "return")))
    (is (str/includes? (jss! "(defclass A Object (^:static ^:get x [this] 1))") "static get x("))
    (is (= 6 (jsv! "(defclass A (field -y 3) (constructor [this]) Object (^:get doubled [this] (* 2 -y)))
                    (.-doubled (new A))")))
    (is (= 10 (jsv! "(defclass A (field -y 1) (constructor [this])
                       Object
                       (^:get doubled [this] (* 2 -y))
                       (^:set doubled [this v] (set! -y (/ v 2))))
                     (let [a (new A)] (set! (.-doubled a) 10) (.-doubled a))"))))
  (testing "a getter takes no arguments and a setter takes one"
    (is (thrown? js/Error (jss! "(defclass A Object (^:get x [this v] 1))")))
    (is (thrown? js/Error (jss! "(defclass A Object (^:set x [this] 1))")))
    (is (thrown? js/Error (jss! "(defclass A Object (^:set x [this a b] 1))"))))
  (testing "get and set do not combine with each other, async or gen"
    (is (thrown? js/Error (jss! "(defclass A Object (^:get ^:set x [this] 1))")))
    (is (thrown? js/Error (jss! "(defclass A Object (^:get ^:async x [this] 1))")))
    (is (thrown? js/Error (jss! "(defclass A Object (^:get ^:gen x [this] 1))")))))

(deftest defclass-protocol-test
  (is (= 1 (jsv! "(defprotocol P (f [_])) (defclass A P (f [_] 1)) (f (A.))"))))

(deftest defclass-test
  (async done
    #_(println (jss! (str (fs/readFileSync "test-resources/defclass_test.cljs"))))
    (is (str/includes? (squint/compile-string "(defclass Foo-bar (constructor [this]))")
                       "export { Foo_bar }"))
    (is (str/includes? (:javascript (squint/compile-string* "(defclass Foo (constructor [this]))" {:repl true
                                                                                                   :context :return}))
                       "return Foo"))
    (is (not (str/includes? (:javascript (squint/compile-string* "(defclass WithoutConstructor Object (toString [_] \"bar\"))"))
                            "constructor")))
    (let [source (str (fs/readFileSync "test-resources/defclass_test.cljs"))]
      (-> (p/let [v (jsv! source)
                  _ (is (= "<<<<1-3-3>>>>,1-3-3,true,false,42,4,6,1,2,foo,bar,3" (str v)))
                  state {}
                  {:keys [javascript] :as state}
                  (squint/compile-string*  "
(defclass Foo (constructor [this]) Object (toString [_] \"foo\"))
(defclass WithoutConstructor Object (toString [_] \"bar\"))"
                                           {:repl true
                                            :context :return
                                            :elide-exports true}
                                           state)
                  _ (js/eval (wrap-async javascript))
                  {:keys [_state javascript]}
                  (squint/compile-string* "[(str (new Foo)) (str (new WithoutConstructor))]"
                                          {:repl true
                                           :context :return
                                           :elide-exports true}
                                          state)
                  v (js/eval (wrap-async javascript))
                  _ (is (eq ["foo" "bar"] v))])
          (p/finally done)))))

(deftest validator-test
  (is (true? (jsv! "(let [v odd? a (atom 1 :validator v)] (identical? v (get-validator a)))")))
  (is (nil? (jsv! "(get-validator (atom 1))")))
  (is (= 3 (jsv! "(let [a (atom 1)] (set-validator! a odd?) (reset! a 3))")))
  (is (thrown? js/Error (jsv! "(let [a (atom 1)] (set-validator! a odd?) (reset! a 2))")))
  (testing "a validator rejecting the current state throws, like CLJS"
    (is (thrown? js/Error (jsv! "(set-validator! (atom 2) odd?)"))))
  (testing "removing the validator"
    (is (= 2 (jsv! "(let [a (atom 1 :validator odd?)] (set-validator! a nil) (reset! a 2))")))))

(deftest atom-test
  (is (= 1 (jsv! "(def x (atom 1)) (def y (atom 0)) (add-watch x :foo (fn [k r o n] (swap! y inc))) (reset! x 2) (remove-watch x :foo) (reset! x 3) @y")))
  (testing "add-watch and remove-watch return the reference"
    (is (true? (jsv! "(def x (atom 1)) (identical? x (add-watch x :foo (fn [k r o n])))")))
    (is (true? (jsv! "(def x (atom 1)) (add-watch x :foo (fn [k r o n])) (identical? x (remove-watch x :foo))"))))
  (is (= 3 (jsv! "(def x (atom 1)) (let [[old new] (reset-vals! x 2)] (+ old new))")))
  (is (= 3 (jsv! "(def x (atom 1)) (let [[old new] (swap-vals! x inc)] (+ old new))")))
  (is (true? (jsv! "(def x (atom 1)) (compare-and-set! x 1 2)")))
  (is (false? (jsv! "(def x (atom 1)) (compare-and-set! x 2 3)")))
  (testing "reset! returns the new value"
    (is (= 2 (jsv! "(reset! (atom 1) 2)"))))
  (testing ":meta and :validator options, like CLJS"
    (is (eq #js {"foo" 1} (jsv! "(meta (atom nil :meta {:foo 1}))")))
    (is (= 3 (jsv! "(let [a (atom 1 :validator odd?)] (reset! a 3))")))
    (is (thrown? js/Error (jsv! "(let [a (atom 1 :validator odd?)] (reset! a 2))")))
    (is (thrown? js/Error (jsv! "(let [a (atom 1 :validator odd?)] (swap! a inc))"))))
  (testing "satisfies IAtom and IDeref"
    (is (true? (jsv! "(satisfies? IAtom (atom nil))")))
    (is (true? (jsv! "(satisfies? cljs.core/IAtom (atom nil))")))
    (is (true? (jsv! "(satisfies? IDeref (atom nil))")))
    (is (not (jsv! "(satisfies? IAtom 1)"))))
  (testing "a custom protocol dispatch miss throws the same clear error"
    (is (thrown-with-msg? js/Error #"No protocol method IFoo.-bar defined for type number: 42"
                          (jsv! "(defprotocol IFoo (-bar [x])) (-bar 42)")))
    (is (thrown-with-msg? js/Error #"No protocol method IFoo.-bar defined for type null"
                          (jsv! "(defprotocol IFoo (-bar [x])) (-bar nil)"))))
  (testing "deref without IDeref or _deref throws a clear error"
    (is (thrown-with-msg? js/Error #"No protocol method IDeref.-deref"
                          (jsv! "(deref 1)")))
    (is (thrown-with-msg? js/Error #"No protocol method IDeref.-deref"
                          (jsv! "(deref nil)"))))
  (testing "IDeref is extensible: -deref backs deref and @"
    (is (= 7 (jsv! "(-deref (atom 7))")))
    (is (= [42 9 true]
           (js->clj (jsv! "(deftype Box [v]) (extend-type Box IDeref (-deref [x] (.-v x))) [@(->Box 42) (-deref (->Box 9)) (satisfies? IDeref (->Box 1))]"))))))

(deftest override-core-var-test
  (is (= 1 (jsv! "(def count 1) (set! count (inc count)) (defn frequencies [x] (dec x)) (frequencies count)"))))

(deftest lazy-seq-test
  (is (eq #js [1] (jsv! "(vec (cons 1 (lazy-seq nil)))")))
  (is (eq #js [1 2] (jsv! "(vec (cons 1 (lazy-seq (cons 2 nil))))")))
  (testing "lazy-seq body is only evaluated once"
    (is (eq [[1 2] [1 2 3 4 5]]
            (js->clj (jsv! "(def a (atom [])) (defn log [x] (swap! a conj x) x)  (def x (lazy-seq (cons (doto 1 log) (lazy-seq (cons (doto 2 log) (vec (map inc [2 3 4]))))))) (vec x) (vec x) [@a (vec x)]"))))))

(deftest lazy-seq-index-of-test
  (is (= 2 (jsv! "(.indexOf (concat [1 2] [3 4]) 3)")))
  (is (= -1 (jsv! "(.indexOf (concat [1 2] [3 4]) 9)")))
  (testing "reference equality, like a JS array"
    (is (= -1 (jsv! "(.indexOf (concat [[1]] [[2]]) [2])"))))
  (testing "fromIndex"
    (is (= 2 (jsv! "(.indexOf (concat [1 2] [1 2]) 1 1)")))))

(deftest keep-indexed-test
  (is (eq #js [12 14 16 18 20] (jsv! "(vec (keep-indexed (fn [i e] (when (odd? i) (inc e))) (range 10 20)))")))
  (is (eq #js [12 14 16 18 20] (jsv! "(into [] (keep-indexed (fn [i e] (when (odd? i) (inc e)))) (range 10 20))")))
  (is (eq #js [false] (jsv! "(vec (keep-indexed (fn [_ e] e) [false nil]))")))
  (is (eq #js ["x" "y"] (jsv! "(into [] (keep-indexed [:x :y]) [1 2])"))))

(deftest into-array-test
  (is (eq (clj->js [[1 2 3] [1 2 3]]) (jsv! "[(into-array [1 2 3]) (into-array String [1 2 3])]"))))

(deftest iterate-test
  (is (eq (clj->js (vec (take 10 (iterate inc 0)))) (jsv! "(vec (take 10 (iterate inc 0)))"))))

(deftest juxt-test
  (is (eq #js [2 0] (jsv! "((juxt inc dec) 1)"))))

(deftest to-fn-callable-test
  (testing "collections and keywords are callable as lookups in fn position"
    (is (eq #js [20] (jsv! "((juxt [10 20]) 1)")))
    (is (eq #js [5] (jsv! "((juxt {:a 5}) :a)")))
    (is (eq #js [3] (jsv! "((juxt #{3}) 3)")))
    (is (eq #js [9] (jsv! "((juxt :k) {:k 9})"))))
  (testing "a seq, list or non-lookup value is not callable, like a non-IFn in CLJS"
    (is (thrown? js/Error (jsv! "((juxt (range)))")))
    (is (thrown? js/Error (jsv! "((juxt (list 1 2)) 0)")))
    (is (thrown? js/Error (jsv! "((juxt 1)))")))))

(deftest fn?-test
  (is (true? (jsv! "(fn? inc)"))))

(deftest re-seq-test
  (is (eq #js ["foo" "foo" "foo"] (jsv! "(vec (re-seq #\"foo\" \"foobfoobfoo\"))")))
  (testing "stack consumption"
    (is (eq 4000 (jsv! '(count (re-seq #"d" (apply str (repeat 4000 "d")))))))))

(deftest bit-tests
  (is (= 3 (jsv! "(+ (bit-and 1 2 3) (bit-or 1 2 3))")))
  (is (= 64 (jsv! "(bit-shift-left 8 3)")))
  (is (= 8 (jsv! "(bit-shift-left (if true 1 2) 3)"))))

(deftest alias-conflict-test
  (let [expr (fs/readFileSync "test-resources/alias_conflict_test.cljs" "UTF-8")
        js (:javascript (squint/compile-string* expr {:core-alias "squint_core"}))]
    (when (not (fs/existsSync "test-output"))
      (fs/mkdirSync "test-output"))
    (fs/writeFileSync "test-output/foo.mjs" js)
    (is (str/includes? (process/execSync "node test-output/foo.mjs")
                       "[[-1 -2 -3] true -10]"))))

(deftest pre-post-test
  (testing "pre"
    (is (thrown-with-msg? js/Error #"Assert failed:.*number.*"
                          (jsv! "((fn [x] {:pre [(number? x)] :post [(even? %)]} (dec x)) :foo)")))
    (is (thrown-with-msg? js/Error #"Assert failed:.*number.*"
                          (jsv! "(defn foo [x] {:pre [(number? x)] :post [(even? %)]} (dec x)) (foo :foo)"))))
  (testing "post"
    (is (thrown-with-msg? js/Error #"Assert failed:.*even.*"
                          (jsv! "((fn [x] {:pre [(number? x)] :post [(even? %)]} (dec x)) 2)")))
    (is (thrown-with-msg? js/Error #"Assert failed:.*even.*"
                          (jsv! "(defn foo [x] {:pre [(number? x)] :post [(even? %)]} (dec x)) (foo 2)"))))
  (testing "all good"
    (is (= 2 (jsv! "((fn [x] {:pre [(number? x)] :post [(even? %)]} (dec x)) 3)")))
    (is (= 2 (jsv! "(defn foo [x] {:pre [(number? x)] :post [(even? %)]} (dec x)) (foo 3)")))))

(deftest def-with-docstring-test
  (is (= 2 (jsv! "(def x 1) (inc x)")))
  (is (= 2 (jsv! "(def x \"hello\" 1) (inc x)"))))

(deftest top-level-let-naming-conflict
  (is (eq #js [1 2] (jsv! "(def atm (atom [])) (let [x 1] (swap! atm conj x)) (let [x 2] (swap! atm conj x)) @atm"))))

(deftest return-zero?-branch-test
  (is (true? (jsv! "((fn [x] (zero? x)) 0)"))))

(deftest seqable?-test
  (is (true? (jsv! "(seqable? [])")))
  (is (true? (jsv! "(seqable? #{})")))
  (is (false? (jsv! "(seqable? 1)")))
  ;; plain objects (maps) are seqable, matching CLJS
  (is (true? (jsv! "(seqable? {:a 1})")))
  (is (true? (jsv! "(seqable? {})")))
  (is (true? (jsv! "(seqable? \"foo\")")))
  (is (true? (jsv! "(seqable? nil)")))
  (is (false? (jsv! "(seqable? true)")))
  (is (false? (jsv! "(seqable? inc)"))))

(deftest merge-with-test
  (is (eq {:a 3 :b 1 :c 1} (jsv! "(merge-with + {:a 1 :c 1} {:a 2 :b 1})"))))

(deftest fn-with-munged-args-test
  (is (eq "foo1" (jsv! "((fn [char] (str :foo char)) 1)")))
  (is (eq "foo2" (jsv! "((fn [char char] (str :foo char)) 1 2)"))))

(deftest munge-fn-name-test
  (is (fn? (jsv! "((((fn handle-enter [] handle-enter))))"))))

(deftest defonce-test
  (is (eq 1 (jsv! "(defonce x 1) x"))))

(deftest set!-test
  (is (eq 1 (jsv! "(def x {}) (set! x -foo 1) (.-foo x)")))
  (let [s (jss! "(set! {:foo 0} -foo 1)" {:context :expr})]
    (is (str/includes? s ".foo = 1"))
    (is (not (str/includes? s ";")))))

(deftest min-max-test
  (is (= 1 (jsv! '(min 3 1 2))))
  (is (= 3 (jsv! '(max 3 1 2))))
  (is (= 1.5 (jsv! '(min 1.5 2))))
  (is (= 5 (jsv! '(min 5))))
  (testing "nil acts like zero, returning the value, like CLJS"
    (is (true? (jsv! '(nil? (min nil 1)))))
    (is (true? (jsv! '(nil? (min 1 nil)))))
    (is (= 1 (jsv! '(max nil 1))))
    (is (= 1 (jsv! '(max 1 nil)))))
  (testing "NaN propagates, like CLJS"
    (is (true? (jsv! '(js/Number.isNaN (min 1 ##NaN)))))
    (is (true? (jsv! '(js/Number.isNaN (min ##NaN 1)))))
    (is (true? (jsv! '(js/Number.isNaN (max ##NaN 1)))))
    (is (true? (jsv! '(js/Number.isNaN (max ##-Inf ##NaN ##Inf)))))))

(deftest min-max-key-test
  (testing "min-key"
    (is (eq {:foo 1} (jsv! "(min-key #(:foo %) {:foo 1})")))
    (is (eq {:foo 1} (jsv! "(min-key #(:foo %) {:foo 1} {:foo 2})")))
    (is (eq {:foo 1} (jsv! "(min-key #(:foo %) {:foo 2} {:foo 1})")))
    (is (eq {:foo 1} (jsv! "(min-key #(:foo %) {:foo 10} {:foo 1} {:foo 2})")))
    (is (eq {:foo 1} (jsv! "(min-key #(:foo %) {:foo 10} {:foo 2} {:foo 1})"))))
  (testing "NaN keys resolve pairwise, like CLJS"
    (is (= 1 (jsv! '(apply min-key identity [##NaN 1]))))
    (is (true? (jsv! '(NaN? (apply min-key identity [1 ##NaN])))))
    (is (= ##-Inf (jsv! '(apply min-key identity [##NaN ##-Inf 1])))))
  (testing "max-key"
    (is (eq {:foo 1} (jsv! "(max-key #(:foo %) {:foo 1})")))
    (is (eq {:foo 2} (jsv! "(max-key #(:foo %) {:foo 1} {:foo 2})")))
    (is (eq {:foo 2} (jsv! "(max-key #(:foo %) {:foo 2} {:foo 1} )")))
    (is (eq {:foo 10} (jsv! "(max-key #(:foo %) {:foo 2} {:foo 10} {:foo 1})")))
    (is (eq {:foo 10} (jsv! "(max-key #(:foo %) {:foo 2} {:foo 10} {:foo 1})")))))

(deftest js-delete-test
  (is (eq {:b 2} (jsv! "(def x {:a 1 :b 2}) (js-delete x :a) x")))
  (is (true? (jsv! "((fn [o] (js-delete o :a)) {:a 1})"))))

(deftest user-fn-named-delete-test
  (is (= 42 (jsv! "(defn delete [x] x) (delete 42)")))
  (is (= 10 (jsv! "(let [delete (fn [x] (* x 2))] (delete 5))"))))

(deftest aset-test
  (is (eq [1] (jsv! "(def x []) (aset x 0 1) x")))
  (testing "multiple dimensions"
    (is (eq [[1]] (jsv! "(def x [[]]) (aset x 0 0 1) x")))
    (is (eq [[0 1]] (jsv! "(def x [[0]]) (aset x 0 1 1) x"))))
  (testing "emit direct array access"
    (let [js (jss! "(aset [[0]] 0 0 :hello)")]
      (is (not (str/includes? js "aset")))
      (is (str/includes? js "[[0]][0][0] ="))
      (is (eq :hello (js/eval js)))))
  (testing "return position"
    (is (eq 1 (jsv! "(let [x [0]] (aset x 0 1))")))))

(deftest toFn-test
  (testing "keywords"
    (is (eq [true false] (vec (jsv! '(map :foo [{:foo true :a 1} {:foo false :a 2}])))))
    (is (eq [#js {:foo true, :a 1}] (vec (jsv! '(filter :foo [{:foo true :a 1} {:foo false :a 2}])))))
    (is (eq [1 2] (vec (jsv! '((juxt :foo :bar) {:foo 1 :bar 2}))))))
  (testing "colls"
    (is (eq ["foo" "bar" nil] (vec (jsv! '(map #{:foo :bar} [:foo :bar :baz])))))
    (is (eq ["foo" "bar"] (vec (jsv! '(keep #{:foo :bar} [:foo :bar :baz])))))))

(deftest core-var-conflict-with-local-test
  (is (true? (jsv! '(let [truth_ 1] (clojure.core/truth_ 1))))))

(deftest condp-test
  (is (eq 3 (jsv! '(condp some [1 2 3 4]
                     #{0 6 7} :>> inc
                     #{4 5 9} :>> dec
                     #{1 2 3} :>> #(+ % 3))))))

(deftest nil?-test
  (let [js (jss! "(nil? 1)")]
    (is (str/includes? js "== null"))
    (is (false? (js/eval js)))))

(deftest re-find-test
  (is (eq nil (jsv! '(re-find #"foo." "dude"))))
  (is (eq "foox" (jsv! '(re-find #"foo." "xfooxbar"))))
  (is (eq (re-find #"(\D+)|(\d+)" "word then number 57")
          (vec (jsv! '(re-find #"(\D+)|(\d+)" "word then number 57"))))))

(deftest re-pattern-test
  (is (eq #"\d+" (jsv! '(re-pattern "\\d+"))))
  (is (eq "dgimsuy" (jsv! '(.-flags (re-pattern "(?dgimsuy)foo")))))
  (is (eq "dgi" (jsv! '(.-flags (re-pattern "(?dgi)foo")))))
  (is (eq "foo" (jsv! '(.-source (re-pattern "(?dgi)foo"))))))

(deftest js-in-test
  (is (true? (jsv! "(js-in :foo {:foo 1})")))
  (testing "embedded in another expression"
    (is (true? (jsv! "(let [o {:a 1}] (not (js-in \"b\" o)))")))))

(deftest set!-embedded-test
  (is (eq [3 2] (jsv! "(let [o #js {}] [(inc (set! (.-y o) 2)) (.-y o)])")))
  (is (eq ["2x" 2] (jsv! "(let [o #js {}] [(str (set! (.-y o) 2) \"x\") (.-y o)])"))))

(deftest js-typeof-test
  (testing "embedded in another expression"
    (is (= 6 (jsv! "(let [x \"abc\"] (.-length (js/typeof x)))")))))

(def ^:private datastar-statement-re
  #"(/(\\/|[^/])*/|\"(\\\"|[^\"])*\"|'(\\'|[^'])*'|`(\\`|[^`])*`|\(\s*((function)\s*\(\s*\)|(\(\s*\))\s*=>)\s*(?:\{[\s\S]*?\}|[^;){]*)\s*\)\s*\(\s*\)|[^;])+")

(defn- datastar-value
  "Evaluates js as a Datastar v1.0.2 value attribute: splits it into
  statements and returns the last one."
  [js]
  (if-let [statements (.match (str/trim js) (js/RegExp. (.-source datastar-statement-re) "gm"))]
    (let [n (dec (alength statements))]
      (aset statements n (str "return (" (str/trim (aget statements n)) ");"))
      ((js/Function. "a" "b" "c" "d" "e" "xs" "z" (.join statements ";\n"))
       nil 7 0 "" false #js [1 2 3] js/undefined))
    ::no-statements))

(deftest datastar-value-attribute-test
  (doseq [[expected form]
          [[7 "(or a b)"]
           [0 "(or c b)"]
           ["" "(or e d)"]
           [0 "(and b c)"]
           [nil "(and a b)"]
           [7 "(or a e b)"]
           #_[0 "(and (or a b) (or c d))"]
           #_[7 "(when-let [x (or a b)] x)"]
           #_[1 "(if-let [x (and b c)] (inc x) -1)"]
           [1 "(or (first xs) 9)"]
           ;; an unresolved symbol, let or do as first operand still emits an IIFE
           #_[1 "(let [n (atom 0)] (or (do (swap! n inc) nil) @n))"]
           [1 "(do (set! z 1) (or a z))"]
           ["seven" "(case b 7 \"seven\" \"other\")"]
           [2 "(cond a 1 c 2 :else 3)"]
           [56 "(let [x b y (inc x)] (* x y))"]
           ["z" "(when (and b c) (or a \"z\"))"]
           ["none" "(str (or a \"none\"))"]
           #_[8 "(let [x (let [y b] (inc y))] (or a x))"]
           [8 "(some-> b inc)"]
           [2 "(if (or a e) 1 2)"]
           #_[7 "(when-some [x c] (when-let [y (or a b)] (+ x y)))"]]]
    (is (eq expected (datastar-value (jss! form {:context :expr :top-level false :elide-exports true})))
        form)))

(deftest int-test
  (is (= 3 (jsv! "(int 3.14)"))))

(deftest math-hof-test
  (is (= 6 (jsv! "(apply * [1 2 3])")))
  (is (true? (jsv! "(apply < [1 2 3])")))
  (is (true? (jsv! "(apply <= [1 1 2 3])")))
  (is (true? (jsv! "(apply > (reverse [1 2 3]))")))
  (is (true? (jsv! "(apply >= (reverse [1 1 2 3]))")))
  (is (true? (jsv! "(apply = [1 1 1])")))
  (is (false? (jsv! "(apply = [1 1 2])"))))

(deftest nullary-unary-arith-test
  (is (= 0 (jsv! "(+)")))
  (is (= 1 (jsv! "(*)")))
  (is (= -5 (jsv! "(- 5)")))
  (is (= 3 (jsv! "(- -3)")))
  (is (= 1 (jsv! "(+ 1 (+))")))
  (is (= 2 (jsv! "(* 2 (*))"))))

(deftest unary-comparison-test
  (is (true? (jsv! "(> 5)")))
  (is (true? (jsv! "(< 5)")))
  (is (true? (jsv! "(>= 5)")))
  (is (true? (jsv! "(<= 5)")))
  (is (true? (jsv! "(> 3 2 1)")))
  (is (false? (jsv! "(> 1 2)"))))

(deftest zipmap-test
  (is (eq #js {} (jsv! "(zipmap nil [1 2 3])")))
  (is (eq #js {} (jsv! "(zipmap [1 2 3] nil)")))
  (is (eq #js {"0" 1, "1" 2, "2" 3} (jsv! "(zipmap (range) [1 2 3])")))
  (is (eq #js {"1" 0, "2" 1, "3" 2} (jsv! "(zipmap [1 2 3] (range))"))))

(deftest not-empty-test
  (is (nil? (jsv! "(not-empty \"\")")))
  (is (nil? (jsv! "(not-empty {})")))
  (is (= "foo" (jsv! "(not-empty \"foo\")")))
  (is (eq {:a 1} (jsv! "(not-empty {:a 1})"))))

(deftest not-test
  (is (false? (jsv! "(not 0)")))
  (is (false? (jsv! "(not \"\")")))
  (is (not (str/includes? (jss! "(not (zero? 1))") "not"))))

(deftest reduce-kv-test
  (is (eq {1 :a, 2 :b, 3 :c} (jsv! "(reduce-kv #(assoc %1 %3 %2) {} {:a 1 :b 2 :c 3})")))
  (is (eq {1 :a, 2 :b, 3 :c} (jsv! "(reduce-kv #(assoc %1 %3 %2) {} (new js/Map (js/Object.entries {:a 1 :b 2 :c 3})))")))
  (is (eq {:a 1} (jsv! "(reduce-kv #(assoc %1 %3 %2) {:a 1} {})")))
  (is (eq [[0 10] [1 20]] (jsv! "(reduce-kv (fn [acc k v] (conj acc [k v])) [] [10 20])")))
  (testing "reduced stops reduction"
    (is (eq "stop" (jsv! "(reduce-kv (fn [acc _ v] (if (= v 2) (reduced :stop) acc)) nil {:a 1 :b 2 :c 3})")))
    (is (eq 10 (jsv! "(reduce-kv (fn [acc _ v] (if (= v 20) (reduced acc) (+ acc v))) 0 [10 20 30])")))))

(deftest set-lib--test
  (t/async done
    (->
     (p/do
       (testing "intersection"
         (let [set (fn [& xs] (new js/Set xs))
               js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
             [(set/intersection #{:a :b})
              (set/intersection #{:a :b} #{:b :c})]" {:repl true
                                                      :context :return})]
           (p/let [vs (js/eval (wrap-async js))]
             (let [expected [(set "a" "b") (set "b")]
                   pairs (map vector expected vs)]
               (doseq [[expected s] pairs]
                 (is (eq expected s)))))))
       (testing "difference"
         (let [set (fn [& xs] (new js/Set xs))
               js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                 [(set/difference)
                  (set/difference #{:a :b})
                  (set/difference #{:a :b} #{:b :c})]" {:repl true
                                                        :context :return})]
           (p/let [vs (js/eval (wrap-async js))]
             (let [expected [nil
                             (set "a" "b")
                             (set "a")]
                   pairs (map vector expected vs)]
               (doseq [[expected s] pairs]
                 (is (eq expected s)))))))
       (testing "union"
         (let [set (fn [& xs] (new js/Set xs))
               js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                   [(set/union)
                    (set/union #{:a :b})
                    (set/union #{:a :b} #{:b :c})]" {:repl true
                                                     :context :return})]
           (p/let [vs (js/eval (wrap-async js))]
             (let [expected [nil
                             (set "a" "b")
                             (set "a" "b" "c")]
                   pairs (map vector expected vs)]
               (doseq [[expected s] pairs]
                 (is (eq expected s)))))))
       (testing "subset"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                   [(set/subset?)
                    (set/subset? #{:a :b})
                    (set/subset? #{:a :b} #{:a :b :c})
                    (set/subset? #{:a :b :d} #{:a :b :c})
                    (set/subset? #{:a :b} #{:a :b})]" {:repl true
                                                       :context :return})
                 vs (js/eval (wrap-async js))]
           (let [expected [true
                           false
                           true
                           false
                           true]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s))))))
       (testing "superset?"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                     [(set/superset?)
                      (set/superset? #{:a :b})
                      (set/superset? #{:a :b :c} #{:a :b})
                      (set/superset? #{:a :b :c} #{:a :b :d})
                      (set/superset? #{:a :b} #{:a :b})]" {:repl true
                                                           :context :return})
                 vs (js/eval (wrap-async js))]
           (let [expected [true
                           true
                           true
                           false
                           true]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s))))))
       (testing "select"
         (p/let [set (fn [& xs] (new js/Set xs))
                 js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                   [(set/select)
                    (set/select even?)
                    (set/select identity #{0 1 2 3})
                    (set/select even? #{1 2 3 4 5})
                    (set/select #(> % 2) #{1 2 3 4 5})
                    (set/select #(= % :a) #{:a :b :c})]" {:repl true
                                                          :context :return})
                 vs (js/eval (wrap-async js))]
           (let [expected [nil
                           nil
                           (set 0 1 2 3)
                           (set 2 4)
                           (set 3 4 5)
                           (set "a")]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s)))))))
       (testing "rename-keys"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                 [(set/rename-keys {:a 1, :b 2} {:a :new-a, :b :new-b})
                  (set/rename-keys {:a 1} {:b :new-b})
                  (set/rename-keys {:a 1 :b 2}  {:a :b :b :a})
                  (set/rename-keys (new js/Map [[:a {:b 1}]]) {:a {:c 2}})]" {:repl true
                                                                              :context :return})
                 vs (js/eval (wrap-async js))]
           (let [expected [{:new-a 1, :new-b 2}
                           {:a 1}
                           {:b 1, :a 2}
                           (new js/Map (clj->js [[{:c 2} {:b 1}]]))]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s)))))))
       (testing "rename"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                        [(set/rename #{ {:a 1, :b 2} {:a 3, :b 4} } {:a :new-a, :b :new-b})
                         (set/rename #{ {:a 1} {:a 2 :b 3} } {:b :new-b})
                         (set/rename #{ {:a 1 :b 2} {:a 3 :b 4} }  {:a :b :b :a})
                         (set/rename #{ (new js/Map [[:a {:b 1}]]) } {:a {:c 2}})]" {:repl true
                                                                                     :context :return})
                 vs (js/eval (wrap-async js))]
           (let [set (fn [& xs] (new js/Set xs))
                 expected [(set #js {:new-a 1, :new-b 2} #js {:new-a 3, :new-b 4})
                           (set #js {:a 1} #js {:a 2 :new-b 3})
                           (set #js {:b 1, :a 2} #js {:b 3, :a 4})
                           (set (new js/Map (clj->js [[{:c 2} {:b 1}]])))]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s)))))))
       (testing "rename-keys and map-invert do not mutate a record (slot-map)"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                        (defrecord R [a b])
                        (def r (->R 1 2))
                        (def renamed (set/rename-keys r {:a :x}))
                        (def inverted (set/map-invert {:a 1}))
                        (and (= 1 (:a r)) (nil? (:x r))
                             (= 1 (:x renamed)) (= 2 (:b renamed))
                             (= {1 :a} inverted))" {:repl true
                                                    :elide-exports true
                                                    :context :return})
                 v (js/eval (wrap-async js))]
           (is (true? v))))
       (testing "a protocol set without transients works through the ops"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                        (deftype PS [xs]
                          ISet (-disjoin [_ x] (->PS (vec (remove (fn [e] (= e x)) xs))))
                          ICollection (-conj [_ x] (if (some (fn [e] (= e x)) xs) (->PS xs) (->PS (conj xs x))))
                          ICounted (-count [_] (count xs))
                          ISeqable (-seq [_] (seq xs))
                          IAssociative (-contains-key? [_ x] (boolean (some (fn [e] (= e x)) xs)))
                          IEmptyableCollection (-empty [_] (->PS []))
                          IEquiv (-equiv [_ other] (= (set xs) other)))
                        (defn ps [& xs] (reduce conj (->PS []) xs))
                        (and (= #{1 2 3} (set/union (ps 1 2) (ps 2 3)))
                             (= 2 (count (set/intersection (ps 1 2 3) (ps 2 3 4))))
                             (= 2 (count (set/difference (ps 1 2 3) (ps 2))))
                             (set/subset? (ps [1 2]) (ps [1 2] [3])))" {:repl true
                                                                        :elide-exports true
                                                                        :context :return})
                 v (js/eval (wrap-async js))]
           (is (true? v))))
       (testing "set operations treat nil as an empty set"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                        (and (= #{:a} (set/union nil #{:a}))
                             (= #{:a} (set/union #{:a} nil))
                             (nil? (set/union nil #{}))
                             (= #{} (set/union #{} nil))
                             (nil? (set/union nil #{} nil))
                             (let [s #{:a}] (identical? s (set/union #{} s)))
                             (nil? (set/intersection #{:a} nil))
                             (= #{:a} (set/difference #{:a} nil))
                             (nil? (set/difference nil #{:a}))
                             (true? (set/subset? nil #{:a}))
                             (true? (set/subset? #{} nil))
                             (false? (set/superset? nil #{:a}))
                             (nil? (set/select odd? nil))
                             (= {} (set/map-invert nil))
                             (= {:a 1} (set/rename-keys {:a 1} {})))" {:repl true
                                                                       :elide-exports true
                                                                       :context :return})
                 v (js/eval (wrap-async js))]
           (is (true? v))))
       (testing "set operations on a sorted set return a sorted set"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                        (and (= [3 2 1] (vec (set/union (sorted-set-by > 3 1) #{2})))
                             (sorted? (set/intersection (sorted-set 3 1) #{1 3}))
                             (= [3 1] (vec (set/intersection (sorted-set-by > 3 2 1) #{1 3 4})))
                             (= [3 1] (vec (set/difference (sorted-set-by > 3 2 1) #{2})))
                             (= [3 1] (vec (set/select odd? (sorted-set-by > 1 2 3)))))" {:repl true
                                                                                     :elide-exports true
                                                                                     :context :return})
                 v (js/eval (wrap-async js))]
           (is (true? v))))
       (testing "project"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                        [(set/project #{ {:a 1, :b 2, :c 3} {:a 4, :b 5, :c 6} } [:a :b])
                         (set/project #{ {:a 1 :b 2} {:a 4 :b 5 :c 6} }  [:a :b :c :d])
                         (set/project #{ (new js/Map [[:a 1] [:d 3]]) } [:a])]" {:repl true
                                                                                 :context :return})
                 vs (js/eval (wrap-async js))]
           (let [set (fn [& xs] (new js/Set xs))
                 expected [(set #js {:a 1, :b 2} #js {:a 4, :b 5})
                           (set #js {:a 1, :b 2} #js {:a 4, :b 5, :c 6})
                           (set (new js/Map (clj->js [[:a 1]])))]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s)))))))
       (testing "map-invert"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                               [(set/map-invert)
                                (set/map-invert {})
                                (set/map-invert {:a 1, :b 2, :c 3})
                                (set/map-invert (new js/Map [[:a 1] [:d 3]]))
                                (sorted? (set/map-invert (sorted-map :a 1)))]" {:repl true
                                                                                 :context :return})
                 vs (js/eval (wrap-async js))]
           (let [expected [{}
                           {}
                           {1 :a 2 :b 3 :c}
                           (new js/Map (clj->js [[1 :a] [3 :d]]))
                           false]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s)))))))
       (testing "join"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                      [(set/join #{ {:a 1} {:a 2} } #{ {:b 1} {:b 2} })
                       (set/join #{ {:name \"betsy\" :owner \"brian\" :kind \"cow\"}
                                     {:name \"jake\"  :owner \"brian\" :kind \"horse\"}
                                     {:name \"josie\" :owner \"dawn\"  :kind \"cow\"} }
                                 #{ {:kind \"cow\" :personality \"stoic\"}
                                    {:kind \"horse\" :personality \"skittish\"} })
                       (set/join #{ {:name \"betsy\" :owner \"brian\" :kind \"cow\"}
                                     {:name \"jake\"  :owner \"brian\" :kind \"horse\"}
                                     {:name \"josie\" :owner \"dawn\"  :kind \"cow\"} }
                                 #{ {:species \"cow\" :personality \"stoic\"}
                                    {:species \"horse\" :personality \"skittish\"} }
                                 {:kind :species})]" {:repl true
                                                      :context :return})
                 vs (js/eval (wrap-async js))]
           (let [set (fn [& xs] (new js/Set xs))
                 expected [(set #js {:a 1, :b 1} #js {:a 1, :b 2} #js {:a 2, :b 1} #js {:a 2, :b 2})
                           (set #js {:name "betsy", :owner "brian", :kind "cow", :personality "stoic"}
                                #js {:name "jake", :owner "brian", :kind "horse", :personality "skittish"}
                                #js {:name "josie", :owner "dawn", :kind "cow", :personality "stoic"})
                           (set #js {:name "betsy", :owner "brian", :kind "cow", :species "cow", :personality "stoic"}
                                #js {:name "jake", :owner "brian", :kind "horse", :species "horse", :personality "skittish"}
                                #js {:name "josie", :owner "dawn", :kind "cow", :species "cow", :personality "stoic"})]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s)))))))
       (testing "join-renaming-keys"
         (p/let [js (squint/compile-string "(ns foo (:require [clojure.set :as set]))
                      [(set/project
                       (set/join #{{:user-id 2, :name \"jake\", :age 28, :type \"company\"}
                                   {:user-id 3, :name \"amanda\", :age 63, :type \"personal\"}
                                   {:user-id 1, :name \"john\", :age 22, :type \"personal\"}}
                                 (set/rename #{{:acc-id 2, :user-id 2, :amount 1200, :type \"saving\"}
                                               {:acc-id 3, :user-id 1, :amount 850.1, :type \"debit\"}
                                               {:acc-id 1, :user-id 1, :amount 300.45, :type \"saving\"}}
                                             {:type :atype}))
                       [:user-id :acc-id :type :atype])]" {:repl true
                                                           :context :return})
                 vs (js/eval (wrap-async js))]
           (let [set (fn [& xs] (new js/Set xs))
                 expected [(set #js {:user-id 1, :acc-id 1, :type "personal", :atype "saving"}
                                #js {:user-id 2, :acc-id 2, :type "company", :atype "saving"}
                                #js {:user-id 1, :acc-id 3, :type "personal", :atype "debit"})]
                 pairs (map vector expected vs)]
             (doseq [[expected s] pairs]
               (is (eq expected s) (str "expected vs actual:"
                                        (util/inspect expected) (util/inspect s))))))))
     (p/finally done))))

(deftest Symbol_iterator-is-destructurable-test
  (let [js-obj (js/eval "
function define(obj, props) {
    for (const key of Reflect.ownKeys(props)) {
        const { get, set, value } = Object.getOwnPropertyDescriptor(props, key);
        let desc =
            get || set
                ? { get, set, configurable: true }
                : { value, writable: true, configurable: true };
        Object.defineProperty(obj, key, desc);
    }
}

class Foo {
  [Symbol.iterator]() {
    return { next: () => ({value: 1, done: false}) };
  }
};


new Foo();")
        f (jsv! '(let [f (fn [js-obj]
                           (let [[x y] js-obj]
                             [x x y y]))]
                   f))]
    (is (eq [1 1 1 1] (f js-obj)))))

(deftest flatten-test
  (is (eq [1 2 3 4 3] (jsv! '(vec (flatten '(1 2 (3 (4 (((3)))))))))))
  (is (eq 0 (jsv! '(first (flatten (map range (range))))))))

(deftest counted?-test
  (is (true? (jsv! '(counted? {})))))

(deftest persistent!-test
  (is (eq {} (jsv! '(persistent! (transient {})))))
  (is (eq {:a 1} (jsv! '(assoc! (transient (persistent! (transient {}))) :a 1))))
  ;; persistent! does not freeze, so symbol-keyed metadata can be attached
  (is (true? (jsv! '(let [v (persistent! (transient [1 2]))
                          s (js/Symbol "tag")]
                      (aset v s true)
                      (aget v s))))))

(deftest sorted-set-test
  (is (eq -10 (first (jsv! '(sorted-set 1 2 3 -10)))))
  (is (eq -10 (first (jsv! '(sorted-set 1 2 3 -10)))))
  (is (eq [-10000 -1000 1 100] (jsv! '(vec (conj (disj (sorted-set 1 -10 100 -1000) -10) -10000 -10000)))))
  (testing "sorted-set-by with a custom comparator, preserved through conj and disj"
    (is (eq [5 4 3 2 1] (jsv! '(vec (sorted-set-by > 1 3 2 5 4)))))
    (is (eq [5 4 1] (jsv! '(vec (conj (disj (sorted-set-by > 5 3 1) 3) 4))))))
  (testing "has a size and compares by elements across set types"
    (is (= 3 (jsv! '(count (sorted-set 3 1 2)))))
    (is (true? (jsv! '(= #{1 2 3} (sorted-set 3 1 2)))))
    (is (true? (jsv! '(= (sorted-set 3 1 2) #{1 2 3}))))
    (is (true? (jsv! '(= (sorted-set-by > 1 2) (sorted-set-by < 1 2)))))
    (is (false? (jsv! '(= #{1 2} (sorted-set 1 2 3))))))
  (testing "empty keeps the comparator"
    (is (eq [3 2 1] (jsv! '(vec (conj (empty (sorted-set-by > 1 2)) 1 2 3)))))
    (is (true? (jsv! '(sorted? (empty (sorted-set 1)))))))
  (testing ".forEach visits elements in sorted order"
    (is (eq [3 3 2 2 1 1] (jsv! '(let [acc []] (.forEach (sorted-set-by > 1 3 2) (fn [x y] (.push acc x y))) acc)))))
  (testing ".clear sets size and count to 0"
    (is (eq [0 0] (jsv! '(let [s (sorted-set 3 1 2)] (.clear s) [(.-size s) (count s)]))))))

(deftest sorted-map-test
  (testing "keeps keys sorted"
    (is (eq [1 2 3] (jsv! '(keys (sorted-map 3 :c 1 :a 2 :b)))))
    (is (eq [1 2 3] (jsv! '(vec (keys (assoc (sorted-map 3 :c 1 :a) 2 :b)))))))
  (testing "lookup and update"
    (is (= 20 (jsv! '(get (sorted-map 1 10 2 20) 2))))
    (is (true? (jsv! '(contains? (sorted-map 1 :a) 1))))
    (is (= 2 (jsv! '(count (sorted-map 1 :a 2 :b)))))
    (is (eq [1 0] (jsv! '(let [m (dissoc (sorted-map 1 :a 2 :b) 2)] [(count m) (do (.clear m) (.-size m))]))))
    (is (eq [1 3] (jsv! '(vec (keys (dissoc (sorted-map 1 :a 2 :b 3 :c) 2)))))))
  (testing "is a map and compares by entries"
    (is (true? (jsv! '(map? (sorted-map 1 :a)))))
    (is (true? (jsv! '(= (sorted-map 1 :a 2 :b) (sorted-map 2 :b 1 :a)))))
    (is (true? (jsv! '(= {:a 1 :b 2} (sorted-map :a 1 :b 2)))))
    (is (true? (jsv! '(= (sorted-map :a 1 :b 2) {:a 1 :b 2})))))
  (testing "prints with real keys, keeping the map tag"
    (is (= "#js/Map {1 \"a\", 2 \"b\"}" (jsv! '(pr-str (sorted-map 2 :b 1 :a))))))
  (testing "sorted-map-by with a custom comparator"
    (is (eq [3 2 1] (jsv! '(vec (keys (sorted-map-by > 1 :a 3 :c 2 :b)))))))
  (testing "empty, conj and merge keep the map sorted"
    (is (eq [3 2] (jsv! '(vec (keys (into (empty (sorted-map-by > 1 :a)) [[2 :b] [3 :c]]))))))
    (is (eq ["a" "b"] (jsv! '(vec (keys (conj (sorted-map :b 2) [:a 1]))))))
    (is (eq ["a" "b"] (jsv! '(vec (keys (merge (sorted-map :b 2) {:a 1}))))))
    (is (true? (jsv! '(sorted? (merge (sorted-map :b 2) {:a 1}))))))
  (testing "update-keys and update-vals return a hash map"
    (is (false? (jsv! '(sorted? (update-keys (sorted-map :a 1) identity)))))
    (is (false? (jsv! '(sorted? (update-vals (sorted-map :a 1) inc)))))
    (is (true? (jsv! '(map? (update-keys [1 2] inc)))))
    (is (= 2 (jsv! '(do (defrecord R [x]) (:x (update-vals (->R 1) inc)))))))
  (testing "update-keys and update-vals throw for a sorted set"
    (is (thrown? js/Error (jsv! '(update-vals (sorted-set 1 2) inc)))))
  (testing "update-keys and update-vals keep the meta of a sorted map, vector or record"
    (is (= 1 (jsv! '(:m (meta (update-keys (with-meta (sorted-map :a 1) {:m 1}) name))))))
    (is (= 1 (jsv! '(:m (meta (update-vals (with-meta (sorted-map :a 1) {:m 1}) inc))))))
    (is (= 1 (jsv! '(:m (meta (update-keys (with-meta [1 2] {:m 1}) inc))))))
    (is (= 1 (jsv! '(do (defrecord R [x]) (:m (meta (update-keys (with-meta (->R 1) {:m 1}) name)))))))
    (is (= 1 (jsv! '(do (defrecord R [x]) (:m (meta (update-vals (with-meta (->R 1) {:m 1}) inc)))))))))

(deftest subseq-test
  (is (eq [1] (jsv! '(subseq (sorted-set 1 2 3 4) < 2))))
  (is (eq [3 4] (jsv! '(subseq (sorted-set 1 2 3 4) > 2))))
  (is (eq [104] (jsv! '(subseq (sorted-set 3 27 49 70 71 104) > 87 < 128))))
  (is (eq [4 5 6 7 8 9] (jsv! '(subseq (sorted-set 1 2 3 4 5 6 7 8 9 0) <= 4 >= 2)))))

(deftest cat-test
  (is (eq [1 2 3 4 5 6] (jsv! '(into [] cat [[1 2 3] [4 5 6]]))))
  (testing "transduce completion does not append nil"
    (is (eq [1 2 3] (jsv! '(transduce cat conj [] [[1 2] [3]]))))
    (is (eq [1 1 2 2 3 3]
            (jsv! '(transduce (mapcat (fn [x] (repeat 2 x))) conj [] [1 2 3]))))))

(deftest pragmas-test
  (let [code "\"use client\"
(js* \"// ts-check\")
(js* \"'use server'\")
(js* \"/**
* @param {number} x
*/\")
(defn foo [x] (merge x nil))
\"use serverless\"
"]
    (doseq [code [code (str/replace "(do %s)" "%s" code)]
            repl? [true false]
            return? [true false]]
      (let [{:keys [pragmas javascript]} (squint/compile-string* code {:repl repl?
                                                                       :context (if return?
                                                                                  :return
                                                                                  :statement)})]
        (is (str/includes? pragmas "use client"))
        (is (str/includes? pragmas "// ts-check"))
        (is (not (str/includes? pragmas ";")))
        (is (< (str/index-of javascript "use client")
               (str/index-of javascript "ts-check")
               (str/index-of javascript "'use server'")
               (str/index-of javascript "import")
               (str/index-of javascript "@param")
               (str/index-of javascript "foo = function")
               (str/index-of javascript "use serverless")))))))

(deftest js-doc-compat-test
  (let [js (squint/compile-string "(js* \"/**\n* @param {number} x\n*/\") (defn foo [x] x)")]
    (is (str/includes? js "var foo = function"))))

(deftest memoize-test
  (is (eq #js [1 #js [1 2] 3]
          (jsv! "(def state (atom 0))
                 (defn foo ([x] (swap! state inc) x) ([x y] (swap! state inc) [x y]))
                 (def foo (memoize foo))
                 (foo 1) (foo 1 2) (foo 2 3) [(foo 1) (foo 1 2) @state]")))
  (testing "an undefined result is cached"
    (is (= 1 (jsv! "(def calls (atom 0))
                    (def f (memoize (fn [] (swap! calls inc) js/undefined)))
                    (f) (f) (f)
                    @calls")))
    (is (true? (jsv! "(def g (memoize (fn [] js/undefined)))
                      (g)
                      (undefined? (g))")))))

(deftest peek-pop-test
  (is (= 3 (jsv! '(peek [1 2 3]))))
  (is (eq [1 2] (jsv! '(pop [1 2 3]))))
  (testing "a list peeks and pops at its front"
    (is (= 1 (jsv! '(peek '(1 2 3)))))
    (is (eq [2 3] (jsv! '(vec (pop '(1 2 3)))))))
  (testing "peek and pop on nil"
    (is (true? (jsv! '(nil? (peek nil)))))
    (is (true? (jsv! '(nil? (pop nil))))))
  (testing "pop on an empty collection throws, like CLJS"
    (is (thrown? js/Error (jsv! '(pop []))))
    (is (thrown? js/Error (jsv! '(pop '()))))))

(deftest subvec-test
  (is (eq [1 2] (jsv! '(subvec [0 1 2 3] 1 3))))
  (is (eq [1 2 3] (jsv! '(subvec [0 1 2 3] 1))))
  (testing "out-of-bounds, nil and non-vector throw, like CLJS"
    (is (thrown? js/Error (jsv! '(subvec [0 1 2 3] -1 3))))
    (is (thrown? js/Error (jsv! '(subvec [0 1 2 3] 1 5))))
    (is (thrown? js/Error (jsv! '(subvec [0 1 2 3] 3 2))))
    (is (thrown? js/Error (jsv! '(subvec [] nil 0))))
    (is (thrown? js/Error (jsv! '(subvec "012" 0 2)))))
  (testing "indices are coerced to integers, like CLJS"
    (is (eq [0 1 2 3] (jsv! '(subvec [0 1 2 3] ##-Inf 4))))
    (is (eq [2] (jsv! '(subvec [0 1 2] 2.72 3.14))))))

(deftest gen-test
  (is (eq [0 1 2 3 4 5 6]
          (jsv! "(defn ^:gen foo [] (let [f (fn [] 0)] (js-yield (f))) (js-yield 1) (js-yield 2) (js-yield (let [x (do (js-yield 3) 4)] x)) (js-yield* [5 6])) (vec (foo))")))
  (testing "varargs"
    (is (eq [0 1 2 3] (jsv! "(defn ^:gen foo [& xs] (js-yield 0) (js-yield* xs)) (vec (foo 1 2 3))"))))
  (testing "multi-arity"
    (is (eq [6 7] (jsv! "(defn ^:gen foo ([] (js-yield (+ 1 2 3))) ([x] (js-yield x))) (into [] cat [(foo) (foo 7)])"))))
  (testing "multi-arirt + variadic"
    (is (eq [6 7 8 9] (jsv! "(defn ^:gen foo ([] (js-yield (+ 1 2 3))) ([x & xs] (js-yield x) (js-yield* xs))) (into [] cat [(foo) (foo 7 8 9)])"))))
  (is (eq [1 2] (jsv! "(vec ((^:gen fn [] (js-yield 1) (js-yield 2))))")))
  (is (eq [1 2] (jsv! "(vec ((fn ^:gen foo [] (js-yield 1) (js-yield 2))))")))
  (is (eq [1 2] (jsv! "(vec ((fn ^:gen foo [] (+ (js-yield 1) (js-yield 2)))))"))))

(deftest infix-return-test
  (is (true? (jsv! "(defn foo [x] (and (int? x) (< 10 x 18))) (foo 12)"))))

(deftest no-private-export-test
  (let [exports (:exports (squint/compile-string* "(defn- foo []) (defn bar [])"))]
    (is (not (str/includes? exports "foo")))
    (is (str/includes? exports "bar"))))

(deftest compile-forms-test
  (testing "compile* accepts pre-parsed forms"
    (let [str-js (:body (squint/compile* "(+ 1 2) (defn f [x] (inc x))"
                                         {:elide-imports true}))
          forms-js (:body (squint/compile* '[(+ 1 2) (defn f [x] (inc x))]
                                           {:elide-imports true}))]
      (is (= str-js forms-js))))
  (testing "transpile* accepts pre-parsed forms"
    (is (= (squint/transpile* "(+ 1 2)")
           (squint/transpile* '[(+ 1 2)]))))
  (testing "deprecated *-string* aliases still work"
    (is (= (:javascript (squint/compile-string* "(+ 1 2)"))
           (:javascript (squint/compile* "(+ 1 2)"))))))

(deftest use-existing-alias-test
  (testing "single-word alias"
    (let [s (squint/compile-string "(require '[my.foo-bar :as foo]) (foo/some-fn)")]
      (is (str/includes? s "import * as foo from 'my.foo-bar'"))
      (is (str/includes? s "foo.some_fn();"))))
  (testing "munged alias"
    (let [s (squint/compile-string "(require '[my.foo-bar :as foo-bar]) (foo-bar/some-fn)")]
      (is (str/includes? s "import * as foo_bar from 'my.foo-bar'"))
      (is (str/includes? s "foo_bar.some_fn();")))))

(deftest infix-issue-483-test
  (is (= 1 (jsv! "(/ 10 (when (odd? 3) 10))"))))

(deftest fn-params-destructuring-test
  (let [s (squint/compile-string "(defn foo [^:js {:keys [x y]}] [x y])")]
    (is (str/includes? s "{x,y}"))))

(deftest kwargs-destructuring-test
  (testing "& {:keys [...]} sees a map, both as kwargs and as a trailing map"
    (is (= 2 (jsv! "(defn f [x & {:keys [b]}] b) (f 1 :b 2)")))
    (is (= 2 (jsv! "(defn f [x & {:keys [b]}] b) (f 1 {:b 2})")))
    (is (eq #js [1 2] (jsv! "(defn f [& {:keys [a b]}] [a b]) (f :a 1 {:b 2})")))
    (is (= 2 (jsv! "(defn f [x & {:keys [b]}] b) (apply f [1 :b 2])"))))
  (testing "on a variadic arity of a multi-arity fn"
    (is (= 2 (jsv! "(defn f ([x] :one) ([x & {:keys [b]}] b)) (f 1 :b 2)"))))
  (testing "in vector destructuring"
    (is (= 2 (jsv! "(let [[a & {:keys [b]}] [1 :b 2]] b)"))))
  (testing ":or defaults and :as, with no args at all"
    (is (= 42 (jsv! "(defn f [& {:keys [a] :or {a 42}}] a) (f)")))
    (is (eq #js {"a" 1 "b" 2} (jsv! "(defn f [& {:as m}] m) (f :a 1 :b 2)")))
    (is (nil? (jsv! "(defn f [& {:as m}] m) (f)"))))
  ;; Clojure destructures any seq as kwargs, not just fn rest args. squint only
  ;; does the rest args, which is what the binding form marks. To cover the rest,
  ;; guard every map destructuring with (seq? g) and (not (associative? g)):
  ;; squint's seq? is iterator-based, so associative? is what rules out the
  ;; vectors and js/Maps that Clojure's ISeq test rejects
  #_(testing "a seq destructured as a map is kwargs too, fn or no fn"
      (is (= 1 (jsv! "(let [{:keys [a]} '(:a 1 :b 2)] a)")))
      (is (= 1 (jsv! "(let [{:keys [a]} (map identity '(:a 1))] a)"))))
  (testing "an iterable host object is not a seq of kwargs"
    ;; squint's seq? is iterator-based, so a guard using it slurped CodeMirror
    ;; objects into a map and OOMed the clojure-mode lib test
    (is (nil? (jsv! "(let [{:keys [a]} (js/Uint8Array. 3)] a)")))
    (is (nil? (jsv! "(let [{:keys [a]} \"ab\"] a)"))))
  (testing "an associative is not a seq of kwargs, as in Clojure"
    (is (nil? (jsv! "(let [{:keys [a]} [:a 1]] a)")))
    (is (= 1 (jsv! "(let [{:keys [a]} {:a 1}] a)")))
    (is (= 1 (jsv! "(let [{:keys [a]} (js/Map. [[\"a\" 1]])] a)")))))

(deftest arrow-fn-test
  (is (true? (jsv! "(def obj {:a (fn [] (this-as this this))}) (= obj (.a obj))")))
  (is (true? (jsv! "(def obj {:a ^:=> (fn [] (this-as this this))}) (not= obj (.a obj))")))
  (is (true? (jsv! "(def obj {:a (^:=> fn [] (this-as this this))}) (not= obj (.a obj))")))
  (is (true? (jsv! "(def obj {:a (fn ^:=> [] (this-as this this))}) (not= obj (.a obj))")))
  (is (eq 1 (jsv! "(^:=> (fn [x] x) 1)"))))

(deftest alias-test
  (is (str/includes?
       (squint/compile-string "(m/dude)" {:aliases {'m 'malli.core}})
       "malli.core.dude()")))

(deftest interop-test
  (is (= 1 (jsv! "(defn foo [x] x.a) (foo {:a 1})"))))

(deftest issue-537-test
  (is (true? (jsv! "(not (= 1 2))"))))

(deftest delay-test
  (is (eq [0 2 1 2 1]
          (jsv! "(def a (atom 0)) (def x (delay (do (swap! a inc) 2))) [@a @x @a @x @a]"))))

(deftest realized?-test
  (is (eq [false true]
          (jsv! "(def d (delay 1)) [(realized? d) (do @d (realized? d))]")))
  (is (eq [false true]
          (jsv! "(def s (repeatedly 3 inc)) [(realized? s) (do (doall s) (realized? s))]")))
  (is (thrown? js/Error (jsv! "(realized? nil)"))))

(deftest map?-test
  (is (eq [true true false]
          (jsv! "[(map? {}) (map? (new Map [])) (map? [])]"))))

(deftest clj->js-test
  (is (eq [2 3 4]
          (jsv! "(clj->js (map inc [1 2 3]))")))
  (is (eq {:a [2 3 4]}
          (jsv! "(clj->js {:a (map inc [1 2 3])})")))
  (is (eq [2 3 4]
          (jsv! "(def x {:a 1 :b (map inc [1 2 3])}) (set! (.-a x) x) (:b (clj->js x))")))
  (is (true?
       (jsv! "(defclass Foo (constructor [this x] (set! this.x x))) (instance? Foo (clj->js (new Foo [1 2 3])))")))
  (is (true?
       (jsv! "(= \"foo\" (clj->js \"foo\"))"))))

(deftest divide-single-arg-test
  (is (= 0.5 (jsv! "(/ 2)")))
  (is (= 0.5 (jsv! "(let [f (fn [] (/ 2))] (f))"))))

(deftest fn-statement-test
  (is (= 4 (jsv! "(do (fn [] 119) 4)"))))

(deftest issue-599-test
  (is (eq [1 2 3] (jsv! "(def f #(apply vector %&)) (f 1 2 3)"))))

(deftest issue-603-multiple-forms-in-return-context
  (t/async done
    (->
     (p/do
       (p/let [js (squint/compile-string "(def x 1) (inc x)"
                                         {:context :return
                                          :repl true
                                          :elide-exports true})
               v (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))]
         (is (= 2 v)))
       (p/let [js (squint/compile-string "(defclass Foo (constructor [_])) 3"
                                         {:context :return
                                          :repl true
                                          :elide-exports true})
               v (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))]
         (is (= 3 v))))
     (p/finally done))))

(deftest issue-659-repl-return-issue
  (t/async done
    (->
     (p/do
       (p/let [;; def as the last expression
               js (squint/compile-string "(def x (js/Promise.resolve 3)) (await x) (def y (inc (await x)))"
                                         {:context :return
                                          :repl true
                                          :elide-exports true})
               v (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))]
         (is (= 4 v)))
       (p/let [;; def as the last expression
               js (squint/compile-string "(def x (js/Promise.resolve 3)) (await x) (def y (inc (await x))) y"
                                         {:context :return
                                          :repl true
                                          :elide-exports true})
               v (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))]
         (is (= 4 v))))
     (p/finally done))))

(deftest range-test
  (is (eq [0 1 2 3 4] (jsv! '(vec (range 5)))))
  (is (eq [5 6 7 8 9] (jsv! '(vec (range 5 10)))))
  (is (eq [0 2 4 6 8] (jsv! '(vec (range 0 10 2)))))
  (is (eq [4 3 2 1 0] (jsv! '(vec (range 4 -1 -1)))))
  (is (eq [5 5 5 5 5] (jsv! '(vec (take 5 (range 5 6 0))))))
  (testing "doall returns the realized seq itself"
    (is (eq [0 1 2] (jsv! '(vec (doall (range 3))))))
    (is (true? (jsv! '(realized? (doall (lazy-seq (cons 1 nil)))))))))

(deftest throw-test
  (is (eq 2 (jsv! '(let [v (cond (true? (= 1 2)) (throw (ex-info "O no" {})) :else 2)] v)))))

(deftest hash-set-test
  (is (eq (js/Set. #js [1 2 3]) (jsv! '(hash-set 1 2 3))))
  (is (eq (js/Set.) (jsv! '(hash-set)))))

(deftest sorted?-test
  (is (true? (jsv! '(sorted? (sorted-set 1 2)))))
  (is (true? (jsv! '(sorted? (sorted-map :a 1)))))
  (is (false? (jsv! '(sorted? #{1 2}))))
  (is (false? (jsv! '(sorted? {:a 1}))))
  (is (false? (jsv! '(sorted? nil)))))

(deftest char?-test
  (is (true? (jsv! '(char? "a"))))
  (is (false? (jsv! '(char? "ab")))))

(deftest typed-array-test
  (is (eq #js [1 2 3] (jsv! '(int-array [1 2 3]))))
  (is (eq #js [0 0 0] (jsv! '(int-array 3 0))))
  (is (eq #js [1 2] (jsv! '(int-array 2 [1 2 3]))))
  (is (eq #js [1 2 3] (jsv! '(object-array [1 2 3])))))

(deftest rseq-test
  (is (eq #js [3 2 1] (jsv! '(rseq [1 2 3]))))
  (is (nil? (jsv! '(rseq []))))
  (is (true? (jsv! '(= [[:c 2] [:b 1] [:a 0]] (rseq (sorted-map :a 0 :b 1 :c 2))))))
  (is (thrown? js/Error (jsv! '(rseq nil))))
  (is (thrown? js/Error (jsv! '(rseq {:a :b})))))

(deftest force-test
  (is (eq 1 (jsv! '(force (delay 1)))))
  (is (eq 1 (jsv! '(force 1))))
  (is (true? (jsv! '(let [d (delay 1)] (force d) (realized? d))))))

(deftest dotted-core-class-ref-test
  (is (true? (jsv! '(instance? cljs.core.UUID (random-uuid)))))
  (is (true? (jsv! '(instance? clojure.core.UUID (random-uuid))))))

(deftest run!-test
  (is (eq [1 2 3] (jsv! '(let [x (atom [])] (run! #(swap! x conj %) [1 2 3]) @x)))))

(deftest context-expr-test
  (let [s (squint/compile-string "(+ 1 2 3)" {:context :expr :elide-imports true})]
    (is (not (str/includes? s ";")))))

(deftest issue-673
  (t/async done
    (->
     (p/do
       (p/let [;; def as the last expression
               js (squint/compile-string "(-> (new js/Promise (fn [resolve] (resolve (atom {:foo :bar}))))
                                            (.then (fn [result]
                                            @result)))"
                                         {:context :return
                                          :repl true
                                          :elide-exports true})
               v (js/eval (str/replace "(async function () {\n%s\n})()" "%s" js))]
         (is (eq {:foo :bar} v))))
     (p/finally done))))

(deftest trampoline-test
  (let [s (jss! '(trampoline (fn f [n] (if (>= n 10000) n #(f (inc n)))) 0))]
    (is (= 10000 (js/eval s)))))

(deftest random-uuid-test
  (let [s (jss! '(random-uuid))]
    (is (re-find #"[0-9a-fA-F]{8}\-[0-9a-fA-F]{4}\-[0-9a-fA-F]{4}\-[0-9a-fA-F]{4}\-[0-9a-fA-F]{12}"
                 (str (js/eval s)))))
  (testing "returns a UUID instance"
    (is (true? (jsv! '(uuid? (random-uuid)))))))

(deftest parse-uuid-test
  (is (true? (jsv! "(uuid? (parse-uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\"))")))
  (is (true? (jsv! "(= #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\" (parse-uuid \"F81D4FAE-7DEC-11D0-A765-00A0C91E6BF6\"))")))
  (is (nil? (jsv! "(parse-uuid \"nope\")")))
  (is (thrown? js/Error (jsv! "(parse-uuid 1)"))))

(deftest uuid-literal-test
  (is (true? (jsv! "(uuid? #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\")")))
  (is (true? (jsv! "(= #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\" #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\")")))
  (is (false? (jsv! "(= #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\" #uuid \"00000000-0000-0000-0000-000000000000\")")))
  (is (= "f81d4fae-7dec-11d0-a765-00a0c91e6bf6" (jsv! "(str #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\")")))
  (is (= "#uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\"" (jsv! "(pr-str #uuid \"f81d4fae-7dec-11d0-a765-00a0c91e6bf6\")"))))

(deftest inst-literal-test
  (is (true? (jsv! "(inst? #inst \"2020-01-01\")")))
  (is (false? (jsv! "(inst? 5)")))
  (is (true? (jsv! "(instance? js/Date #inst \"2020-01-01\")")))
  (is (true? (jsv! "(= #inst \"2020-01-01\" #inst \"2020-01-01\")")))
  (is (false? (jsv! "(= #inst \"2020-01-01\" #inst \"2021-01-01\")"))))

(deftest not=test
  (is (true? (jsv! '(not= 1 2))))
  (is (true? (jsv! '(apply not= [1 2])))))

(deftest issue-697-test
  (let [compiler-macros
        {'custom {'expr-and (fn [_ _ & args]
                              (let [js (str/join " && " (repeat (count args) "(~{})"))]
                                (vary-meta
                                 (concat (list 'js* js) args)
                                 assoc :tag 'boolean)))}}]
    (is (true? (js/eval (squint/compile-string
                         "(let [value 1]
       (custom/expr-and (= value 1) (= 2 2)))"
                         {:context :expr
                          :macros compiler-macros
                          :elide-imports true
                          :elide-exports true
                          :top-level false}))))))

(deftest compile-string-macros-js-test
  (let [compiler-macros #js {:custom
                             #js {:expr-and (fn [_ _ & args]
                                              (let [js (str/join " && " (repeat (count args) "(~{})"))]
                                                (vary-meta
                                                 (concat (list 'js* js) args)
                                                 assoc :tag 'boolean)))}}
        result (squint/compileStringEx
                "(let [value 1]
       (custom/expr-and (= value 1) (= 2 2)))"
                #js {:context "expr"
                     :macros compiler-macros
                     :elide-imports true
                     :elide-exports true
                     :top-level false}
                nil)]
    (is (true? (js/eval (.-javascript ^js result))))))

(deftest compile-string-ex-error-data-test
  (let [data (try (squint/compileStringEx "(foo\n  (bar" #js {} nil)
                  (catch :default e (.-data ^js e)))]
    (is (= 2 (.-line ^js data)))
    (is (= 3 (aget data "edamame/opened-delimiter-loc" "col")))))

(deftest issue-704-test
  (is (eq 10 (jsv! "(let [a (atom 1)] (while (< @a 10) (swap! a inc)) @a)"))))

(deftest =-test
  (doseq [example ["(false? (= js/undefined false))"
                   "(false? (= false nil))"
                   "(false? (= js/NaN js/NaN))"
                   "(true? (= {:a 1} {:a 1}))"
                   "(false? (= {:a 1} {:a 1 :b 2}))"
                   "(true? (= [1 2 3] [1 2 3] [1 2 3]))"
                   "(true? (= #inst \"2020-01-01\" #inst \"2020-01-01\"))"
                   "(false? (= #inst \"2020-01-01\" #inst \"2021-01-01\"))"
                   "(false? (= #\"re\" #\"re\"))"
                   "(true? (let [r #\"re\"] (= r r)))"]]
    (is (true? (jsv! example)) (str "should return true: " example)))
  (testing "a plain object and a js/Map compare by entries"
    (doseq [example ["(true? (= {:a 1} (js/Map. [[\"a\" 1]])))"
                     "(true? (= (js/Map. [[\"a\" 1]]) {:a 1}))"
                     "(true? (= {:a {:b 1}} (js/Map. [[\"a\" {\"b\" 1}]])))"
                     "(false? (= {:a 1} (js/Map. [[\"a\" 2]])))"
                     "(false? (= {:a 1 :b 2} (js/Map. [[\"a\" 1]])))"
                     "(true? (= {} (js/Map.)))"]]
      (is (true? (jsv! example)) (str "should return true: " example))))
  (testing "optimization, bypass _EQ_ function when comparing with primitive literal"
    (let [res (jss! "(let [f (fn [x] (= 1 x))] f)" {:context :expression})]
      (is (str/includes? res "1 === x"))
      (is (false? ((js/eval res)))))))

(deftest keys-and-vals-test
  (is (eq [:a :b :c] (jsv! "(keys {:a 1 :b 2 :c 3})")))
  (is (eq [:a :b :c] (jsv! "(keys (assoc (js/Map.) :a 1 :b 2 :c 3))")))
  (is (eq [1 2 3] (jsv! "(vals {:a 1 :b 2 :c 3})")))
  (is (eq [1 2 3] (jsv! "(vals (assoc (js/Map.) :a 1 :b 2 :c 3))")))
  (testing "empty or nil returns nil, like CLJS"
    (is (true? (jsv! "(nil? (keys {}))")))
    (is (true? (jsv! "(nil? (keys (js/Map.)))")))
    (is (true? (jsv! "(nil? (keys nil))")))
    (is (true? (jsv! "(nil? (vals {}))")))
    (is (true? (jsv! "(nil? (vals nil))"))))
  (testing "empty maps return js/null"
    (is (true? (jsv! "(identical? js/null (keys {}))")))
    (is (true? (jsv! "(identical? js/null (keys (js/Map.)))")))
    (is (true? (jsv! "(identical? js/null (vals {}))")))
    (is (true? (jsv! "(identical? js/null (vals (js/Map.)))"))))
  (testing "js-keys still returns an array for empty input"
    (is (eq [] (jsv! "(js-keys {})")))))

(deftest object-tag-inference-test
  (testing "assoc in return position with non-symbolic expression"
    (is (eq {:a :b :foo :bar} ((jsv! '(let [f (fn [] (assoc (or {:a :b} {}) :foo :bar))]
                                        f))))))
  (let [s (jss! "(defn foo [^object x] (assoc x :a 1))")]
    (is (str/includes? s "...x"))
    (is (not (str/includes? s "assoc"))))
  (testing "shadowed by inner fn"
    (let [s (jss! "(defn foo [^object x] (fn [x] (assoc x :a 1)))")]
      (is (not (str/includes? s "...x")))
      (is (str/includes? s "assoc"))))
  (testing "shadowed by let"
    (let [s (jss! "(defn foo [^object x] (let [x nil] (assoc x :a 1)))")]
      (is (not (str/includes? s "...x")))
      (is (str/includes? s "assoc"))))
  (testing "shadowed by letfn"
    (let [s (jss! "(defn foo [^object x] (letfn [(x [a] a)] (assoc x :a 1)))")]
      (is (not (str/includes? s "...x")))
      (is (str/includes? s "assoc"))))
  (testing "assoc! + get + non-symbol expr"
    (let [s (jss! "(defn foo [^object x] (assoc! x :a 1)) (get ^object (foo {}) :a)"
                  {:context :return})]
      (is (str/includes? s "x[\"a\"] = 1),x"))
      (is (eq 1 ((js/Function. s)))))
    (testing "get + symbol expr"
      (let [s (jss! "(def x (assoc! ^object {} :a 1)) (get ^object x :a)"
                    {:context :return})]
        (is (str/includes? s "[\"a\"] = 1),"))
        (is (eq 1 ((js/Function. s))))))
    (testing "get compile argument in expr context"
      (is (eq 1 (jsv! '(do (defn foo [] (get (let [x {:a 1}] x) :a)) (foo)))))))
  (testing "object literal inference"
    (let [s (jss! "(let [x {:a 1}] (get x :a))")]
      (is (str/includes? s "[\"a\"]")))
    (let [s (jss! "(get {:a 1} :a)")]
      (is (str/includes? s "[\"a\"]")))
    (testing "nested assoc"
      (let [s (jss! '((fn [^object x]
                        (-> (assoc x :a :b)
                            (assoc :c :d))) {}))]
        (is (= 1 (count (re-seq #"\.\.\." s))))
        (is (not (str/includes? s "assoc")))
        (is (eq {:a :b :c :d} (js/eval s))))
      (let [s (jss! '(let [x {:a 1}]
                       (assoc (-> (assoc x :b 2) (assoc :c :d)) :e :f)))]
        (is (= 1 (count (re-seq #"\.\.\." s))))
        (is (not (str/includes? s "assoc")))
        (is (str/includes? s "[\"e\"] = \"f\""))
        (is (eq {:a 1 :b 2 :c :d :e :f} (js/eval s))))
      (let [s (jss! '(assoc (let [x 1 o {}] (assoc o :x x)) :b 2))]
        (is (= 1 (count (re-seq #"\.\.\." s))))
        (is (not (str/includes? s "assoc")))
        (is (str/includes? s "[\"b\"] = 2"))
        (is (eq {:x 1 :b 2} (js/eval s))))
      (testing "auto-transient"
        (let [s (jss! '(assoc {:a 1} :b 2))]
          (is (not (str/includes? s "assoc")))
          (is (not (str/includes? s "...")))
          (is (str/includes? s "[\"b\"] = 2")))
        (let [s (jss! '(assoc (assoc! {} :a 1) :b 2))]
          (is (not (str/includes? s "assoc")))
          (is (not (str/includes? s "...")))
          (is (str/includes? s "[\"a\"] = 1"))
          (is (str/includes? s "[\"b\"] = 2")))
        (let [s (jss! '(let [x {}]
                         (assoc (assoc! x :a 1) :b 2)))]
          (is (not (str/includes? s "assoc")))
          (testing "assoc! mutates and potentially returns shared object"
            (is (str/includes? s "...")))
          (is (str/includes? s "[\"a\"] = 1"))
          (is (not (str/includes? s "[\"b\"] = 2"))))))))

(deftest number-interop-test
  (is (fn? (jsv! '(.-toString 1))))
  (is (eq "1" (jsv! '(.toString 1)))))

(deftest dotimes-test
  (is (eq 45 (jsv! '(let [a (atom 0)]
                      (dotimes [i 10]
                        (swap! a + i))
                      @a))))
  (is (eq 10 (jsv! '(let [a (atom 0)]
                      (dotimes [_ 10]
                        (swap! a inc))
                      @a))))
  (is (eq 10 (jsv! '((fn [i] (let [a (atom 0)]
                               (dotimes [i i]
                                 (swap! a inc))
                               @a)) 10))))
  (is (eq 55 (jsv! '(let [a (atom 0)
                          i 10]
                      (dotimes [i i]
                        (let [i (inc i)]
                          (swap! a + i)))
                      @a)))))

(deftest volatile-test
  (is (eq 2 (jsv! "(def x (volatile! 1)) (vswap! x inc) @x")))
  ;; vswap! and vreset! return the new value, like Clojure
  (is (= 2 (jsv! "(def x (volatile! 1)) (vswap! x inc)")))
  (is (= 5 (jsv! "(def x (volatile! 1)) (vreset! x 5)"))))

(deftest some?-macro-test
  (let [s (jss! "(defn foo [x] (let [y (some? x)] (when y (js/console.log y))))")]
    (testing "inlind some? via macro"
      (is (str/includes? s "!(x == null)")))
    (testing "no truth check"
      (is (str/includes? s "if (y_1)")))))

(deftest custom-collection-protocols-test
  (testing "a deftype can act as a vector through the protocol slots"
    (is (true? (jsv! "(do (deftype V [xs]
                            IVector
                            ICounted (-count [_] (count xs))
                            IEmptyableCollection (-empty [_] (->V []))
                            ICollection (-conj [_ x] (->V (conj xs x)))
                            IIndexed (-nth [_ n nf] (if (< n (count xs)) (nth xs n) nf))
                            IStack (-peek [_] (last xs)) (-pop [_] (->V (vec (butlast xs)))))
                          (let [v (->V [1 2 3])]
                            (and (vector? v) (sequential? v) (not (vector? {}))
                                 (= 2 (nth v 1)) (= :nf (nth v 9 :nf))
                                 (= 3 (peek v)) (= 2 (count (pop v)))
                                 (= 2 (count (subvec v 1)))
                                 (= 3 (nth (subvec v 1) 1 nil)))))"))))
  (testing "a deftype can act as a map: map?, symmetric = and IPrintWithWriter"
    (is (true? (jsv! "(do (deftype M [o]
                            IMap (-dissoc [_ k] (->M (dissoc o k)))
                            ICounted (-count [_] (count o))
                            IEquiv (-equiv [_ other] (= o other))
                            IPrintWithWriter (-pr-writer [m writer _opts] (write-all writer \"#M \" (pr-str (.-o m)))))
                          (let [m (->M {:a 1})]
                            (and (map? m)
                                 (= m {:a 1}) (= {:a 1} m) (not= {:a 2} m)
                                 (= \"#M {:a 1}\" (pr-str m)))))"))))
  (testing "set? recognizes an ISet type"
    (is (true? (jsv! "(do (deftype S [] ISet (-disjoin [t _] t)) (and (set? (->S)) (not (set? []))))")))))

(deftest equiv-test
  (testing "equiv is identity or -equiv; plain data compares by reference"
    (is (true? (jsv! "(let [a [1] o {:x 1}]
                        (and (equiv a a) (not (equiv a [1]))
                             (equiv o o) (not (equiv o {:x 1}))
                             (equiv 1 1) (equiv \"s\" \"s\") (equiv nil nil)
                             (not (equiv ##NaN ##NaN))
                             (equiv (js/Date. 5) (js/Date. 5))))")))
    (is (true? (jsv! "(do (defrecord R [a])
                          (and (equiv (->R 1) (->R 1))
                               (not (equiv (->R 1) (->R 2)))))")))))

(deftest hash-fn-test
  (testing "hash follows equiv: uid for plain data, stable under mutation"
    (is (true? (jsv! "(let [a [1 2]] (= (hash a) (hash a)))")))
    (is (true? (jsv! "(not= (hash [1 2]) (hash [1 2]))")))
    (is (true? (jsv! "(let [a [1] h (hash a)] (.push a 2) (= h (hash a)))")))
    (is (true? (jsv! "(let [m {:a 1}] (= (hash m) (hash m)))")))
    (is (true? (jsv! "(= (hash \"Aa\") (hash \"BB\"))")))
    (is (true? (jsv! "(and (= 1231 (hash true)) (= 1237 (hash false)) (zero? (hash nil)))"))))
  (testing "an -equiv type without -hash gets a structural hash"
    (is (true? (jsv! "(do (defrecord R [a]) (= (hash (->R 1)) (hash (->R 1))))"))))
  (testing "a type opts into value hashing via IHash"
    (is (true? (jsv! "(do (deftype W [v] IHash (-hash [_] (hash v))) (let [x [1 2]] (= (hash (->W x)) (hash x))))")))))

(deftest encode-js-protocol-test
  (testing "a type converts itself in clj->js via IEncodeJS"
    (is (true? (jsv! "(do (deftype T [] IEncodeJS (-clj->js [_] {:custom 1}))
                          (and (= 1 (.-custom (clj->js (->T))))
                               (= 1 (.-custom (aget (clj->js [(->T)]) 0)))))")))))

(deftest meta-protocol-test
  (testing "a type can implement IMeta/IWithMeta"
    (is (eq {:x 1} (jsv! '(do (deftype T [m]
                                IMeta (-meta [t] (.-m t))
                                IWithMeta (-with-meta [t m] (->T m)))
                              (meta (with-meta (->T nil) {:x 1})))))))
  (testing "ops carry metadata through the instance-level impls"
    (is (eq {:x 1} (jsv! '(meta (conj (with-meta [1] {:x 1}) 2)))))
    (is (eq {:x 1} (jsv! '(meta (assoc (with-meta {} {:x 1}) :a 1)))))))

(deftest with-meta-on-fn-test
  (testing "with-meta on a fn returns a callable carrying meta"
    (is (true? (jsv! '(let [f (fn [] :ok)
                            g (with-meta f {:name "foo"})]
                        (fn? g))))
        "fn? stays true")
    (is (= "foo" (jsv! '(let [f (fn [] :ok)
                              g (with-meta f {:name "foo"})]
                          (:name (meta g)))))
        ":name round-trips through (meta ...)")
    (is (= 42 (jsv! '(let [f (fn [x] (* x 2))
                           g (with-meta f {:tag :doubler})]
                       (g 21))))
        "the wrapped fn forwards args to the original"))
  (testing "the original fn is not mutated"
    (is (nil? (jsv! '(let [f (fn [] :ok)
                           _ (with-meta f {:name "foo"})]
                       (meta f)))))))

(deftest vary-meta-test
  (is (eq {:a 1 :b 2}
          (jsv! '(meta (vary-meta (with-meta {} {:a 1}) assoc :b 2))))
      "applies f to existing meta")
  (is (eq {:a 2}
          (jsv! '(meta (vary-meta (with-meta {} {:a 1}) update :a inc))))
      "f sees prior meta value")
  (is (eq {:x 1}
          (jsv! '(meta (vary-meta {} assoc :x 1))))
      "nil prior meta"))

(deftest with-meta-on-lazy-seq-test
  (testing "with-meta on a lazy seq carries metadata"
    (is (eq {:x 1} (jsv! '(meta (with-meta (range 3) {:x 1})))))
    (is (eq {:x 1} (jsv! '(meta (with-meta (concat [1] [2]) {:x 1})))))
    (is (eq {:x 1} (jsv! '(meta (with-meta (lazy-seq [1 2 3]) {:x 1})))))
    (is (eq {:x 1} (jsv! '(meta (with-meta (cons 1 [2 3]) {:x 1})))))
    (is (eq {:x 1} (jsv! '(meta (with-meta (rest [1 2 3]) {:x 1}))))))
  (testing "preserves cons contents"
    (is (eq [1 2 3] (jsv! '(vec (with-meta (cons 1 [2 3]) {:x 1}))))))
  (testing "does not realize or alias the original"
    (is (jsv! '(let [a (lazy-seq [1 2 3])
                     b (with-meta a {:x 1})]
                 (nil? (meta a)))))
    (is (eq false (jsv! '(realized? (with-meta (lazy-seq [1 2 3]) {:x 1})))))
    (is (eq [1 2 3] (jsv! '(vec (with-meta (lazy-seq [1 2 3]) {:x 1})))))))

(deftest shadow-core-macro-test
  ;; https://github.com/squint-cljs/squint/issues/886
  (testing ":refer-clojure :exclude lets a var shadow a same-named core macro"
    (is (= 42 (jsv! "(ns t (:refer-clojure :exclude [exists?])) (defn exists? [_] 42) (exists? 1)")))
    (testing "even when the var is forward-referenced"
      (is (= 42 (jsv! "(ns t1 (:refer-clojure :exclude [exists?])) (defn use-it [] (exists? 1)) (defn exists? [_] 42) (use-it)")))))
  (testing "declare registers a forward reference so a core-macro-named var is not the macro"
    (is (= 42 (jsv! "(ns t2) (declare exists?) (defn use-it [] (exists? 1)) (defn exists? [_] 42) (use-it)")))))

(deftest missing-core-fns-test
  (testing "fnext"
    (is (= 2 (jsv! '(fnext [1 2 3]))))
    (is (nil? (jsv! '(fnext [1])))))
  (testing "nfirst"
    (is (eq [2] (jsv! '(nfirst [[1 2] [3 4]]))))
    (is (nil? (jsv! '(nfirst [])))))
  (testing "nthnext"
    (is (eq [3 4 5] (jsv! '(vec (nthnext [1 2 3 4 5] 2)))))
    (is (nil? (jsv! '(nthnext [1 2 3] 10)))))
  (testing "nthrest"
    (is (eq [3 4 5] (jsv! '(vec (nthrest [1 2 3 4 5] 2)))))
    (is (= 0 (jsv! '(count (nthrest [1 2 3] 10))))))
  (testing "ident?"
    (is (true? (jsv! '(ident? :a))))
    (is (false? (jsv! '(ident? 1)))))
  (testing "simple-ident?/qualified-ident?"
    (is (true? (jsv! '(simple-ident? :a))))
    (is (true? (jsv! '(qualified-ident? :a/b))))
    (is (false? (jsv! '(qualified-ident? :a)))))
  (testing "simple-symbol?/qualified-symbol?"
    (is (true? (jsv! '(simple-symbol? 'a))))
    (is (true? (jsv! '(qualified-symbol? 'a/b))))
    (is (false? (jsv! '(simple-symbol? 'a/b)))))
  (testing "parse-boolean"
    (is (true? (jsv! '(parse-boolean "true"))))
    (is (false? (jsv! '(parse-boolean "false"))))
    (is (nil? (jsv! '(parse-boolean "nope")))))
  (testing "char"
    (is (= "A" (jsv! '(char 65))))
    (is (= "A" (jsv! '(char \A)))))
  (testing "num/byte/short"
    (is (= 5 (jsv! '(num 5))))
    (is (= 300 (jsv! '(byte 300))))
    (is (= -1 (jsv! '(short -1)))))
  (testing "pop!"
    (is (eq [1 2] (jsv! '(persistent! (pop! (transient [1 2 3]))))))
    (is (jsv! '(try (pop! {}) false (catch :default _e true)))))
  (testing "print-str/println-str/prn-str"
    (is (= "1 a" (jsv! '(print-str 1 "a"))))
    (is (= "1 a\n" (jsv! '(println-str 1 "a"))))
    (is (= "1 \"a\"\n" (jsv! '(prn-str 1 "a")))))
  (testing "random-sample"
    (is (eq [1 2 3] (jsv! '(vec (random-sample 1 [1 2 3])))))
    (is (eq [] (jsv! '(vec (random-sample 0 [1 2 3])))))
    (is (eq [1 2 3] (jsv! '(vec (into [] (random-sample 1) [1 2 3])))))
    (is (eq [] (jsv! '(vec (into [] (random-sample 0) [1 2 3])))))
    (is (true? (jsv! '(every? #{1 2 3} (random-sample 0.5 [1 2 3]))))))
  (testing "/ as a value"
    (is (= 10 (jsv! '(reduce / [100 5 2])))))
  (testing "float? and reversible?"
    (is (true? (jsv! "(float? 1.5)")))
    (is (true? (jsv! "(float? 1)")))
    (is (false? (jsv! "(float? \"s\")")))
    (is (true? (jsv! "(reversible? [1 2])")))
    (is (true? (jsv! "(reversible? (sorted-set 1))")))
    (is (false? (jsv! "(reversible? '(1))")))
    (is (false? (jsv! "(reversible? nil)"))))
  (testing "associative?"
    (is (true? (jsv! "(associative? {})")))
    (is (true? (jsv! "(associative? [])")))
    (is (true? (jsv! "(associative? (js/Map.))")))
    (is (false? (jsv! "(associative? #{})")))
    (is (false? (jsv! "(associative? '(1))")))
    (is (false? (jsv! "(associative? nil)")))
    (is (false? (jsv! "(associative? \"s\")")))
    (is (true? (jsv! "(defrecord AR [a]) (associative? (->AR 1))")))))

(deftest as-alias-test
  (testing ":as-alias emits no import, only registers a compile-time alias"
    (let [s (jss! '(ns foo (:require [datastar :as-alias d])))]
      (is (not (str/includes? s "datastar")))))
  (testing "an :as-alias alias still resolves a namespaced keyword"
    (is (= "datastar/x"
           (jsv! "(do (ns foo (:require [datastar :as-alias d])) ::d/x)")))))

(deftest require-global-test
  (testing ":require-global binds a global to a const, no import"
    (let [s (jss! '(ns foo (:require-global [maplibregl.Map :as Map])))]
      (is (str/includes? s "const Map = globalThis.maplibregl.Map"))
      (is (not (str/includes? s "import")))))
  (testing ":as alias resolves for construction and member access"
    (let [s (jss! '(do (ns foo (:require-global [maplibregl.Map :as Map])) (Map. 1) (Map/foo 2)))]
      (is (str/includes? s "new Map("))
      (is (str/includes? s "Map.foo("))))
  (testing ":refer pulls members off the global"
    (let [s (jss! '(ns foo (:require-global [Idiomorph :refer [morph]])))]
      (is (str/includes? s "const morph = globalThis.Idiomorph.morph")))))

(deftest refer-global-test
  (testing ":refer-global :rename binds a renamed global"
    (let [s (jss! '(ns foo (:refer-global :only [Date] :rename {Date my-date})))]
      (is (str/includes? s "const my_date = globalThis.Date")))
    (is (= 1970 (jsv! '(do (ns foo (:refer-global :only [Date] :rename {Date my-date}))
                           (.getFullYear (my-date. 0))))))))

(deftest used-core-vars-test
  (testing ":used-core-vars contains re_find and truth_"
    (is (= #{"re_find" "truth_"}
           (set (:used-core-vars (squint/compile* "(when-let [x (or a b)] (re-find #\"a;b\" x))"))))))
  (testing "(+ 1 2) leaves :used-core-vars empty"
    (is (empty? (:used-core-vars (squint/compile* "(+ 1 2)"))))))

(deftest source-map-test
  (let [{:keys [source-map-json]} (squint/compile* "(ns m)\n(defn f [x]\n  (g\n   (h x)))"
                                                   {:source-map {:file "m.mjs" :source "m.cljs"}})
        m (js/JSON.parse source-map-json)]
    (is (= 3 (.-version m)))
    (is (= ["m.cljs"] (vec (.-sources m))))
    (is (str/includes? (.-mappings m) ";"))))

(defn- jsdoc! [src]
  (jss! src {:jsdoc true}))

(deftest jsdoc-test
  (is (str/includes? (jsdoc! "(defn ^number inc2 [^number x] (+ 1 x))")
                     "var inc2 = /** @returns {number} */ function (/** @type {number} */ x) {"))
  (is (= "x" (jsv! "(defn f [^\"{'first-name': string}\" {:keys [first-name]}] first-name) (f {:first-name \"x\"})" {:jsdoc true})))
  (is (str/includes? (jsdoc! "(defn f [^long x] x)") "var f = function (x) {"))
  (is (re-find #"const /\*\* @type \{T\} \*/ y_\d+ = x;" (jsdoc! "(defn ^{:template [T]} f [x] (let [^T y x] y))")))
  (is (str/includes? (jsdoc! "(defn f [^array a ^set s ^object o ^js j] a)")
                     "function (/** @type {any[]} */ a, /** @type {Set<any>} */ s, /** @type {Record<string, any>} */ o, j) {"))
  (is (re-find #"function \(/\*\* @type \{\{a: number\}\} \*/ p__\d+\)" (jsdoc! "(defn f [^\"{a: number}\" {:keys [a]}] a)")))
  (is (str/includes? (jsdoc! "(defn f [] (this-as t t))") "var f = /** @this {any} */ function () {"))
  (is (not (str/includes? (jss! "(defn ^number inc2 [^number x] (+ 1 x))") "/**"))))

(deftest jsdoc-arities-test
  (is (str/includes? (jsdoc! "(defn ^number multi ([^number a] a) (^string [^number a ^number b] (str a b)))")
                     "var multi = /** @type {{(a: number): number; (a: number, b: number): string}} */ (/* @__PURE__ */ (() => {"))
  (is (re-find #"let /\*\* @type \{any\} \*/ multi_\d+ = null;" (jsdoc! "(def f (fn ^number multi ([^number x] x) ([^number x _y] x)))")))
  (is (str/includes? (jsdoc! "(defn ^number sum [^number x & ^\"number[]\" xs] (apply + x xs))")
                     "var sum = /** @type {(x: number, ...xs: number[]) => number} */ (/* @__PURE__ */ (() => {"))
  (is (str/includes? (jsdoc! "(defn ^{:template [T]} f [^T x & xs] x)") "@type {<T>(x: T, ...xs: any[]) => any}"))
  (is (str/includes? (jsdoc! "(def f (fn vari [x & xs] x))") "const /** @type {any} */ vari = ")))

(deftest jsdoc-wrappers-test
  (is (re-find #"\(\(/\*\* @type \{any\} \*/ G__\d+\)=>" (jsdoc! "(def m (assoc {:a (f)} :a 2))")))
  (is (re-find #"\(\(/\*\* @type \{any\} \*/ G__\d+, G__\d+\)=>" (jsdoc! "(defn f [k] (get {:a 1} k 0))"))))

(deftest jsdoc-let-test
  (is (re-find #"const /\*\* @type \{number\} \*/ a_\d+ = " (jsdoc! "(defn f [m] (let [{:keys [^number a]} m] a))"))))

(deftest jsdoc-def-test
  (is (str/includes? (jsdoc! "(def ^\"(x: number) => number\" f (fn [x] x))") "var /** @type {(x: number) => number} */ f = ")))

(deftest jsdoc-require-test
  (testing ":require-types imports a module's types under :jsdoc"
    (let [src "(ns a (:require-types [\"./types.js\" :as t])) (defn f [^t/User u] u)"]
      (is (str/includes? (:imports (squint/compile-string* src {:jsdoc true}))
                         "/** @import * as t from './types.js' */"))
      (is (str/includes? (jsdoc! src) "function (/** @type {t.User} */ u)"))))
  (testing "the alias of an :as require names the module's types"
    (is (str/includes? (jsdoc! "(ns a (:require [\"./db.js\" :as db])) (defn f [^db/Row r] r)")
                       "function (/** @type {db.Row} */ r)")))
  (testing ":require-types takes a JavaScript module and an alias"
    (is (thrown? js/Error (jsdoc! "(ns a (:require-types [\"./types.js\"]))"))))
  (testing "without :jsdoc squint ignores :require-types"
    (is (string? (jss! "(ns a (:require-types [\"./types.js\"]))")))))

(deftest jsdoc-defclass-test
  (let [js (jsdoc! "(defclass A (field ^string label) (constructor [this ^string l] (set! label l))
                      Object (^number size [this ^number by] by))")]
    (is (str/includes? js "/** @type {string} */ label = /** @type {any} */ (undefined);"))
    (is (str/includes? js "constructor(/** @type {string} */ l)"))
    (is (str/includes? js "/** @returns {number} */ size(/** @type {number} */ by)"))))

(deftest jsdoc-cast-test
  (is (str/includes? (jsdoc! "(defn f [m] ^number (get m :a))")
                     "return /** @type {number} */ (squint_core.get(m, \"a\"));"))
  (is (not (str/includes? (jsdoc! "(defn f [x y] (if (= x y) 2 3))") "@type")))
  (is (str/includes? (jsdoc! "(defn f [x] (.toFixed ^number x))") "return /** @type {number} */ (x).toFixed();"))
  (let [js (jsdoc! "(defn f [n] ^number (if (pos? n) (recur (dec n)) n))")]
    (is (str/includes? js "continue;"))
    (is (str/includes? js "return /** @type {number} */ (n)};")))
  (is (re-find #"return /\*\* @type \{Foo\} \*/ \(G__\d+_\d+\);" (jsdoc! "(defn f [k] ^js/Foo (let [v 1] {(k) v}))")))
  (is (str/includes? (jsdoc! "(defn f [] ^\"(x: number) => number\" (fn [x] x))")
                     "return /** @type {(x: number) => number} */ (function (x) {"))
  (is (re-find #"return squint_core\.get\(y_\d+, \"a\"\);" (jsdoc! "(defn f [x] (let [y ^object (.foo x)] (get y :a)))")))
  (is (str/includes? (jsdoc! "(defn f [x] #jsx [:div ^string (f x)])") "<div>{/** @type {string} */ (f(x))}</div>"))
  (is (re-find #"catch\(e_\d+\)\{" (jsdoc! "(defn f [] (try (g) (catch :default ^js/Error e e)))"))))

(deftest jsdoc-protocols-test
  (let [js (jsdoc! "(defprotocol P (p [this])) (extend-type nil P (p [this] 0)) (extend-type js/Date P (^string p [this] \"a\"))")]
    (is (str/includes? js "(/** @type {any} */ (p)[/** @type {any} */ (null)]);"))
    (is (str/includes? js "return (/** @type {any} */ (this$)[P_p])(this$)"))
    (is (str/includes? js "(/** @type {any} */ (P)[/** @type {any} */ (null)] = true);"))
    (is (re-find #"\(/\*\* @type \{any\} \*/ \(p\)\[/\*\* @type \{any\} \*/ \(null\)\] = f" js))
    (is (str/includes? js "(/** @type {any} */ (Date.prototype)[(P[\"__sym\"])] = true);"))
    (is (str/includes? js "(/** @type {any} */ (Date.prototype)[P_p] = f"))
    (is (str/includes? js "(/** @this {any} @returns {string} */ function (this$) {")))
  (is (re-find #"impl\d+_\d+ = \(/\*\* @this \{any\} \*/ function \(this\$, a\)"
               (jsdoc! "(defprotocol P (p [this] [this a])) (extend-type js/Date P (p ([this] 1) ([this a] a)))")))
  (is (re-find #"impl\d+_\d+ = \(/\*\* @this \{any\} \*/ function \(xs\)"
               (jsdoc! "(deftype T [] Object (foo [this & xs] xs))"))))

(deftest jsdoc-deftype-test
  (is (str/includes? (jsdoc! "(deftype T [^number n])") "var T = function (/** @type {number} */ n) {"))
  (let [js (jsdoc! "(defn f [^number n] (reify Object (toString [_] (str n))))")]
    (is (re-find #"var Reify_\d+ = function \(/\*\* @type \{any\} \*/ n\) \{" js))
    (is (str/includes? js "(squint$hoist$0 ??= squint$hoist$0_init()))(n));")))
  (let [js (jsdoc! "(defrecord R [^number x])")]
    (is (str/includes? js "var R = function R (/** @type {number} */ x) {"))
    (is (str/includes? js "var map__GT_R = function (/** @type {any} */ m) {"))
    (is (re-find #"\(/\*\* @type \{any\} \*/ \(r__\d+__auto__\)\[k__\d+__auto__\] = v__\d+__auto__\);" js))))

(deftest source-map-decode-test
  (testing "decode-mappings inverts encode"
    (let [segments [[0 0 0 0 0] [0 7 3 2 0] [2 40 2 3 1]]]
      (is (= segments (sm/decode-mappings (.-mappings (js/JSON.parse (sm/encode segments {:sources ["a.cljs" "b.cljs"]}))))))))
  (testing "a segment without a source position is left out"
    (is (= [[0 4 0 1 0]] (sm/decode-mappings "A,IAAC"))))
  (testing "segment-at finds the last segment at or before a position, on its line or an earlier one"
    (let [segments [[1 4 0 0 0] [3 0 1 0 0]]]
      (is (= [1 4 0 0 0] (sm/segment-at segments 2 0)))
      (is (nil? (sm/segment-at segments 0 5))))))

(deftest emit-order-test
  (doseq [src ["(defn g [] (+ (f 1) #html [:div \"x\"]))"
               "(defn g [] (+ (f 1) 2 #html [:div \"x\"]))"
               "(defn g [] [(f 1) #html [:div \"x\"]])"]]
    (testing (str src " imports squint_html")
      (is (str/includes? (squint/compile-string src {:elide-exports true}) "import * as squint_html"))))
  (testing "a jsx literal after a call in a vector imports the jsx runtime"
    (is (str/includes? (squint/compile-string "(defn g [] [(f 1) #jsx [:div \"x\"]])"
                                              {:elide-exports true :jsx-runtime {:import-source "react"}})
                       "from 'react/jsx-runtime'")))
  (testing "locals in call arguments are numbered in source order"
    (is (= (str "var x = function () {\nreturn h((f(1) + (() => {\nconst z_1 = 1;\nreturn z_1;\n\n})()), (() => {\n"
                "const q_2 = 1;\nreturn q_2;\n\n})());\n\n};\n")
           (squint/compile-string "(defn x [] (h (+ (f 1) (let [z 1] z)) (let [q 1] q)))"
                                  {:elide-exports true :elide-imports true})))))

(defn init []
  (t/run-tests 'squint.compiler-test
               'squint.jsx-test
               'squint.lazy-memory-test
               'squint.string-test
               'squint.html-test
               'squint.math-test
               'squint.walk-test
               'squint.multi-test
               'squint.dce-test
               'squint.destructure-test
               'squint.edn-test
               'squint.symbol-registry-test))
