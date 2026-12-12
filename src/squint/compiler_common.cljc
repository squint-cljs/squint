(ns squint.compiler-common
  (:refer-clojure :exclude [munge])
  (:require
   #?(:cljs [goog.string :as gstring])
   #?(:cljs [goog.string.format])
   [clojure.string :as str]
   [edamame.core :as e]
   [squint.compiler.js-ast :as ast]
   [squint.compiler.jsdoc :as jsdoc]
   [squint.compiler.utils :as utils :refer [munge munge**]]
   [squint.defclass :as defclass]
   [squint.internal.macros :as macros]))

(defn current-ns
  "The namespace currently being compiled, tracked in ns-state under :current.
  Defaults to 'user (matching the historical *cljs-ns* root) when unset, e.g.
  the transpile-internal entry that does not seed :current."
  [env]
  (or (:current @(:ns-state env)) 'user))

(def common-macros
  {'coercive-boolean macros/coercive-boolean
   'coercive-= macros/coercive-=
   'coercive-not= macros/coercive-not=
   'coercive-not macros/coercive-not
   'bit-not macros/bit-not
   'bit-and macros/bit-and
   'unsafe-bit-and macros/unsafe-bit-and
   'bit-or macros/bit-or
   'int macros/int
   'bit-xor macros/bit-xor
   'bit-and-not macros/bit-and-not
   'bit-clear macros/bit-clear
   'bit-flip macros/bit-flip
   'bit-test macros/bit-test
   'bit-shift-left macros/bit-shift-left
   'bit-shift-right macros/bit-shift-right
   'bit-shift-right-zero-fill macros/bit-shift-right-zero-fill
   'unsigned-bit-shift-right macros/unsigned-bit-shift-right
   'bit-set macros/bit-set
   'undefined? macros/undefined?
   'str macros/stringify
   '= macros/equals
   'not= macros/core-not=
   'identical? macros/core-identical?
   'alength macros/alength
   'some? macros/core-some?})

(defn wrap-parens [s]
  (if (string? s)
    (str "(" s ")")
    (ast/node {:type :parenthesized-expression :expression s})))

#?(:cljs (def Exception js/Error))

#?(:cljs (def format gstring/format))

(def emit utils/emit)

(defmulti emit-special (fn [disp _env & _args] disp))

(defn emit-return [s env]
  (case (:context env)
    ;; :repl-return is set only at the outermost top-level REPL form; box the
    ;; value so a Promise the user produced isn't auto-unwrapped by the async
    ;; eval IIFE. Sub-emits that enter a new fn scope assoc :context :return,
    ;; which naturally degrades to a plain (unwrapped) return.
    :repl-return (ast/node {:type :return-statement
                            :argument (ast/node {:type :array-expression
                                                :elements [(if (nil? s) "null" s)]})})
    :return (ast/node {:type :return-statement :argument s})
    s))

(defrecord Code [js tag transient]
  Object
  (toString [_] (str js)))

(defn tagged-expr
  ([js tag]
   (map->Code {:js js
               :tag tag}))
  ([js tag transient]
   (map->Code {:js js
               :tag tag
               :transient transient})))

(defn cast-type
  "Returns the type that a tag the user wrote on form, a symbol or a list,
  casts its value to under :jsdoc, or nil. The reader puts a :line only on
  lists, so a tagged list with a position was tagged in the source, unlike the
  lists macros tag for inference. Macros untag the binding symbols they reuse
  as references (jsdoc/untag)."
  [form env]
  (let [m (meta form)]
    (when (and (:tag m) (or (symbol? form) (:line m)) (:jsdoc env)
               (not= :statement (:context env)) (not (:quote env)))
      (jsdoc/tag->type (jsdoc/aliases env) (:type-params env) (:tag m)))))

(defn cast-expr
  "Returns the emitted expression js cast to type t, with the Code tag of js."
  [t js]
  (cond-> (ast/raw (jsdoc/type-comment t) "(" js ")")
    (:tag js) (tagged-expr (:tag js) (:transient js))))

(defn cast-value
  "Returns emitted, the output of a form emitted in env, with the value it
  results in cast to each type in casts, innermost first. The cast goes around
  the argument of the return statement that emit-return built, inside any Code
  record, so only the casts differ from emitted. Output with no return
  statement at its top, such as recur's continue or a throw in return
  position, is left as it is."
  [casts emitted env]
  (let [wrap (fn [js] (reduce (fn [js t] (cast-expr t js)) js casts))]
    (cond
      (instance? Code emitted) (update emitted :js #(cast-value casts % env))
      (not (contains? #{:return :repl-return} (:context env))) (wrap emitted)
      (not= :return-statement (:type emitted)) emitted
      (= :repl-return (:context env)) (update-in emitted [:argument :elements 0] wrap)
      :else (update emitted :argument wrap))))

(defn replace-first*
  "Like clojure.string/replace-first with a string match, but treats
  the replacement as a literal string. Avoids the cljs gotcha where
  String.prototype.replace interprets `$` in the replacement."
  [s match replacement]
  (let [s (str s)
        match (str match)]
    (if-let [idx (str/index-of s match)]
      (str (subs s 0 idx) replacement (subs s (+ idx (count match))))
      s)))

(defmethod emit-special 'js* [_ env [_js* template & args :as expr]]
  (let [mexpr (meta expr)
        tag (:tag mexpr)
        transient (:transient mexpr)
        template (if (instance? Code template) (:js template) template)]
    (cond->
        (-> (if (and (empty? args) (ast/node? template))
              template
              (let [template (str template)
                    pieces (loop [from 0 acc []]
                             (if-let [i (str/index-of template "~{}" from)]
                               (recur (+ i 3) (conj acc (subs template from i)))
                               (conj acc (subs template from))))
                    emitted (mapv #(emit % (assoc env :context :expr)) args)
                    n (min (count emitted) (dec (count pieces)))]
                (apply ast/raw
                       (concat (interleave (take n pieces) (take n emitted))
                               [(str/join "~{}" (drop n pieces))]))))
            (emit-return (merge env (meta expr))))
      tag (tagged-expr tag transient))))

(defn expr-env [env]
  (assoc env :context :expr :top-level false))

;; Metadata that is not user data metadata: reader location keys and compiler
;; directives read directly during codegen (:tag, :async, :gen, :=>).
(def ^:private non-user-meta-keys #{:line :column :end-line :end-column :file :tag :async :gen :=>})

(defn user-meta
  "User-supplied reader metadata on a form (e.g. `^:foo`), excluding reader
  location keys, compiler directives and squint-internal (`:squint.*`) keys;
  nil when none."
  [form]
  (when-let [m (meta form)]
    (let [m (reduce dissoc m non-user-meta-keys)
          m (reduce-kv (fn [acc k v]
                         (if (and (keyword? k)
                                  (when-let [ns (namespace k)]
                                    (or (= "squint" ns)
                                        (str/starts-with? ns "squint."))))
                           acc
                           (assoc acc k v)))
                       {} m)]
      (not-empty m))))

(defn record-core-var!
  "Adds m to the :core-var-uses atom of env, if env has one.
  m is a munged core var name."
  [env m]
  (some-> (:core-var-uses env) (swap! conj m)))

(defn emit-with-meta
  "Wraps an emitted collection/fn value in a `with-meta` call when the source
  `form` carries user reader metadata; otherwise returns `value` unchanged."
  [value form env]
  (if-let [um (user-meta form)]
    (do (record-core-var! env "with_meta")
        (ast/raw (when-let [ca (:core-alias env)] (str ca "."))
                 "with_meta(" value ", " (emit um (expr-env (dissoc env :jsx))) ")"))
    value))

(defn yield-iife
  [s env]
  (if (:gen env)
    (ast/node {:type :yield-expression :argument s :delegate true})
    s))

(defn wrap-await
  [s _env]
  (ast/node {:type :await-expression :argument s}))

(defn wrap-implicit-iife
  [s env]
  (let [gen? (:gen env)]
    (cond-> (ast/node {:type :call-expression
                       :callee (ast/node {:type (if gen? :function-expression :arrow-function-expression)
                                         :params []
                                         :async (boolean (:async env))
                                         :generator (boolean gen?)
                                         :body (ast/node {:type :block-statement :body s})
                                         ::ast/iife true})
                       :arguments []})
      (:async env) (wrap-await env)
      true (yield-iife env))))

(defmethod emit-special 'throw [_ env [_ expr]]
  (cond-> (ast/raw "throw " (emit expr (expr-env env)))
    (= :expr (:context env)) (wrap-implicit-iife env)))

(def statement-separator ";\n")

(defn str-tail
  "Returns the last n characters of s."
  ^String [n js]
  (let [s (str js)]
    (if (< (count s) n)
      s
      (.substring s (- (count s) n)))))

(def ^:private expression-types
  #{:call-expression :new-expression :member-expression :conditional-expression
    :parenthesized-expression :await-expression :yield-expression
    :array-expression})

(defn statement [expr]
  (if (ast/structured? expr)
    (let [t (:type expr)]
      (cond (contains? expression-types t)
            (ast/node {:type :expression-statement :expression expr})
            (= :variable-declaration t) expr
            :else (ast/terminate expr)))
    (let [expr (str expr)]
      (when-not (str/blank? expr)
        (if (not (= statement-separator (str-tail (count statement-separator) expr)))
          (str expr statement-separator)
          expr)))))

(defn comma-list [coll]
  (apply ast/raw "(" (concat (interpose ", " coll) [")"])))

(defn munge* [expr]
  (let [munged (str (munge expr))
        keep #{"import" "await"}]
    (cond-> munged
      (and (str/ends-with? munged "$")
           (contains? keep (str expr)))
      (str/replace #"\$$" ""))))

(defmethod emit nil [_ env]
  (when-not (= :statement (:context env))
    (emit-return "null" env)))

#?(:clj (derive #?(:clj java.lang.Integer) ::number))
#?(:clj (derive #?(:clj java.lang.Long) ::number))
#?(:cljs (derive js/Number ::number))

(defn escape-html*
  "Compile-time HTML escaping for literal body and attribute values. Mirrors
  the runtime escapeHTML in src/squint/html.js."
  [text]
  (str/escape (str text)
              {\& "&amp;"
               \< "&lt;"
               \> "&gt;"
               \" "&quot;"
               \' "&apos;"}))

(defn escape-jsx [expr env]
  (let [html? (:html env)]
    (if (and (:jsx env) (or html?
                            (not (:jsx-runtime env))))
      (do
        (when html?
          (when-let [dyn (:has-dynamic-expr env)]
            (reset! dyn true)))
        (format "%s{%s}"
                (if html?
                  "$"
                  "")
                expr))
      expr)))

(defmethod emit ::number [expr env]
  (-> (if (and (zero? expr)
               #?(:clj (neg? (Double/compare expr 0))
                  :cljs (js/Object.is -0.0 expr)))
        "-0"
        (str expr))
      (emit-return env)
      (escape-jsx env)
      (tagged-expr 'number)))

(defmethod emit #?(:clj java.lang.String :cljs js/String) [^String expr env]
  (let [unsafe-html? (:unsafe-html env)]
    (cond-> (if (and (:jsx env)
                     (not (:jsx-attr env))
                     (or (:html env)
                         (not (:jsx-runtime env)))
                     (not unsafe-html?))
              (escape-html* expr)
              (emit-return (cond-> expr
                             (not (:skip-quotes env))
                             (pr-str)) env))
      (pos? (count expr)) (tagged-expr 'string))))

(defmethod emit #?(:clj java.lang.Boolean :cljs js/Boolean) [^String expr env]
  (-> (if (:jsx-attr env)
        (escape-jsx expr env)
        (str expr))
      (emit-return env)
      (tagged-expr 'boolean)))

;; same as cljs.compiler/emit-constant* for Pattern
#?(:clj (defmethod emit #?(:clj java.util.regex.Pattern) [expr env]
          (emit-return
           (if (= "" (str expr))
             "(new RegExp(\"\"))"
             (let [[_ flags pattern] (re-find #"^(?:\(\?([idmsux]*)\))?(.*)" (str expr))]
               (str \/ (.replaceAll (re-matcher #"/" pattern) "\\\\/") \/ flags)))
           env)))

(defmethod emit :default [expr env]
  ;; RegExp case moved here:
  ;; References to the global RegExp object prevents optimization of regular expressions.
  (emit-return (str expr) env))

(def prefix-unary-operators '#{!})

(def suffix-unary-operators '#{++ --})

(def infix-operators #{"+" "+=" "-" "-=" "/" "*" "%" "==" "===" "<" ">" "<=" ">=" "!="
                       "<<" ">>" "<<<" ">>>" "!==" "&" "|" "&&" "||" "instanceof"
                       "bit-or" "bit-and" "js-mod" "js-??"})

(def boolean-infix-operators
  #{"==" "===" "<" ">" "<=" ">=" "!=" "instanceof"})

(def numeric-infix-operators
  #{"+" "+=" "-" "-=" "/" "*" "%" "<<" ">>" "<<<" ">>>" "&" "|"
    "bit-or" "bit-and" "js-mod"})

(def chainable-infix-operators #{"+" "-" "*" "/" "&" "|" "&&" "||" "bit-or" "bit-and" "js-??"})

(defn infix-operator? [env expr]
  (contains? (or (:infix-operators env)
                 infix-operators)
             (name expr)))

(defn prefix-unary? [expr]
  (contains? prefix-unary-operators expr))

(defn suffix-unary? [expr]
  (contains? suffix-unary-operators expr))

(defn emit-args [env args]
  (let [env (assoc env :context :expr :top-level false)]
    (mapv #(emit % env) args)))

(defn emit-infix [_type enc-env [operator & args]]
  (let [env (assoc enc-env :context :expr :top-level false)
        acount (count args)
        op-name (name operator)
        bool? (contains? boolean-infix-operators op-name)
        numeric? (contains? numeric-infix-operators op-name)]
    (if (and (not (chainable-infix-operators op-name)) (> acount 2))
      (emit (list 'cljs.core/&&
                  (list operator (first args) (second args))
                  (list* operator (rest args)))
            enc-env)
      (->
       (cond (and (= 1 acount)
                  (contains? #{"<" ">" "<=" ">=" "==" "==="} op-name))
             "true"
             (and (= '+ operator)
                  (zero? acount))
             "0"
             (and (= '* operator)
                  (zero? acount))
             "1"
             (and (= '- operator)
                  (= 1 acount))
             (ast/raw "-(" (emit (first args) env) ")")
             (and (= '/ operator)
                  (= 1 acount))
             (ast/raw "1 / " (emit (first args) env))
             :else
             (-> (let [substitutions {'== "===" '!= "!=="
                                      '+ "+"
                                      'bit-or "|"
                                      'bit-and "&"
                                      'js-mod "%"
                                      'js-?? "??"}]
                   (ast/raw (interpose (str " " (or (substitutions operator)
                                                    operator) " ")
                                       (emit-args env args))))))
       wrap-parens
       (emit-return enc-env)
       (cond->
           bool? (tagged-expr 'boolean)
           numeric? (tagged-expr 'number))))))

(def core-vars (atom #{}))


(defn maybe-core-var [sym env]
  (let [m (munge sym)
        ns-state @(:ns-state env)
        ;; :excludes holds the raw symbols from (:refer-clojure :exclude ...)
        excluded (get-in ns-state [(:current ns-state) :excludes])]
    (when (and (contains? (:core-vars env) m)
               (not (contains? excluded sym)))
      (str
       (when-let [core-alias (:core-alias env)]
         (str core-alias "."))
       m))))

(defn- use-core-var!
  "Returns the JS reference to core var sym, or nil if sym is not a core var.
  Records the munged name of sym in the :core-var-uses atom of env."
  [sym env]
  (when-let [s (maybe-core-var sym env)]
    (record-core-var! env (str (munge sym)))
    s))

(defn resolves-to-core?
  "True when `sym` in this env really resolves to the squint core var: not
  locally shadowed, not a var or refer of the current ns, not excluded.
  Mirrors the precedence of symbol emission, which checks all of those
  before falling back to the core var."
  [env sym]
  (and (symbol? sym)
       (not (contains? (:var->ident env) sym))
       (let [ns-state @(:ns-state env)
             current-ns (get ns-state (:current ns-state))]
         (and (not (contains? current-ns sym))
              (not (contains? (:refers current-ns) sym))
              (some? (maybe-core-var sym env))))))

(defn munge-unicode
  "Replace chars host munge leaves intact but JS rejects in an identifier
  (emoji, accented and CJK letters) with a `_uXXXX_` hex token."
  [s]
  (str/replace s #"[^A-Za-z0-9_$]"
               (fn [m]
                 (str "_u"
                      #?(:clj (Integer/toHexString (int (.charAt ^String m 0)))
                         :cljs (.toString (.charCodeAt m 0) 16))
                      "_"))))

(defn alias-munge [s]
  (-> s str munge (str/replace #"\." "_DOT_") munge-unicode))

(defn dynamic-name?
  "True for an earmuffed name like *foo* - squint's convention for a dynamic
  var - and for the repl vars *e, *1, *2 and *3. Dynamic vars compile to a
  box {val ...}; references read .val and `binding` save/sets/restores it,
  which works across ESM modules (the box object is shared; the import
  binding is never reassigned)."
  [sym-or-name]
  (let [s (name sym-or-name)]
    (or (and (> (count s) 2)
             (str/starts-with? s "*")
             (str/ends-with? s "*"))
        (contains? #{"*e" "*1" "*2" "*3"} s))))

(defn resolve-import-map [import-maps lib]
  (get import-maps lib lib))

(defn resolve-macro-ns
  "Map a runtime namespace to its macro namespace (per target)."
  [alias target]
  (case target
    :squint (case alias
              (clojure.test cljs.test) 'squint.test
              alias)
    (case alias
      (clojure.test cljs.test) 'cherry.test
      alias)))

(defn core-macro-shadowed?
  "True when the unqualified call head must not resolve to a core macro
  in the current ns: a same-ns var shadows a macro (#886), and so does
  (:refer-clojure :exclude ...). A same-ns defmacro is no runtime var
  and must not shadow itself."
  [head env]
  (let [ns-state (some-> (:ns-state env) deref)
        current-ns (get ns-state (:current ns-state))]
    (boolean
     (or (and (contains? current-ns head)
              (not (:macro (get current-ns head))))
         (contains? (:excludes current-ns) head)))))

(defn lookup-macro
  "Resolve the macro fn for a namespaced or referred call head symbol, or nil.
  Consults the :macros in env (embed), the ns-state populated by the macro
  scan (macros, aliases, macro-aliases, ns-aliases, refers), the dialect's
  built-in macro namespaces, and finally the lazy SCI resolver registered by
  the scan for transitive macro deps."
  [head env built-in-macro-nss]
  (let [ns (namespace head)
        nm (name head)
        ns-state @(:ns-state env)
        current-ns (:current ns-state)
        nms (symbol nm)
        current-ns-state (get ns-state current-ns)]
    (or
     (if ns
       (let [nss (symbol ns)]
         (or
          ;; used by cherry embed:
          (some-> env :macros (get nss) (get nms))
          (let [macro-alias-ns (get-in current-ns-state [:macro-aliases nss])
                resolved-ns (or macro-alias-ns
                                (get-in current-ns-state [:aliases nss] nss))
                macro-ns (resolve-macro-ns resolved-ns (:target env))
                ;; :aliases values may be JS paths; :ns-aliases maps an
                ;; :as alias to its real ns, so macros required via
                ;; alias resolve to their macro namespace
                alias-ns (get-in current-ns-state [:ns-aliases nss])]
            (or (get-in ns-state [:macros macro-ns nms])
                (get-in ns-state [:macros resolved-ns nms])
                (get-in ns-state [:macros nss nms])
                (when alias-ns
                  (or (get-in ns-state [:macros alias-ns nms])
                      (get-in ns-state [:macros (resolve-macro-ns alias-ns (:target env)) nms])))
                ;; alias may resolve to JS path; find original ns
                ;; by matching libname against other aliases
                (when (string? resolved-ns)
                  (some (fn [[alias-sym alias-lib]]
                          (when (= (str alias-lib) resolved-ns)
                            (get-in ns-state [:macros alias-sym nms])))
                        (:aliases current-ns-state)))
                ;; Built-in fallback. Only consult if the user actually
                ;; required this ns - otherwise (cljs.test/foo) with no
                ;; require would silently work. Cheaper to first see if
                ;; there's even a built-in candidate.
                (when-let [m (or (get-in built-in-macro-nss [macro-ns nms])
                                 (get-in built-in-macro-nss [resolved-ns nms]))]
                  (when (or (contains? (:aliases current-ns-state) nss)
                            (contains? (:macro-aliases current-ns-state) nss)
                            (contains? (:aliases current-ns-state)
                                       (symbol (alias-munge (str nss)))))
                    m))))))
       (let [refers (:refers current-ns-state)]
         (when-let [macro-ns (get refers nms)]
           (or (some-> env :macros (get (symbol macro-ns)) (get nms))
               (get-in ns-state [:macros macro-ns nms])
               (let [resolved (resolve-macro-ns macro-ns (:target env))]
                 (or (get-in ns-state [:macros resolved nms])
                     (get-in built-in-macro-nss [macro-ns nms])
                     (get-in built-in-macro-nss [resolved nms])))))))
     ;; lazy resolve: ask SCI for transitive macro deps
     (when-let [resolve-macro (:resolve-macro ns-state)]
       (resolve-macro (or (some-> ns symbol) nms) nms)))))

(def ^:private builtin-test-macro-names
  '#{deftest is testing are async use-fixtures})

(defn builtin-refer-is-macro?
  "Returns true when a `:refer`'d symbol is known to be a compiler built-in
  macro and must not be emitted as a runtime import."
  [original-libname refer-sym]
  (and (symbol? original-libname)
       (contains? '#{cljs.test clojure.test cherry.test squint.test} original-libname)
       (contains? builtin-test-macro-names refer-sym)))

;; Namespaces that map to a squint/cherry library module (per target), instead
;; of a local source ns. Single source of truth for both resolve-ns and
;; library-ns?: their vars are exported by the module, so a repl `:as` alias
;; binds to the imported module object - not globalThis.<ns>, which only local,
;; repl-compiled nses self-register.
(def ^:private library-imports
  '{:squint {clojure.core "squint-cljs/core.js"
             cljs.core "squint-cljs/core.js"
             squint.string "squint-cljs/src/squint/string.js"
             clojure.string "squint-cljs/src/squint/string.js"
             squint.set "squint-cljs/src/squint/set.js"
             clojure.set "squint-cljs/src/squint/set.js"
             squint.math "squint-cljs/src/squint/math.js"
             clojure.math "squint-cljs/src/squint/math.js"
             cljs.math "squint-cljs/src/squint/math.js"
             squint.walk "squint-cljs/src/squint/walk.js"
             clojure.walk "squint-cljs/src/squint/walk.js"
             cljs.walk "squint-cljs/src/squint/walk.js"
             squint.test "squint-cljs/src/squint/test.js"
             cljs.test "squint-cljs/src/squint/test.js"
             clojure.test "squint-cljs/src/squint/test.js"
             squint.edn "squint-cljs/src/squint/edn.js"
             clojure.edn "squint-cljs/src/squint/edn.js"
             cljs.reader "squint-cljs/src/squint/edn.js"}
    :cherry {cljs.string "cherry-cljs/lib/clojure.string.js"
             clojure.string "cherry-cljs/lib/clojure.string.js"
             cljs.walk "cherry-cljs/lib/clojure.walk.js"
             clojure.walk "cherry-cljs/lib/clojure.walk.js"
             cljs.set "cherry-cljs/lib/clojure.set.js"
             clojure.set "cherry-cljs/lib/clojure.set.js"
             cljs.pprint "cherry-cljs/lib/cljs.pprint.js"
             clojure.pprint "cherry-cljs/lib/cljs.pprint.js"
             cljs.test "cherry-cljs/lib/clojure.test.js"
             clojure.test "cherry-cljs/lib/clojure.test.js"}})

(defn library-ns?
  "True when `alias` resolves to a library module (see `library-imports`) rather
  than a local source ns."
  [target alias]
  (contains? (get library-imports target) alias))

(defn implicit-core-ns?
  "True when `libname` is the dialect's own core ns. Its vars are already in
  scope, so a require of it emits no import and binds no alias."
  [libname]
  (contains? '#{squint.core cherry.core} libname))

(defn resolve-ns [env alias]
  (let [import-maps (:import-maps env)
        target (:target env)]
    (if-let [lib (get-in library-imports [target alias])]
      (resolve-import-map import-maps lib)
      (case target
        (:squint :cherry) (if (symbol? alias)
                            (if-let [resolve-ns (:resolve-ns env)]
                              (or (resolve-ns alias)
                                  alias)
                              alias)
                            (resolve-import-map import-maps alias))
        alias))))

(defn- emit-reference
  "Returns the JS that the symbol expr, outside a quote, refers to in env,
  before JSX escaping and emit-return."
  [expr env]
  (let [ns-state @(:ns-state env)
        current (:current ns-state)
        current-ns (get ns-state current)
        aliases (:aliases current-ns)
        ;; a dotted class ref like cljs.core.UUID resolves to the core
        ;; module member, like in CLJS
        expr (if (and (simple-symbol? expr)
                      (or (str/starts-with? (str expr) "cljs.core.")
                          (str/starts-with? (str expr) "clojure.core.")))
               (let [s (str expr)
                     suffix (if (str/starts-with? s "cljs.core.")
                              (subs s 10)
                              (subs s 13))]
                 (symbol "cljs.core" suffix))
               expr)
        ;; my.ns.P -> my.ns/P after aliases, locals and vars, like CLJS
        expr (or (when (and (simple-symbol? expr)
                            (not (contains? aliases expr)))
                   (let [s (str expr)
                         i (str/last-index-of s ".")]
                     (when (and i (pos? i) (< i (dec (count s))))
                       (let [prefix (subs s 0 i)
                             head (symbol (first (str/split s #"\." 2)))]
                         (when (and (not (contains? (:var->ident env) head))
                                    (not (contains? current-ns head))
                                    (not (get (:refers current-ns) head))
                                    (not (maybe-core-var head env))
                                    (or (= prefix (str current))
                                        (contains? aliases (symbol (alias-munge prefix)))))
                           (symbol prefix (subs s (inc i))))))))
                 expr)]
    (if (and (simple-symbol? expr)
             (not (contains? aliases expr))
             (str/includes? (str expr) "."))
      (let [[fname path] (str/split (str expr) #"\." 2)
            fname (symbol fname)]
        (str (emit fname (dissoc (expr-env env) :jsx)) "." (munge** path)))
      (let [orig-sym expr
            munged-name (fn [expr] (munge* (name expr)))
            expr (if-let [sym-ns (some-> (namespace expr) munge)]
                   (let [sn (symbol (name expr))
                         ns-sym (symbol sym-ns)]
                     (or (when (= (namespace expr) (str current))
                           (str (when (:repl env)
                                  (str "globalThis." (munge current) "."))
                                (get-in current-ns [:var-renames (munged-name sn)] (munged-name sn))))
                         (when (or (= "cljs.core" sym-ns)
                                   (= "clojure.core" sym-ns)
                                   ;; a core ns binds no module, so an alias of
                                   ;; one resolves to the core var too
                                   (implicit-core-ns? ns-sym)
                                   (implicit-core-ns?
                                    (get-in ns-state [current :ns-aliases ns-sym])))
                           (some-> (use-core-var! sn env) munge))
                         (when (= "js" sym-ns)
                           (munge** (name expr)))
                         (when-let [resolved-ns (get (:aliases env) ns-sym)]
                           (str (if (symbol? resolved-ns)
                                  (munge resolved-ns)
                                  sym-ns)
                                "."
                                (munged-name sn)))
                         (when-let [resolved-alias
                                   (or (when (contains? aliases ns-sym)
                                         sym-ns)
                                       ;; also check alias-munged form for dotted namespaces
                                       ;; e.g. my.macros/foo -> my_DOT_macros
                                       (let [am (alias-munge sym-ns)]
                                         (when (contains? aliases (symbol am))
                                           am)))]
                           ;; when a local binding or param shadows the alias
                           ;; (same name), the short alias would resolve to the
                           ;; local in JS; use the collision-proof full-ns alias
                           (let [ns-state @(:ns-state env)
                                 full-ns (when (or (contains? (:var->ident env) ns-sym)
                                                   (contains? (get-in ns-state [(:current ns-state) :refers])
                                                              ns-sym))
                                           (get-in ns-state [(:current ns-state) :ns-aliases ns-sym]))]
                             (str
                              (when (:repl env)
                                (str "globalThis." (munge current) "."))
                              (if full-ns (alias-munge (str full-ns)) (alias-munge resolved-alias)) "."
                              (if (contains? (get-in ns-state [(:current ns-state) :js-aliases]) ns-sym)
                                (munge** (name sn))
                                (munged-name sn)))))
                         (let [ns (namespace expr)
                               munged (munge ns)
                               nm (name expr)
                               ;; auto-import: if ns resolves to a file, generate import on the fly
                               auto-alias (alias-munge ns)
                               ;; library nss (e.g. clojure.test from test macros) win over :resolve-ns, like in the ns form
                               resolved (let [ns-sym (symbol ns)]
                                          (if (library-ns? (:target env) ns-sym)
                                            (resolve-ns env ns-sym)
                                            (when-let [rns (:resolve-ns env)]
                                              (rns ns-sym))))
                               _ (when (and resolved (not (contains? aliases (symbol auto-alias))))
                                   (when-let [imports (:imports env)]
                                     (swap! imports str
                                            (if (:repl env)
                                              (let [mns (munge current)]
                                                (str (statement (format "var %s = await import('%s')" auto-alias resolved))
                                                     ;; ensure the ns object exists before assigning onto it - the ns
                                                     ;; form also emits this guard, but our auto-import may land first.
                                                     (statement (format "globalThis.%s = globalThis.%s || {}" mns mns))
                                                     (statement (format "globalThis.%s.%s = %s" mns auto-alias auto-alias))))
                                              (statement (format "import * as %s from '%s'" auto-alias resolved)))))
                                   (swap! (:ns-state env)
                                          (fn [ns-state]
                                            (let [current (:current ns-state)]
                                              (update-in ns-state [current :aliases]
                                                         (fn [a] ((fnil assoc {}) a (symbol auto-alias) (str resolved))))))))]
                           (if (and resolved (not (and (:repl env) (= "Math" munged))))
                             (str (when (:repl env)
                                    (str "globalThis." (munge current) "."))
                                  auto-alias "." (munged-name (symbol nm)))
                             (if (and (:repl env) (not= "Math" munged))
                               (let [ns-state (some-> env :ns-state deref)]
                                 (if (get-in ns-state [(symbol ns) (symbol nm)])
                                   (str (munge ns) "." (munge nm))
                                   (str "globalThis." (munge current) "." munged "." (munge nm))))
                               (str munged "." (munge (name expr))))))))
                   (if-let [renamed (get (:var->ident env) expr)]
                     (let [tag (:tag (meta renamed))]
                       (cond-> (if (:squint.compiler/no-rename (meta renamed))
                                 (str renamed)
                                 (munge** (str renamed)))
                         tag (tagged-expr tag)))
                     (let [alias (get aliases expr)]
                       (or
                        (when (contains? current-ns expr)
                          (str (when (:repl env)
                                 (str "globalThis." (munge current) "."))
                               (get-in current-ns [:var-renames (munged-name expr)] (munged-name expr))))
                        (when-let [refer-ns (get (:refers current-ns) expr)]
                          (if (and (:repl env) (symbol? refer-ns)
                                   (not (library-ns? (:target env) refer-ns)))
                            ;; local ns: resolve through the provider's live
                            ;; cell so redefs / HMR hot swaps stay visible
                            (str "globalThis." (munge refer-ns) "."
                                 (munged-name (get-in current-ns [:refer-renames expr] expr)))
                            (str (when (:repl env)
                                   (str "globalThis." (munge current) "."))
                                 (munged-name expr))))
                        (some-> (use-core-var! expr env) munge)
                        (when alias
                          (str (when (:repl env)
                                 (str "globalThis." (munge current) "."))
                               (alias-munge expr)))
                        (let [m (munged-name expr)]
                          m)))))]
        ;; a reference to a dynamic var (earmuffed, not a local) reads the
        ;; box's .val. Cherry too: its npm lib exports accessor boxes that
        ;; proxy the real cljs.core vars.
        (cond-> expr
          (and (dynamic-name? orig-sym)
               (not (contains? (:var->ident env) orig-sym)))
          (str ".val"))))))

(defmethod emit #?(:clj clojure.lang.Symbol :cljs Symbol) [expr env]
  (if (:quote env)
    ;; squint has no symbol type; like keywords, quoted symbols compile to
    ;; strings of their full name. Syntax-quote resolution (current ns +
    ;; aliases) is done at read time (see read-forms), so the symbol arriving
    ;; here is already fully qualified; a plain-quoted symbol is left as-is.
    ;; Cherry has real symbols.
    (if (= :cherry (:target env))
      (emit-return (escape-jsx (emit (list 'cljs.core/symbol (str expr))
                                     (dissoc env :quote)) env)
                   env)
      (emit-return (escape-jsx (emit (str expr) (dissoc env :quote)) env)
                   env))
    (let [t (cast-type expr env)]
      (emit-return (escape-jsx (cond->> (emit-reference expr env) t (cast-expr t)) env) env))))

(defn save-pragma [env next-t]
  (let [p (:pragmas env)
        past (and p (:past @p))]
    (if (and (:top-level env)
             (re-find #"^(/\*|//|\"|\')" (ast/head 2 next-t)))
      (let [js (str next-t "\n")]
        (if (and p (not past)
                 ;; always leave jsdoc untouched
                 (not (str/starts-with? js "/*")))
          (do (swap! p update :js str js)
              nil)
          js))
      (let [js (if (= :statement (:context env))
                 (statement next-t)
                 next-t)]
        (if (or (not p) past) js
            (do
              (swap! p assoc :past true)
              js))))))

(defn emit-do [env exprs]
  (let [bl (butlast exprs)
        l (last exprs)
        ctx (:context env)
        statement-env (assoc env :context :statement)
        iife? (and (seq bl) (= :expr ctx))
        exprs (mapv #(save-pragma statement-env (emit % statement-env)) bl)
        lctx (if iife? :return ctx)
        res (emit l (assoc env :context lctx))
        tag (:tag res)
        transient (:transient res)
        res (cond-> res
              (= :return ctx) (statement))
        s (cond-> (apply ast/raw (conj exprs res))
            iife?
            (wrap-implicit-iife env))]
    (cond-> s
      tag (tagged-expr tag transient))))

(defmethod emit-special 'do [_type env [_ & exprs]]
  (emit-do env exprs))

(defn emit-let [enc-env bindings body loop?]
  (let [top-level? (:top-level enc-env)
        gensym (if (:top-level enc-env)
                 gensym
                 (:gensym enc-env))
        context (:context enc-env)
        env (assoc enc-env :context :expr)
        partitioned (partition 2 bindings)
        iife? (= :expr context)
        upper-var->ident (:var->ident enc-env)
        [bindings var->ident]
        (let [env (dissoc env :top-level)]
          (reduce (fn [[acc var->ident] [var-name rhs]]
                    (let [vm (meta var-name)
                          rename? (not (:squint.compiler/no-rename vm))
                          renamed (if rename? (munge (gensym var-name))
                                      (munge var-name))
                          lhs (str renamed)
                          rhs (emit rhs (assoc env :var->ident var->ident))
                          tag (:tag rhs)
                          t (when (:jsdoc env)
                              (jsdoc/tag->type (jsdoc/aliases env) (:type-params env) (jsdoc/binding-tag vm)))
                          expr (ast/node (cond-> {:type :variable-declaration
                                                  :kind (if (or loop? top-level?
                                                               (:mutable vm))
                                                         "let" "const")
                                                  :declarations [(ast/node {:type :variable-declarator
                                                                           :id lhs :init rhs})]}
                                           t (assoc ::ast/leading-comment (jsdoc/type-comment t))))
                          var->ident
                          (-> var->ident
                              (assoc var-name
                                     (cond-> renamed
                                       tag
                                       (vary-meta assoc :tag tag))))]
                      [(conj acc expr) var->ident]))
                  [[] upper-var->ident]
                  partitioned))
        enc-env (assoc enc-env :var->ident var->ident :top-level false)
        body (let [recur-targets (if loop? (map var->ident (map first partitioned))
                                     (:recur-targets enc-env))]
               (emit-do (-> (if iife?
                              (assoc enc-env :context :return)
                              enc-env)
                            (assoc :recur-targets recur-targets)) body))
        tag (:tag body)
        transient (:transient body)]
    (cond-> (ast/raw
             bindings
             (when loop?
               "while(true){\n")
             ;; TODO: move this to env arg?
             body
             (when loop?
               ;; TODO: not sure why I had to insert the ; here, but else
               ;; (loop [x 1] (+ 1 2 x)) breaks
               ";break;\n}\n"))
      iife?
      (wrap-implicit-iife env)
      iife?
      (emit-return enc-env)
      tag (tagged-expr tag transient))))

(defmethod emit-special 'let* [_type enc-env [_let bindings & body]]
  (emit-let enc-env bindings body false))

(defmethod emit-special 'loop* [_ env [_ bindings & body]]
  (emit-let env bindings body true))

(defmethod emit-special 'case* [_ env [_ v tests thens default]]
  (let [gensym (:gensym env)
        expr? (= :expr (:context env))
        gs (gensym "caseval__")
        eenv (expr-env env)
        ret (cond-> (ast/raw
                     (when expr?
                       (str "var " gs ";\n"))
                     "switch (" (emit v eenv) ") {"
                     (mapv (fn [test then]
                             (mapv (fn [test]
                                     (ast/raw "case " (emit test eenv) ":\n"
                                              (if expr?
                                                (str gs " = " then)
                                                (statement (emit then env)))
                                              "\nbreak;\n"))
                                   test))
                           tests thens)
                     (when default
                       (ast/raw "default:\n"
                                (if expr?
                                  (ast/raw gs " = " (emit default eenv))
                                  (emit default env))))
                     (when expr?
                       (str "return " gs ";"))
                     "}")
              expr? (wrap-implicit-iife env))]
    ret))

(defmethod emit-special 'recur [_ env [_ & exprs]]
  (let [gensym (:gensym env)
        bindings (:recur-targets env)
        ;; a method recur may pass the target object first: drop it, like CLJS
        exprs (if (and (:squint.compiler/method (meta bindings))
                       (= (count exprs) (inc (count bindings))))
                (rest exprs)
                exprs)
        temps (repeatedly (count exprs) gensym)
        eenv (expr-env env)]
    (when-let [cb (:recur-callback env)]
      (cb bindings))
    (ast/raw
     (mapv (fn [temp expr]
             (statement (ast/raw "let " temp " = " (emit expr eenv))))
           temps exprs)
     (str/join ""
               (map (fn [binding temp]
                      (statement (format "%s = %s"
                                         binding temp)))
                    bindings temps))
     "continue;\n")))

(defn no-top-level [env]
  (dissoc env :top-level))

(defn var-ident
  "The JS identifier a var is emitted as: its renamed form when it shadowed a
  require alias (see emit-special 'def), otherwise its munged name."
  [env name]
  (let [munged (str (munge* name))]
    (get-in @(:ns-state env) [(current-ns env) :var-renames munged] munged)))

(defn emit-var [[name ?doc ?expr :as expr] _skip-var? env]
  (let [expr (if (= 3 (count expr))
               ?expr ?doc)
        env* (no-top-level env)
        ident (var-ident env name)
        init (emit expr (expr-env env*))
        ;; a dynamic var (earmuffed) compiles to a mutable box {value ...} so
        ;; set!/binding can mutate it across ESM modules; references read .value.
        ;; Cherry boxes user dynvars the same way.
        init (if (dynamic-name? name)
               (ast/raw "({val: " init "})")
               init)
        ;; a defn's tag is the return type of its fn, not the var's type
        t (when (and (:jsdoc env) (not (:squint.internal.fn/def (meta expr))))
            (cond->> (jsdoc/tag->type (jsdoc/aliases env) (:type-params env) (jsdoc/binding-tag (meta name)))
              (dynamic-name? name) (jsdoc/box-type)))]
    (ast/raw
     (ast/node (cond-> {:type :variable-declaration
                        :kind "var"
                        :declarations [(ast/node {:type :variable-declarator :id ident :init init})]}
                 t (assoc ::ast/leading-comment (jsdoc/type-comment t))))
         (when (:repl env)
           (emit-return (str "globalThis."
                            (when (current-ns env)
                              (str (munge (current-ns env)) "."))
                            ident " = " ident
                            (when (= :statement (:context env)) ";\n"))
                        env)))))

;; Return tags for core functions with callable results in CLJS, and for core
;; predicates that return true or false.
(def ^:private fn-return-tags
  (merge
   '{set set, hash-set set, sorted-set set, disj set,
     hash-map object, array-map object, zipmap object,
     frequencies object, group-by object, select-keys object,
     vec array, vector array, mapv array, filterv array, subvec array,
     vector-of array,
     name string, subs string, str string}
   (zipmap '[NaN? any? array? associative? boolean boolean? char? coll? contains? counted?
             distinct? double? empty? even? every? false? float? fn? ident? ifn?
             inst? int? integer? keyword? keyword-identical? list? map? map-entry?
             nat-int? neg-int? not-any? not-every? number? object? odd? pos-int?
             qualified-ident? qualified-keyword? qualified-symbol? realized?
             record? reduced? regexp? reversible? satisfies? seq? seqable?
             sequential? set? simple-ident? simple-keyword? simple-symbol?
             sorted? string? symbol? true? uuid? var? vector?]
           (repeat 'boolean))))

;; The tag for an expr used as a def or binding init, or nil. A collection or
;; keyword literal, or a call to a tagged-return core fn, is provable.
(defn init-return-tag [init env]
  (cond (map? init) 'object
        (set? init) 'set
        (vector? init) 'array
        (keyword? init) 'string
        (and (seq? init) (resolves-to-core? env (first init)))
        (fn-return-tags (first init))))

(defmethod emit-special 'def [_type env [_const & more :as expr]]
  (let [name (first more)
        st @(:ns-state env)
        current (:current st)
        munged (str (munge* name))]
    ;; A def whose name shadows a :require alias or :refer would clash with that
    ;; import binding in JS (`import * as foo` / `import { foo }` + `var foo`).
    ;; Rename the var to G__<name> (a bare reference resolves to the var;
    ;; `<alias>/x` keeps using the alias) and record real->renamed so references
    ;; and the export follow. The G__ prefix is reserved by convention. The
    ;; name depends only on the var, so a form compiles the same in any file.
    ;; A macro emits no JS binding, so it never collides: renaming it would
    ;; poison bare references to a self-refer'd macro name.
    (when (and (not (:repl env))
               (not (:macro (meta name)))
               (or (contains? (get-in st [current :aliases]) (symbol munged))
                   (contains? (get-in st [current :refers]) name)))
      (let [renamed (str "G__" munged)]
        (swap! (:ns-state env) assoc-in [current :var-renames munged] renamed)))
    ;; a def inside a fn emits a function-scoped var: exporting it would
    ;; reference a binding that does not exist at module level
    (when-not (or (:private (meta name)) (:macro (meta name))
                  (:fn-scope env))
      (swap! (:ns-state env)
             (fn [st] (update-in st [(:current st) :vars] (fnil conj #{}) (munge* name)))))
    (swap! (:ns-state env) (fn [state]
                             (let [current (:current state)
                                   ;; a var bound to a collection or keyword is
                                   ;; callable as a function in CLJS: record the
                                   ;; tag so a later call (the-var k) emits get.
                                   ;; init is the last form, after an optional
                                   ;; docstring, matching emit-var
                                   init (if (= 3 (count more)) (nth more 2) (second more))
                                   coll-tag (init-return-tag init env)]
                               (assoc-in state [current name]
                                         (cond-> (select-keys (meta name)
                                                              [:arglists :doc :line :file :private :macro
                                                               :dev/before-load :dev/after-load])
                                           coll-tag (assoc :tag coll-tag))))))
    (if (:macro (meta name))
      ;; a macro is compile-time only; emit no runtime var (like CLJS)
      ""
      (let [skip-var? (:squint.compiler/skip-var (meta expr))]
        (emit-var more skip-var? env)))))

(defn emit-await [env more]
  (emit-return
   (wrap-await (emit more (expr-env env)) env)
   env))

(defmethod emit-special 'js/await [_ env [_await more]]
  (emit-await env more))

(defmethod emit-special 'js-await [_ env [_await more]]
  (emit-await env more))

(defmethod emit-special 'await [_ env [_await more]]
  (emit-await env more))

#_(defn wrap-iife [s env]
    (cond-> (format "(%sfunction () {\n %s\n})()" (if (:async env) "async " "") s)
      (:async env) (wrap-await)))

(defn unwrap [s]
  (str/replace (str s) #"^\(|\)$" ""))

(defn- register-core-ns-alias!
  "Registers `the-alias` as an alias of core ns `libname`, so alias-qualified
  core symbols strip to their bare name. Core vars are always in scope, so this
  emits no code and returns nil."
  [env the-alias libname]
  (when the-alias
    (swap! (:ns-state env)
           (fn [ns-state]
             (let [current (:current ns-state)]
               (update-in ns-state [current :ns-aliases]
                          (fn [m] ((fnil assoc {}) m the-alias libname)))))))
  nil)

(defn process-require-clause [env current-ns-name libspec]
  (let [libspec (if (symbol? libspec) [libspec] libspec)
        [libname & {:keys [rename refer as with as-alias]}] libspec]
  (if (implicit-core-ns? libname)
    (register-core-ns-alias! env (or as as-alias) libname)
    (let [env (expr-env env)
          original-libname libname
          libname (resolve-ns env libname)
          [libname suffix] (str/split (if (string? libname) libname (str libname)) #"\$" 2)
          default? (= "default" suffix) ;; we only support a default suffix for now anyway
          ;; under :jsdoc the alias of a JS module is a namespace of its types
          type-alias (when (and (:jsdoc env) (string? original-libname) (not default?))
                       as)
          as (when as (munge as))
          ;; an alias named like a referred var resolves via the full-ns import
          skip-alias-import? (and as (symbol? original-libname) (not (:repl env))
                                  (contains? (:refer-names env) (alias-munge as))
                                  (not= (alias-munge as) (alias-munge (str original-libname))))
          expr (str
                (when (and as default?)
                  (if (:repl env)
                    (statement (format "const %s = (await import('%s'%s)).%s"
                                       (alias-munge as)
                                       libname
                                       (if with
                                         (str ", " (emit {:with with} env))
                                         "")
                                       suffix))
                    (statement (format "import %s from '%s'%s" as libname
                                       (if with
                                         (str " with " (unwrap (emit with env)))
                                         "")))))
                ;; :as-alias only registers a compile-time alias (below); it must
                ;; not emit any runtime import.
                (when (and (not as) (not refer) (not as-alias))
                  (if (symbol? original-libname)
                    ;; symbol require without :as or :refer - generate namespace
                    ;; import. A bare [some.ns] aliases the ns to itself, so in
                    ;; the repl bind + register globalThis.<cur-ns>.<alias> (like
                    ;; an explicit :as) so its vars resolve.
                    (let [auto-alias (alias-munge (str original-libname))]
                      (if (:repl env)
                        (str
                          (if (library-ns? (:target env) original-libname)
                            (statement (format "var %s = await import('%s'%s)" auto-alias libname
                                               (if with (str ", " (emit {:with with} env)) "")))
                            (statement (format "await import('%s'%s); var %s = globalThis.%s" libname
                                               (if with (str ", " (emit {:with with} env)) "")
                                               auto-alias (munge original-libname))))
                          (statement (format "globalThis.%s.%s = %s"
                                             (munge current-ns-name) auto-alias auto-alias)))
                        (statement (format "import * as %s from '%s'%s" auto-alias libname
                                           (if with
                                             (str " with " (unwrap (emit with env)))
                                             "")))))
                    ;; string require without :as or :refer - side-effect import
                    (if (:repl env)
                      (statement (format "await import('%s'%s)" libname
                                         (if with
                                           (str ", " (emit {:with with} env))
                                           "")))
                      (statement (format "import '%s'%s" libname
                                         (if with
                                           (str " with " (unwrap (emit with env)))
                                           ""))))))
                (when (and as (not default?))
                  (str
                    (when-not skip-alias-import?
                     (statement (cond
                                 ;; local cljs ns in the REPL: run the module for
                                 ;; side effects (populates globalThis.<ns>) and
                                 ;; bind the alias to that live ns object, so
                                 ;; cross-ns refs deref the live cell and see
                                 ;; redefs / HMR updates. Library nses (e.g.
                                 ;; clojure.string) export their vars instead, so
                                 ;; bind to the module object.
                                 (and (:repl env) (symbol? original-libname)
                                      (not (library-ns? (:target env) original-libname)))
                                 (format "await import('%s'%s); var %s = globalThis.%s"
                                         libname
                                         (if with (str ", " (emit {:with with} env)) "")
                                         (alias-munge as)
                                         (munge original-libname))
                                 (:repl env)
                                 (format "var %s = await import('%s'%s)" (alias-munge as) libname
                                         (if with (str ", " (emit {:with with} env)) ""))
                                 :else
                                 (format "import * as %s from '%s'%s" (alias-munge as) libname
                                         (if with (str " with " (unwrap (emit with env))) "")))))
                    ;; also bind the full ns name (for macro-expansion / full-name refs)
                    (when (and (symbol? original-libname)
                               (not= (str as) (alias-munge (str original-libname))))
                      (let [auto-alias (alias-munge (str original-libname))]
                        (statement (cond
                                     ;; local ns: live globalThis cell
                                     (and (:repl env) (not (library-ns? (:target env) original-libname)))
                                     (format "var %s = globalThis.%s" auto-alias (munge original-libname))
                                     ;; library ns: reuse the module-bound alias
                                     (:repl env)
                                     (format "var %s = %s" auto-alias (alias-munge as))
                                     :else
                                     (format "import * as %s from '%s'%s" auto-alias libname
                                             (if with (str " with " (unwrap (emit with env))) ""))))))))
                (when refer
                  (swap! (:ns-state env)
                         (fn [ns-state]
                           (let [current (:current ns-state)]
                             (cond-> (update-in ns-state [current :refers]
                                                (fn [refers]
                                                  (merge refers (zipmap (map (fn [refer]
                                                                               (get rename refer refer)) refer)
                                                                        (repeat (if (symbol? original-libname)
                                                                                  original-libname libname))))))
                               ;; renamed refer -> original name in the provider
                               ;; ns, so a reference can resolve to the
                               ;; provider's var
                               (seq rename)
                               (update-in [current :refer-renames]
                                          (fnil merge {}) (zipmap (vals rename) (keys rename)))))))
                  (let [macro-names (get-in @(:ns-state env) [:macros original-libname])
                        runtime-refer (remove #(or (builtin-refer-is-macro? original-libname %)
                                                   (contains? macro-names %))
                                              refer)]
                    (str
                      (when (seq runtime-refer)
                        (let [referred+renamed (str/join ", "
                                                         (map (fn [refer]
                                                                (str (munge refer)
                                                                     (when-let [renamed (get rename refer)]
                                                                       (str " as " (munge renamed)))))
                                                              runtime-refer))]
                          (if (:repl env)
                            ;; a local cljs ns emits no refer bindings: references
                            ;; resolve through the provider's live globalThis cell
                            ;; (see the symbol emitter) and the :as / auto-alias
                            ;; import below loads the module
                            (when (or (not (symbol? original-libname))
                                      (library-ns? (:target env) original-libname))
                              (str (statement (format "var { %s } = (await import('%s'%s))%s" (str/replace referred+renamed " as " ": ") libname
                                                      (if with
                                                        (str ", " (emit {:with with} env))
                                                        "")
                                                      (if suffix
                                                        (str "." suffix)
                                                        "")))
                                   (str/join (map (fn [sym]
                                                    (let [sym (munge sym)]
                                                      (statement (str "globalThis." (munge current-ns-name) "." sym " = " sym))))
                                                  (map (fn [refer]
                                                         (get rename refer refer))
                                                       runtime-refer)))))

                            (if default?
                              (let [libname* ((:gensym env) "default")]
                                (str (statement (format "import %s from '%s'%s" libname* libname (if with
                                                                                                   (str " with " (unwrap (emit with env)))
                                                                                                   "")))
                                     (statement (format "const { %s } = %s" referred+renamed libname*))))
                              (statement (format "import { %s } from '%s'%s" referred+renamed libname (if with
                                                                                                        (str " with " (unwrap (emit with env)))
                                                                                                        "")))))))
                      ;; for symbol requires with :refer but no :as, also generate namespace import
                      ;; so qualified refs from macro expansions resolve
                      (when (and (not as) (symbol? original-libname))
                        (let [auto-alias (alias-munge (str original-libname))]
                          (if (:repl env)
                            (if (library-ns? (:target env) original-libname)
                              (statement (format "var %s = await import('%s'%s)" auto-alias libname
                                                 (if with
                                                   (str ", " (emit {:with with} env))
                                                   "")))
                              ;; local cljs ns: bind the live globalThis cell
                              (str (statement (format "await import('%s'%s)" libname
                                                      (if with (str ", " (emit {:with with} env)) "")))
                                   (statement (format "var %s = globalThis.%s" auto-alias (munge original-libname)))))
                            (statement (format "import * as %s from '%s'%s" auto-alias libname
                                               (if with
                                                 (str " with " (unwrap (emit with env)))
                                                 ""))))))))))]
      (when (or as as-alias (symbol? original-libname))
        (swap! (:ns-state env)
               (fn [ns-state]
                 (let [current (:current ns-state)
                       the-alias (or as as-alias)]
                   (cond-> ns-state
                     the-alias
                     (update-in [current :aliases] (fn [aliases]
                                                     ((fnil assoc {}) aliases the-alias libname)))
                     the-alias
                     (update-in [current :js-aliases] (if (symbol? original-libname)
                                                        (fnil disj #{})
                                                        (fnil conj #{}))
                                the-alias)
                     type-alias
                     (update-in [current :jsdoc-aliases] (fnil assoc {})
                                type-alias (alias-munge (munge type-alias)))
                     (symbol? original-libname)
                     (update-in [current :aliases] (fn [aliases]
                                                     ((fnil assoc {}) aliases
                                                      (symbol (alias-munge (str original-libname))) libname)))
                     ;; clean alias -> original namespace symbol (the :aliases
                     ;; value is a JS path); used to resolve macros required via
                     ;; an :as alias to their macro namespace
                     (and the-alias (symbol? original-libname))
                     (update-in [current :ns-aliases] (fn [m]
                                                        ((fnil assoc {}) m the-alias original-libname))))))))
      (when-not (:elide-imports env)
        expr)
      #_nil))))

(defn- register-global-alias! [env as]
  ;; A global alias resolves to a same-named local const (bound below), so
  ;; Alias/member emits Alias.member - the alias value equals its munged key.
  (swap! (:ns-state env)
         (fn [ns-state]
           (let [current (:current ns-state)]
             (-> ns-state
                 (update-in [current :aliases] (fnil assoc {}) as (alias-munge (str as)))
                 (update-in [current :js-aliases] (fnil conj #{}) as))))))

(defn process-require-types-clause
  "Processes a libspec of :require-types, a JavaScript module and the alias
  that a tag names its types with. It checks the libspec, emits a JSDoc @import
  of the module's types and imports nothing at runtime."
  [env libspec]
  (let [[libname & {:keys [as]}] (when (sequential? libspec) libspec)]
    (when-not (and (string? libname) (symbol? as))
      (throw (ex-info (str ":require-types takes a JavaScript module and an alias, e.g. [\"./types.js\" :as t], not "
                           (pr-str libspec))
                      {:libspec libspec})))
    (let [type-ns (alias-munge (munge as))]
      (when-not (:elide-imports env)
        (some-> (:imports env)
                (swap! str (format "/** @import * as %s from '%s' */\n"
                                   type-ns (resolve-ns env libname)))))
      (swap! (:ns-state env)
             (fn [ns-state]
               (update-in ns-state [(:current ns-state) :jsdoc-aliases] (fnil assoc {})
                          as type-ns))))))

(defn process-require-global-clause [env libspec]
  ;; :require-global [maplibregl.Map :as Map] binds a global (loaded via a script
  ;; tag) to a local const - no import. :refer/:rename pull members off it. A bare
  ;; [maplibregl.Map] needs nothing: dotted globals already resolve directly.
  (let [libspec (if (symbol? libspec) [libspec] libspec)
        [libname & {:keys [as refer rename]}] libspec
        path (str libname)]
    (str
     (when as
       (register-global-alias! env as)
       (statement (format "const %s = globalThis.%s" (alias-munge (str as)) path)))
     (when refer
       (str/join ""
                 (map (fn [r]
                        (let [local (get rename r r)]
                          (statement (format "const %s = globalThis.%s.%s"
                                             (munge local) path (munge r)))))
                      refer))))))

(defn process-refer-global-clause [_env exprs]
  ;; :refer-global :only [Date] :rename {Date my-date} makes globals reachable
  ;; without a js/ prefix. A non-renamed name is already a bare global, so only a
  ;; :rename needs a binding: const my_date = globalThis.Date.
  (let [{:keys [only rename]} (apply hash-map exprs)]
    (str/join ""
              (keep (fn [sym]
                      (when-let [local (get rename sym)]
                        (statement (format "const %s = globalThis.%s"
                                           (munge local) (munge sym)))))
                    only))))

(defn ensure-global [mname]
  (let [split-name (str/split (str mname) #"\.")]
    (-> (reduce (fn [{:keys [js nk]} k]
                  (let [nk (str (when nk
                                  (str nk ".")) k)]
                    {:js (str js "globalThis." nk " = globalThis." nk " || {};\n")
                     :nk nk}))
                {}
                split-name)
        :js)))

(defn- libspec-repl-aliases
  "Munged aliases a repl require of `libspec` binds as vars in the emitted
  code: the :as alias and, for symbol libnames, the full-name auto-alias.
  :as-alias binds no runtime var, and neither does a core ns."
  [libspec]
  (if (or (symbol? libspec) (string? libspec))
    (if (and (symbol? libspec) (not (implicit-core-ns? libspec)))
      [(alias-munge (str libspec))]
      [])
    (let [[libname & {:keys [as]}] libspec]
      (if (implicit-core-ns? libname)
        []
        (cond-> []
          as (conj (alias-munge (str as)))
          (symbol? libname) (conj (alias-munge (str libname))))))))

(defn- libspec-global-alias
  "The alias a :require-global of `libspec` binds as a const, when any."
  [libspec]
  (let [libspec (if (symbol? libspec) [libspec] libspec)
        [_libname & {:keys [as]}] libspec]
    (when as [(alias-munge (str as))])))

(defn- repl-alias-registrations
  "globalThis.<ns>.<alias> = <alias> lines for aliases bound by this form.
  Only this form's clauses: aliases from earlier repl evals are vars in
  earlier evals' scopes and no longer resolve."
  [ns-obj aliases]
  (str/join (map (fn [a] (str ns-obj "." a " = " a ";\n"))
                 (distinct aliases))))

(defn- referred-names
  "Returns the munged names the :refer and :rename options of ns-form bind."
  [ns-form]
  (into #{}
        (mapcat (fn [{:keys [refer rename]}]
                  (when (sequential? refer)
                    (map #(str (munge (get rename % %))) refer))))
        (:requires (e/parse-ns-form ns-form))))

(defmethod emit-special 'ns [_type env [_ns name & clauses]]
  (let [mname (munge name)
        ensure-obj (ensure-global mname)
        ns-obj (str "globalThis." mname)
        env (assoc env :refer-names (referred-names (list* 'ns name clauses)))]
    (swap! (:ns-state env) assoc :current name)
    (str
     (when (:repl env)
       ensure-obj)
     (reduce (fn [acc [k & exprs]]
               (cond
                 (= :require k)
                 (str acc (str/join "" (map #(process-require-clause env name %) exprs)))
                 (= :require-global k)
                 (str acc (str/join "" (map #(process-require-global-clause env %) exprs)))
                 (and (:jsdoc env) (= :require-types k))
                 (do (run! #(process-require-types-clause env %) exprs)
                     acc)
                 (= :refer-global k)
                 (str acc (process-refer-global-clause env exprs))
                 (= :refer-clojure k)
                 (let [{:keys [exclude]} exprs]
                   (swap! (:ns-state env)
                          (fn [ns-state]
                            (update-in ns-state [(:current ns-state) :excludes]
                                       (fnil into #{}) exclude)))
                   acc)
                 :else acc))
             ""
             clauses)
     (when (:repl env)
       (repl-alias-registrations
        ns-obj
        (mapcat (fn [[k & exprs]]
                  (cond
                    (= :require k) (mapcat libspec-repl-aliases exprs)
                    (= :require-global k) (mapcat libspec-global-alias exprs)
                    :else nil))
                clauses))))))

(defmethod emit-special 'require [_ env [_ & clauses]]
  (let [clauses (map second clauses)]
    (str (str/join "" (map #(process-require-clause env (current-ns env) %) clauses))
         (when (:repl env)
           (let [mname (munge (current-ns env))
                 ensure-obj (ensure-global mname)
                 ns-obj (str "globalThis." mname)]
             (str
              ensure-obj
              (repl-alias-registrations ns-obj (mapcat libspec-repl-aliases clauses))))))))

(defmethod emit-special 'str [_type env [_str & args]]
  (apply clojure.core/str (interpose " + " (emit-args env args))))

(defn emit-method [env obj method args]
  (let [eenv (expr-env env)
        method (munge** method)]
    (emit-return (ast/node {:type :call-expression
                            :callee (ast/node {:type :member-expression
                                              :object (cond-> (emit obj eenv)
                                                       (number? obj) wrap-parens)
                                              :property method})
                            :arguments (vec (emit-args env args))})
                 env)))

(defmethod emit-special '. [_type env [_period obj method & args]]
  (let [[method args] (if (seq? method)
                        [(first method) (rest method)]
                        [method args])
        method-str (str method)]
    (if (str/starts-with? method-str "-")
      (emit (list 'js* (str (if (number? obj)
                              "(~{})."
                              "~{}.")
                            (symbol (munge** (subs method-str 1)))) obj) env)
      (emit-method env obj (symbol method-str) args))))

(defn emit-aget [env var idxs]
  (emit-return (apply str
                      (emit var (expr-env env))
                      (interleave (repeat "[") (emit-args env idxs) (repeat "]")))
               env))

(defmethod emit-special 'aget [_type env [_aget var & idxs]]
  (emit-aget env var idxs))

(defn emit-aset [env var idxs]
  (let [v (last idxs)
        idxs (butlast idxs)
        last-idx (last idxs)
        idxs (butlast idxs)]
    (emit (list 'clojure.core/unchecked-set
                (list* 'clojure.core/aget var idxs)
                last-idx
                v) env)))

(defmethod emit-special 'aset [_type env [_aset var & idxs]]
  (emit-aset env var idxs))

;; TODO: this should not be reachable in user space
(defmethod emit-special 'return [_type env [_return _expr]]
  (statement (str "return " (emit (assoc env :context :expr) env))))

#_(defmethod emit-special 'delete [type [return expr]]
    (str "delete " (emit expr)))

(defmethod emit-special 'set! [_type env [_set! target val alt :as expr]]
  (let [[target val]
        (if (= 4 (count expr))
          [`(. ~target ~val) alt]
          [target val])
        eenv (expr-env env)]
    (emit-return (cond-> (ast/raw (emit target eenv) " = " (emit val eenv))
                   (= :expr (:context env)) wrap-parens)
                 env)))

(defmethod emit-special 'squint.impl/hoist* [_ env [_ local body]]
  ;; runs body once, on first use, in a module-level init fn without the enclosing locals
  (let [init-body (emit body (assoc env :var->ident {} :context :statement :top-level false))
        ret (ast/raw init-body "\nreturn " (munge local) ";\n")]
    (if-let [hoisted (:hoisted env)]
      (let [idx (count @hoisted)
            id (if (:repl env)
                 (str (gensym "squint$hoist$"))
                 (str "squint$hoist$" idx))]
        (swap! hoisted conj (ast/raw "var " id ";\nfunction " id "_init() {\n" ret "}\n"))
        (emit-return (str "(" id " ??= " id "_init())") env))
      (emit-return (ast/raw "((() => {\n" ret "})())") env))))

(defmethod emit-special 'new [_type env [_new class & args]]
  (emit-return (wrap-parens (ast/node {:type :new-expression
                                       :callee (cond-> (emit class (expr-env env))
                                                 (not (symbol? class)) wrap-parens)
                                       :arguments (vec (emit-args env args))}))
               env))

(defmethod emit-special 'dec [_type env [_ var]]
  (-> (emit-return (str "(" (emit var (assoc env :context :expr)) " - " 1 ")") env)
      (tagged-expr 'number)))

(defmethod emit-special 'inc [_type env [_ var]]
  (-> (emit-return (str "(" (emit var (assoc env :context :expr)) " + " 1 ")") env)
      (tagged-expr 'number)))

(defmethod emit-special 'while [_type env [_while test & body]]
  (ast/raw "while (" (emit test (expr-env env)) ") { \n"
           (emit-do (assoc env :context :statement) body)
           "\n}"))

(defn map-params [m]
  (let [ks (:keys m)]
    (zipmap ks (map munge ks))))

(defn gen-param [param gensym]
  (let [m (select-keys (meta param) [:tag :squint.compiler/jsdoc-tag])]
    (cond-> (munge (gensym param))
      (seq m) (with-meta m))))

(defn ->sig [env sig]
  (let [gensym (:gensym env)]
    (reduce (fn [[env sig seen] param]
              (if (map? param)
                (let [params (map-params param)]
                  [(update env :var->ident (fn [m]
                                             (-> m
                                                 (merge params))))
                   (conj sig param)
                   (into seen params)])
                (if (contains? seen param)
                  (let [new-param (gen-param param gensym)
                        env (update env :var->ident (fn [m]
                                                      (->
                                                       m
                                                       (assoc param new-param))))
                        sig (conj sig new-param)
                        seen (conj seen param)]
                    [env sig seen])
                  (let [new-param (gen-param param identity)]
                    [(update env :var->ident (fn [m]
                                               (-> m
                                                   (assoc param new-param))))
                     (conj sig new-param)
                     (conj seen param)]))))
            [env [] #{}]
            sig)))

(defn destructured-map [_env x]
  (let [keys (:keys x)]
    (str "{" (str/join "," (map munge keys)) "}")))

(defn emit-param
  "Emits the fn param x, a symbol or a destructuring map, with its JSDoc type
  under :jsdoc."
  [env x]
  (let [t (when (:jsdoc env)
            (jsdoc/tag->type (jsdoc/aliases env) (:type-params env) (jsdoc/binding-tag (meta x))))
        x (if (map? x)
            (destructured-map env x)
            x)]
    (cond->> x
      t (str (jsdoc/type-comment t)))))

(defn emit-function [env _name sig body]
  ;; (assert (or (symbol? name) (nil? name)))
  (assert (vector? sig))
  (let [env (assoc env :fn-scope true)
        arrow? (:arrow env)
        single-expr-arrow? (and arrow? (= 1 (count body)))
        method? (:squint.compiler/method (meta sig))
        [env sig] (->sig env sig)
        recur-targets (if method?
                        (with-meta (subvec sig 1) {:squint.compiler/method true})
                        sig)
        env (assoc env :recur-targets recur-targets)
        recur? (volatile! nil)
            env (assoc env :recur-callback
                       (fn [coll]
                         (when (identical? recur-targets coll)
                           (vreset! recur? true))))
            body (if single-expr-arrow?
                   (emit (first body) (assoc env :context :expr))
                   (emit-do (assoc env :context :return)
                            body))
            body (if @recur?
                   (ast/raw "while(true){\n" body "\nbreak;}")
                   body)]
        (ast/node {:type (if arrow? :arrow-function-expression :function-expression)
                   :params (mapv #(emit-param env %) sig)
                   :async (boolean (:async env))
                   :generator (boolean (:gen env))
                   :expression (boolean single-expr-arrow?)
                   :body (if single-expr-arrow?
                          body
                          (ast/node {:type :block-statement :body body}))})))

(defn fn-jsdoc
  "Returns the comment before a fn with name, signature, type parameters
  template and fn* metadata opts. A tag on the name declares the return type,
  and a tag on the signature overrides it for that arity. A defn passes the
  tag of its name in opts."
  [env name signature template opts]
  (jsdoc/fn-comment
   {:this (:squint.compiler/jsdoc-this opts)
    :template template
    :returns (jsdoc/tag->type (jsdoc/aliases env) (:type-params env)
                              (jsdoc/return-tag signature
                                                (or (:tag (meta name))
                                                    (when (:squint.internal.fn/def opts)
                                                      (:tag opts)))))}))

(defn emit-function* [env expr opts]
  (let [name (when (symbol? (first expr)) (first expr))
        expr (if name (rest expr) expr)
        expr (if (seq? (first expr))
               ;; TODO: multi-arity:
               (first expr)
               expr)
        signature (first expr)
        arrow? (or (:arrow env) (:=> (meta signature)))
        ;; a defn, and the impls of a multi-arity or variadic fn, carry the :template in opts
        template (or (:template (meta name)) (:squint.internal.fn/template opts))
        this-as? (volatile! false)
        env (-> env
                (assoc :arrow arrow?)
                (jsdoc/add-type-params template)
                ;; a this-as in an arrow fn binds the this of the fn around it
                (cond-> (and (:jsdoc env) (not arrow?)) (assoc :this-as-callback #(vreset! this-as? true))))
        omit? (and (= :statement (:context env))
                   (nil? name))]
    (when-not omit?
      (if (some #(= '& %) signature)
        ;; this still needs macro-expansion, see issue #599
        (let [new-f (with-meta
                      (cons 'fn expr)
                      (meta expr))]
          (emit new-f env))
        (-> (if name
              (let [body (rest expr)
                    ;; the fn name is a local in its body
                    env (update env :var->ident assoc name
                                (with-meta (symbol (str (munge name))) {:squint.compiler/no-rename true}))]
                (assoc (emit-function env name signature body)
                       :id (munge name)))
              (let [body (rest expr)]
                (emit-function env nil signature body)))
            (cond-> (:jsdoc env)
              (assoc ::ast/leading-comment (fn-jsdoc env name signature template
                                                    (cond-> opts @this-as? (assoc :squint.compiler/jsdoc-this "any")))))
            (cond-> (and
                     (not (:squint.internal.fn/def opts))
                     (= :expr (:context env))) (wrap-parens))
            (emit-return env))))))

(defmethod emit-special 'fn* [_type env [_fn & sigs :as expr]]
  (let [m (meta expr)
        async? (:async m)
        gen? (:gen m)
        env (assoc env :gen gen?)
        arrow? (:=> m)
        env (assoc env :arrow arrow?)]
    (emit-function* (assoc env :async async?) sigs (meta expr))))

(defmethod emit-special 'try [_type env [_try & body :as expression]]
  (let [gensym (:gensym env)
        try-body (remove #(contains? #{'catch 'finally} (and (seq? %)
                                                             (first %)))
                         body)
        catch-clause (filter #(= 'catch (and (seq? %)
                                             (first %)))
                             body)
        finally-clause (filter #(= 'finally (and (seq? %)
                                                 (first %)))
                               body)
        non-statement? (not= :statement (:context env))
        ;; in :return context the try already sits in statement position of the
        ;; enclosing function, so returning from its branches directly is
        ;; enough. Wrapping it in an iife there would cut off a recur inside
        ;; from its loop: continue cannot cross a function boundary.
        iife? (contains? #{:expr :repl-return} (:context env))
        outer-env env
        env (if non-statement?
              (assoc env :context :return)
              env)]
    (cond
      (and (empty? catch-clause)
           (empty? finally-clause))
      (throw (new Exception (str "Must supply a catch or finally clause (or both) in a try statement! " expression)))

      (> (count catch-clause) 1)
      (throw (new Exception (str "Multiple catch clauses in a try statement are not currently supported! " expression)))

      (> (count finally-clause) 1)
      (throw (new Exception (str "Cannot supply more than one finally clause in a try statement! " expression)))

      :else
      (cond-> (ast/raw "try{\n"
                   (emit-do env try-body)
                   "}\n"
                   (when-let [[_ _exception binding & catch-body] (first catch-clause)]
                     (let [env (update env :var->ident (fn [m]
                                                         (-> m
                                                             (assoc binding (gensym (munge binding))))))]
                       (ast/raw "catch(" (emit (jsdoc/untag binding) (expr-env env)) "){\n"
                            (emit-do env catch-body)
                            "}\n")))
                   (when-let [[_ & finally-body] (first finally-clause)]
                     (ast/raw "finally{\n"
                          (emit-do (assoc env :context :statement) finally-body)
                          "}\n")))
        iife?
        (-> (wrap-implicit-iife env)
            (emit-return outer-env))))))

(defmethod emit-special 'funcall [_type env [fname & args :as expr]]
  (let [ns (when (symbol? fname) (namespace fname))
        ;; CLJS calls collections as functions: (#{1 2} 1), ({:a 1} :a),
        ;; ([:a :b] 0). Squint reps those as Set / plain object / array which
        ;; are not callable. When the callee is provably a collection, emit get
        ;; instead. Unknown callees keep a direct call. A callee is provable
        ;; when it is bound to a collection literal or to a collection-returning
        ;; core fn, tracked as a tag on the local binding or current-ns var.
        ;; only a bare symbol callee can be a tagged collection, keyword or
        ;; tagged-return core fn; skip the ns-state deref for anything else
        sym? (and (symbol? fname) (not ns))
        st (when sym? (some-> (:ns-state env) deref))
        current (:current st)
        argc (count args)
        callee-tag (when (and sym? (#{1 2} argc) (not= :cherry (:target env)))
                     (or (:tag (meta (get (:var->ident env) fname)))
                         (get-in st [current fname :tag])))
        ;; a collection callee calls as (get coll k); a keyword callee, repped
        ;; as a string, calls as (get coll k) with coll and key swapped
        coll? (#{'object 'set 'array 'coll} callee-tag)
        kw? (= 'string callee-tag)
        ;; tag the result of a tagged-return core fn so a binding of it carries
        ;; the tag onward
        ret-tag (when (and sym? (resolves-to-core? env fname))
                  (fn-return-tags fname))]
   (if (or coll? kw?)
    (emit (if coll?
            (list* 'clojure.core/get fname args)
            (list* 'clojure.core/get (first args) fname (rest args)))
          env)
   (let [fname (if ns (symbol (munge ns) (name fname))
                  fname)
        cherry? (= :cherry (:target env))
        cherry+interop? (and
                         cherry?
                         (= "js" ns))
        tag (or (:tag (meta expr)) ret-tag)
        transient (:transient (meta expr))]
    (cond-> (emit-return (if-not cherry?
                           (ast/node {:type :call-expression
                                      :callee (emit fname (expr-env env))
                                      :arguments (vec (emit-args env args))})
                         (ast/raw
                         (emit fname (expr-env env))
                         ;; this is needed when calling keywords, symbols, etc. We could
                         ;; optimize this later by inferring that we're not directly
                         ;; calling a `function`.
                         (when (and cherry? (not cherry+interop?)) ".call")
                         (comma-list (emit-args env
                                                (if cherry?
                                                  (if (not cherry+interop?)
                                                    (cons
                                                     (if (= "super" (first (str/split (str fname) #"\.")))
                                                       'self__ nil) args)
                                                    args)
                                                  args)))))
                         env)
      tag (tagged-expr tag transient))))))

(defmethod emit-special 'letfn* [_ env [_ form & body]]
  (let [gensym (:gensym env)
        bindings (take-nth 2 form)
        fns (take-nth 2 (rest form))
        binding-map (zipmap bindings (map gensym bindings))
        env (update env :var->ident (fn [m]
                                      (-> m
                                          (merge binding-map))))
        bindings (map #(vary-meta (get binding-map %) assoc :squint.compiler/no-rename true) bindings)
        form (interleave bindings fns)
        let `(let* ~(vec form) ~@body)]
    (emit let env)))

(defmethod emit-special 'zero? [_ env [_ num]]
  (tagged-expr (-> (format "(%s === 0)" (emit num (assoc env :context :expr)))
                   (emit-return env))
               'boolean))

(defmethod emit-special 'neg? [_ env [_ num]]
  (tagged-expr (-> (format "(%s < 0)" (emit num (assoc env :context :expr)))
                   (emit-return env))
               'boolean))

(defmethod emit-special 'pos? [_ env [_ num]]
  (tagged-expr (-> (format "(%s > 0)" (emit num (assoc env :context :expr)))
                   (emit-return env))
               'boolean))

(defmethod emit-special 'nil? [_ env [_ obj]]
  (tagged-expr (-> (format "(%s == null)" (emit obj (assoc env :context :expr)))
                   (emit-return env))
               'boolean))

(defmethod emit-special 'js-in [_ env [_ key obj]]
  (tagged-expr (emit (list 'js* "(~{} in ~{})" key obj) env)
               'boolean))

(defmethod emit-special 'js-yield [_ env [_ key obj]]
  (emit (list 'js* "(yield ~{})" key obj) env))

(defmethod emit-special 'js-yield* [_ env [_ key obj]]
  (emit (list 'js* "(yield* ~{})" key obj) env))

(defmethod emit #?(:clj clojure.lang.MapEntry :cljs MapEntry) [expr env]
  ;; RegExp case moved here:
  ;; References to the global RegExp object prevents optimization of regular expressions.
  (emit (vec expr) env))

(def special-forms '#{zero? pos? neg? js-delete nil? js-in js-yield
                      js-yield*})

(derive #?(:clj clojure.lang.Cons :cljs Cons) ::list)
(derive #?(:clj clojure.lang.IPersistentList :cljs IList) ::list)
(derive #?(:clj clojure.lang.LazySeq :cljs LazySeq) ::list)
#?(:cljs (derive List ::list))
(derive #?(:bb (class (list))
           :clj clojure.lang.PersistentList$EmptyList
           :cljs EmptyList) ::empty-list)

(defmethod emit ::list [expr env]
  ((-> env :emit ::list) expr env))

(defmethod emit ::empty-list [_expr env]
  (emit '(clojure.core/list) (dissoc env :quote)))

#?(:cljs (derive PersistentVector ::vector))

(defmethod emit #?(:clj clojure.lang.IPersistentVector
                   :cljs ::vector) [expr env]
  ((-> env :emit ::vector) expr env))

#?(:cljs (derive PersistentArrayMap ::map))
#?(:cljs (derive PersistentHashMap ::map))

(defmethod emit #?(:clj clojure.lang.IPersistentMap
                   :cljs ::map) [expr env]
  (let [f (-> env :emit ::map)]
    (f expr env)))

(defmethod emit #?(:clj clojure.lang.Keyword :cljs Keyword)
  [expr env]
  (let [f (-> env :emit ::keyword)]
    (f expr env)))

(defmethod emit #?(:clj clojure.lang.PersistentHashSet
                   :cljs PersistentHashSet)
  [expr env]
  (let [f (-> env :emit ::set)]
    (f expr env)))

(defmethod emit-special 'quote [_ env [_ form]]
  (emit-return (emit form (expr-env (assoc env :quote true))) env))

(defmethod emit-special 'js-delete [_ env [_ obj key]]
  (emit (list 'js* "delete ~{}[~{}]" obj key) env))

(defmethod emit-special :default [sym env expr]
  (let [f (-> env :emit ::special)]
    (f sym env expr)))

(defn skip-truth? [tag]
  (= 'boolean tag))

(defn- truthy-literal? [form]
  (or (keyword? form)
      (and (string? form) (not= "" form))))

(defmethod emit-special 'if [_type env [_if test then else :as expr]]
  ;; NOTE: I tried making the output smaller if the if is in return position
  ;; if .. return .. else return ..
  ;; => return ( .. ? : ..);
  ;; but this caused issues with recur in return position:
  ;; (defn foo [x] (if x 1 (recur (dec x)))) We might fix this another time, but
  ;; tools like eslint will rewrite in the short form anyway.
  (if (truthy-literal? test)
    (emit then env)
    (let [expr-env (assoc env :context :expr)
          naked-condition (emit test expr-env)
          skip-truth? (or (skip-truth? (:tag naked-condition))
                          (skip-truth? (:tag (meta expr)))
                          (skip-truth? (:tag (meta test))))
          condition (if skip-truth?
                      naked-condition
                      (emit (list 'clojure.core/truth_ (list 'js* naked-condition)) expr-env))]
      (if (= :expr (:context env))
        (->
         ;; NOTE: we wrap the entire expression in parens here because some macros like bitshift-left expect their args to be already wrapped in parens
         ;; So far we've taken the approach that at the location where arguments are used we wrap those in parens which is a bit contradictory
         ;; At some point we may want to clean this up a bit. See #622 as well.
         (ast/node {:type :conditional-expression
                    :test condition
                    :consequent (emit then env)
                    :alternate (emit else env)})
         (emit-return env))
        (ast/node {:type :if-statement
                   :test condition
                   :consequent (ast/node {:type :block-statement :body (emit then env)})
                   :alternate (when (= 4 (count expr)) ;; explicit else branch
                               (ast/node {:type :block-statement :body (emit else env)}))})))))

(defn wrap-double-quotes [x]
  (str \" x \"))

(defn emit-css
  [v env]
  (if (contains? v :&)
    (let [rest-opts (dissoc v :&)
          env (assoc env :js true)
          cherry? (= :cherry (:target env))]
      (when-let [dyn (:has-dynamic-expr env)]
        (reset! dyn true))
      (-> (format "${squint_html.css(%s,%s)}"
                  (emit (cond->> (get v :&)
                          cherry? (list 'cljs.core/clj->js)) (dissoc env :jsx))
                  (emit (cond->> rest-opts
                          cherry? (list 'cljs.core/clj->js)) (dissoc env :jsx)))
          (wrap-double-quotes)))
    (let [env (assoc env :html-attr true)]
      (-> (reduce
           (fn [acc [k v]]
             (str acc
                  (emit k env) ":"
                  (emit v env) ";"))
           ""
           v)
          (wrap-double-quotes)))))

(defn jsx-attrs [v env]
  (let [env (expr-env env)
        html? (:html env)]
    (if (and (not html?)
             (:jsx-runtime env))
      (when v
        (emit v (dissoc env :jsx)))
      (if (seq v)
        (let [v* v]
          (str
           " "
           (if (and html? (contains? v* :&))
             (let [rest-opts (dissoc v* :&)]
               (when-let [dyn (:has-dynamic-expr env)]
                 (reset! dyn true))
               (let [env (assoc env :js true)
                     cherry? (= :cherry (:target env))]
                 (format "${squint_html.attrs(%s,%s)}"
                         (emit (cond->> (get v* :&)
                                 cherry? (list 'cljs.core/clj->js)) (dissoc env :jsx))
                         (emit (cond->> rest-opts
                                 cherry? (list 'cljs.core/clj->js)) (dissoc env :jsx)))))
             (str/join " "
                       (map
                        (fn [[k v]]
                          (let [str? (or (string? v)
                                         (when (= :squint (:target env))
                                           (keyword? v)))]
                            (cond
                              (= :& k)
                              (str "{..." (emit v (dissoc env :jsx)) "}")
                              ;; boolean true -> bare attribute name (hiccup convention)
                              (and html? (true? v))
                              (name k)
                              :else
                              (str (name k) "="
                                   (cond
                                       (and html? (= "style" (name k)) (map? v))
                                       (emit-css v env)
                                       ;; dynamic :style (a runtime map or string,
                                       ;; not a literal map): stringify at runtime
                                       ;; via squint_html.attr (map -> css, string
                                       ;; passes through).
                                       (and html? (= "style" (name k)) (not (string? v)))
                                       (do (when-let [dyn (:has-dynamic-expr env)]
                                             (reset! dyn true))
                                           (-> (format "${squint_html.attr(%s)}"
                                                       (emit v (assoc env :jsx false :js true)))
                                               (wrap-double-quotes)))
                                       ;; literal string value: escape at compile time
                                       (and html? (string? v))
                                       (emit (escape-html* v) (assoc env :jsx false))
                                       :else
                                       (cond-> (emit v (assoc env :jsx false))
                                         (not str?)
                                         ;; since we escape here, we
                                         ;; can probably remove
                                         ;; escaping elsewhere?
                                         (escape-jsx (assoc env :html-attr (and html? (not str?))))
                                         (and html? (not str?))
                                         (wrap-double-quotes)))))))
                        v)))))
        ""))))

(defmethod emit-special 'squint.defclass/defclass* [_ env form]
  (let [name (second form)]
    (when-not (:fn-scope env)
      (swap! (:ns-state env)
             (fn [st] (update-in st [(:current st) :vars] (fnil conj #{}) (munge* name)))))
    (defclass/emit-class env
      emit
      (fn [env params]
        (let [[env params] (->sig env params)]
          [env (mapv #(emit-param env %) params)]))
      ;; async flows through env (emit-object-fn sets :async); callback just emits
      (fn [_async body-fn]
        (body-fn))
      emit-return
      form)))

(defmethod emit-special 'squint.defclass/super* [_ env form]
  (defclass/emit-super env emit (second form)))

(def ^{:doc "A list of elements that must be rendered without a closing tag. From hiccup."
       :private true}
  void-tags
  #{"area" "base" "br" "col" "command" "embed" "hr" "img" "input" "keygen" "link"
    "meta" "param" "source" "track" "wbr"})

(defn void-tag? [tag-name]
  (contains? void-tags tag-name))

(defn- parse-tag
  "From hiccup, thanks @weavejester"
  [^String tag]
  (let [id-index    (let [index (.indexOf tag "#")] (when (pos? index) index))
        class-index (let [index (.indexOf tag ".")] (when (pos? index) index))]
    [(cond
       id-index    (.substring tag 0 id-index)
       class-index (.substring tag 0 class-index)
       :else tag)
     (when id-index
       (if class-index
         (.substring tag (unchecked-inc-int id-index) class-index)
         (.substring tag (unchecked-inc-int id-index))))
     (when class-index
       (.substring tag (unchecked-inc-int class-index)))]))

(defn- merge-attrs [attrs short-attrs]
  (let [attrs (let [c (:class attrs)
                    sc (:class short-attrs)]
                (cond
                  (and c sc) (assoc attrs :class (str sc " " c))
                  sc (assoc attrs :class sc)
                  :else attrs))
        attrs (if-let [id (:id short-attrs (:id attrs))]
                (assoc attrs :id id)
                attrs)]
    attrs))

(defn emit-vector [expr env]
  (if (and (:jsx env)
           (let [f (first expr)]
             (or (keyword? f)
                 (symbol? f))))
    (let [need-html-import (:need-html-import env)
          has-dynamic-expr? (or (:has-dynamic-expr env) (atom false))
          env (assoc env :has-dynamic-expr has-dynamic-expr?)
          v expr
          tag (first v)
          keyw? (keyword? tag)
          attrs (second v)
          tag-name (symbol tag)
          unsafe-html? (= '$ tag-name)
          attrs (when (and (map? attrs) (not unsafe-html?)) attrs)
          elts (if attrs (nnext v) (next v))
          fragment? (= '<> tag-name)
          tag-name* (if fragment?
                      (symbol "")
                      tag-name)
          [tag-name id class]
          (if (and (not fragment?) keyw?)
            (parse-tag  (subs (str tag) 1))
            [(emit tag-name* (expr-env (dissoc env :jsx)))])
          classes (when class (str/replace class "." " "))
          short-attrs (cond-> nil
                        classes (assoc :class classes)
                        id (assoc :id id))
          attrs (if attrs
                  (merge-attrs attrs short-attrs)
                  short-attrs)
          html? (:html env)
          outer-html? (:outer-html (meta expr))]
      (when unsafe-html? (reset! has-dynamic-expr? true))
      (if (and (not html?) (:jsx env) (:jsx-runtime env))
        (let [single-child? (= 1 (count elts))
              ;; on a DOM tag, a literal map value of a well-known attr is a
              ;; plain-JS contract too: ::js makes cherry emit a JS object
              ;; literal (no-op for squint). Only literals: dynamic values and
              ;; component props are left to the user.
              attrs (if (and (keyword? tag) (map? attrs) (map? (:style attrs)))
                      (update attrs :style vary-meta assoc ::js true)
                      attrs)]
          (emit (list (if single-child?
                        '_jsx '_jsxs)
                      (cond fragment? '_Fragment
                            (keyword? tag)
                            (name tag-name)
                            :else tag-name*)
                      (let [elts (map #(emit % (expr-env env)) elts)
                            elts (map #(list 'js* (str %)) elts)
                            children
                            (if single-child?
                              (first elts)
                              ;; the jsx runtime wants a plain JS children array;
                              ;; ::js makes cherry emit one (no-op for squint)
                              (with-meta (vec elts) {::js true}))]
                        ;; props are a plain-JS contract for the jsx runtime;
                        ;; ::js makes cherry emit a JS object (no-op for squint)
                        (-> (cond-> (or attrs {})
                              (seq children)
                              (assoc :children children))
                            (vary-meta assoc ::js true))))
                env))
        (let [expr-env* (assoc (expr-env env) :unsafe-html unsafe-html?)
              ret (str
                   (cond (and html? (or fragment?
                                        unsafe-html?))
                         ""
                         :else (str "<"
                                    tag-name
                                    (jsx-attrs attrs env)
                                    ">"))
                   (let [ret (str/join ""
                                       (map (fn [elt]
                                              (if (and unsafe-html? (string? elt))
                                                (let [expr-env* (assoc expr-env* :skip-quotes true)]
                                                  (emit elt expr-env*))
                                                (emit elt expr-env*)))
                                            elts))]
                     ret)
               (if (and html? (or fragment?
                                  unsafe-html?
                                  (void-tag? tag-name)))
                 ""
                 (str "</" tag-name ">")))]
          (when outer-html?
            (when need-html-import
              (reset! need-html-import true)))
          (emit-return
           (cond->> ret
             outer-html?
             (format "%s`%s`"
                     (if-let [t (:tag (meta expr))]
                       (emit t (dissoc expr-env* :jsx :html))
                       (if
                         @has-dynamic-expr? "squint_html.tag"
                         "squint_html.html")))
             unsafe-html?
             (format "${%s`%s`}"
                     "squint_html.unsafe_tag"))
           env))))
    (-> (emit-return
         (emit-with-meta
          (if (and (= :cherry (:target env))
                   (not (::js (meta expr))))
            (do (record-core-var! env "vector")
                (format "%svector(%s)"
                        (if-let [core-alias (:core-alias env)]
                          (str core-alias ".")
                          "")
                        (str/join ", " (emit-args env expr))))
            (ast/raw "[" (interpose ", " (emit-args env expr)) "]"))
          expr env)
         env)
        (tagged-expr 'array))))

(defmethod emit-special 'squint-compiler-html [_ env [_ form]]
  (let [env (assoc env :html true :jsx true)
        form (vary-meta form assoc :outer-html true)]
    (emit form env)))

(defmethod emit-special 'deftype* [_ env [_ t fields pmasks body]]
  (let [;; fields that munge to the same name get a suffix: duplicate params are a SyntaxError
        fields* (second (reduce (fn [[seen acc] f]
                                  (let [m (str (munge f))
                                        m (if (seen m) (str m "$" (count acc)) m)]
                                    [(conj seen m) (conj acc (with-meta (symbol m) (meta f)))]))
                                [#{} []] fields))]
    (ast/raw "var " (munge t)
             " = function " (comma-list (map #(emit-param env %) fields*)) " {\n"
             (str/join "\n"
                       (map (fn [fld]
                              (str "this." fld " = " fld ";"))
                            fields*))
             "\n"
             (str/join "\n"
                       (map (fn [[pno pmask]]
                              (str "this.cljs$lang$protocol_mask$partition" pno "$ = " pmask ";"))
                            pmasks))
             "\n};\n"
             (emit body
                   (->
                    env
                    (update
                     :var->ident
                     (fn [vi]
                       (-> vi
                           (merge
                            (zipmap fields
                                    (map (fn [fld]
                                           (symbol (str "self__." fld)))
                                         fields*))))))
                    (assoc :type true))))))

(defmethod emit-special 'record-methods* [_ env [_ fields form]]
  (emit form
        (update env :var->ident
                (fn [vi]
                  (merge vi
                         (zipmap fields
                                 (map (fn [f]
                                        (with-meta
                                          (symbol (str "self__[\"" f "\"]"))
                                          {:squint.compiler/no-rename true}))
                                      fields)))))))
