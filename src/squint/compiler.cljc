;; Adapted from Scriptjure. Original copyright notice:

;; Copyright (c) Allen Rohner, 2009. All rights reserved.  The use
;; and distribution terms for this software are covered by the Eclipse
;; Public License 1.0 (http://opensource.org/licenses/eclipse-1.0.php)
;; which can be found in the file epl-v10.html at the root of this
;; distribution.  By using this software in any fashion, you are
;; agreeing to be bound by the terms of this license.  You must not
;; remove this notice, or any other, from this software.

(ns squint.compiler
  (:refer-clojure :exclude [munge])
  (:require
   #?(:clj [squint.resource :refer [edn-resource]])
   [clojure.string :as str]
   [edamame.core :as e]
   [squint.compiler-common :as cc :refer [#?(:cljs Exception)
                                          #?(:cljs format)
                                          emit emit-args emit-infix emit-return escape-jsx
                                          expr-env infix-operator? prefix-unary? suffix-unary?]]
   [squint.compiler.js-ast :as ast]
   [squint.compiler.jsdoc :as jsdoc]
   [squint.compiler.source-map :as sm]
   [squint.compiler.utils :refer [munge]]
   [squint.defclass :as defclass]
   [squint.internal.deftype :as deftype]
   [squint.internal.destructure :refer [core-let]]
   [squint.internal.fn :refer [core-defmacro core-defn core-defn- core-fn]]
   [squint.internal.loop :as loop]
   [squint.internal.macros :as macros]
   [squint.internal.multi :as multi]
   [squint.internal.protocols :as protocols]
   [squint.internal.test :as test])
  #?(:cljs (:require-macros [squint.resource :refer [edn-resource]])))


(defn emit-keyword [expr env]
  ;; emitting string already emits return
  (emit (subs (str expr) 1) env))

(def special-forms (set ['var '. 'if 'funcall 'fn 'fn* 'quote 'set!
                         'return 'delete 'new 'do
                         'aget 'aset 'while
                         'inc! 'dec! 'dec 'inc 'defined?
                         '? 'try 'break 'throw 'not
                         'const 'let 'let* 'ns 'def 'loop*
                         'recur 'js* 'case* 'deftype* 'record-methods* 'letfn*
                         ;; js
                         'js/await 'js-await 'await 'js/typeof
                         ;; prefixed to avoid conflicts
                         'squint-compiler-jsx
                         'squint-compiler-html
                         'squint-compiler-js-map
                         'require 'squint.defclass/defclass* 'squint.defclass/super*
                         'squint.impl/for-of 'squint.impl/for-await-of
                         'squint.impl/hoist*
                         'squint.impl/defonce
                         'squint.impl/cast
                         ]))

#_{:clj-kondo/ignore [:macro-as-value]}
(def built-in-macros (merge {'-> macros/core->
                             '->> macros/core->>
                             'as-> macros/core-as->
                             'comment macros/core-comment
                             'dotimes macros/core-dotimes
                             'if-not macros/core-if-not
                             'when macros/core-when
                             'when-not macros/core-when-not
                             'binding macros/core-binding
                             'doto macros/core-doto
                             'with-out-str macros/core-with-out-str
                             'cond macros/core-cond
                             'cond-> macros/core-cond->
                             'cond->> macros/core-cond->>
                             'condp macros/core-condp
                             'if-let macros/core-if-let
                             'if-some macros/core-if-some
                             'when-let macros/core-when-let
                             'when-first macros/core-when-first
                             'when-some macros/core-when-some
                             'some-> macros/core-some->
                             'some->> macros/core-some->>
                             'loop loop/core-loop
                             'doseq macros/core-doseq
                             'for macros/core-for
                             'lazy-seq macros/core-lazy-seq
                             'defonce macros/core-defonce
                             'exists? macros/core-exists?
                             'case macros/core-case
                             '.. macros/core-dotdot
                             'defmacro core-defmacro
                             'this-as macros/core-this-as
                             'unchecked-get macros/core-unchecked-get
                             'unchecked-set macros/core-unchecked-set
                             'defprotocol protocols/core-defprotocol
                             'extend-type protocols/core-extend-type
                             'extend-protocol protocols/core-extend-protocol
                             'reify deftype/core-reify
                             'deftype deftype/core-deftype
                             'defrecord deftype/core-defrecord
                             'defn core-defn
                             'defn- core-defn-
                             'instance? macros/core-instance?
                             'implements? macros/core-implements?
                             'time macros/core-time
                             'declare macros/core-declare
                             'letfn macros/core-letfn
                             'defclass defclass/defclass
                             'js-template defclass/js-template
                             'or macros/core-or
                             'and macros/core-and
                             'assert macros/core-assert
                             'simple-benchmark macros/simple-benchmark
                             'delay macros/delay
                             'assoc macros/assoc-inline
                             'assoc! macros/assoc!-inline
                             'get macros/get-inline
                             'vswap! macros/vswap!
                             'defmulti multi/core-defmulti
                             'defmethod multi/core-defmethod
                             'get-method multi/core-get-method
                             'methods multi/core-methods
                             'remove-method multi/core-remove-method
                             'remove-all-methods multi/core-remove-all-methods
                             'prefer-method multi/core-prefer-method
                             'prefers multi/core-prefers
                             'isa? multi/core-isa?
                             'derive multi/core-derive
                             'underive multi/core-underive
                             'make-hierarchy multi/core-make-hierarchy
                             'parents multi/core-parents
                             'ancestors multi/core-ancestors
                             'descendants multi/core-descendants}
                            cc/common-macros))

(def built-in-macro-nss
  ;; Keyed by every plausible form of the macro namespace so lookups can
  ;; succeed whether the compiler sees the original symbol, the post-
  ;; resolve-ns libname string, or the macro-ns returned by resolve-macro-ns.
  (let [m test/core-test-macros]
    {'squint.test m
     'cljs.test m
     'clojure.test m
     "squint-cljs/src/squint/test.js" m}))

(def core-config {:vars (edn-resource "squint/core.edn")})

(def core-vars (conj (:vars core-config) 'goog_typeOf))

(def lib-vars (edn-resource "squint/lib_vars.edn"))

(defn emit-prefix-unary [_type [operator arg]]
  (str operator (emit arg)))

(defn emit-suffix-unary [_type [operator arg]]
  (str (emit arg) operator))

(defmulti emit-special (fn [disp _env & _args] disp))

(defmethod emit-special 'not [_ env [_ form]]
  (let [js (emit form (expr-env env))]
    (if (= 'boolean (:tag js))
      (emit-return (cc/tagged-expr (format "!%s" js) 'boolean) env)
      (cc/tagged-expr
       (emit (list 'js* (format "~{}(%s)" js) 'clojure.core/not)
             env)
       'boolean))))

(defmethod emit-special 'js/typeof [_ env [_ form]]
  (emit-return (str "(typeof " (emit form (expr-env env)) ")") env))

;; squint has no vars; (var x) / #'x resolves to the value of x for now
(defmethod emit-special 'var [_ env [_ form]]
  (emit form env))

(defmethod emit-special 'let [_type env [_let bindings & more]]
  (emit (core-let env bindings more) env))

(defn- emit-for-of [enc-env template k v body]
  (let [env (assoc enc-env :context :statement)
        gensym (:gensym env)
        local (gensym)
        env (update env :var->ident assoc local local)]
    (cond-> (ast/raw (emit (list 'js* (cc/replace-first* template "%s" (str local)) v)
                       env)
                 " {\n"
                 (emit (list 'clojure.core/let [k local]
                             body)
                       (assoc env :context :statement))
                 "\n}"
                 (when-let [return (emit-return nil enc-env)]
                   (ast/raw "\n" return)))
      (= :expr (:context enc-env))
      (cc/wrap-implicit-iife enc-env))))

(defmethod emit-special 'squint.impl/for-of [_type enc-env [_for-of [k v] body :as _expr]]
  (emit-for-of enc-env "for (let %s of ~{})" k (list 'clojure.core/iterable v) body))

(defmethod emit-special 'squint.impl/for-await-of [_type enc-env [for-await-of [k v] body :as _expr]]
  ;; for await falls back to Symbol.iterator, so only wrap in iterable when there is no Symbol.asyncIterator
  (if (symbol? v)
    (emit-for-of enc-env "for await (let %s of ~{})" k
                 (list 'js* "(~{}?.[Symbol.asyncIterator] ? ~{} : ~{})" v v (list 'clojure.core/iterable v))
                 body)
    ;; bind the coll to a local first, so it's only evaluated once
    (let [c ((:gensym enc-env))]
      (emit `(let [~c ~v] (~for-await-of [~k ~c] ~body)) enc-env))))

(defmethod emit-special 'squint.impl/defonce [_type env [_defonce name init]]
  (emit (list 'do #_(list 'js* (str "var " (munge name) ";\n"))
              (if (:repl env)
                `(when-not (cljs.core/exists? ~(symbol (cc/current-ns env) name))
                   ~(vary-meta `(def ~name ~init)
                               assoc :squint.compiler/skip-var true))
                (vary-meta `(def ~name ~init)
                           assoc :squint.compiler/skip-var true)))
        env))

(defn emit-var-declarations []
  #_(when-not (empty? @var-declarations)
      (apply str "var "
             (str/join ", " (map emit @var-declarations))
             statement-separator)))

(defmethod emit-special 'fn [_type env [_fn & sigs :as expr]]
  (let [expanded (apply core-fn expr env sigs)]
    (if (cc/user-meta expr)
      ;; preserve reader metadata (e.g. ^:foo (fn ...)) on the fn value
      (emit-return (cc/emit-with-meta (emit expanded (cc/expr-env env)) expr env) env)
      (emit expanded env))))

#_(defmethod emit-special 'break [_type _env [_break]]
    (statement "break"))

(defn strip-core-symbol [sym]
  (let [sym-ns (namespace sym)]
    (if (and sym-ns
             (or (= "clojure.core" sym-ns)
                 (= "cljs.core" sym-ns)
                 (= "squint.core" sym-ns)))
      (symbol (name sym))
      sym)))

(defn- resolve-head
  "Returns head, the symbol at the start of a list form, without a namespace
  that is a core namespace or an alias of one."
  [head env]
  (let [stripped (strip-core-symbol head)
        head-ns (namespace head)
        ns-state @(:ns-state env)
        current-ns (get ns-state (:current ns-state))]
    (if (and (= stripped head) head-ns
             (contains? '#{clojure.core cljs.core squint.core cherry.core}
                        (get-in current-ns [:ns-aliases (symbol head-ns)])))
      (symbol (name head))
      stripped)))

(defn- find-macro
  "Returns the macro that expands the list form expr in env, or nil. A local,
  a var of the current namespace or :refer-clojure :exclude shadows a core
  macro, and :squint.compiler/skip-macro on expr skips macros."
  [expr env]
  (let [head* (first expr)
        head (resolve-head head* env)]
    (when-not (or (:squint.compiler/skip-macro (meta expr))
                  (cc/core-macro-shadowed? head* env)
                  (contains? (:var->ident env) head*))
      (or (built-in-macros head)
          (cc/lookup-macro head env built-in-macro-nss)))))

(defn special-form?
  "True if the list form expr is a special form in env. A local, a var of the
  current namespace or :refer-clojure :exclude shadows it."
  [expr env]
  (let [head* (first expr)
        head (resolve-head head* env)]
    (and (or (contains? cc/special-forms head)
             (contains? special-forms head))
         (not (cc/core-macro-shadowed? head* env))
         (not (contains? (:var->ident env) head)))))

(defn- castable?
  "True if a tag on the list form expr casts its value as a whole: expr is a
  call, an interop form, an operator, an awaited value, a fn or a js* form,
  which emit as an expression in any context. A core function that squint
  inlines as a macro or a special form, such as get or inc, counts as a call.
  A tag on any other list form casts the values it results in, see
  emit-cast-results."
  [expr env]
  (let [head* (first expr)]
    (or (not (symbol? head*))
        (let [head (resolve-head head* env)]
          (or (contains? '#{. .. new aget js-await await js/await fn js*} head)
              (contains? cc/common-macros head)
              (cc/resolves-to-core? env head)
              (not (or (find-macro expr env)
                       (special-form? expr env))))))))

(declare emit-list* expand-map)

(defn- expand
  "Returns the expansion of the list form expr by macro, the macro find-macro
  returns for it in env. The macro gets expr with its head resolved."
  [macro expr env]
  (let [head* (first expr)
        head (resolve-head head* env)
        expr (if (not= head head*)
               (with-meta (cons head (rest expr))
                 (meta expr))
               expr)
        ;; fix for calling macro with more than 20 args
        #?@(:cljs [macro (or (.-afn ^js macro) macro)])]
    (apply macro expr (assoc env
                             ;; Added for CLJS compat
                             :ns {:name (cc/current-ns env)}
                             :utils {:emit emit})
           (rest expr))))

(defn- cast-results
  "Returns the special form expr with each form it may result in wrapped as
  (squint.impl/cast casts form), or nil if expr is no if, do, let, let*,
  loop*, letfn*, case* or try. A nil result stays nil. The returned form keeps
  the metadata of expr."
  [casts expr env]
  (when (special-form? expr env)
    (let [wrap (fn [form] (when (some? form) (list 'squint.impl/cast casts form)))
          wrap-last (fn [forms] (concat (butlast forms) (when (seq forms) [(wrap (last forms))])))
          clause? (fn [form] (and (seq? form) (contains? '#{catch finally} (first form))))
          [head & args] expr]
      (some-> (case (resolve-head head env)
                if (let [[test & branches] args]
                     (list* head test (map wrap branches)))
                do (cons head (wrap-last args))
                (let let* loop* letfn*) (let [[bindings & body] args]
                                          (list* head bindings (wrap-last body)))
                case* (let [[v tests thens default] args]
                        (list head v tests (mapv wrap thens) (wrap default)))
                try (cons head (concat (wrap-last (remove clause? args))
                                       (map (fn [[clause-head ex binding & body :as clause]]
                                              (if (= 'catch clause-head)
                                                (list* clause-head ex binding (wrap-last body))
                                                clause))
                                            (filter clause? args))))
                nil)
              (with-meta (meta expr))))))

(defn- emit-cast-results
  "Emits form with each value it results in cast to the types casts, innermost
  first, so that the code around the casts is the code form compiles to
  without them. A tag the user wrote on form adds the innermost cast. A
  castable form is cast as a whole. It keeps its tag, which emitters read for
  inference, but not its position, so that the form a macro such as get
  copies its metadata to is not cast again. A macro gets form without its tag,
  and a special form casts the forms it results in, see cast-results. Any
  other list form, such as fn*, quote, recur or throw, keeps its own tag
  uncast. A map that squint expands casts the value its expansion returns."
  [casts form env]
  (let [env* env
        env (dissoc env :jsx)]
    (-> (cond
          (nil? form) (emit form env)
          (and (seq? form) (seq form))
          (let [t (jsdoc/cast-type form env)
                inner (cond->> casts t (cons t))]
            (if (castable? form env)
              (cc/cast-value inner (emit-list* (cond-> form t (vary-meta dissoc :line)) env) env)
              (if-let [macro (find-macro form env)]
                (emit-cast-results inner (expand macro (cond-> form t (vary-meta dissoc :tag)) env) env)
                (if-let [rewritten (cast-results inner form env)]
                  (emit-list* rewritten env)
                  (cc/cast-value casts (emit-list* form env) env)))))
          :else (if-let [expansion (and (map? form) (expand-map form env))]
                  (cc/tagged-expr (emit-cast-results casts expansion env) 'object true)
                  (cc/cast-value casts (emit form env) env)))
        (escape-jsx env*)
        (ast/with-loc form))))

(defmethod emit-special 'squint.impl/cast [_ env [_ casts form]]
  (emit-cast-results casts form env))

(defn emit-list [expr env]
  (if (jsdoc/cast-type expr env)
    (emit-cast-results [] expr env)
    (emit-list* expr env)))

(defn emit-list* [expr env]
  (let [env* env
        mexpr (meta expr)
        env (assoc env :jsx (::jsx mexpr))]
    (-> (escape-jsx
     (let [fexpr (first expr)]
       (if (:quote env)
         (do (cc/record-core-var! env "list")
             (format "%slist(%s)"
                     (if-let [ca (:core-alias env)]
                       (str ca ".")
                       "")
                     (str/join ", " (emit-args env expr))))
         (cond (symbol? fexpr)
               (let [head* fexpr
                     head (resolve-head head* env)
                     expr* expr
                     expr (if (not= head head*)
                            (with-meta (cons head (rest expr))
                              (meta expr))
                            expr)
                     head-str (str head)
                     macro (find-macro expr* env)]
                 (if macro
                   (emit (expand macro expr* env) env)
                   (cond
                     (and (= \. (.charAt head-str 0))
                          (> (count head-str) 1)
                          (not (= ".." head-str)))
                     (cc/emit-special '. env
                                      (list* '.
                                             (second expr)
                                             (symbol (subs head-str 1))
                                             (nnext expr)))
                     (and (> (count head-str) 1)
                          (str/ends-with? head-str "."))
                     (emit (list* 'new (symbol (subs head-str 0 (dec (count head-str)))) (rest expr))
                           env)
                     (special-form? expr* env) (cc/emit-special head env expr)
                     (infix-operator? env head) (emit-infix head env expr)
                     (prefix-unary? head) (emit-prefix-unary head expr)
                     (suffix-unary? head) (emit-suffix-unary head expr)
                     :else (cc/emit-special 'funcall env expr*))))
               (keyword? fexpr)
               (let [[k obj & args] expr]
                 (emit (list* 'clojure.core/get obj k args) env))
               (or (map? fexpr)
                   (set? fexpr))
               (let [[obj k & args] expr]
                 (emit (list* 'clojure.core/get obj k args) env))
               (seq? expr)
               (cc/emit-special 'funcall env expr)
               :else
               (throw (new Exception (str "invalid form: " expr))))))
         env*)
        (ast/with-loc expr))))

(defn- expand-map
  "Returns the doto form that squint compiles the map literal expr to when an
  object literal can't hold its keys, or nil when each key is a string, a
  keyword or, in a quote, a symbol."
  [expr env]
  (when-not (every? #(or (string? %)
                         (keyword? %)
                         (and (:quote env)
                              (symbol? %))) (keys expr))
    (list* 'doto {} (map (fn [[k v]]
                           (list 'clojure.core/unchecked-set k v)) expr))))

(defn emit-map [expr env]
  (-> (if-let [expansion (expand-map expr env)]
        (emit expansion env)
        (let [env* env
              env (dissoc env :jsx)
              expr-env (assoc env :context :expr)
              key-fn (fn [k] (if-let [ns (and (keyword? k) (namespace k))]
                               (str ns "/" (name k))
                               (name k)))
              mk-pair (fn [pair]
                        (let [k (key pair)]
                          (ast/raw (if (= :& k)
                                     "..."
                                     (ast/raw (emit (key-fn k) expr-env) ": "))
                                   (emit (val pair) expr-env))))
              keys (interpose ", " (mapv mk-pair (seq expr)))]
          (escape-jsx (-> (cc/emit-with-meta (ast/raw "({" keys "})") expr env)
                          (emit-return env))
                      env*)))
      (cc/tagged-expr 'object true)))

(defn emit-set [expr env]
  (-> (emit-return
       (cc/emit-with-meta
        (format "(new Set ([%s]))"
                (str/join ", " (emit-args (expr-env env) expr)))
        expr env)
       env)
      (cc/tagged-expr 'set)))

(defn- transpile-form-node [f env]
  (emit f (merge {:ns-state (atom {})
                    :context :statement
                    :target :squint
                      :core-package "squint-cljs/core.js"
                      :top-level true
                      :core-vars core-vars
                      :core-macros (set (keys built-in-macros))
                      :lib-vars lib-vars
                      ;; the _ separator keeps renames of digit-ending names
                      ;; (seq__3 -> seq__3_7) from colliding with the no-separator
                      ;; top-level renames clojure.core/gensym produces (seq__37)
                      :gensym (let [ctr (volatile! 0)]
                                (fn gensym*
                                  ([] (gensym* nil))
                                  ([sym]
                                   (let [next-id (vswap! ctr inc)]
                                     (symbol (if sym
                                               (str (munge sym) "_" next-id)
                                               (str "G__" next-id)))))))
                      :emit {::cc/list emit-list
                             ::cc/vector cc/emit-vector
                             ::cc/map emit-map
                             ::cc/keyword emit-keyword
                             ::cc/set emit-set
                             ::cc/special emit-special}} env)))

(defn transpile-form
  ([f] (transpile-form f nil))
  ([f env]
   (str (transpile-form-node f env))))


(defn jsx [form]
  (list 'squint-compiler-jsx form))

(defn html [form]
  (list 'squint-compiler-html form))

(defn js-map [form]
  (list 'squint-compiler-js-map form))

(defmethod emit-special 'squint-compiler-jsx [_ env [_ form]]
  (swap! (:ns-state env) assoc :jsx true)
  (let [env (assoc env :jsx true)]
    (emit form env)))

(defmethod emit-special 'squint-compiler-js-map [_ env [_ form]]
  (emit (list 'new 'js/Map (mapv (fn [kv] kv) form)) env))

(def squint-parse-opts
  (e/normalize-opts
   {:all true
    :end-location false
    :location? seq?
    ;; conform location metadata to Clojure's :line/:column keys
    :row-key :line
    :col-key :column
    :readers {'js #(vary-meta % assoc ::js true)
              'jsx jsx
              'html html
              'js/Map js-map
              'uuid (fn [s] (list 'cljs.core/uuid s))
              'inst (fn [s] (list 'js/Date. s))}
    :read-cond :allow
    :features #{:squint :cljs}}))

(defn read-forms
  ([s] (read-forms s nil))
  ([s env]
   (let [ns-state (some-> (:ns-state env) deref)
         aliases (get-in ns-state [(:current ns-state) :aliases])]
     ;; edamame auto-tracks the source's ns form into the :ns-state atom and
     ;; uses it to auto-resolve keywords and syntax-quoted symbols (current ns
     ;; + aliases), matching Clojure semantics.
     (e/parse-string-all s (assoc squint-parse-opts
                                  :readers (merge (:readers squint-parse-opts)
                                                  (:data-readers ns-state))
                                  :auto-resolve-ns true
                                  :auto-resolve (or aliases {})
                                  :ns-state (atom {}))))))

(defn- transpile-node*
  "Returns a :program node for the forms in s."
  [s env]
   (let [env (merge {:ns-state (atom {})
                     :context :statement} env)
         forms (if (string? s) (read-forms s env) s)
         max-form-idx (dec (count forms))
         orig-ctx (:context env)
         return? (contains? #{:return :repl-return} orig-ctx)
         env (if return? (assoc env :context :statement) env)]
     (loop [transpiled [(if (and (:repl env) (cc/current-ns env))
                          (let [ns (munge (cc/current-ns env))]
                            (cc/ensure-global ns))
                          "")]
            forms forms
            form-idx 0]
       (let [next-form (if (seq forms)
                         (first forms) ::e/eof)
             last? (= form-idx max-form-idx)
             env (if (and return? last?)
                   (assoc env :context orig-ctx)
                   env)]
         (if (= ::e/eof next-form)
           (ast/node {:type :program :body transpiled})
           (let [next-t (when-not (true? (:squint/compile-time (meta next-form)))
                          ;; compile-time forms run in SCI, never emitted to JS;
                          ;; marker value :both emits too
                          (let [t (transpile-form-node next-form env)]
                            (when-not (ast/empty-text? t) t)))
                 next-js
                 (cc/save-pragma env next-t)]
             (recur (conj transpiled next-js)
                    (rest forms)
                    (inc form-idx))))))))

(defn transpile*
  ([s] (transpile* s {}))
  ([s env]
   (str (transpile-node* s env))))

(defn compile*
  ([s] (compile* s nil))
  ([s opts] (compile* s opts nil))
  ([s {:keys [elide-exports
              elide-imports
              core-alias
              import-maps]
       :or {core-alias "squint_core"}
       :as opts} state]
   (let [opts (merge state opts)
         repl? (:repl opts)
             core-package (get import-maps "squint-cljs/core.js" "squint-cljs/core.js")
             need-html-import (atom false)
             need-multi-import (atom false)
             need-record-import (atom false)
             core-var-uses (atom #{})
             hoisted (atom [])
             opts (merge {:ns-state (atom {})
                          :top-level true} opts)
             jsx-runtime (:jsx-runtime opts)
             jsx-dev (:development jsx-runtime)
             imports (atom (if repl?
                             (format "var %s = await import('%s');\n"
                                     core-alias core-package)
                             (format "import * as %s from '%s';\n"
                                     core-alias core-package)))
             pragmas (atom {:js ""})]
           ;; Seed ns-state's :current with the ns we're compiling. `def` stores
           ;; vars under (:current ns-state) and resolution reads from it, so
           ;; :current must be set before the first form (e.g. a REPL eval in ns
           ;; X, or the next form in a session). A leading (ns ..) form updates it.
           (swap! (:ns-state opts) assoc :current (:ns opts 'user))
           (let [transpiled (transpile-node* s (assoc opts
                                                        :core-alias core-alias
                                                        :imports imports
                                                        :jsx false
                                                        :pragmas pragmas
                                                        :need-html-import need-html-import
                                                        :need-multi-import need-multi-import
                                                        :need-record-import need-record-import
                                                        :core-var-uses core-var-uses
                                                        :hoisted hoisted))
                 transpiled (reduce (fn [program pass] (pass program))
                                    transpiled
                                    (:passes opts))
                 transpiled (cond
                              (empty? @hoisted) transpiled
                              ;; :expr output must stay one expression
                              (= :expr (:context opts))
                              (ast/raw "(() => {\n" @hoisted "return " transpiled ";\n})()")
                              :else (ast/raw @hoisted transpiled))
                 jsx (:jsx @(:ns-state opts))
                 _ (when (and jsx jsx-runtime)
                     (let [jsx-name (str "jsx" (if jsx-dev "DEV" ""))
                           jsxs-name (str "jsx" (if jsx-dev "" "s") (if jsx-dev "DEV" ""))
                           jsx-package (let [pkg (str (:import-source jsx-runtime "react")
                                                      (if jsx-dev "/jsx-dev-runtime" "/jsx-runtime"))]
                                         (get import-maps pkg pkg))]
                       (swap! imports str
                              ;; REPL evaluates plain JS, so dynamic await-import;
                              ;; otherwise a static import (no top-level await, which
                              ;; bundlers' default targets reject).
                              (if repl?
                                (format "var {%s: _jsx, %s: _jsxs, Fragment: _Fragment } = await import('%s');\n"
                                        jsx-name jsxs-name jsx-package)
                                (format "import {%s as _jsx, %s as _jsxs, Fragment as _Fragment } from '%s';\n"
                                        jsx-name jsxs-name jsx-package)))))
                 _ (when @need-html-import
                     (swap! imports str
                            (let [html-pkg "squint-cljs/src/squint/html.js"
                                  html-pkg (get import-maps html-pkg html-pkg)]
                                (if repl?
                                  (format "var squint_html = await import('%s');\n" html-pkg)
                                  (format "import * as squint_html from '%s';\n" html-pkg)))))
                 _ (when @need-multi-import
                     (swap! imports str
                            (let [multi-pkg "squint-cljs/src/squint/multi.js"
                                  multi-pkg (get import-maps multi-pkg multi-pkg)]
                                (if repl?
                                  (format "var squint_multi = await import('%s');\n" multi-pkg)
                                  (format "import * as squint_multi from '%s';\n" multi-pkg)))))
                 _ (when @need-record-import
                     (swap! imports str
                            (let [record-pkg "squint-cljs/src/squint/record.js"
                                  record-pkg (get import-maps record-pkg record-pkg)]
                              (if repl?
                                (format "var squint_record = await import('%s');\n" record-pkg)
                                (format "import * as squint_record from '%s';\n" record-pkg)))))
                 pragmas (:js @pragmas)
                 imports (when-not elide-imports @imports)
                 public-vars (get-in @(:ns-state opts) [(cc/current-ns opts) :vars] #{})
                 var-renames (get-in @(:ns-state opts) [(cc/current-ns opts) :var-renames] {})
                 exports (when-not elide-exports
                           (str
                            (when-let [vars (disj public-vars "default$")]
                              (when (seq vars)
                                (if false #_repl?
                                  (str/join "\n"
                                            (map (fn [var]
                                                   (str "export " var ";"))
                                                 vars))
                                  (format "\nexport { %s }\n"
                                          (str/join ", "
                                                    ;; a var renamed to dodge an alias collision is
                                                    ;; exported back under its real name
                                                    (map (fn [v]
                                                           (if-let [r (get var-renames v)]
                                                             (str r " as " v)
                                                             v))
                                                         vars))))))
                            (when (contains? public-vars "default$")
                              "export default default$\n")))
                 source-map (:source-map opts)
                 prefix (str pragmas imports)
                 {body :js segments :segments} (if source-map
                                                 (ast/generate-with-map transpiled)
                                                 {:js (str transpiled)})
                 segments (when source-map (sm/shift-segments segments prefix))]
             (cond-> (assoc opts
                            :pragmas pragmas
                            :imports imports
                            :exports exports
                            :used-core-vars @core-var-uses
                            :body body
                            :javascript (str prefix body exports)
                            :jsx jsx
                            :ns (cc/current-ns opts)
                            :ns-state (:ns-state opts))
               source-map
               (assoc :source-map-segments segments
                      :source-map-json (let [{:keys [file source source-content]}
                                             (when (map? source-map) source-map)]
                                         (sm/encode segments
                                                    {:file file
                                                     :sources [(or source "")]
                                                     :sources-content [(or source-content
                                                                           (when (string? s) s))]}))))))))

#?(:cljs
   (defn- macros-opt->symbol-keys
     [macros-map]
     (into {}
           (map (fn [[ns-k inner]]
                  [(symbol (name ns-k))
                   (into {}
                         (map (fn [[macro-k macro-fn]]
                                [(symbol (name macro-k)) macro-fn])
                              inner))]))
           macros-map)))

#?(:cljs
   (defn clj-ize-opts [opts]
     (let [opts (js->clj opts :keywordize-keys true)]
       (cond-> opts
         (:context opts) (update :context keyword)
         (:ns opts) (update :ns symbol)
         (:elide_imports opts) (assoc :elide-imports (:elide_imports opts))
         (:elide_exports opts) (assoc :elide-exports (:elide_exports opts))
         (:macros opts) (update :macros macros-opt->symbol-keys)))))

#?(:cljs
   (defn compileStringEx [s opts state]
     (let [res (try (compile* s (clj-ize-opts opts) (clj-ize-opts state))
                    (catch ExceptionInfo e
                      (throw (doto (js/Error. (ex-message e) #js {:cause e})
                               (unchecked-set "data" (clj->js (ex-data e) :keyword-fn #(subs (str %) 1)))))))]
       (clj->js res))))

(defn compile-string
  ([s] (compile-string s nil))
  ([s opts]
   (let [opts #?(:cljs (if (object? opts)
                         (clj-ize-opts opts)
                         opts)
                 :default opts)
         {:keys [javascript]}
         (compile* s opts)]
     javascript)))

(def ^{:deprecated "0.11.189"
       :doc "Deprecated alias for `transpile*`."}
  transpile-string* transpile*)

(def ^{:deprecated "0.11.189"
       :doc "Deprecated alias for `compile*`."}
  compile-string* compile*)
