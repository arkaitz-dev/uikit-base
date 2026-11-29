(ns dev.arkaitz.uikit-base.gallery-test
  (:require [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.gallery :as gallery]
            [ring.mock.request :as mock]))

(def ^:private source (slurp (io/resource "dev/arkaitz/uikit_base/gallery.clj")))

(defn- components
  "Every public function of the components' namespace, by name."
  []
  (require 'dev.arkaitz.uikit-base)
  (set (for [[n v] (ns-publics 'dev.arkaitz.uikit-base) :when (fn? @v)] (name n))))

(deftest every-public-component-is-in-the-gallery
  (let [all  (components)
        used (set (map second (re-seq #"\(ui/([a-z][a-z-]*)" source)))]
    (is (< 30 (count all)) "witness: the components were found")
    (is (= #{} (set/difference all used)) "components the gallery never draws")
    (is (= #{} (set/difference used all)) "names the gallery calls that are no public component")))

(defn- served [lang]
  ((gallery/handler) (-> (mock/request :get "/") (mock/header "accept-language" lang))))

(deftest the-gallery-is-served-under-the-templates-policy-and-breaks-none-of-it
  (doseq [lang ["en" "es"]]
    (let [{:keys [status headers body]} (served lang)
          policy (get headers "Content-Security-Policy")
          nonce  (second (re-find #"'nonce-([^']+)'" (str policy)))]
      (is (= 200 status) lang)
      (is (some? nonce) "witness: the policy carries this request's nonce")
      (is (= gallery/csp (str/replace policy (str "nonce-" nonce) "nonce-{nonce}")) "the template's policy, verbatim")
      (is (nil? (re-find #"\sstyle=" body)) "no inline style, which style-src 'self' refuses")
      (is (nil? (re-find #"\son[a-z]+=" body)) "no inline handler, which script-src refuses")
      (is (every? #(str/includes? % (str "nonce=\"" nonce "\"")) (re-seq #"<script[^>]*>" body)) "every script under the nonce")
      (doseq [id ["buttons" "forms" "feedback" "lists" "tables" "navigation" "cards" "overlays" "motion" "text"]]
        (is (str/includes? body (str "<section class=\"ui-stack\" id=\"" id "\">")) (str "the " id " section"))))))

(def ^:private sections ["buttons" "forms" "feedback" "lists" "tables" "navigation" "cards" "overlays" "motion" "text"])

(defn- body-of [path] (str (:body ((gallery/handler) (mock/request :get path)))))

(deftest the-gallerys-contents-stand-in-its-aside-and-name-every-section
  ;; The oracle for the list is the page's own rendered sections, not a copy of the list.
  (let [body  (body-of "/")
        aside (re-find #"(?s)<aside class=\"wb-aside\">.*?</aside>" body)
        main  (re-find #"(?s)<main class=\"wb-main\".*</main>" body)
        spy   (re-find #"(?s)<nav [^>]*id=\"g-scrollspy\"[^>]*>.*?</nav>" (str aside))]
    (is (some? aside) "witness: / renders web-base's aside")
    (is (some? main) "witness: / renders its <main>")
    (is (= sections (mapv second (re-seq #"<section class=\"ui-stack\" id=\"([^\"]+)\">" main))) "witness: the sections of <main>")
    (is (= 1 (count (re-seq #"ui-scrollspy" body))) "one section list in the page")
    (is (= 0 (count (re-seq #"ui-scrollspy" main))) "the section list is not in <main>")
    (is (some? spy) "the section list stands in the aside")
    (is (= (mapv #(str "#" %) sections) (mapv second (re-seq #"href=\"(#[^\"]+)\"" (str spy)))) "its items are the page's sections, in order")
    (let [button (re-find #"<button [^>]*id=\"g-contents-open\"[^>]*>" (str aside))
          dialog (re-find #"<dialog [^>]*id=\"g-contents\"[^>]*>" (str aside))
          sheet  (re-find #"(?s)<dialog [^>]*id=\"g-contents\".*?</dialog>" (str aside))]
      (is (and button (re-find #"commandfor=\"g-contents\"" button) (re-find #"command=\"show-modal\"" button)
               (re-find #"class=\"[^\"]*\bui-d-md-none\b" button))
          "the aside's button opens its sheet and is gone from md up")
      (is (and dialog (re-find #"\bui-offcanvas\b" dialog) (re-find #"\bui-offcanvas--responsive-md\b" dialog))
          "the sheet is an offcanvas in the page from md")
      (is (< (str/index-of aside "id=\"g-contents-open\"") (str/index-of aside "id=\"g-contents\"")) "the button, then the sheet")
      (is (str/includes? (str sheet) "id=\"g-scrollspy\"") "the sheet holds the list"))
    (doseq [path ["/second" "/third"]]
      (let [{:keys [status body]} ((gallery/handler) (mock/request :get path))]
        (is (= 200 status) path)
        (is (not (str/includes? (str body) "wb-aside")) (str path " has no aside"))))))

(defn- swap
  "The request htmx 4 sends for a wb/link from `from` to `to`, as Ring delivers it, with
  `overrides` merged into (or, at nil, removed from) its headers. These are hand-written
  from the rule itself: whether htmx really sends them is the browser checks' to prove."
  ([from to] (swap from to {}))
  ([from to overrides]
   (let [[uri qs] (str/split to #"\?" 2)
         h (reduce-kv (fn [m k v] (if (nil? v) (dissoc m k) (assoc m k v)))
                      {"hx-request" "true" "hx-request-type" "full" "hx-target" "main"
                       "hx-current-url" (str "http://localhost" from)}
                      overrides)]
     (cond-> (assoc (mock/request :get uri) :headers h) qs (assoc :query-string qs)))))

(def ^:private redirected {:status 200 :headers {"HX-Redirect" nil "Cache-Control" "no-store"} :body ""})

(deftest a-link-swap-between-pages-of-different-asides-is-answered-with-a-redirect-and-no-other-request-is
  (let [h (gallery/handler)]
    (doseq [[from to target extra] [["/" "/second" "/second"] ["/second" "/" "/"] ["/" "/aside" "/aside"] ["/aside" "/" "/"]
                                    ["/aside/two" "/third" "/third"] ["/third" "/aside/two" "/aside/two"]
                                    ["/" "/second?a=1&b=2" "/second?a=1&b=2"] ["/" "/second" "/second" {"hx-target" "main#x"}]
                                    ;; htmx sends location.href: a section's link chosen first leaves its hash there.
                                    ["/#tables" "/second" "/second"] ["/?x=1" "/second" "/second"] ["/aside#top" "/" "/"]]]
      (is (= (assoc-in redirected [:headers "HX-Redirect"] target) (h (swap from to (or extra {}))))
          (str from " → " to " " extra ": loads whole")))
    (doseq [[from to marker] [["/second" "/third" "id=\"third\""] ["/third" "/second" "id=\"second\""]
                              ["/aside" "/aside/two" "Page /aside/two"] ["/aside/two" "/aside" "Page /aside<"]
                              ["/" "/" "id=\"g-scrollspy\""] ["/aside-x" "/second" "id=\"second\""]]]
      (let [{:keys [status headers body]} (h (swap from to))]
        (is (= 200 status) (str from " → " to ": a page"))
        (is (not (contains? headers "HX-Redirect")) (str from " → " to ": swapped, not redirected"))
        (is (str/includes? (str body) marker) (str from " → " to ": the target page"))))
    ;; Requests with no page of their own to cross from, sent to / so that crossing from nowhere
    ;; (a nil group against :contents) would show.
    (doseq [[label overrides] [["no HX-Current-URL" {"hx-current-url" nil}]
                               ["an unparseable current URL" {"hx-current-url" "http://[bad"}]
                               ["a current URL with no path" {"hx-current-url" "mailto:a@b"}]
                               ["a history restore, HX-History-Restore-Request alone as htmx 4 sends it (no HX-Request, so it never reaches the source guard)" {"hx-request" nil "hx-request-type" nil "hx-target" nil "hx-current-url" nil "hx-history-restore-request" "true"}]]]
      (let [{:keys [status headers body]} (h (swap "/second" "/" overrides))]
        (is (= 200 status) (str "→ /, " label ": a page"))
        (is (not (contains? headers "HX-Redirect")) (str "→ /, " label ": not redirected"))
        (is (str/includes? (str body) "id=\"g-scrollspy\"") (str "→ /, " label ": the target page"))))
    (doseq [[label overrides] [["no htmx headers" {"hx-request" nil "hx-request-type" nil "hx-target" nil "hx-current-url" nil}]
                               ["no HX-Current-URL" {"hx-current-url" nil}]
                               ["a fragment request" {"hx-request-type" "partial"}]
                               ["another target" {"hx-target" "g-toasts"}]
                               ["a target whose name starts with main" {"hx-target" "mainx"}]
                               ["no HX-Request" {"hx-request" nil}]
                               ["an unparseable current URL" {"hx-current-url" "http://[bad"}]
                               ["a current URL of %" {"hx-current-url" "%%%"}]
                               ["a current URL with no path" {"hx-current-url" "mailto:a@b"}]]]
      (let [{:keys [status headers body]} (h (swap "/" "/second" overrides))]
        (is (= 200 status) (str "/ → /second, " label ": a page"))
        (is (not (contains? headers "HX-Redirect")) (str "/ → /second, " label ": not redirected"))
        (is (str/includes? (str body) "id=\"second\"") (str "/ → /second, " label ": the target page"))))
    (is (not (contains? (:headers (h (assoc (swap "/" "/do") :request-method :post))) "HX-Redirect"))
        "a POST is never redirected")))

(deftest the-gallery-in-spanish-says-the-kits-words-in-spanish
  (let [body (:body (served "es"))]
    (doseq [w ["Cerrar" "Cargando…" "Páginas" "Ruta de navegación" "Vence el" "Diapositiva siguiente" "carrusel"]]
      (is (str/includes? body w) w))))

(defn- defined-classes
  "Every class a selector of the kit's stylesheets names."
  []
  (set (for [f ["kit.css" "ui-utilities.css" "ui-colors.css"]
             [_ c] (re-seq #"\.(-?[A-Za-z_][\w-]*)" (slurp (io/resource (str "dev/arkaitz/uikit_base/public/" f))))]
         c)))

(deftest every-class-the-gallery-draws-is-one-the-kit-defines
  (let [body  (:body (served "en"))
        drawn (set (for [[_ v] (re-seq #"class=\"([^\"]*)\"" body) c (str/split v #"\s+") :when (str/starts-with? c "ui-")] c))]
    (is (< 60 (count drawn)) "witness: the page draws the kit's classes")
    (is (= #{} (set/difference drawn (defined-classes))) "classes drawn that no stylesheet of the kit defines")))

(deftest every-gallery-page-carries-the-navbar-as-its-header-with-its-own-page-current
  ;; The shell's :nav and :identity are left empty, so the header holds the one nav there is,
  ;; the navbar's, and its current link is the page's own until nav.js moves it on a swap.
  (doseq [path ["/" "/second"]]
    (let [{:keys [status body]} ((gallery/handler) (mock/request :get path))
          header  (re-find #"(?s)<header class=\"wb-header\">.*?</header>" (str body))
          current (for [a (re-seq #"<a [^>]*aria-current=\"page\"[^>]*>" (str header))] (second (re-find #"href=\"([^\"]*)\"" a)))]
      (is (= 200 status) path)
      (is (some? header) (str "witness: " path " has the shell's header"))
      (is (str/includes? header "class=\"ui-navbar ") (str path ": the header holds the navbar"))
      (is (= 1 (count (re-seq #"<nav[\s>]" header))) (str path ": one nav in the header, never a second landmark beside it"))
      (is (re-find #"<nav aria-label=\"Gallery pages\" data-wb-nav[ =>]" header) (str path ": that nav is named and handed to nav.js"))
      (is (not (str/includes? body "wb-nav\"")) (str path ": the shell drew no nav or identity of its own"))
      (is (= [path] current) (str path ": its own link, and only it, is current")))))

(deftest the-second-page-carries-a-navbar-that-collapses-by-fit
  ;; The browser checks measure a collapse by fit on /second without injecting anything: its
  ;; bar expands from :sm with one item more than its row holds between 640px and its need
  ;; (measured 698px in WebKit 26.4 and Chromium 145), while / keeps the md bar.
  (let [bar   (fn [path] (let [body (:body ((gallery/handler) (mock/request :get path)))
                               header (re-find #"(?s)<header class=\"wb-header\">.*?</header>" (str body))]
                           [(second (re-find #"class=\"(ui-navbar [^\"]*)\"" (str header)))
                            (count (re-seq #"<li>(?!<a class=\"ui-dropdown__item\")" (str (re-find #"(?s)<ul class=\"ui-navbar__items\">.*?</ul></nav>" (str header)))))
                            body]))
        [home-class home-items] (bar "/")
        [second-class second-items second-body] (bar "/second")]
    (is (= ["ui-navbar ui-navbar--expand-md ui-navbar--sticky" 4] [home-class home-items]) "/ keeps the md bar and its four items")
    (is (= ["ui-navbar ui-navbar--expand-sm ui-navbar--sticky" 5] [second-class second-items]) "/second expands from sm with a fifth item")
    (is (and (str/includes? second-body "<a href=\"#more\">Of it</a>") (str/includes? second-body "id=\"more\""))
        "its extra item is a host's own link to a part of /second, which nav.js never marks")))
