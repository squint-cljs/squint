(ns demo)

(defn greet ^{:ts "string"}
  [^{:ts "{name: string, title?: string | null}"} user]
  (str (:title user) " " (:name user)))

(greet {:name "Rich"})
(greet {:name 42})

(defn title-length ^{:ts "number"}
  [^{:ts "{name: string, title?: string | null}"} user]
  (+ (.-length (:title user))
     (.-length (:nmae user))))

(defn shout ^{:ts "number"}
  [^{:ts "string | null"} s]
  (when s (.toUpperCase s)))
