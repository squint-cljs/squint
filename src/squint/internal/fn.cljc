;; Adapted from CLJS core.cljc. Original copyright notice:

;;   Copyright (c) Rich Hickey. All rights reserved.  The use and distribution
;;   terms for this software are covered by the Eclipse Public License
;;   1.0 (http://opensource.org/licenses/eclipse-1.0.php) which can be found in
;;   the file epl-v10.html at the root of this distribution.  By using this
;;   software in any fashion, you are agreeing to be bound by the terms of this
;;   license.  You must not remove this notice, or any other, from this
;;   software.

(ns squint.internal.fn
  {:clj-kondo/config '{:linters {:discouraged-var {clojure.core/gensym {:level :off}}}}}
  (:refer-clojure :exclude [munge])
  (:require [squint.compiler.jsdoc :as jsdoc]
            [squint.compiler.utils :refer [munge]]
            [squint.internal.destructure :refer [mark-rest-args]]))

#?(:cljs (def Exception js/Error))

(defn maybe-destructured
  "Returns (params & body) with each destructuring param replaced by a gensym
  that body destructures in a let. The gensym takes the param's tag as its
  :squint.compiler/jsdoc-tag. A keys-only map tagged ^js stays a JS
  destructuring pattern."
  [params body]
  (if (every? symbol? params)
    (cons params body)
    (loop [params params
           new-params (with-meta [] (meta params))
           lets []]
      (if params
        (if (symbol? (first params))
          (recur (next params) (conj new-params (first params)) lets)
          (let [fparam (first params)]
            (if (and (map? fparam)
                     (let [m (meta fparam)]
                       (and (not (:as fparam))
                            (or (:js m)
                                (= 'js (:tag m)))
                            (:keys fparam)
                            (empty? (dissoc fparam :keys)))))
              (recur (next params)
                     (conj new-params fparam)
                     lets)
              ;; the gensym takes the param's tag as its JSDoc tag only, as a :tag would change how the let reads it
              (let [tag (jsdoc/binding-tag (meta fparam))
                    gparam (cond-> (gensym "p__")
                             tag (with-meta {:squint.compiler/jsdoc-tag tag}))]
                (recur (next params) (conj new-params gparam)
                       (-> lets (conj fparam) (conj gparam)))))))
        `(~new-params
          (let ~lets
            ~@body))))))

(defn- nil-rest
  "Returns rest-target with the JSDoc tag of an impl's rest param under
  :jsdoc: the impl receives nil instead of an empty rest."
  [env rest-target]
  (if-let [t (when (:jsdoc env)
               (jsdoc/tag->type (jsdoc/aliases env) (:type-params env) (:tag (meta rest-target))))]
    (vary-meta rest-target assoc :squint.compiler/jsdoc-tag (str t " | null"))
    rest-target))

(defn- facade-template
  "Returns the js* template of the IIFE that builds the facade of a fn with
  call signatures sigs. Under :jsdoc it casts the IIFE to the type of sigs,
  see jsdoc/signature-type."
  [env template sigs]
  (if (:jsdoc env)
    (str (jsdoc/type-comment
          (jsdoc/signature-type (partial jsdoc/tag->type (jsdoc/aliases env) (:type-params env)) template sigs))
         "(/* @__PURE__ */ ~{})")
    "/* @__PURE__ */ ~{}"))

;; under :jsdoc the facade's binding, this and args are any, as the type of the fn is cast from outside
(def ^:private facade-fn-meta {:squint.compiler/jsdoc-this "any"})

(defn- facade-param [sym]
  (with-meta sym {:squint.compiler/jsdoc-tag "any"}))

(defn- facade-rest-param [sym]
  (with-meta (symbol (str "..." sym)) {:squint.compiler/jsdoc-tag "any[]"}))

(defn- stash-variadic
  "Returns the form that stashes the variadic impl under the
  squint$lang$variadic property of the facade f, for apply."
  [env f impl]
  `(cljs.core/unchecked-set ~(if (:jsdoc env) `(cljs.core/js* "/** @type {any} */ (~{})" ~f) f)
                            "squint$lang$variadic" ~impl))

(defn- multi-arity-fn [name meta fdecl env]
  ;; native arity dispatch: each arity gets its own impl fn (which does its own
  ;; param destructuring); the facade switches on args.length and passes RAW
  ;; args through to the impl (splicing destructuring forms into the call would
  ;; emit them as literals - see variadic-fn). The variadic arity uses a native
  ;; rest slice and is stashed under squint$lang$variadic so apply can dispatch
  ;; it lazily. @__PURE__ keeps the whole def droppable when unused.
  (let [async (:async meta)
        gen (:gen meta)
        returns (::returns meta)
        template (::template meta)
        this (:squint.compiler/jsdoc-this meta)
        fmeta (cond-> {:async async :gen gen}
                template (assoc ::template template)
                this (assoc :squint.compiler/jsdoc-this this))
        name (or name (gensym "f"))
        args-sym (gensym "args")
        rest-sym (gensym "rest")
        methods (mapv (fn [[sig & body]]
                        (let [variadic? (boolean (some '#{&} sig))
                              clean (vec (remove '#{&} sig))
                              sig-meta (clojure.core/meta sig)]
                          {:body body
                           :sig-meta (cond-> sig-meta
                                       returns (assoc :tag (jsdoc/return-tag sig returns)))
                           :variadic? variadic?
                           :impl-sym (gensym "impl")
                           :fixed (if variadic? (subvec clean 0 (dec (count clean))) clean)
                           :rest (when variadic? (peek clean))
                           :rest-target (when variadic? (nil-rest env (mark-rest-args (peek clean))))})) ; ADR 0008
                      fdecl)
        variadic (first (filter :variadic? methods))
        maxfa (when variadic (count (:fixed variadic)))
        impl-binds (mapcat (fn [m]
                             [(:impl-sym m)
                              (with-meta
                                `(fn ~(with-meta (vec (concat (:fixed m) (when (:rest-target m) [(:rest-target m)])))
                                        (:sig-meta m))
                                   ~@(:body m))
                                fmeta)])
                           methods)
        arg-refs (fn [n] (map (fn [i] `(aget ~args-sym ~i)) (range n)))
        this-sym (gensym "self")
        ;; forward `this` via .call so deftype protocol methods, whose
        ;; bodies bind self__ from `this`, work with multiple arities
        fixed-cases (mapcat (fn [m]
                              (let [c (count (:fixed m))]
                                [c `(.call ~(:impl-sym m) ~this-sym ~@(arg-refs c))]))
                            (remove :variadic? methods))
        default-case (if variadic
                       `(let [~rest-sym (.slice ~args-sym ~maxfa)]
                          (.call ~(:impl-sym variadic) ~this-sym ~@(arg-refs maxfa)
                                 (if (zero? (.-length ~rest-sym)) nil ~rest-sym)))
                       `(throw (js/Error. (str "Invalid arity: " (.-length ~args-sym)))))]
    ;; the name is bound before the arity impls, like CLJS, so they see it as a local
    `(cljs.core/js* ~(facade-template env template
                                      (map (fn [m]
                                             {:params (:fixed m)
                                              :rest (:rest m)
                                              :returns (:tag (:sig-meta m))})
                                           methods))
       (let [~(with-meta name {:mutable true :squint.compiler/jsdoc-tag "any"}) nil
             ~@impl-binds]
         (set! ~(jsdoc/untag name) ~(with-meta
                        `(fn [~(facade-rest-param args-sym)]
                           (cljs.core/this-as ~this-sym
                             (case (.-length ~args-sym)
                               ~@fixed-cases
                               ~default-case)))
                        facade-fn-meta))
         ~@(when variadic
             [(stash-variadic env (jsdoc/untag name) (:impl-sym variadic))])
         ~(jsdoc/untag name)))))

(defn- variadic-fn? [fdecl]
  (and (= 1 (count fdecl))
       (some '#{&} (ffirst fdecl))))

(defn- variadic-fn [name meta [[arglist & body] :as _fdecl] env]
  (let [async (:async meta)
        gen (:gen meta)
        returns (jsdoc/return-tag arglist (::returns meta))
        template (::template meta)
        ;; no-rename so the recursive self-reference from impl resolves
        name (with-meta (munge (or name (gensym "f")))
               {:squint.compiler/no-rename true :squint.compiler/jsdoc-tag "any" :async async :gen gen})
        sig (vec (remove '#{&} arglist))
        fixed (subvec sig 0 (dec (count sig)))
        rest-target (nil-rest env (mark-rest-args (peek sig))) ; ADR 0008
        ;; the facade takes plain params and passes them through; impl does any
        ;; destructuring. Splicing the fixed params (which may be destructuring
        ;; forms) into the impl CALL would emit them as literals, not values.
        fixed-syms (mapv (fn [_] (facade-param (gensym "arg"))) fixed)
        rest-sym (gensym "rest")
        impl (gensym "impl")
        this (:squint.compiler/jsdoc-this meta)
        fmeta (cond-> {:async async :gen gen}
                template (assoc ::template template)
                this (assoc :squint.compiler/jsdoc-this this))]
    ;; native rest params for direct calls; the seq-taking impl is stashed under
    ;; the squint$lang$variadic property so apply can pass an unrealized rest seq
    ;; (lazy, no spread). empty rest -> nil (CLJS-compat). @__PURE__ keeps the def
    ;; droppable when unused. only impl carries :async/:gen (it holds the
    ;; body/yields); the facade is a plain fn returning impl's result.
    `(cljs.core/js* ~(facade-template env template
                                      [{:params fixed :rest (peek sig) :returns returns}])
       (let [~impl ~(with-meta `(fn ~(cond-> (conj fixed rest-target)
                                       returns (with-meta {:tag returns}))
                                   ~@body)
                      fmeta)
             ~name ~(with-meta
                      `(fn [~@fixed-syms ~(facade-rest-param rest-sym)]
                         (cljs.core/this-as self#
                           (.call ~impl self# ~@fixed-syms
                                  (if (zero? (.-length ~rest-sym)) nil ~rest-sym))))
                      facade-fn-meta)]
         ~(stash-variadic env name impl)
         ~name))))

(defn core-fn
  [&form &env & sigs]
  (let [name (if (symbol? (first sigs)) (first sigs) nil)
        sigs (if name (next sigs) sigs)
        sigs (if (vector? (first sigs))
               (list sigs)
               (if (seq? (first sigs))
                 sigs
                 ;; Assume single arity syntax
                 (throw (Exception.
                         (if (seq sigs)
                           (str "Parameter declaration "
                                (first sigs)
                                " should be a vector")
                           "Parameter declaration missing")))))
        psig (fn* [sig]
                  ;; Ensure correct type before destructuring sig
                  (when (not (seq? sig))
                    (throw (Exception.
                            (str "Invalid signature " sig
                                 " should be a list"))))
                  (let [[params & body] sig
                        _ (when (not (vector? params))
                            (throw (Exception.
                                    (if (seq? (first sigs))
                                      (str "Parameter declaration " params
                                           " should be a vector")
                                      (str "Invalid signature " sig
                                           " should be a list")))))
                        conds (when (and (next body) (map? (first body)))
                                (first body))
                        body (if conds (next body) body)
                        conds (or conds (meta params))
                        pre (:pre conds)
                        post (:post conds)
                        body (if post
                               `((let [~'% ~(if (< 1 (count body))
                                              `(do ~@body)
                                              (first body))]
                                   ~@(map (fn* [c] `(assert ~c)) post)
                                   ~'%))
                               body)
                        body (if pre
                               (concat (map (fn* [c] `(assert ~c)) pre)
                                       body)
                               body)]
                    (maybe-destructured params body)))
        m (meta name)
        mf (merge (meta &form) (meta (first &form)))
        async? (:async mf)
        gen? (:gen mf)
        m (cond-> m
            async? (assoc :async true)
            gen? (assoc :gen true))
        ;; the arities take their return type and :template from the name, or from a defn through mf, and the type of this from mf
        facade-meta (assoc m
                           ::returns (or (:tag m) (when (::def mf) (:tag mf)))
                           ::template (or (:template m) (::template mf))
                           :squint.compiler/jsdoc-this (:squint.compiler/jsdoc-this mf))
        new-sigs (map psig sigs)
        env (jsdoc/add-type-params &env (::template facade-meta))]
    (cond
      (< 1 (count sigs))
      (multi-arity-fn name facade-meta sigs env)
      (variadic-fn? sigs)
      (variadic-fn name facade-meta sigs env)
      :else
      (with-meta
        (if name
          (list* 'fn* name new-sigs)
          (cons 'fn* new-sigs))
        (merge mf m)))))

(defn
  ^{:doc "Same as (def name (core/fn [params* ] exprs*)) or (def
    name (core/fn ([params* ] exprs*)+)) with any doc-string or attrs added
    to the var metadata. prepost-map defines a map with optional keys
    :pre and :post that contain collections of pre or post conditions."
    :arglists '([name doc-string? attr-map? [params*] prepost-map? body]
                [name doc-string? attr-map? ([params*] prepost-map? body)+ attr-map?])}
  core-defn [_&form _&env name & fdecl]
  ;; Note: Cannot delegate this check to def because of the call to (with-meta name ..)
  (if (instance? #?(:clj clojure.lang.Symbol :cljs Symbol) name)
    nil
    (throw
     #?(:clj (IllegalArgumentException. "First argument to defn must be a symbol")
        :cljs (js/Error. "First argument to defn must be a symbol"))))
  (let [m (if (string? (first fdecl))
            {:doc (first fdecl)}
            {})
        fdecl (if (string? (first fdecl))
                (next fdecl)
                fdecl)
        m (if (map? (first fdecl))
            (conj m (first fdecl))
            m)
        fdecl (if (map? (first fdecl))
                (next fdecl)
                fdecl)
        fdecl (if (vector? (first fdecl))
                (list fdecl)
                fdecl)
        m (if (map? (last fdecl))
            (conj m (last fdecl))
            m)
        fdecl (if (map? (last fdecl))
                (butlast fdecl)
                fdecl)
        ;; record arglists in the var metadata (fdecl is normalized above to a
        ;; seq of arities, each (params & body)), so nREPL info/eldoc can read
        ;; them back from ns-state. Inert for emission (name emits via munge).
        m (conj {:arglists (apply list (map first fdecl))} m)
        m (conj (if (meta name) (meta name) {}) m)]
    (list 'def (with-meta name m)
          ;; The fn value only needs the ::def marker and codegen hints; var
          ;; metadata like :arglists/:doc belongs on the name, not the fn value
          ;; (it would otherwise surface as runtime metadata via with-meta).
          (with-meta (cons `fn fdecl)
            (cond-> (assoc (select-keys m [:async :gen :tag]) ::def true)
              (:template m) (assoc ::template (:template m)))))))

(defn core-defn- [_&form _&env name & args]
  `(clojure.core/defn ~(vary-meta name assoc :private true) ~@args))

(defn core-defmacro
  "Like defn, but the resulting function name is declared as a
  macro and will be used as a macro by the compiler when it is
  called."
  {:arglists '([name doc-string? attr-map? [params*] body]
               [name doc-string? attr-map? ([params*] body)+ attr-map?])}
  [_&form _&env name & args]
  (let [prefix (loop [p (list (vary-meta name assoc :macro true)) args args]
                 (let [f (first args)]
                   (if (string? f)
                     (recur (cons f p) (next args))
                     (if (map? f)
                       (recur (cons f p) (next args))
                       p))))
        fdecl (loop [fd args]
                (if (string? (first fd))
                  (recur (next fd))
                  (if (map? (first fd))
                    (recur (next fd))
                    fd)))
        fdecl (if (vector? (first fdecl))
                (list fdecl)
                fdecl)
        add-implicit-args (fn [fd]
                            (let [args (first fd)]
                              (cons (vec (cons '&form (cons '&env args))) (next fd))))
        add-args (fn [acc ds]
                   (if (nil? ds)
                     acc
                     (let [d (first ds)]
                       (if (map? d)
                         (conj acc d)
                         (recur (conj acc (add-implicit-args d)) (next ds))))))
        fdecl (seq (add-args [] fdecl))
        decl (loop [p prefix d fdecl]
               (if p
                 (recur (next p) (cons (first p) d))
                 d))]
    (cons `defn decl)))
