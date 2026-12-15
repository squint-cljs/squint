(ns demo)

(defn greet ^{:ts/type string}
  [^{:ts/type {:name string :title [? string]}} user]
  (str (:title user) " " (:name user)))

(greet {:name "Rich"})
(greet {:name 42})

(defn title-length ^{:ts/type number}
  [^{:ts/type {:name string :title [? string]}} user]
  (+ (.-length (:title user))
     (.-length (:nmae user))))

(defn shout ^{:ts/type number}
  [^{:ts/type [or string nil]} s]
  (when s (.toUpperCase s)))
