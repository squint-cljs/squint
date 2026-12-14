(ns squint.internal.node.check
  "`squint check`: runs the project's TypeScript compiler over compiled JS and
  reports each diagnostic at the source position the JS file's source map gives."
  (:require
   ["child_process" :as cproc]
   ["fs" :as fs]
   ["module" :as module]
   ["path" :as path]
   ["readline" :as readline]
   [squint.compiler.source-map :as sm]
   [squint.internal.cli-common :as cli-common]
   [squint.internal.node.utils :as utils]))

(defn- resolve-tsc
  "Returns the path of the tsc script that dir resolves `typescript` to, or nil."
  [dir]
  (try
    (.resolve (module/createRequire (path/join dir "noop.js")) "typescript/bin/tsc")
    (catch :default _ nil)))

(defn- source-map-file
  "Returns the path of the source map of JS file f: the file its last
  sourceMappingURL comment names, else f.map."
  [f]
  (if-let [url (some-> (re-seq #"//# sourceMappingURL=(\S+)" (fs/readFileSync f "utf-8"))
                       last
                       second)]
    (path/resolve (path/dirname f) url)
    (str f ".map")))

(defn- read-source-map
  "Returns {:sources :segments} of the source map of JS file f, with sources
  as absolute paths, or nil if f has no readable source map."
  [f]
  (try
    (let [map-file (source-map-file f)
          m (js/JSON.parse (fs/readFileSync map-file "utf-8"))
          dir (path/resolve (path/dirname map-file) (or (.-sourceRoot m) ""))]
      {:sources (mapv #(path/resolve dir %) (.-sources m))
       :segments (sm/decode-mappings (.-mappings m))})
    (catch :default _ nil)))

(def ^:private diagnostic-re
  ;; file(line,col): error TS2345: message
  #"^(\S.*?)\((\d+),(\d+)\): (\w+ TS\d+: .*)$")

(defn- map-diagnostic-line
  "Returns line of tsc output, a diagnostic at a mapped position, as
  `path:line:col - message` at its source position, or any other line
  unchanged. source-map returns read-source-map's result for a JS path."
  [source-map cwd line]
  (or (when-let [[_ file l c message] (re-matches diagnostic-re line)]
        (let [{:keys [sources segments]} (source-map (path/resolve cwd file))]
          (when-let [[_ _ sl sc si] (sm/segment-at segments (dec (js/parseInt l 10)) (dec (js/parseInt c 10)))]
            (when-let [source (get sources si)]
              (str (utils/url-path cwd source) ":" (inc sl) ":" (inc sc) " - " message)))))
      line))

(defn- run-tsc
  "Runs tsc with args, calling on-line with each line it prints to stdout.
  Returns a promise of its exit code."
  [tsc args on-line]
  (js/Promise.
   (fn [resolve reject]
     (let [child (cproc/spawn js/process.execPath (into-array (cons tsc args))
                              #js {:stdio #js ["inherit" "pipe" "inherit"]})
           lines (readline/createInterface #js {:input (.-stdout child) :crlfDelay js/Infinity})
           closed (js/Promise. (fn [resolve] (.on lines "close" resolve)))]
       (.on lines "line" on-line)
       (.on child "error" reject)
       (.on child "close" (fn [code]
                            (.then closed #(resolve (or code 1)))))))))

(defn check
  "Runs tsc with --noEmit --pretty false, -p project if given, and extra-args.
  Prints its output with diagnostics mapped to their sources, and a hint on
  stderr when a diagnostic's JS file has no source map, and sets the exit code
  to tsc's."
  [{:keys [project]} extra-args]
  (let [cwd (js/process.cwd)]
    (if-let [tsc (resolve-tsc cwd)]
      (let [found-js-file-without-map (atom false)
            source-map (memoize (fn [file]
                                  (let [decoded-map (read-source-map file)]
                                    (when (and (nil? decoded-map)
                                               (contains? #{".js" ".mjs" ".cjs" ".jsx"} (path/extname file)))
                                      (reset! found-js-file-without-map true))
                                    decoded-map)))
            args (concat ["--noEmit" "--pretty" "false"]
                         (when project ["-p" project])
                         extra-args)]
        (-> (run-tsc tsc args #(println (map-diagnostic-line source-map cwd %)))
            (.then (fn [code]
                     (when @found-js-file-without-map
                       (js/console.error "Diagnostics in JS files without a source map keep their JS positions. If squint compiled those files, compile them with --source-map to report .cljs positions."))
                     (set! (.-exitCode js/process) code)))
            (.catch cli-common/exit-on-error)))
      (cli-common/err-exit! (str "Cannot find TypeScript from " cwd
                                 ". Install it with: npm install --save-dev typescript")))))

(def check-spec
  {:project {:desc "Path to tsconfig.json or its directory, passed to tsc -p"
             :ref "<tsconfig>"
             :alias :p
             :coerce :string}})

(def check-cmd
  {:cmds ["check"]
   :doc "Type-check compiled JS with tsc, reporting source positions."
   :spec check-spec
   :order [:project :help]
   :epilog (str "Arguments after -- go to tsc.\n"
                "Checks the JS and source maps that `compile --source-map` or `watch` wrote; it does not compile.")
   :fn (fn [{:keys [opts args]}]
         (check opts args))})
