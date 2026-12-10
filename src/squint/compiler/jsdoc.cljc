(ns squint.compiler.jsdoc
  "JSDoc type annotations, emitted from type tags under the :jsdoc option, so
  that `tsc --checkJs` can check the output."
  (:require [clojure.string :as str]))

;; Tags squint reads as value types. js and coll name no TypeScript type.
(def ^:private squint-tag-types
  '{js nil
    coll nil
    array "any[]"
    set "Set<any>"
    object "Record<string, any>"})

(defn tag->type
  "Returns the TypeScript type named by tag, or nil if it names none. A string
  tag is a type written out, e.g. \"Array<number>\"."
  [tag]
  (cond
    (string? tag) tag
    (contains? squint-tag-types tag) (squint-tag-types tag)
    (symbol? tag) (case (namespace tag)
                    nil (str tag)
                    "js" (name tag)
                    nil)))

(defn param-type
  "Returns the TypeScript type of a parameter from its metadata m: the
  :squint.compiler/jsdoc-type squint set, else the type named by its tag.
  A :squint.compiler/jsdoc-type of nil means no type."
  [m]
  (if (contains? m :squint.compiler/jsdoc-type)
    (:squint.compiler/jsdoc-type m)
    (tag->type (:tag m))))

(defn type-comment
  "Returns the comment that gives the expression or parameter after it type t."
  [t]
  (str "/** @type {" t "} */ "))

(defn fn-comment
  "Returns the comment that goes before a function expression, or nil if it
  would be empty. template is a sequence of type parameter names, and returns
  is the return type."
  [{:keys [template returns]}]
  (let [tags (cond-> []
               (seq template) (conj (str "@template " (str/join ", " template)))
               returns (conj (str "@returns {" returns "}")))]
    (when (seq tags)
      (str "/** " (str/join " " tags) " */ "))))
