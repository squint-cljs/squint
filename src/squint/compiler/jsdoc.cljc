(ns squint.compiler.jsdoc
  "JSDoc type annotations, emitted from type tags under the :jsdoc option, so
  that `tsc --checkJs` can check the output."
  (:refer-clojure :exclude [munge])
  (:require [clojure.string :as str]
            [squint.compiler.utils :refer [munge]]))

(defn aliases
  "Returns the type aliases of the current namespace, or nil without the :jsdoc
  option. Each maps the alias of a JavaScript module, given with :as in
  :require or :require-types, to the identifier its types are in scope as."
  [env]
  (when (:jsdoc env)
    (let [st (some-> (:ns-state env) deref)]
      (or (get-in st [(:current st) :jsdoc-aliases]) {}))))

(defn tag->type
  "Returns the TypeScript type named by tag, or nil if it names none. A string
  tag is a type written out, e.g. \"Array<number>\". Squint's own tags array,
  set and object name a fixed type, and js, coll and the ClojureScript tags
  clj, not-native, seq, clj-nil and ignore name none. A symbol tag qualified
  with an alias in aliases, e.g. t/User, names a type of that module."
  [aliases tag]
  (cond
    (string? tag) tag
    (symbol? tag) (case tag
                    array "any[]"
                    set "Set<any>"
                    object "Record<string, any>"
                    (js coll) nil
                    (clj not-native seq clj-nil ignore) nil
                    (let [ns (namespace tag)]
                      (cond
                        (nil? ns) (str tag)
                        (= "js" ns) (name tag)
                        :else (when-let [a (get aliases (symbol ns))]
                                (str a "." (name tag))))))))

(defn binding-type
  "Returns the TypeScript type of a parameter or local from its metadata m:
  the :squint.compiler/jsdoc-type that squint set, else the type its tag names.
  A :squint.compiler/jsdoc-type of nil means no type."
  [aliases m]
  (if (contains? m :squint.compiler/jsdoc-type)
    (:squint.compiler/jsdoc-type m)
    (tag->type aliases (:tag m))))

(defn box-type
  "Returns the type of the box a dynamic var holds its value of type t in, or
  nil if t is nil."
  [t]
  (when t (str "{val: " t "}")))

(defn type-comment
  "Returns the comment that gives the expression or parameter after it type t."
  [t]
  (str "/** @type {" t "} */ "))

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
  "Returns the type of a fn with call signatures sigs. A signature is a map
  with :params, the fixed binding forms, :rest, the rest binding form or nil,
  and :returns, the return tag. Each signature takes the type parameters
  template. An untagged param or return is any."
  [aliases template sigs]
  (let [type-of (fn [p default] (or (tag->type aliases (:tag (meta p))) default))
        tparams (when (seq template) (str "<" (str/join ", " template) ">"))
        call (fn [{:keys [params rest returns]}]
               (let [names (param-names (cond-> (vec params) rest (conj rest)))
                     fixed (map (fn [n p] (str n ": " (type-of p "any"))) names params)
                     ps (cond-> (vec fixed)
                          rest (conj (str "..." (peek names) ": " (type-of rest "any[]"))))]
                 [(str tparams "(" (str/join ", " ps) ")")
                  (or (tag->type aliases returns) "any")]))
        calls (map call sigs)]
    (if (= 1 (count calls))
      (let [[ps ret] (first calls)]
        (str ps " => " ret))
      (str "{" (str/join "; " (map (fn [[ps ret]] (str ps ": " ret)) calls)) "}"))))
