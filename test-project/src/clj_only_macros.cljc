(ns clj-only-macros)

#?(:clj (defmacro clj-only [x] x))

#_:clj-kondo/ignore
(defn not-in-sci [] (UnresolvableClass. 1))

(defn hello [] "clj-only-macros: hello")
