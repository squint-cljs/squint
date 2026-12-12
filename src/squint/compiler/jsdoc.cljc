(ns squint.compiler.jsdoc
  "JSDoc type annotations, emitted from type tags under the :jsdoc option, so
  that `tsc --checkJs` can check the output."
  (:refer-clojure :exclude [munge])
  (:require [clojure.string :as str]
            [squint.compiler.utils :refer [munge]]))

(defn aliases
  "Returns the type aliases of the current namespace, or nil if it has none.
  Each maps the alias of a JavaScript module, given with :as in :require or
  :require-types, to the identifier its types are in scope as."
  [env]
  (let [st (some-> (:ns-state env) deref)]
    (get-in st [(:current st) :jsdoc-aliases])))

(defn add-type-params
  "Returns env with the type parameter names template, which a fn declares
  with :template, added to the set under :type-params that callers pass to
  tag->type."
  [env template]
  (cond-> env
    (seq template) (update :type-params (fnil into #{}) template)))

(defn tag->type
  "Returns the TypeScript type named by tag, or nil if it names none. A string
  tag is a type written out, e.g. \"Array<number>\". A symbol tag names a
  type only if it is a TypeScript basic type such as number, squint's own
  array, set or object, a global type qualified with js, e.g. js/HTMLElement,
  a type of a module qualified with an alias in aliases, e.g. t/User, or a
  type parameter in the set type-params."
  [aliases type-params tag]
  (cond
    (string? tag) tag
    (symbol? tag) (case tag
                    (number string boolean any unknown bigint symbol null undefined void never) (str tag)
                    array "any[]"
                    set "Set<any>"
                    object "Record<string, any>"
                    (let [ns (namespace tag)]
                      (cond
                        (nil? ns) (when (contains? type-params tag) (str tag))
                        (= "js" ns) (name tag)
                        :else (when-let [a (get aliases (symbol ns))]
                                (str a "." (name tag))))))))

(defn binding-tag
  "Returns the tag that types a parameter or local with metadata m under
  :jsdoc: the :squint.compiler/jsdoc-tag squint set on a generated binding,
  else its :tag."
  [m]
  (or (:squint.compiler/jsdoc-tag m) (:tag m)))

(defn untag
  "Returns the binding symbol sym without its tag, for code that uses the
  binding as a reference: a binding's tag declares its type, and under :jsdoc
  a tag on a reference casts it."
  [sym]
  (vary-meta sym dissoc :tag))

(defn return-tag
  "Returns the tag that declares the return type of the arity of a fn with
  the argument vector params, where tag is the tag on the fn's name: a tag on
  params overrides tag."
  [params tag]
  (or (:tag (meta params)) tag))

(defn box-type
  "Returns the type of the box a dynamic var holds its value of type t in, or
  nil if t is nil."
  [t]
  (when t (str "{val: " t "}")))

(defn type-comment
  "Returns the comment that gives the expression or parameter after it type t."
  [t]
  (str "/** @type {" t "} */ "))

(defn any-cast
  "Returns form cast to any under :jsdoc, else form. Squint uses it for
  generated code that tsc can't type, such as a lookup under null or under a
  symbol."
  [env form]
  (if (:jsdoc env)
    (list 'cljs.core/js* (str (type-comment "any") "(~{})") form)
    form))

(defn fn-comment
  "Returns the comment that goes before a function expression, or nil if it
  would be empty. this is the type of this, template is a sequence of type
  parameter names, and returns is the return type."
  [{:keys [this template returns]}]
  (let [tags (cond-> []
               this (conj (str "@this {" this "}"))
               (seq template) (conj (str "@template " (str/join ", " template)))
               returns (conj (str "@returns {" returns "}")))]
    (when (seq tags)
      (str "/** " (str/join " " tags) " */ "))))

(defn param-names
  "Returns a distinct name for each binding form in params: its munged name,
  or p and its index for a destructuring form."
  [params]
  (first (reduce (fn [[names seen] [i p]]
                   (let [n (if (symbol? p) (str (munge p)) (str "p" i))
                         n (if (seen n) (str n "_" i) n)]
                     [(conj names n) (conj seen n)]))
                 [[] #{}]
                 (map-indexed vector params))))

(defn signature-type
  "Returns the type of a fn with call signatures sigs, where type-of returns
  the type a tag names, or nil. A signature is a map with :params, the fixed
  binding forms, :rest, the rest binding form or nil, and :returns, the return
  tag. Each signature takes the type parameters template. A param or return
  whose tag names no type is any."
  [type-of template sigs]
  (let [param-type (fn [p default] (or (type-of (:tag (meta p))) default))
        tparams (when (seq template) (str "<" (str/join ", " template) ">"))
        call (fn [{:keys [params rest returns]}]
               (let [names (param-names (cond-> (vec params) rest (conj rest)))
                     fixed (map (fn [n p] (str n ": " (param-type p "any"))) names params)
                     ps (cond-> (vec fixed)
                          rest (conj (str "..." (peek names) ": " (param-type rest "any[]"))))]
                 [(str tparams "(" (str/join ", " ps) ")")
                  (or (type-of returns) "any")]))
        calls (map call sigs)]
    (if (= 1 (count calls))
      (let [[ps ret] (first calls)]
        (str ps " => " ret))
      (str "{" (str/join "; " (map (fn [[ps ret]] (str ps ": " ret)) calls)) "}"))))
