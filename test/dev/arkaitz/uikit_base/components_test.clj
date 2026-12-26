(ns dev.arkaitz.uikit-base.components-test
  "The four components as markup and, for the form, as web-base receives it. Every
  literal is hiccup2's rendering, measured once and typed (it writes XHTML — `<input />`,
  `selected=\"selected\"` — where web-base's stack writes HTML; the end-to-end test reads
  the stack's). A caller's attributes are kept, its `:class` joined to the kit's, and what
  a component's correctness needs survives any attribute: a form's method, action and
  token, a refused field's ARIA, a notice's role."
  (:require [dev.arkaitz.uikit-base.served-svg :as served]
            [clojure.string :as str]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base :as ui]
            [dev.arkaitz.uikit-base.web :as web]
            [dev.arkaitz.web-base :as wb]
            [dev.arkaitz.web-base.security :as security]
            [dev.arkaitz.web-base.session :as session]
            [dev.arkaitz.web-base.shell :as shell]
            [dev.arkaitz.web-base.testing :as testing]
            [hiccup2.core :as h]
            [ring.mock.request :as mock])
  (:import [clojure.lang ExceptionInfo]))

(defn- html [x] (str (h/html x)))

(def ^:private req
  "A request as web-base renders a signed-in page: its stored token, and a translator."
  {::security/csrf-stored true :anti-forgery-token "T<&\"" ::security/csrf-used (volatile! false)
   :wb/tr (fn [k args] (str "tr:" k ":" (pr-str args))) :wb/svg served/index})

(defn- refusal [f] (try (f) nil (catch ExceptionInfo e [(ex-message e) (ex-data e)])))

(def ^:private kind-icon
  "Each kind's icon as the kit draws it, written out: a kind given another's icon reds."
  {:ok      "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#circle-check\"></use></svg>"
   :info    "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#info\"></use></svg>"
   :warning "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#triangle-alert\"></use></svg>"
   :error   "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#circle-x\"></use></svg>"})

;; --- button ---------------------------------------------------------------------------

(deftest a-button-carries-the-kits-classes-and-submits-unless-told-otherwise
  (is (= "<button class=\"ui-btn\" type=\"submit\">Go</button>" (html (ui/button "Go"))))
  (doseq [[v lit] [[:primary "ui-btn ui-btn--primary"] [:secondary "ui-btn ui-btn--secondary"]
                   [:success "ui-btn ui-btn--success"] [:danger "ui-btn ui-btn--danger"]
                   [:warning "ui-btn ui-btn--warning"] [:info "ui-btn ui-btn--info"]]]
    (is (= (str "<button class=\"" lit "\" type=\"submit\">Go</button>") (html (ui/button {:variant v} "Go"))) (name v)))
  (is (= "<button class=\"ui-btn ui-btn--danger ui-btn--sm\" type=\"submit\">Go<b>x</b></button>"
         (html (ui/button {:variant :danger :size :sm} "Go" [:b "x"]))))
  (is (= "<button class=\"ui-btn ui-btn--lg mine\" id=\"b\" type=\"button\">Go</button>"
         (html (ui/button {:size :lg :type "button" :class "mine" :id "b"} "Go")))
      "the caller's class after the kit's, its type and id kept")
  (is (= "<button class=\"ui-btn a b\" type=\"submit\">Go</button>" (html (ui/button {:class ["a" :b]} "Go"))))
  (is (= "<button class=\"ui-btn\" type=\"submit\">&lt;&amp;&gt;</button>" (html (ui/button "<&>")))))

(deftest a-button-of-no-variant-or-size-of-the-kit-is-refused
  (is (= ["uikit-base: a button's :variant is one of the kit's" {:variant :huge}] (refusal #(ui/button {:variant :huge} "x"))))
  (is (= ["uikit-base: a button's :variant is one of the kit's" {:variant "primary"}] (refusal #(ui/button {:variant "primary"} "x"))))
  (is (= ["uikit-base: a button's :size is :sm or :lg" {:size :md}] (refusal #(ui/button {:size :md} "x")))))

;; --- post-form ------------------------------------------------------------------------

(deftest a-post-form-posts-to-its-action-with-the-token-first-whatever-the-caller-gives
  (is (some? (security/csrf-field req)) "witness: this request carries a token web-base would render")
  (is (= (str "<form action=\"/x\" method=\"post\"><input name=\"__anti-forgery-token\" type=\"hidden\" value=\"T&lt;&amp;&quot;\" />"
              "<button class=\"ui-btn\" type=\"submit\">Go</button></form>")
         (html (ui/post-form req "/x" (ui/button "Go")))))
  (is (= (str "<form action=\"/x\" class=\"ui-form\" enctype=\"multipart/form-data\" hx-post=\"/x\" method=\"post\">"
              "<input name=\"__anti-forgery-token\" type=\"hidden\" value=\"T&lt;&amp;&quot;\" /><p>a</p><p>b</p></form>")
         (html (ui/post-form req "/x" {:method "get" :action "/evil" :enctype "multipart/form-data" :hx-post "/x" :class "ui-form"}
                             [:p "a"] [:p "b"])))
      "method and action are the form's: a GET would put the token in the address bar")
  (is (= "<form action=\"/x\" method=\"post\"><input name=\"__anti-forgery-token\" type=\"hidden\" value=\"T&lt;&amp;&quot;\" /></form>"
         (html (ui/post-form req "/x" {"method" "get" :ACTION "/evil"})))
      "however the caller spells them: a second method attribute would be the one a browser reads first")
  (is (= "<form action=\"/x\" method=\"post\"><button class=\"ui-btn\" type=\"submit\">Go</button></form>"
         (html (ui/post-form {} "/x" (ui/button "Go"))))
      "no stored token, no field: web-base's rule, an anonymous form is checked by its origin"))

(def ^:private KEY "AAAAAAAAAAAAAAAAAAAAAA==")

(def ^:private app
  (wb/handler {:routes  [["/x" {:wb/layouts [shell/page]
                                :get  (fn [q] {:status 200 :body (ui/post-form q "/x" {:id "f"} [:input {:name "title" :value "hi"}] (ui/button "Go"))})
                                :post (fn [q] {:status 200 :body [:p "posted " (get-in q [:form-params "title"])]})}]
                         ["/m" {:wb/layouts [shell/page]
                                :get  (fn [q] {:status 200 :body (ui/post-form q "/m" {:id "f"} (ui/button "Go"))})
                                :post (fn [q] (let [v (get-in q [:form-params "tags"])]
                                                {:status 200
                                                 :body [:div [:code (pr-str v)]
                                                        (ui/field q {:id "tags" :label "Tags" :type "select" :multiple? true :value v
                                                                     :options [["a" "A"] ["b" "B"] ["ab" "AB"] ["c" "C"]]})]}))}]
                         ["/login" {:post (fn [_] (session/rotate {:status 303 :headers {"Location" "/"} :body ""} {:user "ann"}))}]]
               :session {:key KEY}}))

(defn- form-fields
  "The name and value of every input of the served form, read from its HTML."
  [body]
  (into {} (for [[_ attrs] (re-seq #"<input ([^>]*)>" (re-find #"<form[^>]*id=\"f\".*?</form>" body))]
             [(second (re-find #"name=\"([^\"]*)\"" attrs)) (second (re-find #"value=\"([^\"]*)\"" attrs))])))

(defn- post [cookies fields & [site]]
  (app (cond-> (-> (mock/request :post "/x" fields) (testing/with-cookies cookies))
         site (mock/header "Sec-Fetch-Site" site))))

(deftest web-base-accepts-the-form-it-served-and-refuses-it-without-its-token
  (let [login (app (mock/header (mock/request :post "/login") "Sec-Fetch-Site" "same-origin"))
        page  (app (testing/with-cookies (mock/request :get "/x") login))
        f     (form-fields (:body page))
        token (f "__anti-forgery-token")]
    (is (= 303 (:status login)) "witness: signed in")
    (is (= 200 (:status page)) "witness: the form's page")
    (is (re-matches #"[A-Za-z0-9+/]{80}" (str token)) (str "witness: the served form carries the session's token: " f))
    (let [r (post login f)]
      (is (and (= 200 (:status r)) (str/includes? (:body r) "<main class=\"wb-main\" tabindex=\"-1\"><p>posted hi</p></main>"))
          "the form's own fields are accepted, its title read"))
    (is (= 403 (:status (post login (dissoc f "__anti-forgery-token")))) "without its token, refused")
    (is (= 403 (:status (post login (assoc f "__anti-forgery-token" "nope")))) "with another, refused")
    (is (= 403 (:status (post login (dissoc f "__anti-forgery-token") "same-origin"))) "a session's form is not let through by its origin")
    (is (= 200 (:status (post login f "cross-site"))) "the token decides, not the origin")))

;; --- field ----------------------------------------------------------------------------

(deftest a-field-is-a-label-tied-to-its-control-and-escapes-what-it-shows
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"email\">Email</label>"
              "<input class=\"ui-input\" id=\"email\" name=\"email\" type=\"text\" value=\"a&lt;b&gt;&quot;&amp;\" /></div>")
         (html (ui/field req {:id "email" :label "Email" :value "a<b>\"&"}))))
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"b\">L</label>"
              "<input class=\"ui-input\" id=\"b\" name=\"c\" type=\"text\" /></div>")
         (html (ui/field req {:id "a" :label "L" :attrs {:id "b" :name "c"}})))
      "the label follows the control's id when the caller renames it"))

(deftest a-refused-field-is-marked-and-described-and-no-attribute-undoes-it
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"email\">Email</label>"
              "<input aria-describedby=\"email-error other\" aria-invalid=\"true\" autocomplete=\"email\" class=\"ui-input wide\" "
              "id=\"email\" name=\"email\" required=\"required\" type=\"email\" value=\"x\" />"
              "<span class=\"ui-field__error\" id=\"email-error\">tr::err/bad:[]</span></div>")
         (html (ui/field req {:id "email" :label "Email" :type "email" :value "x" :error :err/bad
                              :attrs {:class "wide" :required true :aria-invalid "false" :aria-describedby "other" :autocomplete "email"}}))))
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"e\">E</label>"
              "<input aria-describedby=\"e-error other two\" aria-invalid=\"true\" class=\"ui-input\" id=\"e\" name=\"e\" type=\"text\" />"
              "<span class=\"ui-field__error\" id=\"e-error\">tr::e:[]</span></div>")
         (html (ui/field req {:id "e" :label "E" :error :e :attrs {"ARIA-DESCRIBEDBY" "  other e-error  two "}})))
      "the caller's description follows the error's, joined once, whatever its spelling")
  (is (str/includes? (html (ui/field req {:id "n" :label "N" :error [:err/long 3 "z"]})) "tr::err/long:[3 &quot;z&quot;]")
      "a word with its arguments")
  (is (str/includes? (html (ui/field req {:id "a" :label "L" :error :e :attrs {:id "b"}})) "aria-describedby=\"b-error\"")
      "described by the error of the control it is")
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"h\">H</label>"
              "<input aria-describedby=\"hint\" aria-invalid=\"false\" class=\"ui-input\" id=\"h\" name=\"h\" type=\"text\" /></div>")
         (html (ui/field req {:id "h" :label "H" :attrs {:aria-invalid "false" :aria-describedby " hint "}})))
      "with no error the caller's ARIA stands")
  (is (= [:input {:type "text" :value nil :id "b" :name "b" :class "ui-input"}]
         (nth (ui/field req {:id "b" :label "B" :attrs {:aria-describedby "  "}}) 2))
      "a blank description is no attribute")
  (is (= ["uikit-base: a field's error is translated by web-base; the request carries no :wb/tr" {}]
         (refusal #(ui/field {} {:id "a" :label "L" :error :e})))
      "an error with no translator is refused by name"))

(deftest select-textarea-and-file-are-drawn-as-their-own-controls
  (let [opts [[1 "One"] [2 "Two"] ["3" "Three"]]]
    (is (str/includes? (html (ui/field req {:id "s" :label "S" :type "select" :value "2" :options opts}))
                       "<select class=\"ui-input\" id=\"s\" name=\"s\"><option value=\"1\">One</option><option selected=\"selected\" value=\"2\">Two</option><option value=\"3\">Three</option></select>")
        "a refused form's string selects a numeric option")
    (is (str/includes? (html (ui/field req {:id "s" :label "S" :type "select" :value 3 :options opts}))
                       "<option selected=\"selected\" value=\"3\">Three</option>")
        "and a number a string one"))
  (is (str/includes? (html (ui/field req {:id "t" :label "T" :type "textarea" :value "a<b" :attrs {:rows 4}}))
                     "<textarea class=\"ui-input\" id=\"t\" name=\"t\" rows=\"4\">a&lt;b</textarea>"))
  (is (str/includes? (html (ui/field req {:id "f" :label "F" :type "file" :value "ignored" :attrs {:accept "image/*"}}))
                     "<input accept=\"image/*\" class=\"ui-input\" id=\"f\" name=\"f\" type=\"file\" />")
      "a file input takes no value"))

(def ^:private multi-opts [[1 "One"] ["a" "A"] ["b" "B"] ["ab" "AB"] ["" "None"]])

(defn- multi-select
  "The multiple select of `multi-opts` with exactly the options whose values are `selected`."
  [selected]
  (str "<select class=\"ui-input\" id=\"s\" multiple=\"multiple\" name=\"s\">"
       (apply str (for [[v l] multi-opts]
                    (str "<option " (when (contains? selected (str v)) "selected=\"selected\" ") "value=\"" v "\">" l "</option>")))
       "</select>"))

(defn- multi [value & [attrs]]
  (html (ui/field req {:id "s" :label "S" :type "select" :multiple? true :value value :options multi-opts :attrs attrs})))

(deftest a-multiple-select-selects-every-value-it-is-given-and-stays-multiple
  (is (not (str/includes? (html (ui/field req {:id "s" :label "S" :type "select" :value "a" :options multi-opts})) "multiple"))
      "witness: the same select without :multiple? is not multiple, so the option is what makes it")
  (let [plain (fn [value] (html (ui/field req {:id "s" :label "S" :type "select" :value value :options multi-opts})))
        one   (fn [selected] (str/replace (multi-select selected) " multiple=\"multiple\"" ""))]
    (is (str/includes? (plain nil) (one #{""})) "a plain select is as it was: nil is the empty option's value, as text")
    (is (str/includes? (plain ["a"]) (one #{})) "and a collection is no value of its options")
    (is (str/includes? (html (ui/field req {:id "s" :label "S" :type "select" :value ["a"] :options multi-opts :attrs {:multiple true}}))
                       (multi-select #{}))
        "a multiple in the attrs alone is the caller's attribute: it selects one value, as the docstring says"))
  (is (str/includes? (html (ui/field req {:id "s" :label "S" :type "select" :multiple? :yes :value ["a"] :options multi-opts}))
                     (multi-select #{"a"}))
      "any truthy :multiple? asks for it")
  (is (str/includes? (multi ["1" "b"])
                     (str "<select class=\"ui-input\" id=\"s\" multiple=\"multiple\" name=\"s\"><option selected=\"selected\" value=\"1\">One</option>"
                          "<option value=\"a\">A</option><option selected=\"selected\" value=\"b\">B</option><option value=\"ab\">AB</option>"
                          "<option value=\"\">None</option></select>"))
      "several values, each compared as text: a refused form's strings select a numeric option")
  (doseq [[value selected] [["ab" #{"ab"}] [1 #{"1"}] [#{1 "ab"} #{"1" "ab"}] ['("a") #{"a"}] [(map str [1 "b"]) #{"1" "b"}]
                            [[""] #{""}] [nil #{}] [[] #{}] [#{} #{}]]]
    (is (str/includes? (multi value) (multi-select selected))
        (str (pr-str value) ": one value is one, never its characters; a set or a seq is its members; nothing selects nothing")))
  (doseq [a [{:multiple false} {"MULTIPLE" nil} {:Multiple "no"}]]
    (let [h (multi ["a"] a)]
      (is (and (str/includes? h (multi-select #{"a"})) (= 1 (count (re-seq #"multiple=" h))))
          (str (pr-str a) ": no attribute of the caller's makes it a single select, nor writes multiple twice")))))

(deftest multiple-on-anything-but-a-select-is-refused
  (let [msg     "uikit-base: :multiple? is a select's; a file's or an email's own multiple goes in its attrs"
        types   [nil "text" "email" "textarea" "file" "checkbox" "switch" "radio" "range"]
        refused (for [t types]
                  (let [r (refusal #(ui/field req {:id "m" :label "M" :type t :multiple? true :options [["a" "A"]]}))]
                    (is (= [msg {:type t}] r) (pr-str t))
                    r))]
    (is (= 9 (count (filter some? refused))) "every type was tried and refused")
    (is (= [msg {:type "text"}] (refusal #(ui/field req {:id "m" :label "M" :type "text" :multiple? "yes"}))) "a truthy one too")
    (is (vector? (ui/field req {:id "m" :label "M" :type "select" :multiple? true :options [["a" "A"]]})) "control: a select takes it")
    (is (vector? (ui/field req {:id "m" :label "M" :multiple? false})) "control: false asks for nothing")))

(defn- form-body [pairs]
  (str/join "&" (for [[k v] pairs] (str (java.net.URLEncoder/encode k "UTF-8") "=" (java.net.URLEncoder/encode v "UTF-8")))))

(deftest what-ring-hands-a-handler-for-none-one-and-several-options-is-re-rendered-selected
  (let [login (app (mock/header (mock/request :post "/login") "Sec-Fetch-Site" "same-origin"))
        page  (app (testing/with-cookies (mock/request :get "/m") login))
        token ((form-fields (:body page)) "__anti-forgery-token")]
    (is (= 303 (:status login)) "witness: signed in")
    (is (= 200 (:status page)) "witness: the form's page")
    (is (re-matches #"[A-Za-z0-9+/]{80}" (str token)) "witness: the served form carries the session's token")
    (doseq [[tags ring-gave selected] [[[] "nil" #{}] [["ab"] "&quot;ab&quot;" #{"ab"}] [["a" "ab"] "[&quot;a&quot; &quot;ab&quot;]" #{"a" "ab"}]]]
      (testing (pr-str tags)
        (let [r       (app (-> (mock/request :post "/m" (form-body (cons ["__anti-forgery-token" token] (map #(vector "tags" %) tags))))
                               (mock/content-type "application/x-www-form-urlencoded")
                               (testing/with-cookies login)))
              body    (str (:body r))
              select  (re-find #"<select[^>]*>.*?</select>" body)
              options (re-seq #"<option([^>]*)>" (str select))]
          (is (= 200 (:status r)) "witness: the post was accepted, its token and all")
          (is (= 4 (count options)) (str "witness: the re-rendered select was found: " select))
          (is (re-find #"<select[^>]*\bmultiple\b" (str select)) "witness: it is still multiple")
          (is (str/includes? body (str "<code>" ring-gave "</code>")) "witness: what Ring handed the handler, a string for one and a vector for several")
          (is (= selected (set (for [[_ a] options :when (re-find #"\bselected\b" a)] (second (re-find #"value=\"([^\"]*)\"" a)))))
              "exactly the options posted come back selected"))))))

;; --- notice ---------------------------------------------------------------------------

(deftest an-icon-is-drawn-from-the-sprite-hidden-unless-named
  ;; Literal strings only: an expected value built through ui/icon or wb/asset-path would agree
  ;; with any defect the two share.
  (let [svg (fn [attrs href] (str "<svg " attrs "><use href=\"" href "\"></use></svg>"))]
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.lucide.svg#x") (html (ui/icon req :icons.lucide/x)))
        "decorative: hidden from a reader, drawn from the sprite by its id")
    (is (= (svg "aria-label=\"About &lt;it&gt; &amp; &quot;q&quot;\" class=\"ui-icon\" role=\"img\"" "/wb/svg/icons.lucide.svg#info")
           (html (ui/icon req :icons.lucide/info {:label "About <it> & \"q\""})))
        "named: an image of that name, escaped, and not hidden")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.my-brand.svg#dot") (html (ui/icon req :icons.my-brand/dot)))
        "an icon of a group of the host's own, of a hyphenated name, beside Lucide's")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon ui-icon--flip\"" "/wb/svg/icons.lucide.svg#x") (html (ui/icon req :icons.lucide/x {:flip? true})))
        "mirrored right to left by a class")
    (is (= (html (ui/icon req :icons.lucide/x)) (html (ui/icon req :icons.lucide/x {:flip? false}))) "and not unless asked")
    (is (= (svg "aria-label=\"L\" class=\"ui-icon ui-icon--flip\" role=\"img\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon req :icons.lucide/x {:flip? true :label "L"})))
        "mirror and name together")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon mine\" data-x=\"1\" id=\"i\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon req :icons.lucide/x {:id "i" :class "mine" :data-x "1" :aria-hidden "false"})))
        "the caller's attributes kept, its class after the kit's, its hiding not")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.lucide.svg#x") (html (ui/icon req :icons.lucide/x {"ARIA-HIDDEN" "false"})))
        "in any case")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon req :icons.lucide/x {:role "button" "Aria-Label" "evil"})))
        "a decorative icon takes no role and no name from the caller")
    (is (= (svg "aria-label=\"L\" class=\"ui-icon a b\" role=\"img\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon req :icons.lucide/x {:label "L" :role "button" :aria-label "evil" :aria-hidden "true" :class ["a" "b"]})))
        "a named one keeps its role and name, and is never hidden by the caller")
    ;; Rows of their own: a reference outranks an aria-label, and beside the others' leaks a
    ;; red could not say which one it was.
    (is (= (svg "aria-label=\"L\" class=\"ui-icon\" role=\"img\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon req :icons.lucide/x {:label "L" "ARIA-LabelledBy" "evil"})))
        "a named icon is named by its label alone, never by the caller's reference to other text")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon req :icons.lucide/x {:aria-labelledby "evil"})))
        "and a decorative one takes no reference either")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.lucide.1a2b3c4d.svg#x")
           (html (ui/icon (served/served {:wb/files {"/wb/svg/icons.lucide.svg" "/wb/svg/icons.lucide.1a2b3c4d.svg"}}) :icons.lucide/x)))
        "a release's sprite, under its fingerprint")
    (is (= (svg "aria-hidden=\"true\" class=\"ui-icon\"" "/wb/svg/icons.lucide.svg#x")
           (html (ui/icon (served/served {:wb/files {"/ui/kit.css" "/ui/kit.1a2b3c4d.css"}}) :icons.lucide/x)))
        "and never another file's")))

(deftest an-icon-refuses-what-is-no-icon-or-is-not-served
  (is (= [true false true] [(contains? (get-in served/index ["icons.lucide" :names]) "x")
                            (contains? (get-in served/index ["icons.lucide" :names]) "no-such-icon")
                            (contains? (get-in served/index ["scenes" :names]) "sunrise")])
      "witness: the served icons hold x and no no-such-icon, and scenes/sunrise is served too")
  (doseq [n [:x "x" nil 'icons.lucide/x :lucide/x :iconsx/x :scenes/sunrise]]
    (is (= [(str "uikit-base: an icon is named :icons.<source>/<name>, after its file under svg/icons/, not " (pr-str n)
                 " — draw an SVG of another group with svg")
            {:icon n}]
           (refusal #(ui/icon req n)))
        (pr-str n)))
  (is (= ["web-base: SVG group icons.lucide has no no-such-icon" {:wb/svg :icons.lucide/no-such-icon}]
         (refusal #(ui/icon req :icons.lucide/no-such-icon)))
      "a name the served group does not hold: web-base's refusal")
  (is (= ["web-base: SVG group icons.lucide has no X" {:wb/svg :icons.lucide/X}] (refusal #(ui/icon req :icons.lucide/X)))
      "a name is its file's own spelling")
  (is (= ["web-base: SVG group icons.lucide has no no-such-icon, or a release's cut left it out" {:wb/svg :icons.lucide/no-such-icon}]
         (refusal #(ui/icon (assoc req :wb/files {"/wb/svg/icons.lucide.svg" "/wb/svg/icons.lucide.1a2b3c4d.svg"}) :icons.lucide/no-such-icon)))
      "in a release, the cut is named as the other cause")
  (is (= ["web-base: no SVG group icons.lucide is served: its files go in svg/icons/lucide/ of the application's or a plugin's assets"
          {:wb/svg :icons.lucide/x}]
         (refusal #(ui/icon (dissoc req :wb/svg) :icons.lucide/x)))
      "a request web-base did not hand over draws nothing")
  (doseq [l ["" "  " :k false]]
    (is (= ["uikit-base: an icon with a :label is named by its label" {:label l}] (refusal #(ui/icon req :icons.lucide/x {:label l})))
        (pr-str l)))
  (is (= (html (ui/icon req :icons.lucide/x)) (html (ui/icon req :icons.lucide/x {:label nil}))) "no label is a decorative icon"))

(deftest an-svg-is-an-image-of-its-view-in-its-own-colours-unnamed-unless-labelled
  ;; Literal strings only, as for an icon.
  (let [img (fn [attrs] (str "<img " attrs " />"))]
    (is (= (img "alt=\"\" class=\"ui-svg\" src=\"/wb/svg/scenes.svg#sunrise\"") (html (ui/svg req :scenes/sunrise)))
        "decorative: an image of its view in its group's stack, its alt empty so a reader passes over it")
    (is (= (img "alt=\"Dawn &lt;1&gt;\" class=\"ui-svg\" src=\"/wb/svg/scenes.svg#sunrise\"")
           (html (ui/svg req :scenes/sunrise {:label "Dawn <1>"})))
        "named: its label is its alt, escaped")
    (is (= (img "alt=\"\" class=\"ui-svg ui-svg--border\" src=\"/wb/svg/scenes.svg#sunrise\"")
           (html (ui/svg req :scenes/sunrise {:border? true})))
        "set off by the kit's edge when asked")
    (is (= (html (ui/svg req :scenes/sunrise)) (html (ui/svg req :scenes/sunrise {:border? false}))) "and not unless asked")
    (is (= (img "alt=\"\" class=\"ui-svg mine\" height=\"20\" src=\"/wb/svg/scenes.svg#sunrise\" width=\"30\"")
           (html (ui/svg req :scenes/sunrise {:width 30 :height 20 :class "mine" :role "button" "Aria-Label" "evil" :aria-hidden "false"
                                              :alt "evil" "SRC" "/evil.svg" :aria-labelledby "evil"})))
        "its size and class the caller's; its alt, source, role, name — by label or by reference — and hiding its own")
    (is (= (img "alt=\"\" class=\"ui-svg\" src=\"/wb/svg/scenes.1a2b3c4d.svg#sunrise\"")
           (html (ui/svg (assoc req :wb/files {"/wb/svg/scenes.svg" "/wb/svg/scenes.1a2b3c4d.svg"}) :scenes/sunrise)))
        "a release's stack, under its fingerprint"))
  (doseq [n [:x "x" nil 'scenes/sunrise :icons.lucide/x :icons/x]]
    (is (= [(str "uikit-base: an SVG is named :<group>/<name>, after its file under svg/, not " (pr-str n)
                 " — draw an icon, a file under svg/icons/, with icon")
            {:svg n}]
           (refusal #(ui/svg req n)))
        (pr-str n)))
  (is (= ["web-base: SVG group scenes has no sunset" {:wb/svg :scenes/sunset}] (refusal #(ui/svg req :scenes/sunset))))
  (doseq [l ["" "  " :k false]]
    (is (= ["uikit-base: an SVG with a :label is named by its label" {:label l}] (refusal #(ui/svg req :scenes/sunrise {:label l})))
        (pr-str l))))

(deftest a-notice-has-its-kinds-class-role-and-icon-and-keeps-its-role
  (doseq [k [:ok :info :warning]]
    (is (= (str "<p class=\"ui-notice ui-notice--" (name k) "\" role=\"status\">" (kind-icon k) "<span class=\"ui-notice__body\">Saved<b>!</b></span></p>")
           (html (ui/notice req k "Saved" [:b "!"])))
        (str (name k) ": its kind's icon, hidden from a reader, before the words")))
  (is (= (str "<p class=\"ui-notice ui-notice--error\" role=\"alert\">" (kind-icon :error) "<span class=\"ui-notice__body\">Saved<b>!</b></span></p>")
         (html (ui/notice req :error "Saved" [:b "!"])))
      "a refusal is an alert")
  (is (= (str "<p class=\"ui-notice ui-notice--error x\" id=\"flash\" role=\"alert\">" (kind-icon :error) "<span class=\"ui-notice__body\">No</span></p>")
         (html (ui/notice req :error {:role "none" :id "flash" :class "x"} "No")))
      "the caller's id and class kept, its role not")
  (is (str/includes? (html (ui/notice (served/served {:wb/files {"/wb/svg/icons.lucide.svg" "/wb/svg/icons.lucide.1a2b3c4d.svg"}}) :ok "x")) "href=\"/wb/svg/icons.lucide.1a2b3c4d.svg#circle-check\"")
      "the icon through the release's fingerprinted sprite")
  (is (= ["uikit-base: a notice is :ok, :info, :warning or :error" {:kind :bad}] (refusal #(ui/notice req :bad "x")))))

;; --- what no attribute may do (Phase 3) -------------------------------------------------

(deftest a-form-refuses-the-htmx-attributes-that-would-send-it-another-way
  (doseq [a [:hx-get :hx-put :hx-patch :hx-delete :hx-method :hx-action :hx-config :data-hx-get "HX-METHOD" "data-hx-action"
             :hx-get:inherited :hx-method:inherited "hx-action:append" :data-hx-get:inherited :hx-config:inherited:append]]
    (testing (pr-str a)
      (let [[msg data] (refusal #(ui/post-form req "/x" {a "get"}))
            n          (keyword (.toLowerCase (name a) java.util.Locale/ROOT))]
        (is (= (str "uikit-base: a form takes no " (name n) ": htmx would send it, token and all, by another method or to another action") msg))
        (is (= {:attributes [n]} data)))))
  (is (vector? (ui/post-form req "/x" {:hx-post "/x" :hx-target "#f" :hx-swap "outerHTML"})) "control: htmx that keeps the form's request is kept"))

(deftest a-button-refuses-a-target-of-its-own
  (doseq [a [:formaction :formmethod :form "FormAction"]]
    (is (= (str "uikit-base: a button takes no " (.toLowerCase (name a) java.util.Locale/ROOT)
                ": a submitter's own target would send its form, token and all, where the form does not")
           (first (refusal #(ui/button {a "x"} "Go"))))
        (pr-str a)))
  (is (= ["uikit-base: an attribute is named by a keyword or a string" {:attribute 1}] (refusal #(ui/button {1 "x"} "Go")))
      "an attribute named by neither is refused by name"))

(deftest a-renamed-refused-field-is-described-by-its-own-error
  (doseq [attrs [{:id "b"} {"id" "b"} {:ID "b"}]]
    (let [h (html (ui/field req {:id "a" :label "L" :error :e :attrs attrs}))]
      (is (and (str/includes? h "for=\"b\"") (str/includes? h "aria-describedby=\"b-error\"") (str/includes? h "<span class=\"ui-field__error\" id=\"b-error\">"))
          (str (pr-str attrs) ": " h)))))

(deftest every-control-a-refused-field-draws-is-marked
  (doseq [type ["select" "textarea" "file" "checkbox"]]
    (let [h (html (ui/field req {:id "c" :label "C" :type type :error :e :options [[1 "One"]] :attrs {:aria-invalid "false"}}))
          x (html (ui/field req {:id "c" :label "C" :type type :error :e :options [[1 "One"]] :attrs {:aria-describedby "x"}}))]
      (is (and (str/includes? h "aria-invalid=\"true\"") (str/includes? h "aria-describedby=\"c-error\"")) (str type ": " h))
      (is (= 1 (count (re-seq #"aria-describedby=\"c-error x\"" x))) (str type " joins the caller's: " x))))
  (is (str/includes? (html (ui/field req {:id "f" :label "F" :type "file" :attrs {:type "text"}})) "type=\"file\"")
      "a file field stays a file input whatever type the caller gives"))

(deftest every-class-the-components-emit-is-the-kits
  (let [kit     (slurp (clojure.java.io/resource "dev/arkaitz/uikit_base/public/kit.css"))
        markup  (html (list (ui/button "x") (for [v [:primary :secondary :success :danger :warning :info]] (ui/button {:variant v} "x"))
                            (ui/button {:size :sm} "x") (ui/button {:size :lg} "x")
                            (ui/field req {:id "a" :label "A" :error :e})
                            (ui/field req {:id "h" :label "H" :hint "h" :required? true})
                            (ui/field req {:id "g" :label "G" :type "radio" :options [["a" "A"]]})
                            (ui/action req "/a" {:label "A" :subject "s"})
                            (ui/confirm req "/a" {:label "A" :confirm-label "Yes"})
                            (ui/empty "x") (ui/pairs [["a" "b"]])
                            (ui/crumbs req {:items [["/a" "A"] [nil "B"]]})
                            (ui/card {:title "t" :footer "f"} "b")
                            (ui/secret req {:id "s" :label "S" :value "v"})
                            (ui/thread (ui/message {:meta "m"} "x"))
                            (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :current "/a"})
                            (ui/page-head {:title "t" :subtitle "s" :actions [(ui/link-button "/a" "x")]})
                            (for [k [:ok :info :warning :error]] (ui/notice req k "x"))
                            (ui/icon req :icons.lucide/x {:flip? true})
                            (ui/table {:caption "c" :head ["h"] :rows [["a" "b"]] :row-header? true :scroll-label "s"})
                            (ui/pager req {:previous "/a" :next "/b" :where "w"})
                            (ui/rows (ui/row "x"))
                            (ui/rows {:plain? true} (ui/row "x"))
                            (ui/field req {:id "c" :label "C" :type "checkbox" :inline? true})
                            (for [k [:neutral :primary :success :danger :warning :info]] (ui/badge k "x"))
                            (ui/card "x")
                            (for [v [:outline-primary :outline-secondary :outline-success :outline-danger :outline-warning :outline-info :link]] (ui/button {:variant v} "x"))
                            (ui/button {:block? true} "x")
                            (ui/button-group {:label "g"} (ui/button "x"))
                            (ui/close-button (served/served {}))
                            (ui/field req {:id "z" :label "Z" :size :sm}) (ui/field req {:id "z" :label "Z" :size :lg})
                            (ui/field req {:id "w" :label "W" :type "switch"}) (ui/field req {:id "r" :label "R" :type "range"})
                            (ui/field req {:id "f" :label "F" :floating? true :before nil :attrs {:placeholder "p"}})
                            (ui/field req {:id "p" :label "P" :before "€"})
                            (ui/alert req :ok {:heading "h" :dismiss-href "/a"} "x")
                            (ui/badge :info {:corner? true} "1")
                            (ui/progress {:label "p" :animated? true}) (ui/meter {:label "m" :value 1})
                            (ui/progress req {:label "p" :value 0.4 :show-label? true})
                            (ui/accordion {:items [["a" "b"]] :flush? true})
                            (ui/list-group {:items [["/a" "A"] [nil (ui/action req "/do" {:label "X"})]] :numbered? true})
                            (for [h [true :sm :md :lg]] (ui/list-group {:items [["/a" "A"]] :horizontal h}))
                            (ui/card {:title "t" :subtitle "s"} "b")
                            (for [h [true :sm :md :lg]] (ui/card {:image {:src "/i" :alt "i"} :horizontal h} "b"))
                            (ui/card {:image {:src "/i" :alt "i"} :overlay? true :title "t"} "b")
                            (ui/pager req {:pages [["/a" 1] :ellipsis ["/b" 9]]})
                            (for [p [:top-start :top-center :top-end :middle-start :middle-center :middle-end :bottom-start :bottom-center]]
                              (ui/toasts {:placement p} (ui/toast req {:kind :ok :filled? true} "x")))
                            (ui/spinner req) (ui/placeholder req)
                            (ui/spinner req {:grow? true :size :sm}) (ui/spinner req {:size :lg})
                            (ui/placeholder req {:widths [25 50 75 100] :size :xs}) (ui/placeholder req {:size :sm}) (ui/placeholder req {:size :lg})
                            (ui/list-group {:items [["/a" "A"] [nil "B"]] :flush? true})
                            (ui/table {:rows [["a"]] :striped? true :hover? true :bordered? true :compact? true})
                            (ui/pager req {:pages [["/a" 1]] :size :sm}) (ui/pager req {:next "/a" :size :lg})
                            (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :style :pills :fill? true})
                            (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :justify? true})
                            (ui/card-group (ui/card {:image {:src "/i" :alt "i"} :nav "n"} "x"))
                            (ui/figure {:image {:src "/i" :alt "i"} :caption "c"})
                            (ui/collapse {:summary "s"} "b") (ui/accordion {:items [["a" "b"]]})
                            (ui/scroller {:label "s"} "a")))
        classes (set (mapcat #(str/split % #" ") (map second (re-seq #"class=\"([^\"]*)\"" markup))))]
    (is (= 162 (count classes)) (str "witness: the classes emitted — 0.5.0's 56, then K9's six outlines, link, block, button-group and close, K10's two sizes, switch, range, floating field, input group and its text, K11's alert and its three parts, corner badge, progress and its two, meter, spinner, placeholders and placeholder, K12's list group and its three, four table variants, numbered pages and two pager sizes, pills, fill and justify, K13's card image, card nav, card group, figure and its two, collapse and its two, accordion and its three, scroller and its two; N5a's grown and two sized spinners, four bar widths and three bar heights; N5b's toasts, never emitted here before, 14: the region and its eight placements, the toast, its kind, filled, its body and its close; N5c's primary badge and the shown progress's field, head and value, 4; N5d's flush accordion, numbered list group, its four rows and an action's row, 7; N5e's card subtitle, body, band, four rows and overlay, 8; N5f's pager gap, 1; U2's icon, its mirror and a notice's body, 3 — a count measured once: " (sort classes)))
    ;; A rule may lead with the class alone, with another (`.ui-toast--filled.ui-toast--ok` styles a
    ;; filled toast kind by kind), or as the parent of what it styles (`.ui-table--striped > tbody`, a
    ;; modifier styling its rows), or in one direction of the page (`.ui-icon--flip:dir(rtl)`, a
    ;; mirror only right to left); a class seen only further back, after
    ;; another, or only in a state of the user's (`:hover`, `:focus-visible`) leads nothing.
    (let [styled? (fn [css c] (re-find (re-pattern (str "(?m)(^\\s*|[,{}]\\s*)\\." c "(:dir\\((ltr|rtl)\\))?(\\s*[,{>]|\\.[\\w-]+\\s*[,{>])")) css))]
      (is (= [true true true true false false false false] [(boolean (styled? ".a { x: 1; }" "a")) (boolean (styled? ".a.b { x: 1; }" "a"))
                                                      (boolean (styled? ".a > .b { x: 1; }" "a")) (boolean (styled? ".a:dir(rtl) { x: 1; }" "a"))
                                                      (boolean (styled? ".a .b { x: 1; }" "a")) (boolean (styled? ".b.a { x: 1; }" "a"))
                                                      (boolean (styled? ".ab:dir(rtl) { x: 1; }" "a")) (boolean (styled? ".a:hover { x: 1; }" "a"))])
          "witness: a class alone, leading a compound, as a parent or in one direction leads a rule; further back, trailing, a longer name or a user's state does not")
      (is (= [] (remove #(styled? kit %) classes))
          "each is a rule's whole subject in kit.css, alone or with another class: a class the kit does not style is a component nobody styled"))))

;; --- table, pager, badge, card --------------------------------------------------------

(def ^:private link-attrs "hx-push-url=\"true\" hx-select=\"main\" hx-swap=\"outerHTML show:top showTarget:body\" hx-target=\"main\"")
(defn- L [href rel body] (str "<a href=\"" href "\" hx-get=\"" href "\" " link-attrs (when rel (str " rel=\"" rel "\"")) ">" body "</a>"))

(deftest a-link-button-is-a-swapping-link-that-looks-like-a-button
  (is (= (str/replace (L "/a" nil "Go") "<a href" "<a class=\"ui-btn\" href") (html (ui/link-button "/a" "Go"))))
  (is (= (str/replace (L "/a" "next" "Go<b>x</b>") "<a href" "<a class=\"ui-btn ui-btn--primary ui-btn--sm mine\" href")
         (html (ui/link-button "/a" {:variant :primary :size :sm :class "mine" :rel "next"} "Go" [:b "x"])))
      "the variant's and size's classes, the caller's joined, its other attrs kept")
  (is (= (str/replace (L "/" nil "&lt;&amp;&gt;") "<a href" "<a class=\"ui-btn a b\" href") (html (ui/link-button "/" {:class ["a" :b]} "<&>"))))
  (is (= ["uikit-base: a button's :variant is one of the kit's" {:variant :huge}] (refusal #(ui/link-button "/a" {:variant :huge} "x"))))
  (is (= ["uikit-base: a button's :size is :sm or :lg" {:size :md}] (refusal #(ui/link-button "/a" {:size :md} "x"))))
  (doseq [p ["//evil" "https://evil.test/" nil]]
    (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/link-button p "x"))) (str "path " (pr-str p))))
  (doseq [a [{:hx-get "/x"} {"HREF" "/x"} {"HX-Get" "/x"} {:data-hx-get "/x"}]]
    (is (= ["web-base: link's attrs may not give an href or an htmx attribute" {:wb/link :attrs}] (refusal #(ui/link-button "/a" a "x"))) (pr-str a))))

(def ^:private TOKEN "<input name=\"__anti-forgery-token\" type=\"hidden\" value=\"T&lt;&amp;&quot;\" />")

(deftest an-action-posts-its-fields-with-the-token-first-and-names-what-it-acts-on
  (is (= (str "<form action=\"/t/1/remove\" class=\"ui-action\" method=\"post\">" TOKEN "<button class=\"ui-btn\" type=\"submit\">Remove</button></form>")
         (html (ui/action req "/t/1/remove" {:label "Remove"}))))
  (is (= (str "<form action=\"/t/1/remove\" class=\"ui-action mine\" hx-target=\"closest li\" method=\"post\">" TOKEN
              "<input name=\"a\" type=\"hidden\" value=\"true\" /><input name=\"b\" type=\"hidden\" value=\"2\" /><input name=\"ns/d\" type=\"hidden\" value=\"\" />"
              "<button class=\"ui-btn ui-btn--danger ui-btn--sm\" id=\"go\" type=\"submit\">Remove<span class=\"ui-sr-only\"> Al&lt;gebra</span></button></form>")
         (html (ui/action req "/t/1/remove" {:label "Remove" :hidden {:b 2 :a true :ns/d nil} :subject "Al<gebra" :variant :danger :size :sm
                                             :attrs {:class "mine" :hx-target "closest li" :method "get" :action "/evil"} :button {:id "go"}})))
      "fields by name, as text; the subject read after the label, never shown; the form's method and action its own")
  (is (= ["uikit-base: a form takes no hx-get: htmx would send it, token and all, by another method or to another action" {:attributes [:hx-get]}]
         (refusal #(ui/action req "/a" {:label "L" :attrs {:hx-get "/x"}}))) "post-form's refusals hold")
  (is (= ["uikit-base: a button takes no formaction: a submitter's own target would send its form, token and all, where the form does not" {:attributes [:formaction]}]
         (refusal #(ui/action req "/a" {:label "L" :button {:formaction "/x"}}))) "and button's")
  (doseq [[a k] [[{"TYPE" "button"} :type] [{:name "id"} :name] [{:value "9"} :value] [{:variant :danger} :variant] [{:size :sm} :size]]]
    (is (= ["uikit-base: an action's button takes no type, name, value, variant or size of its own" {:attributes [k]}]
           (refusal #(ui/action req "/a" {:label "L" :button a}))) (pr-str a)))
  (doseq [k [:__anti-forgery-token "__ANTI-FORGERY-TOKEN"]]
    (is (= ["uikit-base: an action's hidden fields may not carry the CSRF field" {:hidden [(name k)]}] (refusal #(ui/action req "/a" {:label "L" :hidden {k "evil"}}))) (pr-str k)))
  (let [d (java.util.Locale/getDefault)]
    (try (java.util.Locale/setDefault (java.util.Locale. "tr" "TR"))
         (is (= ["uikit-base: an action's hidden fields may not carry the CSRF field" {:hidden ["__ANTI-FORGERY-TOKEN"]}]
                (refusal #(ui/action req "/a" {:label "L" :hidden {"__ANTI-FORGERY-TOKEN" "evil"}})))
             "in a Turkish JVM too, where I lower-cases to a dotless ı")
         (finally (java.util.Locale/setDefault d))))
  (is (= ["uikit-base: an action's hidden field has a name, or a browser would not send it" {:hidden [nil]}] (refusal #(ui/action req "/a" {:label "L" :hidden {nil 1}}))))
  (is (= ["uikit-base: an action's hidden field has a name, or a browser would not send it" {:hidden [" "]}] (refusal #(ui/action req "/a" {:label "L" :hidden {" " 1}}))))
  (is (= ["uikit-base: an action's hidden fields are one per name" {:hidden ["a"]}] (refusal #(ui/action req "/a" {:label "L" :hidden {:a 1 "a" 2}}))))
  (is (= ["uikit-base: an action's hidden value is one value, not a collection" {:hidden ["ids"]}] (refusal #(ui/action req "/a" {:label "L" :hidden {:ids [1 2]}}))))
  (is (str/includes? (html (ui/action req "/a" {:label "L" :hidden {:status :done :to :ns/x}})) "<input name=\"status\" type=\"hidden\" value=\"done\" /><input name=\"to\" type=\"hidden\" value=\"ns/x\" />")
      "a keyword value is sent as its text, as a keyword name is")
  (is (= (str "<form action=\"/a\" class=\"ui-action\" method=\"post\">" TOKEN "<button class=\"ui-btn\" type=\"submit\">L</button></form>")
         (html (ui/action req "/a" {:label "L" :subject ""})))
      "a blank subject is none")
  (doseq [l [nil "" "  " :remove]]
    (is (= ["uikit-base: an action's label is the text its button shows" {:label l}] (refusal #(ui/action req "/a" {:label l}))) (pr-str l))))

(deftest a-confirm-asks-with-a-plain-button-and-posts-from-a-second
  (is (= (str "<details class=\"ui-confirm\"><summary class=\"ui-btn\">Remove<span class=\"ui-sr-only\"> Algebra</span></summary>"
              "<form action=\"/t/1/remove\" class=\"ui-action\" method=\"post\">" TOKEN "<input name=\"id\" type=\"hidden\" value=\"7\" />"
              "<button class=\"ui-btn ui-btn--danger\" type=\"submit\">Yes, remove<span class=\"ui-sr-only\"> Algebra</span></button></form></details>")
         (html (ui/confirm req "/t/1/remove" {:label "Remove" :confirm-label "Yes, remove" :subject "Algebra" :hidden {:id 7}})))
      "the first step only opens; the second, danger unless told, posts")
  (is (= (str "<details class=\"ui-confirm\"><summary class=\"ui-btn\">Archive</summary>"
              "<form action=\"/a\" class=\"ui-action row\" hx-target=\"closest li\" method=\"post\">" TOKEN
              "<button class=\"ui-btn ui-btn--warning ui-btn--sm\" id=\"go\" type=\"submit\">Yes, archive</button></form></details>")
         (html (ui/confirm req "/a" {:label "Archive" :confirm-label "Yes, archive" :variant :warning :size :sm
                                     :attrs {:class "row" :hx-target "closest li"} :button {:id "go"}})))
      "the rest of its opts are the action's: a variant, a size, the form's and the button's attrs")
  (doseq [[o msg] [[{:attrs {:hx-get "/x"}} "uikit-base: a form takes no hx-get: htmx would send it, token and all, by another method or to another action"]
                   [{:button {:formaction "/x"}} "uikit-base: a button takes no formaction: a submitter's own target would send its form, token and all, where the form does not"]
                   [{:button {:type "button"}} "uikit-base: an action's button takes no type, name, value, variant or size of its own"]
                   [{:hidden {"__anti-forgery-token" "x"}} "uikit-base: an action's hidden fields may not carry the CSRF field"]]]
    (is (= msg (first (refusal #(ui/confirm req "/a" (merge {:label "A" :confirm-label "Yes"} o))))) (str "refused through confirm: " (pr-str o))))
  (is (= ["uikit-base: a confirm's two labels differ, or its second step reads as its first" {:label "Remove"}]
         (refusal #(ui/confirm req "/a" {:label "Remove" :confirm-label " Remove "}))))
  (is (= ["uikit-base: a confirm's confirm-label is the text its button shows" {:confirm-label ""}]
         (refusal #(ui/confirm req "/a" {:label "Remove" :confirm-label ""}))))
  (is (= ["uikit-base: a confirm's label is the text its button shows" {:label nil}]
         (refusal #(ui/confirm req "/a" {:confirm-label "Yes"})))))

(deftest an-empty-state-is-a-quiet-line
  (is (= "<p class=\"ui-empty\">No orders &lt;yet&gt;.</p>" (html (ui/empty "No orders <yet>."))))
  (is (= "<p class=\"ui-empty x\" id=\"e\">None</p>" (html (ui/empty {:class "x" :id "e"} "None")))))

(deftest pairs-describe-in-order-and-leave-out-what-has-no-description
  (is (= "<dl class=\"ui-pairs\"><dt>Ref</dt><dd>A1</dd><dt>Total</dt><dd><b>9</b></dd><dt>Note</dt><dd>z</dd></dl>"
         (html (ui/pairs [["Ref" "A1"] ["Paid" nil] ["Total" [:b "9"]] ["Note" "z"]]))))
  (is (= "<dl class=\"ui-pairs k\"><dt>&lt;a&gt;</dt><dd>&lt;b&gt;</dd></dl>" (html (ui/pairs {:class "k"} [["<a>" "<b>"]]))))
  (is (= "<dl class=\"ui-pairs\"><dt>Paid</dt><dd>false</dd><dt>Count</dt><dd>0</dd></dl>" (html (ui/pairs [["Paid" false] ["Count" 0]])))
      "only nil leaves a term out: a false shows, so a slip in the view is seen, not hidden")
  (is (= "<dl class=\"ui-pairs\"></dl>" (html (ui/pairs nil))))
  (doseq [args [[["a" "b"]] [[["a" "b"]] [["c" "d"]]] [[["a"]]]]]
    (is (= ["uikit-base: a pairs takes its attrs and one sequence of [term description]" {}] (refusal #(apply ui/pairs args))) (pr-str args))))

(deftest a-time-carries-its-moment-for-machines-and-the-hosts-words-for-people
  (let [madrid (java.time.ZonedDateTime/of 2026 1 15 20 0 0 0 (java.time.ZoneId/of "Europe/Madrid"))]
    (is (= "<time datetime=\"2026-01-15T19:00:00Z\">15 Jan, 20:00</time>" (html (ui/time (java.time.Instant/parse "2026-01-15T19:00:00Z") "15 Jan, 20:00"))))
    (is (= "<time class=\"c\" datetime=\"2026-01-15T20:00+01:00\">20:00</time>" (html (ui/time madrid {:datetime "x" "DATETIME" "y" :class "c"} "20:00")))
        "a zoned moment as its offset, never the zone's bracketed name; no attribute changes it")
    (is (= "<time datetime=\"2026-01-15T20:00+01:00\">t</time>" (html (ui/time (.toOffsetDateTime madrid) "t"))))
    (is (= "<time datetime=\"2026-01-15T20:00\">t</time>" (html (ui/time (java.time.LocalDateTime/of 2026 1 15 20 0) "t"))))
    (is (= "<time datetime=\"2026-01-15\">15/1</time>" (html (ui/time (java.time.LocalDate/of 2026 1 15) "15/1")))))
  (doseq [v [(java.util.Date. 0) (java.sql.Timestamp. 0) "2026-01-15" nil (java.time.LocalTime/of 1 2)]]
    (is (= ["uikit-base: a time is a java.time moment, date-time or date, or epoch milliseconds" {:value v}] (refusal #(ui/time v "x"))) (pr-str v)))
  (is (= ["uikit-base: a time shows something: its body is how the page says it" {}] (refusal #(ui/time (java.time.LocalDate/of 2026 1 15))))))

(deftest a-page-head-is-the-pages-own-heading-with-what-it-offers
  (is (= (str "<div class=\"ui-page-head x\" id=\"h\"><h3 class=\"ui-page-head__title\">&lt;T&gt;</h3><p class=\"ui-page-head__sub\">s</p>"
              "<div class=\"ui-page-head__actions ui-cluster\"><b>1</b><i>2</i></div></div>")
         (html (ui/page-head {:title "<T>" :subtitle "s" :level 3 :actions [[:b "1"] [:i "2"]] :attrs {:class "x" :id "h"}}))))
  (is (= "<div class=\"ui-page-head\" id=\"h\"><h2 class=\"ui-page-head__title\">T</h2></div>" (html (ui/page-head {:title "T" :level 2 :attrs {:id "h"}}))))
  (is (= [:div {:class "ui-page-head"} [:h1 {:class "ui-page-head__title"} "t"]] (ui/page-head {:title "t" :subtitle nil :actions []}))
      "the page's h1 unless told — since 0.8.0 the shell's header is a bar that holds none; no subtitle, no actions, nothing drawn for them")
  (is (= [:div {:class "ui-page-head"} [:h1 {:class "ui-page-head__title"} "t"]] (ui/page-head {:title "t" :level 1})))
  (is (str/includes? (html (ui/page-head {:title "t" :actions (map (fn [i] [:b i]) [1])})) "<div class=\"ui-page-head__actions ui-cluster\"><b>1</b></div>"))
  (doseq [t [nil false "" "  "]]
    (is (= ["uikit-base: a page-head has a title" {}] (refusal #(ui/page-head {:title t}))) (pr-str t)))
  (doseq [l [0 4 "1" nil 1.0]]
    (is (= ["uikit-base: a page-head's level is 1, 2 or 3" {:level l}] (refusal #(ui/page-head {:title "t" :level l}))) (pr-str l))))

(deftest crumbs-link-each-page-above-and-mark-this-one
  (is (= (str "<nav aria-label=\"Breadcrumbs\" class=\"ui-crumbs\"><ol><li>" (L "/c" nil "Courses") "</li><li>" (L "/c/1" nil "Al&lt;g") "</li>"
              "<li><span aria-current=\"page\">Week &lt;1&gt;</span></li></ol></nav>")
         (html (ui/crumbs {} {:items [["/c" "Courses"] ["/c/1" "Al<g"] [nil "Week <1>"]]})))
      "in order, links up, this page marked and no link; named in English with no translator")
  (is (str/includes? (html (ui/crumbs {:wb/tr (fn [k _] (str "tr:" k))} {:items [[nil "H"]]})) "aria-label=\"tr::uikit-base/breadcrumbs\"")
      "named by the kit's word in the reader's language")
  (is (= "<nav aria-label=\"Pa&quot;th\" class=\"ui-crumbs x\" id=\"i\"><ol><li><span aria-current=\"page\">Home</span></li></ol></nav>"
         (html (ui/crumbs req {:items [[nil "Home"]] :label "Pa\"th" :attrs {:class "x" :id "i"}}))))
  (is (str/includes? (html (ui/crumbs req {:items [[nil "H"]] :attrs {:aria-label "m"}})) "aria-label=\"m\"") "as a pager, the caller's own name wins")
  (doseq [items [[] nil [["/a" "A"]] [[nil "A"] [nil "B"]] [["/a" "A"] [nil "B"] [nil "C"]]]]
    (is (= ["uikit-base: a crumbs' items are paths up to this page, which has none" {}] (refusal #(ui/crumbs req {:items items}))) (pr-str items)))
  (doseq [p ["//evil.test" "javascript:x"]]
    (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/crumbs req {:items [[p "A"] [nil "B"]]}))) p))
  (is (not (str/includes? (html (ui/crumbs req {:items [["/a" {:onclick "evil()"}] [nil "B"]]})) "onclick=\""))
      "a label is the link's body, never its attributes")
  (doseq [items [[["/a" nil] [nil "B"]] [["/a" "A"] [nil " "]]]]
    (is (= ["uikit-base: every item of a crumbs has a label" {}] (refusal #(ui/crumbs req {:items items}))) (pr-str items))))

(deftest a-tabs-nav-links-the-views-of-a-list-and-marks-the-current-one
  (let [cur (fn [href body] (str/replace (L href nil body) "<a href" "<a aria-current=\"page\" href"))]
    (is (= (str "<nav aria-label=\"St&lt;&quot;\" class=\"ui-tabs x\" id=\"i\"><ul><li>" (L "/o" nil "All") "</li><li>" (cur "/o?s=open" "Op&lt;en") "</li></ul></nav>")
           (html (ui/tabs-nav req {:label "St<\"" :items [["/o" "All"] ["/o?s=open" "Op<en"]] :current "/o?s=open" :attrs {:class "x" :id "i"}}))))
    (is (= (str "<nav aria-label=\"S\" class=\"ui-tabs\"><ul><li>" (L "/o" nil "All") "</li><li>" (L "/p" nil "P") "</li></ul></nav>")
           (html (ui/tabs-nav req {:label "S" :items [["/o" "All"] ["/p" "P"]]})))
        "no current, none marked"))
  (doseq [a [{:aria-label "m"} {"Aria-Label" "m"}]]
    (is (str/starts-with? (html (ui/tabs-nav req {:label "S" :items [["/o" "A"]] :attrs a})) "<nav aria-label=\"S\"") (str "its name is its label: " (pr-str a))))
  (doseq [l [" " :k nil]]
    (is (= ["uikit-base: a tabs-nav is named by its label" {:label l}] (refusal #(ui/tabs-nav req {:label l :items [["/o" "A"]]}))) (pr-str l)))
  (doseq [c ["/x" false]]
    (is (= ["uikit-base: a tabs-nav's current is one of its items' paths" {:current c}] (refusal #(ui/tabs-nav req {:label "S" :items [["/o" "A"]] :current c}))) (pr-str c)))
  (doseq [items [[] [["/o" "All"] ["/o" "Again"]]]]
    (is (= ["uikit-base: a tabs-nav's items are one or more, each its own path" {}] (refusal #(ui/tabs-nav req {:label "S" :items items}))) (pr-str items)))
  (doseq [p ["//evil.test" "javascript:x" nil]]
    (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/tabs-nav req {:label "S" :items [[p "A"]]}))) (pr-str p)))
  (is (= ["uikit-base: every item of a tabs-nav has a label" {}] (refusal #(ui/tabs-nav req {:label "S" :items [["/a" ""]]})))))

(deftest a-wide-table-scrolls-in-a-named-region-the-keyboard-reaches
  (is (= (str "<div aria-label=\"Orders &lt;all&gt;\" class=\"ui-table-wrap\" role=\"region\" tabindex=\"0\"><table class=\"ui-table\"><tbody><tr><td>a</td>"
              "<td class=\"ui-num\">1.50</td></tr></tbody></table></div>")
         (html (ui/table {:rows [["a" (ui/cell {:class "ui-num"} "1.50")]] :scroll-label "Orders <all>"}))))
  (is (= "<table class=\"ui-table\"><tbody><tr><td>a</td></tr></tbody></table>" (html (ui/table {:rows [["a"]]})))
      "without a label, the table alone, as before")
  (doseq [l ["" "  " :k]]
    (is (= ["uikit-base: a table's scroll-label names its region" {:scroll-label l}] (refusal #(ui/table {:rows [] :scroll-label l}))) (pr-str l))))

(deftest a-card-may-carry-a-heading-and-a-footer-around-its-body
  (is (= "<div class=\"ui-card x\" id=\"c\"><h2 class=\"ui-card__head\">T&lt;</h2><p>b</p><i>c</i><div class=\"ui-card__foot\"><a>f</a></div></div>"
         (html (ui/card {:title "T<" :footer [:a "f"] :class "x" :id "c"} [:p "b"] [:i "c"]))))
  (is (= "<div class=\"ui-card\"><h4 class=\"ui-card__head\">T</h4>b</div>" (html (ui/card {:title "T" :level 4} "b"))))
  (is (= [:div {:class "ui-card"} "b"] (ui/card "b")) "no parts, the card it was")
  (is (= [:div {:class "ui-card" :id "c"} "b"] (ui/card {:id "c" :level 9} "b")) "a level means nothing without a title")
  (doseq [l [1 5 "2"]]
    (is (= ["uikit-base: a card's level is 2, 3 or 4" {:level l}] (refusal #(ui/card {:title "T" :level l} "b"))) (pr-str l))))

(deftest a-secret-is-shown-once-in-a-labelled-field-it-is-never-sent-from
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"tok\">Token</label>"
              "<input aria-describedby=\"tok-once\" autocomplete=\"off\" class=\"ui-input ui-input--code\" id=\"tok\" readonly=\"readonly\" spellcheck=\"false\" type=\"text\" value=\"ab&lt;c\" />"
              "<span class=\"ui-field__hint\" id=\"tok-once\">Copy it now: it will not be shown again.</span></div>")
         (html (ui/secret {} {:id "tok" :label "Token" :value "ab<c"}))))
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"tok\">Token</label>"
              "<input aria-describedby=\"tok-once mine\" autocomplete=\"off\" class=\"ui-input ui-input--code w\" id=\"tok\" readonly=\"readonly\" spellcheck=\"false\" type=\"text\" value=\"v\" />"
              "<span class=\"ui-field__hint\" id=\"tok-once\">Copy it now: it will not be shown again.</span></div>")
         (html (ui/secret {} {:id "tok" :label "Token" :value "v"
                              :attrs {:class "w" "READONLY" false "NAME" "x" :name "y" "Value" "z" :type "password" "ID" "other" :disabled true :aria-describedby "mine"}})))
      "read-only, its value, its id and its type its own; no name, so no form sends it; never disabled, or it could not be copied; the caller's description after its own")
  (let [[_ [_ {f :for}] [_ {i :id d :aria-describedby}] [_ {o :id}]] (ui/secret {} {:id "k" :label "K" :value "v"})]
    (is (and (= f i) (= (first (str/split d #" ")) o)) "the label names the field, and the field is described by the note beside it"))
  (is (str/includes? (html (ui/secret {:wb/tr (fn [k _] (str "tr:" k))} {:id "k" :label "K" :value "v"})) "tr::uikit-base/shown-once")
      "the note is the kit's word in the reader's language")
  (doseq [o [{:id nil} {:id " "} {:id "a b"} {:id :k} {:label nil} {:label ""} {:value nil} {:value " "}]]
    (is (= ["uikit-base: a secret has an id (one word), a label and a value" {:id (:id (merge {:id "k"} o))}]
           (refusal #(ui/secret {} (merge {:id "k" :label "K" :value "v"} o)))) (pr-str o))))

(deftest a-thread-is-its-messages-in-order-each-headed-by-who-and-when
  (is (= (str "<ol class=\"ui-thread t\"><li><article class=\"ui-message m\" id=\"m1\"><header class=\"ui-message__meta\"><span>Ada · 10:00</span></header><p>Hi&lt;</p></article></li>"
              "<li><article class=\"ui-message\">b</article></li><li><article class=\"ui-message\">c</article></li></ol>")
         (html (ui/thread {:class "t"} (ui/message {:meta [:span "Ada · 10:00"] :attrs {:id "m1" :class "m"}} [:p "Hi<"]) (ui/message {} "b") (ui/message {:meta " "} "c")))))
  (is (= "<ol class=\"ui-thread\"></ol>" (html (ui/thread)))))

(deftest a-time-takes-the-epoch-milliseconds-a-column-holds
  (doseq [[v dt] [[0 "1970-01-01T00:00:00Z"] [(int 1000) "1970-01-01T00:00:01Z"] [1763164800000 "2025-11-15T00:00:00Z"] [-1 "1969-12-31T23:59:59.999Z"]]]
    (is (= (str "<time datetime=\"" dt "\">t</time>") (html (ui/time v "t"))) (pr-str v)))
  (doseq [v [1.5 5N (short 5) Long/MAX_VALUE (java.time.Instant/parse "+10000-01-01T00:00:00Z") (java.time.Instant/parse "-0001-01-01T00:00:00Z")]]
    (is (= ["uikit-base: a time is a java.time moment, date-time or date, or epoch milliseconds" {:value v}] (refusal #(ui/time v "t"))) (pr-str v))))

(deftest a-confirms-first-step-and-element-take-their-own-attributes
  (let [h (html (ui/confirm req "/d" {:label "Delete" :confirm-label "Yes" :subject "Ada"
                                      :first {:variant :danger :id "f" :class "x"} :details {:id "c" :open true "OPEN" true :class "y"}}))]
    (is (str/starts-with? h "<details class=\"ui-confirm y\" id=\"c\"><summary class=\"ui-btn ui-btn--danger x\" id=\"f\">Delete<span class=\"ui-sr-only\"> Ada</span></summary>")
        (str "the element's attrs on the details, the first step's on the summary, styled as its variant: " h))
    (is (not (re-find #"(?i)\bopen\b" h)) "never opened by the server: the first step is the person's")
    (is (str/includes? h "<button class=\"ui-btn ui-btn--danger\" type=\"submit\">Yes<span class=\"ui-sr-only\"> Ada</span></button>")))
  (doseq [a [{:type "button"} {:name "n"} {:value "v"} {:size :sm} {"type" "x"}]]
    (is (= ["uikit-base: a confirm's first step takes a variant and attributes, never a type, name, value or size" {:attributes [(keyword (str/lower-case (name (key (first a)))))]}]
           (refusal #(ui/confirm req "/d" {:label "D" :confirm-label "Y" :first a}))) (pr-str a)))
  (is (= ["uikit-base: a button's :variant is one of the kit's" {:variant "x"}] (refusal #(ui/confirm req "/d" {:label "D" :confirm-label "Y" :first {:variant "x"}}))))
  (doseq [[a k] [[{:hx-post "/d" :hx-trigger "click"} [:hx-post :hx-trigger]] [{"DATA-HX-GET" "/x"} [:data-hx-get]] [{:hx-post:inherited "/d"} [:hx-post:inherited]]]]
    (is (= ["uikit-base: a confirm's first step only opens it; it takes no htmx" {:attributes k}]
           (refusal #(ui/confirm req "/d" {:label "D" :confirm-label "Y" :first a}))) (str "the first press only opens: " (pr-str a))))
  (doseq [[a k] [[{:hx-post "/d" :hx-trigger "toggle"} [:hx-post]] [{"data-hx-delete" "/d"} [:data-hx-delete]] [{:hx-put:inherited "/d"} [:hx-put:inherited]]]]
    (is (= ["uikit-base: a confirm's element sends nothing; only its second step does" {:attributes k}]
           (refusal #(ui/confirm req "/d" {:label "D" :confirm-label "Y" :details a}))) (str "opening it sends nothing: " (pr-str a))))
  (is (str/includes? (html (ui/confirm req "/d" {:label "D" :confirm-label "Y" :details {:hx-get "/n" :hx-trigger "toggle"}})) "hx-get=\"/n\"")
      "a GET on opening, to fetch what the second step shows, is the host's"))

(deftest a-link-button-names-its-row-and-a-download-loads-as-a-document
  (is (str/ends-with? (html (ui/link-button "/a" {:subject "Ada"} "Edit")) "Edit<span class=\"ui-sr-only\"> Ada</span></a>"))
  (is (not (str/includes? (html (ui/link-button "/a" {:subject "Ada"} "Edit")) "subject")) "the subject is no attribute")
  (is (= (html (ui/link-button "/a" "Edit")) (html (ui/link-button "/a" {:subject " "} "Edit"))) "a blank subject is none")
  (is (= "<a class=\"ui-btn ui-btn--primary\" download=\"m.csv\" href=\"/a.csv\">CSV<span class=\"ui-sr-only\"> May</span></a>"
         (html (ui/link-button "/a.csv" {:download? true :variant :primary :subject "May" :download "m.csv"} "CSV")))
      "a plain link: no swap, so the browser loads it as a document")
  (doseq [p ["//evil" "javascript:x" "https://e.test/a" "a.csv" "/\\evil" "" nil "/a b"]]
    (is (= ["uikit-base: a download's path is a path on this origin" {:path p}] (refusal #(ui/link-button p {:download? true} "x"))) (pr-str p)))
  (doseq [a [{:hx-get "/x"} {:href "/x"} {:data-hx-get "/x"} {"HX-GET" "/x"}]]
    (is (= "uikit-base: a download's attrs give no href and no htmx" (first (refusal #(ui/link-button "/a" (assoc a :download? true) "x")))) (pr-str a))))

(deftest an-action-shows-what-it-answers-before-its-button
  (is (= (str "<form action=\"/d\" class=\"ui-action\" method=\"post\">" TOKEN "<input name=\"a\" type=\"hidden\" value=\"1\" /><p>Sure?</p>"
              "<button class=\"ui-btn\" type=\"submit\">Go</button></form>")
         (html (ui/action req "/d" {:label "Go" :hidden {:a 1} :before [:p "Sure?"]})))))

(deftest a-secret-may-carry-the-hosts-own-note
  (let [h (html (ui/secret {} {:id "s" :label "S" :value "v" :note "Keep it safe."}))]
    (is (str/includes? h "<span class=\"ui-field__hint\" id=\"s-once\">Keep it safe.</span>"))
    (is (not (str/includes? h "Copy it now")) "in place of the kit's, not beside it"))
  (is (str/includes? (html (ui/secret {} {:id "s" :label "S" :value "v" :note " "})) "Copy it now: it will not be shown again.")
      "a blank note is none"))

(def ^:private es-tr
  (wb/translator {:default-locale :es :dict {:es {:a {:due "Entrega: %1, antes de %2." :rev "%2 antes que %1" :twice "%1 y %1"
                                                      :lost "Sin nada" :raw "<b>&</b> %1"}}}} [:es]))

(deftest a-sentence-holds-its-parts-where-the-translation-puts-them
  (let [r {:wb/tr es-tr} s #(html [:p (apply ui/sentence r %&)])]
    (is (= "<p>Entrega: <time datetime=\"1970-01-01T00:00:00Z\">1 ene</time>, antes de <b>&lt;x&gt;</b>.</p>" (s :a/due (ui/time 0 "1 ene") [:b "<x>"])))
    (is (= "<p><i>2</i> antes que <i>1</i></p>" (s :a/rev [:i 1] [:i 2])) "in the translation's order, not the call's")
    (is (= "<p><i>1</i> y <i>1</i></p>" (s :a/twice [:i 1])))
    (is (= "<p>Sin nada</p>" (s :a/lost [:i 1])) "a part the translation leaves out is left out")
    (is (= "<p>&lt;b&gt;&amp;&lt;/b&gt; &lt;raw&gt;</p>" (s :a/raw "<raw>")) "the word's text and a text part are escaped")
    (is (not (re-find #"[\uE000\uE001]" (s :a/due "a" "b"))) "no marker of the kit's is ever shown")
    (is (= "<p>y antes que x\uE0000\uE001</p>" (s :a/rev "x\uE0000\uE001" "y")) "a part that spells a marker is shown as given, never expanded"))
  (is (= ["uikit-base: a sentence is translated by web-base; the request carries no :wb/tr" {:word :a/due}] (refusal #(ui/sentence {} :a/due "x"))))
  (is (= ["uikit-base: a sentence's word is text in the dictionary" {:word :a/missing}] (refusal #(ui/sentence {:wb/tr es-tr} :a/missing))))
  (is (= ["uikit-base: a sentence's word asks for more parts than it was given" {:word :a/due :parts 1}] (refusal #(ui/sentence {:wb/tr es-tr} :a/due "x"))))
  (is (= ["uikit-base: a sentence's parts are something to show" {:word :a/rev}] (refusal #(ui/sentence {:wb/tr es-tr} :a/rev "x" nil)))))

(deftest a-table-heads-its-columns-and-captions-what-it-lists
  (is (= (str "<table class=\"ui-table\"><caption>C&lt;</caption><thead><tr><th scope=\"col\">A</th><th scope=\"col\">B&amp;</th></tr></thead>"
              "<tbody><tr><td>a1</td><td>b1</td></tr><tr><td>a2</td><td><b>x&lt;</b></td></tr></tbody></table>")
         (html (ui/table {:caption "C<" :head ["A" "B&"] :rows [["a1" "b1"] ["a2" [:b "x<"]]]}))))
  (is (= "<table class=\"ui-table\"><tbody><tr><td>a</td></tr></tbody></table>" (html (ui/table {:rows [["a"]]})))
      "no caption or head, none drawn"))

(deftest a-row-header-is-each-rows-first-cell-and-no-other
  (is (= (str "<table class=\"ui-table\"><thead><tr><th scope=\"col\">A</th><th scope=\"col\">B</th></tr></thead>"
              "<tbody><tr><th scope=\"row\">a1</th><td>b1</td></tr><tr><th scope=\"row\">a2</th><td>b2</td></tr></tbody></table>")
         (html (ui/table {:head ["A" "B"] :rows [["a1" "b1"] ["a2" "b2"]] :row-header? true})))))

(deftest a-table-cell-holds-any-markup-and-the-table-keeps-the-callers-attributes
  (is (= (str "<table class=\"ui-table mine\" id=\"t\"><tbody><tr><td>" (L "/t/1" nil "R1")
              "</td><td><form method=\"post\"><button>x</button></form></td><td>a<i>b</i></td></tr></tbody></table>")
         (html (ui/table {:rows [[(wb/link "/t/1" "R1") [:form {:method "post"} [:button "x"]] (list "a" [:i "b"])]] :attrs {:class "mine" :id "t"}}))))
  (is (= ["uikit-base: an attribute is named by a keyword or a string" {:attribute 1}] (refusal #(ui/table {:rows [] :attrs {1 2}})))))

(deftest a-cell-carries-its-own-attributes-and-the-header-keeps-its-scope
  (is (= "<table class=\"ui-table\"><tbody><tr><td class=\"yours\" id=\"c\">x<b>y</b></td><td>z</td></tr></tbody></table>"
         (html (ui/table {:rows [[(ui/cell {:class "yours" :id "c"} "x" [:b "y"]) "z"]]}))))
  (is (= (str "<table class=\"ui-table\"><thead><tr><th class=\"num\" id=\"h\" scope=\"col\">A</th><th scope=\"col\">B</th></tr></thead>"
              "<tbody></tbody></table>")
         (html (ui/table {:head [(ui/cell {:class "num" :scope "row" :id "h"} "A") "B"] :rows []})))
      "a head cell keeps scope=col whatever its attrs say")
  (is (= "<table class=\"ui-table\"><thead><tr><th scope=\"col\">A</th></tr></thead><tbody></tbody></table>"
         (html (ui/table {:head [(ui/cell {"SCOPE" "row"} "A")] :rows []})))
      "nor by a string spelling of it")
  (is (= "<table class=\"ui-table\"><tbody><tr><th class=\"k\" id=\"r\" scope=\"row\">a</th><td scope=\"x\">b</td></tr></tbody></table>"
         (html (ui/table {:rows [[(ui/cell {:class "k" :scope "col" :id "r"} "a") (ui/cell {:scope "x"} "b")]] :row-header? true})))
      "a row header keeps scope=row; an ordinary cell has no scope of the kit's to keep")
  (is (= ["uikit-base: an attribute is named by a keyword or a string" {:attribute 1}]
         (refusal #(html (ui/table {:rows [[(ui/cell {1 2} "a")]]}))))))

(defn- booking-day [other?]
  (html (ui/table {:head ["Hour" (when other? "Yours") "Who" ""]
                   :rows [["09:00" (ui/cell {:class "yours"} "10:00") "ada" [:form "f"]]
                          ["10:00" (ui/cell {:class "yours"} "11:00") "free" nil]]})))

(deftest a-column-whose-head-is-nil-is-drawn-nowhere
  (is (= (str "<table class=\"ui-table\"><thead><tr><th scope=\"col\">Hour</th><th scope=\"col\">Who</th><th scope=\"col\"></th></tr></thead>"
              "<tbody><tr><td>09:00</td><td>ada</td><td><form>f</form></td></tr><tr><td>10:00</td><td>free</td><td></td></tr></tbody></table>")
         (booking-day false))
      "the nil column leaves the head and every row; the empty-headed one stays, its nil cell an empty td")
  (is (= (str "<table class=\"ui-table\"><thead><tr><th scope=\"col\">Hour</th><th scope=\"col\">Yours</th><th scope=\"col\">Who</th><th scope=\"col\"></th></tr></thead>"
              "<tbody><tr><td>09:00</td><td class=\"yours\">10:00</td><td>ada</td><td><form>f</form></td></tr>"
              "<tr><td>10:00</td><td class=\"yours\">11:00</td><td>free</td><td></td></tr></tbody></table>")
         (booking-day true)))
  (is (not-any? #(str/includes? % "<cell") [(booking-day false) (booking-day true)]) "the cell marker is never drawn"))

(deftest without-a-nil-head-nothing-is-dropped
  (is (= "<table class=\"ui-table\"><tbody><tr><td>a</td><td></td><td>c</td></tr></tbody></table>"
         (html (ui/table {:rows [["a" nil "c"]]}))
         (html (ui/table {:head [] :rows [["a" nil "c"]]})))
      "without a head a nil cell is an empty td")
  (is (= "<table class=\"ui-table\"><thead><tr><th scope=\"col\">A</th></tr></thead><tbody><tr><td>a</td><td>b</td></tr></tbody></table>"
         (html (ui/table {:head ["A"] :rows [["a" "b"]]})))
      "a cell past the head is still drawn: only a nil head entry drops a column"))

(defn- tr-for
  "A translator as web-base builds it for a host speaking `locales`, with the kit's plugin
  merged in: the real merge, never the kit's dictionary read back."
  [locale]
  (wb/translator (:i18n (wb/expand {:routes [] :plugins [(web/plugin)] :i18n {:default-locale :en :locales [:en :es]}})) [locale]))

(deftest a-pager-links-each-side-in-the-readers-language-around-where-the-reader-is
  (let [o {:previous "/l?page=1" :next "/l?page=3&q=a" :where "page 2 of 5"}]
    (is (= (str "<nav aria-label=\"Pages\" class=\"ui-pager\">" (L "/l?page=1" "prev" "Previous") "<span class=\"ui-pager__where\">page 2 of 5</span>"
                (L "/l?page=3&amp;q=a" "next" "Next") "</nav>")
           (html (ui/pager {:wb/tr (tr-for :en)} o))))
    (is (= (str "<nav aria-label=\"Páginas\" class=\"ui-pager\">" (L "/l?page=1" "prev" "Anterior") "<span class=\"ui-pager__where\">page 2 of 5</span>"
                (L "/l?page=3&amp;q=a" "next" "Siguiente") "</nav>")
           (html (ui/pager {:wb/tr (tr-for :es)} o)))
        "in Spanish")
    (is (= (str "<nav aria-label=\"Pp\" class=\"ui-pager\">" (L "/l?page=1" "prev" "Back") "<span class=\"ui-pager__where\">page 2 of 5</span>"
                (L "/l?page=3&amp;q=a" "next" "Fwd") "</nav>")
           (html (ui/pager {:wb/tr (tr-for :es)} (assoc o :label "Pp" :previous-label "Back" :next-label "Fwd"))))
        "an explicit label wins over the dictionary"))
  (is (= (str "<nav aria-label=\"Pages\" class=\"ui-pager\">" (L "/l?page=2" "next" "Next") "</nav>")
         (html (ui/pager {} {:next "/l?page=2"})))
      "with no translator at all, the kit's English: a link always has a name")
  (is (= (str "<nav aria-label=\"Pages\" class=\"ui-pager\">" (L "/l?page=2" "next" "Next") "</nav>")
         (html (ui/pager {:wb/tr (wb/translator {:default-locale :fr :dict {:fr {:x {:y "Y"}}}} [:fr])} {:next "/l?page=2"})))
      "and in a language the kit does not speak")
  (is (= (str "<nav aria-label=\"Mine\" class=\"ui-pager x\" id=\"p\">" (L "/l" "prev" "Anterior") "</nav>")
         (html (ui/pager {:wb/tr (tr-for :es)} {:previous "/l" :attrs {:class "x" :aria-label "Mine" :id "p"}})))
      "attrs on the nav, its own aria-label too")
  (is (= ["web-base: link's href must be a path on this origin" #:wb{:link :href}]
         (refusal #(ui/pager {} {:previous "https://evil.test/"})))
      "its links are web-base's: an off-origin path is refused there"))

(deftest a-pager-with-no-page-either-side-is-nothing
  (is (nil? (ui/pager {:wb/tr (tr-for :es)} {:where "page 1 of 1" :label "Pages"})))
  (is (nil? (ui/pager {} {}))))

(deftest the-plugin-brings-the-kits-words-and-a-host-may-change-any
  (let [o    {:previous "/a" :next "/b" :where "page 2 of 5"}
        app  (fn [i18n] (wb/handler {:routes [["/" {:wb/layouts [shell/page] :get (fn [q] {:status 200 :body (ui/pager q o)})}]]
                                    :session {:key KEY} :plugins [(web/plugin)] :i18n i18n}))
        main #(second (re-find #"(<main[^>]*>.*</main>)" (str (:body %))))]
    (is (= (str "<main class=\"wb-main\" tabindex=\"-1\"><nav aria-label=\"Páginas\" class=\"ui-pager\">" (L "/a" "prev" "Anterior")
                "<span class=\"ui-pager__where\">page 2 of 5</span>" (L "/b" "next" "Siguiente") "</nav></main>")
           (main ((app {:default-locale :es}) (mock/request :get "/"))))
        "a host speaking Spanish: the plugin's words, merged by web-base")
    (is (str/includes? (str (:body ((wb/handler {:routes [["/" {:wb/layouts [shell/page] :get (fn [q] {:status 200 :body (ui/crumbs q {:items [[nil "x"]]})})}]]
                                                 :session {:key KEY} :plugins [(web/plugin)] :i18n {:default-locale :es}})
                                    (mock/request :get "/"))))
                       "<nav aria-label=\"Ruta de navegación\" class=\"ui-crumbs\">")
        "and the crumbs' name")
    (is (str/includes? (str (:body ((wb/handler {:routes [["/" {:wb/layouts [shell/page] :get (fn [q] {:status 200 :body (ui/secret q {:id "k" :label "K" :value "v"})})}]]
                                                 :session {:key KEY} :plugins [(web/plugin)] :i18n {:default-locale :es}})
                                    (mock/request :get "/"))))
                       "Cópialo ahora: no se volverá a mostrar.")
        "and the secret's note")
    (doseq [[component spanish] [[#(ui/close-button %) "<span class=\"ui-sr-only\">Cerrar</span>"]
                                 [#(ui/spinner %) "<span class=\"ui-sr-only\">Cargando…</span>"]]]
      (is (str/includes? (str (:body ((wb/handler {:routes [["/" {:wb/layouts [shell/page] :get (fn [q] {:status 200 :body (component q)})}]]
                                                   :session {:key KEY} :plugins [(web/plugin)] :i18n {:default-locale :es}})
                                      (mock/request :get "/"))))
                         spanish)
          (str "and the kit's word in " spanish)))
    (is (str/includes? (str (main ((app {:default-locale :es :dict {:es {:uikit-base {:next "Más"}}}}) (mock/request :get "/"))))
                       (str (L "/b" "next" "Más") "</nav>"))
        "a host's own word wins over the kit's")
    (is (= "web-base: plugins bring dictionaries for [:en :es]; the host chooses the locale with :i18n :default-locale, as in :i18n {:default-locale :en}"
           (try (app nil) nil (catch ExceptionInfo e (ex-message e))))
        "a host that brings words through the plugin chooses its locale, or the boot is refused naming the key")))

(deftest rows-are-a-list-of-rows-each-addressed-by-its-attributes
  (is (= "<ul class=\"ui-rows\"></ul>" (html (ui/rows))))
  (is (= "<ul class=\"ui-rows mine\" hx-target=\"this\" id=\"list\"><li class=\"ui-row a b\" hx-target=\"#r1\" id=\"r1\"><span>A&lt;</span>t</li><li class=\"ui-row\">plain</li></ul>"
         (html (ui/rows {:id "list" :class "mine" :hx-target "this"} (ui/row {:id "r1" :hx-target "#r1" :class ["a" :b]} [:span "A<"] "t") (ui/row "plain")))))
  (is (= "<li class=\"ui-row x\" id=\"i\">b</li>" (html (ui/row {"CLASS" "x" :ID "i"} "b"))) "attributes named as a browser reads them")
  (is (= "<ol class=\"ui-rows h\"><li class=\"ui-row\">first</li></ol>" (html (ui/rows {:ordered? true :class "h"} (ui/row "first"))))
      "rows whose order means something are an ol, the option no attribute of it")
  (is (= "<ul class=\"ui-rows ui-rows--plain\"><li class=\"ui-row\">x</li></ul>" (html (ui/rows {:plain? true} (ui/row "x")))))
  (is (= "<ol class=\"ui-rows ui-rows--plain h\" id=\"l\"><li class=\"ui-row\">x</li></ol>"
         (html (ui/rows {:plain? true :ordered? true :class "h" :id "l"} (ui/row "x"))))
      "plain rows combine with ordered and the caller's class, neither option an attribute")
  (is (= "<ul class=\"ui-rows\"><li class=\"ui-row\">x</li></ul>" (html (ui/rows {:plain? false} (ui/row "x")))) "plain only when asked")
  (is (= ["uikit-base: an attribute is named by a keyword or a string" {:attribute 1}] (refusal #(ui/row {1 2} "b")))))

(deftest a-tables-rows-take-their-own-attributes
  (is (= "<table class=\"ui-table\" id=\"t\"><tbody><tr class=\"sel\" hx-target=\"this\" id=\"row-a1\"><td>a1</td><td>b1</td></tr><tr><td>a2</td><td>b2</td></tr></tbody></table>"
         (html (ui/table {:rows [["a1" "b1"] ["a2" "b2"]] :attrs {:id "t"}
                          :row-attrs (fn [r] (when (= "a1" (first r)) {:id "row-a1" :class "sel" :hx-target "this"}))})))
      "each row its own, a row without none, the table its own")
  (is (= "<table class=\"ui-table\"><tbody><tr id=\"a1\"><th scope=\"row\">a1</th><td>b1</td></tr></tbody></table>"
         (html (ui/table {:rows [["a1" "b1"]] :row-header? true :row-attrs (fn [r] {:id (first r)})}))))
  (is (= ["uikit-base: an attribute is named by a keyword or a string" {:attribute 1}]
         (refusal #(html (ui/table {:rows [["a"]] :row-attrs (fn [_] {1 2})}))))))

(deftest a-checkbox-field-is-ticked-by-its-value-and-sends-its-own
  (let [W "<div class=\"ui-field ui-field--check\">" LB "<label class=\"ui-field__label\" for=\"ok\">Agree</label>"
        f #(html (ui/field req (merge {:id "ok" :label "Agree" :type "checkbox"} %)))]
    (is (= (str W "<input class=\"ui-check\" id=\"ok\" name=\"ok\" type=\"checkbox\" value=\"on\" />" LB "</div>") (f {})) "unticked, the box before its label")
    (is (= (f {}) (f {:value false})) "false is unticked")
    (is (= (str W "<input checked=\"checked\" class=\"ui-check\" id=\"ok\" name=\"ok\" type=\"checkbox\" value=\"on\" />" LB "</div>") (f {:value true})) "ticked")
    (is (= (f {:value true}) (f {:value "on"})) "a refused form's \"on\" is ticked")
    (is (= (str W "<input checked=\"checked\" class=\"ui-check x\" id=\"ok\" name=\"ok\" type=\"checkbox\" value=\"yes\" />" LB "</div>")
           (f {:value true :attrs {:value "yes" :class "x"}}))
        "what it sends is the caller's")
    (is (str/includes? (f {:attrs {:type "text"}}) "type=\"checkbox\"") "and it stays a checkbox")
    (is (= (str W "<input aria-describedby=\"ok-error o\" aria-invalid=\"true\" class=\"ui-check\" id=\"ok\" name=\"ok\" type=\"checkbox\" value=\"on\" />" LB
                "<span class=\"ui-field__error\" id=\"ok-error\">tr::e:[]</span></div>")
           (f {:error :e :attrs {:aria-invalid "false" :aria-describedby "o"}}))
        "a refused box is marked and described like any field, the caller's description after the error's")))

(deftest an-inline-field-lays-its-label-and-control-on-one-line
  (is (= "<div class=\"ui-field ui-field--inline\"><label class=\"ui-field__label\" for=\"q\">Q</label><input class=\"ui-input\" id=\"q\" name=\"q\" type=\"text\" /></div>"
         (html (ui/field req {:id "q" :label "Q" :inline? true}))))
  (is (str/starts-with? (html (ui/field req {:id "q" :label "Q" :inline? false})) "<div class=\"ui-field\"><label") "not unless asked")
  (is (str/starts-with? (html (ui/field req {:id "c" :label "C" :type "checkbox" :inline? true})) "<div class=\"ui-field ui-field--check ui-field--inline\">")))

(deftest a-badge-has-its-kinds-class-and-neutral-has-none-of-its-own
  (is (= "<span class=\"ui-badge\">Open</span>" (html (ui/badge :neutral "Open"))))
  (doseq [k [:primary :success :danger :warning :info]]
    (is (= (str "<span class=\"ui-badge ui-badge--" (name k) "\">Open</span>") (html (ui/badge k "Open"))) (name k)))
  (is (= "<span class=\"ui-badge ui-badge--success mine\" id=\"b\" title=\"t\">Paid<b>!&lt;</b></span>"
         (html (ui/badge :success {:class "mine" :id "b" :title "t"} "Paid" [:b "!<"]))))
  (doseq [k [:bad nil "success" "primary" :ok :secondary]]
    (is (= ["uikit-base: a badge is :neutral, :primary, :success, :danger, :warning or :info" {:kind k}] (refusal #(ui/badge k "x"))) (pr-str k))))

(deftest a-card-is-a-surface-around-its-body
  (is (= "<div class=\"ui-card\"><h2>T</h2>body&lt;</div>" (html (ui/card [:h2 "T"] "body<"))))
  (is (= "<div class=\"ui-card mine\" id=\"c\"><p>x</p></div>" (html (ui/card {:class "mine" :id "c"} [:p "x"])))))

(defn- radio [opts] (html (ui/field req (merge {:id "r" :label "R" :type "radio" :options [[1 "One"] [2 "Two"] ["3" "Three"]]} opts))))
(defn- R [i v l attrs] (str "<label class=\"ui-field__choice\"><input " attrs "class=\"ui-check\" id=\"r-" i "\" name=\"r\" type=\"radio\" value=\"" v "\" />" l "</label>"))

(deftest a-radio-group-is-a-fieldset-named-by-its-legend-and-every-radio-is-wired
  (let [w "aria-describedby=\"r-error r-hint\" aria-invalid=\"true\" "]
    (is (= (str "<fieldset class=\"ui-field ui-field--group\"><legend class=\"ui-field__label\">R<span aria-hidden=\"true\" class=\"ui-field__req\">*</span></legend>"
                "<span class=\"ui-field__hint\" id=\"r-hint\">H</span>"
                "<label class=\"ui-field__choice\"><input " w "class=\"ui-check\" id=\"r-0\" name=\"r\" required=\"required\" type=\"radio\" value=\"1\" />One</label>"
                "<label class=\"ui-field__choice\"><input " w "checked=\"checked\" class=\"ui-check\" id=\"r-1\" name=\"r\" required=\"required\" type=\"radio\" value=\"2\" />Two</label>"
                "<label class=\"ui-field__choice\"><input " w "class=\"ui-check\" id=\"r-2\" name=\"r\" required=\"required\" type=\"radio\" value=\"3\" />Three</label>"
                "<span class=\"ui-field__error\" id=\"r-error\">tr::e:[]</span></fieldset>")
           (radio {:value "2" :error :e :hint "H" :required? true}))
        "one name, the value's radio checked, each refused, described and required")
    (is (= (str "<fieldset class=\"ui-field ui-field--group\"><legend class=\"ui-field__label\">R</legend>"
                (R 0 1 "One" "") (R 1 2 "Two" "") (R 2 3 "Three" "") "</fieldset>")
           (radio {}))
        "a plain group")))

(deftest a-field-says-in-the-hosts-words-what-the-browser-refused-and-describes-nothing-with-it
  (let [M "<span class=\"ui-field__invalid\">tr::m/x:[]</span>"
        f #(html (ui/field req (merge {:id "a" :label "A" :invalid-message :m/x} %)))]
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"a\">A</label>"
                "<input class=\"ui-input\" id=\"a\" name=\"a\" type=\"text\" />" M "</div>")
           (f {}))
        "text: last, translated, with no id, and the control neither described nor marked invalid by it")
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"a\">A</label><span class=\"ui-field__hint\" id=\"a-hint\">H</span>"
                "<input aria-describedby=\"a-error a-hint\" aria-invalid=\"true\" class=\"ui-input\" id=\"a\" name=\"a\" type=\"text\" />"
                "<span class=\"ui-field__error\" id=\"a-error\">tr::e:[]</span><span class=\"ui-field__invalid\">tr::m/min:[3]</span></div>")
           (f {:error :e :hint "H" :invalid-message [:m/min 3]}))
        "after the server's error, with its arguments, and out of the description the error and the hint make")
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"a\">A</label><textarea class=\"ui-input\" id=\"a\" name=\"a\"></textarea>" M "</div>")
           (f {:type "textarea"}))
        "textarea")
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"a\">A</label><select class=\"ui-input\" id=\"a\" name=\"a\"><option value=\"k\">K</option></select>" M "</div>")
           (f {:type "select" :options [["k" "K"]]}))
        "select")
    (is (= (str "<div class=\"ui-field ui-field--check\"><input class=\"ui-check\" id=\"a\" name=\"a\" type=\"checkbox\" value=\"on\" />"
                "<label class=\"ui-field__label\" for=\"a\">A</label>" M "</div>")
           (f {:type "checkbox"}))
        "checkbox: after its label")
    (is (= (str "<div class=\"ui-field ui-field--check\"><input class=\"ui-check ui-switch\" id=\"a\" name=\"a\" role=\"switch\" type=\"checkbox\" value=\"on\" />"
                "<label class=\"ui-field__label\" for=\"a\">A</label>" M "</div>")
           (f {:type "switch"}))
        "switch")
    (is (= (str "<fieldset class=\"ui-field ui-field--group\"><legend class=\"ui-field__label\">R</legend>"
                (R 0 1 "One" "") (R 1 2 "Two" "") (R 2 3 "Three" "") M "</fieldset>")
           (radio {:invalid-message :m/x}))
        "a radio group: once, after its radios")
    (is (= (str "<fieldset class=\"ui-field ui-field--group\"><legend class=\"ui-field__label\">R</legend>"
                "<label class=\"ui-field__choice\"><input aria-describedby=\"r-error\" aria-invalid=\"true\" class=\"ui-check\" id=\"r-0\" name=\"r\" type=\"radio\" value=\"1\" />One</label>"
                "<label class=\"ui-field__choice\"><input aria-describedby=\"r-error\" aria-invalid=\"true\" class=\"ui-check\" id=\"r-1\" name=\"r\" type=\"radio\" value=\"2\" />Two</label>"
                "<label class=\"ui-field__choice\"><input aria-describedby=\"r-error\" aria-invalid=\"true\" class=\"ui-check\" id=\"r-2\" name=\"r\" type=\"radio\" value=\"3\" />Three</label>"
                "<span class=\"ui-field__error\" id=\"r-error\">tr::e:[]</span>" M "</fieldset>")
           (radio {:error :e :invalid-message :m/x}))
        "a refused radio group: after its error, out of every radio's description")
    (is (= "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"a\">A</label><input class=\"ui-input\" id=\"a\" name=\"a\" type=\"text\" /></div>"
           (f {:invalid-message nil}))
        "nil adds nothing")
    (is (= [:div.ui-field [:label.ui-field__label {:for "a"} "A"] [:input {:type "text", :value nil, :id "a", :name "a", :class "ui-input"}] nil]
           (ui/field req {:id "a" :label "A"}))
        "absent, the Hiccup is the one a plain field always answered")))

(deftest an-inline-radio-group-says-so-in-its-class-and-nowhere-else
  (let [w "aria-describedby=\"r-error r-hint\" aria-invalid=\"true\" "]
    (is (= (str "<fieldset class=\"ui-field ui-field--group ui-field--inline\"><legend class=\"ui-field__label\">R<span aria-hidden=\"true\" class=\"ui-field__req\">*</span></legend>"
                "<span class=\"ui-field__hint\" id=\"r-hint\">H</span>"
                "<label class=\"ui-field__choice\"><input " w "class=\"ui-check\" id=\"r-0\" name=\"r\" required=\"required\" type=\"radio\" value=\"1\" />One</label>"
                "<label class=\"ui-field__choice\"><input " w "checked=\"checked\" class=\"ui-check\" id=\"r-1\" name=\"r\" required=\"required\" type=\"radio\" value=\"2\" />Two</label>"
                "<label class=\"ui-field__choice\"><input " w "class=\"ui-check\" id=\"r-2\" name=\"r\" required=\"required\" type=\"radio\" value=\"3\" />Three</label>"
                "<span class=\"ui-field__error\" id=\"r-error\">tr::e:[]</span></fieldset>")
           (radio {:inline? true :value "2" :error :e :hint "H" :required? true}))
        "inline: the fieldset's class alone"))
  (is (= (str "<fieldset class=\"ui-field ui-field--group\"><legend class=\"ui-field__label\">R</legend>"
              (R 0 1 "One" "") (R 1 2 "Two" "") (R 2 3 "Three" "") "</fieldset>")
         (radio {:inline? false}))
      "a false :inline? is a plain group")
  (let [opts  {:id "r" :label "R" :type "radio" :options [[1 "One"]]}
        plain (ui/field req opts)]
    (is (and (vector? plain) (= :fieldset (first plain))) "witness: a radio field is a fieldset")
    (is (= (assoc-in plain [1 :class] "ui-field ui-field--group ui-field--inline") (ui/field req (assoc opts :inline? true)))
        "the Hiccup differs in that class and nothing else")))

(deftest a-radio-is-checked-by-its-value-as-text-and-the-caller-cannot-break-the-group
  (doseq [[value checked] [["2" "value=\"2\""] [2 "value=\"2\""] [3 "value=\"3\""] ["3" "value=\"3\""]]]
    (let [h (radio {:value value})]
      (is (= [checked] (map second (re-seq #"checked=\"checked\" class=\"ui-check\" id=\"r-\d\" name=\"r\" type=\"radio\" (value=\"\d\")" h)))
          (str (pr-str value) ": exactly one checked, compared as text"))))
  (is (not (str/includes? (html (ui/field req {:id "r" :label "R" :type "radio" :options [["" "None"] ["a" "A"]] :value nil})) "checked"))
      "no value, nothing checked: not even the option whose value is empty")
  (is (= (str "<fieldset class=\"ui-field ui-field--group\"><legend class=\"ui-field__label\">R</legend>"
              "<label class=\"ui-field__choice\"><input checked=\"checked\" class=\"ui-check k\" id=\"b-0\" name=\"x\" type=\"radio\" value=\"3\" />T</label>"
              "<label class=\"ui-field__choice\"><input class=\"ui-check k\" id=\"b-1\" name=\"x\" type=\"radio\" value=\"4\" />U</label></fieldset>")
         (html (ui/field req {:id "r" :label "R" :type "radio" :options [[3 "T"] [4 "U"]] :value "3"
                              :attrs {:id "b" :value "z" :checked true :type "text" :name "x" :class "k"}})))
      "the caller's attrs go on each radio; its name names the group, its id their base; never their type, value or checked"))

(deftest a-plain-field-is-the-hiccup-0-1-0-answered
  ;; Hosts compare a field's Hiccup, not only its HTML (the template's views_test does):
  ;; a plain one keeps 0.1.0's data, the wrapper's class in its tag. Each literal was
  ;; printed by v0.1.0 itself (459d683), run from a worktree, never by this code.
  (is (= [:div.ui-field [:label.ui-field__label {:for "a"} "A"] [:input {:type "text" :value nil :id "a" :name "a" :class "ui-input"}] nil]
         (ui/field req {:id "a" :label "A"})))
  (is (= [:div.ui-field [:label.ui-field__label {:for "a"} "A"] [:input {:type "text", :value nil, :id "a", :name "a", :class "ui-input", :aria-invalid "true", :aria-describedby "a-error"}] [:span.ui-field__error {:id "a-error"} "tr::e:[]"]]
         (ui/field req {:id "a" :label "A" :error :e})))
  (is (= [:div.ui-field [:label.ui-field__label {:for "s"} "S"] [:select {:id "s", :name "s", :class "ui-input"} [:option {:value "1"} "One"] [:option {:value "2", :selected true} "Two"]] nil]
         (ui/field req {:id "s" :label "S" :type "select" :value "2" :options [["1" "One"] ["2" "Two"]]})))
  (is (= [:div.ui-field [:label.ui-field__label {:for "t"} "T"] [:textarea {:id "t", :name "t", :class "ui-input"} "x"] nil]
         (ui/field req {:id "t" :label "T" :type "textarea" :value "x"}))))

(deftest a-hint-describes-its-control-and-a-required-one-says-so-twice
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"e\">E<span aria-hidden=\"true\" class=\"ui-field__req\">*</span></label>"
              "<span class=\"ui-field__hint\" id=\"e-hint\">H</span>"
              "<input aria-describedby=\"e-error e-hint other\" aria-invalid=\"true\" class=\"ui-input\" id=\"e\" name=\"e\" required=\"required\" type=\"text\" />"
              "<span class=\"ui-field__error\" id=\"e-error\">tr::e:[]</span></div>")
         (html (ui/field req {:id "e" :label "E" :error :e :hint "H" :required? true :attrs {:aria-describedby "other"}})))
      "the error, then the hint, then the caller's; required on the control, the asterisk hidden from a reader")
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"b\">A</label><span class=\"ui-field__hint\" id=\"b-hint\"><em>a&lt;b</em></span>"
              "<input aria-describedby=\"b-hint\" class=\"ui-input\" id=\"b\" name=\"a\" type=\"text\" /></div>")
         (html (ui/field req {:id "a" :label "A" :hint [:em "a<b"] :attrs {:id "b"}})))
      "a hint is the view's markup, escaped, and named after the control it describes")
  (is (= (str "<div class=\"ui-field ui-field--check\"><input aria-describedby=\"c-error c-hint\" aria-invalid=\"true\" class=\"ui-check\" id=\"c\" name=\"c\" required=\"required\" type=\"checkbox\" value=\"on\" />"
              "<label class=\"ui-field__label\" for=\"c\">C<span aria-hidden=\"true\" class=\"ui-field__req\">*</span></label>"
              "<span class=\"ui-field__hint\" id=\"c-hint\">H</span><span class=\"ui-field__error\" id=\"c-error\">tr::e:[]</span></div>")
         (html (ui/field req {:id "c" :label "C" :type "checkbox" :hint "H" :required? true :error :e})))
      "a box: the box, its label, the hint, the error")
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"r\">R<span aria-hidden=\"true\" class=\"ui-field__req\">*</span></label>"
              "<input class=\"ui-input\" id=\"r\" name=\"r\" required=\"required\" type=\"text\" /></div>")
         (html (ui/field req {:id "r" :label "R" :required? true :attrs {:required false}})))
      "no attribute makes a required field optional")
  (is (= "e-error" (get-in (ui/field req {:id "e" :label "E" :error :e}) [2 1 :aria-describedby])) "no hint, no hint id"))

;; --- K9: buttons ------------------------------------------------------------------------

(deftest outline-link-and-block-buttons-carry-their-classes
  (doseq [v [:primary :secondary :success :danger :warning :info]]
    (is (= (str "<button class=\"ui-btn ui-btn--outline-" (name v) "\" type=\"submit\">Go</button>")
           (html (ui/button {:variant (keyword (str "outline-" (name v)))} "Go")))
        (str "outline-" (name v))))
  (is (= "<button class=\"ui-btn ui-btn--link\" type=\"submit\">Go</button>" (html (ui/button {:variant :link} "Go")))
      "a button that reads as a link is still a button")
  (is (= "<button class=\"ui-btn ui-btn--primary ui-btn--lg ui-btn--block x\" type=\"submit\">&lt;Go&gt;</button>"
         (html (ui/button {:variant :primary :size :lg :block? true :class "x"} "<Go>")))
      "block after the variant and size, the caller's class last; block? is no attribute")
  (is (= "<button class=\"ui-btn\" type=\"submit\">Go</button>" (html (ui/button {:block? false} "Go"))) "not block unless asked")
  (is (= (str/replace (L "/a" nil "Go") "<a href" "<a class=\"ui-btn ui-btn--outline-info ui-btn--block\" href")
         (html (ui/link-button "/a" {:variant :outline-info :block? true} "Go")))
      "a link-button takes them alike")
  (doseq [v [:outline :outline-huge :outline-link "outline-primary"]]
    (is (= ["uikit-base: a button's :variant is one of the kit's" {:variant v}] (refusal #(ui/button {:variant v} "x"))) (pr-str v))))

(deftest a-toggle-button-says-its-state-and-no-attribute-changes-it
  (is (= (str "<form action=\"/s/mute\" class=\"ui-action\" method=\"post\">" TOKEN "<input name=\"on\" type=\"hidden\" value=\"false\" />"
              "<button aria-pressed=\"true\" class=\"ui-btn ui-btn--sm\" id=\"m\" type=\"submit\">Mute &lt;all&gt;<span class=\"ui-sr-only\"> Ada</span></button></form>")
         (html (ui/toggle-button req "/s/mute" {:label "Mute <all>" :pressed? true :hidden {:on false} :subject "Ada" :size :sm
                                                :button {:id "m" "ARIA-PRESSED" "false" :aria-pressed "mixed"}})))
      "pressed, as the server drew it, whatever the caller's spelling of aria-pressed")
  (is (= (str "<form action=\"/s\" class=\"ui-action\" method=\"post\">" TOKEN "<button aria-pressed=\"false\" class=\"ui-btn\" type=\"submit\">Mute</button></form>")
         (html (ui/toggle-button req "/s" {:label "Mute" :pressed? false}))))
  (doseq [p [nil "true" 1 :on]]
    (is (= ["uikit-base: a toggle-button's :pressed? is true or false" {:pressed? p}] (refusal #(ui/toggle-button req "/s" {:label "M" :pressed? p}))) (pr-str p)))
  (doseq [l [nil " " :mute]]
    (is (= ["uikit-base: a toggle-button's label is the text its button shows" {:label l}] (refusal #(ui/toggle-button req "/s" {:label l :pressed? true}))) (pr-str l)))
  (is (= ["uikit-base: a toggle-button takes no :variant: its pressed look is the kit's" {:variant :primary}]
         (refusal #(ui/toggle-button req "/s" {:label "M" :pressed? true :variant :primary}))))
  (is (= "uikit-base: an action's button takes no type, name, value, variant or size of its own"
         (first (refusal #(ui/toggle-button req "/s" {:label "M" :pressed? true :button {:type "button"}}))))
      "action's refusals hold"))

(deftest a-button-group-is-a-named-group-whose-role-and-name-are-its-own
  (is (= "<div aria-label=\"Lesson &lt;tools&gt;\" class=\"ui-btn-group x\" id=\"g\" role=\"group\"><button class=\"ui-btn\" type=\"submit\">A</button><b>B</b></div>"
         (html (ui/button-group {:label "Lesson <tools>" :class "x" :id "g" :role "toolbar" "ARIA-LABEL" "other"} (ui/button "A") [:b "B"]))))
  (doseq [l [nil "" "  " :k]]
    (is (= ["uikit-base: a button-group is named by its label" {:label l}] (refusal #(ui/button-group {:label l} (ui/button "A")))) (pr-str l))))

(deftest a-close-button-is-a-hidden-mark-named-in-the-readers-language
  (is (= "<button class=\"ui-close\" type=\"button\"><svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#x\"></use></svg><span class=\"ui-sr-only\">Close</span></button>"
         (html (ui/close-button (served/served {}))))
      "with no translator, the kit's English")
  (is (= "<button class=\"ui-close\" type=\"button\"><svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#x\"></use></svg><span class=\"ui-sr-only\">Cerrar</span></button>"
         (html (ui/close-button (served/served {:wb/tr (tr-for :es)}))))
      "in Spanish, through the plugin's dictionary")
  (is (= "<button class=\"ui-close x\" id=\"c\" type=\"submit\"><svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#x\"></use></svg><span class=\"ui-sr-only\">Dismiss &lt;it&gt;</span></button>"
         (html (ui/close-button (served/served {:wb/tr (tr-for :es)}) {:label "Dismiss <it>" :class "x" :id "c" :type "submit"})))
      "its own label wins, and the caller's type")
  (is (= (html (ui/close-button (served/served {}))) (html (ui/close-button (served/served {}) {:label " "}))) "a blank label is none")
  (is (= "uikit-base: a close-button takes no formaction: a submitter's own target would send its form, token and all, where the form does not"
         (first (refusal #(ui/close-button (served/served {}) {"FormAction" "/x"}))))))

;; --- K10: forms -------------------------------------------------------------------------

(deftest a-fields-size-is-a-class-of-its-control-and-only-a-text-control-takes-one
  (is (= "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"q\">Q</label><input class=\"ui-input ui-input--sm\" id=\"q\" name=\"q\" type=\"text\" /></div>"
         (html (ui/field req {:id "q" :label "Q" :size :sm}))))
  (is (str/includes? (html (ui/field req {:id "s" :label "S" :type "select" :size :lg :options [["a" "A"]] :attrs {:class "x"}}))
                     "<select class=\"ui-input ui-input--lg x\" id=\"s\" name=\"s\">")
      "a select too, the caller's class after the kit's")
  (is (= [:div.ui-field [:label.ui-field__label {:for "a"} "A"] [:input {:type "text" :value nil :id "a" :name "a" :class "ui-input"}] nil]
         (ui/field req {:id "a" :label "A" :size nil}))
      "no size, the Hiccup 0.1.0 answered")
  (doseq [z [:md "sm" 1]]
    (is (= ["uikit-base: a field's :size is :sm or :lg" {:size z}] (refusal #(ui/field req {:id "q" :label "Q" :size z}))) (pr-str z)))
  (doseq [t ["checkbox" "switch" "radio" "range"]]
    (is (= ["uikit-base: a field's :size sizes a text control, a select or a textarea" {:type t}]
           (refusal #(ui/field req {:id "q" :label "Q" :type t :size :sm :options [["a" "A"]]}))) t)))

(deftest a-switch-is-a-checkbox-read-as-on-or-off
  (is (= (str "<div class=\"ui-field ui-field--check\"><input checked=\"checked\" class=\"ui-check ui-switch x\" id=\"n\" name=\"n\" role=\"switch\" type=\"checkbox\" value=\"on\" />"
              "<label class=\"ui-field__label\" for=\"n\">Notify &lt;me&gt;</label></div>")
         (html (ui/field req {:id "n" :label "Notify <me>" :type "switch" :value true :attrs {:class "x" "ROLE" "checkbox" :type "text"}})))
      "ticked by its value, a switch and a checkbox whatever the attrs say")
  (is (= (str "<div class=\"ui-field ui-field--check\"><input aria-describedby=\"n-error\" aria-invalid=\"true\" class=\"ui-check ui-switch\" id=\"n\" name=\"n\" role=\"switch\" type=\"checkbox\" value=\"on\" />"
              "<label class=\"ui-field__label\" for=\"n\">N</label><span class=\"ui-field__error\" id=\"n-error\">tr::e:[]</span></div>")
         (html (ui/field req {:id "n" :label "N" :type "switch" :error :e})))
      "off, refused like any field"))

(deftest a-range-is-a-slider-whose-bounds-are-its-attributes
  (is (= "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"v\">Volume</label><input class=\"ui-range\" id=\"v\" max=\"10\" min=\"0\" name=\"v\" step=\"2\" type=\"range\" value=\"4\" /></div>"
         (html (ui/field req {:id "v" :label "Volume" :type "range" :value 4 :attrs {:min 0 :max 10 :step 2}})))))

(deftest an-input-group-joins-text-and-buttons-to-one-control
  (is (= "<div class=\"ui-input-group g\" id=\"i\"><span class=\"ui-input-group__text\">€&lt;</span><input name=\"p\" /><button class=\"ui-btn\" type=\"submit\">Go</button></div>"
         (html (ui/input-group {:before "€<" :after (ui/button "Go") :attrs {:class "g" :id "i"}} [:input {:name "p"}])))
      "text as the group's text, escaped; a button as it is")
  (is (= "<div class=\"ui-input-group\"><input /><span class=\"ui-input-group__text\">3</span></div>" (html (ui/input-group {:after 3} [:input])))
      "a number is text; nothing before, nothing drawn there")
  (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"p\">Price</label><div class=\"ui-input-group\"><span class=\"ui-input-group__text\">€</span>"
              "<input aria-describedby=\"p-error\" aria-invalid=\"true\" class=\"ui-input\" id=\"p\" name=\"p\" type=\"text\" /><span class=\"ui-input-group__text\">.00</span></div>"
              "<span class=\"ui-field__error\" id=\"p-error\">tr::e:[]</span></div>")
         (html (ui/field req {:id "p" :label "Price" :before "€" :after ".00" :error :e})))
      "a field's control inside the group, its label, refusal and error its own")
  (is (= ["uikit-base: an input-group holds one control or more, never nil" {}] (refusal #(ui/input-group {:before "€"} nil))))
  (doseq [t ["checkbox" "switch" "radio" "range"]]
    (is (= ["uikit-base: an input-group holds a text control, a select or a file" {:type t}]
           (refusal #(ui/field req {:id "p" :label "P" :type t :after "x" :options [["a" "A"]]}))) t)))

(deftest an-input-group-holds-several-controls-and-several-parts-at-one-size
  (is (= (str "<div class=\"ui-input-group ui-input-group--sm\"><span class=\"ui-input-group__text\">a</span><span class=\"ui-input-group__text\">1</span>"
              "<input name=\"p\" /><input name=\"q\" /><b>x</b><span class=\"ui-input-group__text\">z</span></div>")
         (html (ui/input-group {:before ["a" nil 1] :after [[:b "x"] "z"] :size :sm} [:input {:name "p"}] [:input {:name "q"}])))
      "parts before, every control in order, parts after; a nil part draws nothing; a Hiccup part inside a sequence kept whole")
  (is (= "<div class=\"ui-input-group\"><input /><b>x</b></div>" (html (ui/input-group {:after [:b "x"]} [:input])))
      "a vector whose first is a keyword is one Hiccup part, not a keyword and a text")
  (is (= "<div class=\"ui-input-group\"><input /><span class=\"ui-input-group__text\">x</span><span class=\"ui-input-group__text\">y</span></div>"
         (html (ui/input-group {:after (list "x" "y")} [:input])))
      "a list is a sequence of parts")
  (is (= "<div class=\"ui-input-group ui-input-group--lg\"><input /></div>" (html (ui/input-group {:size :lg} [:input]))))
  (testing "a field passes its size on to the group it draws, and draws none without one"
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"p\">Price</label><div class=\"ui-input-group ui-input-group--sm\"><span class=\"ui-input-group__text\">€</span>"
                "<input class=\"ui-input ui-input--sm\" id=\"p\" name=\"p\" type=\"text\" /></div></div>")
           (html (ui/field req {:id "p" :label "Price" :size :sm :before "€"}))))
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"p\">Price</label><div class=\"ui-input-group\"><span class=\"ui-input-group__text\">€</span>"
                "<input class=\"ui-input\" id=\"p\" name=\"p\" type=\"text\" /></div></div>")
           (html (ui/field req {:id "p" :label "Price" :before "€"}))))
    (is (= (str "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"p\">Price</label><div class=\"ui-input-group ui-input-group--lg\">"
                "<input class=\"ui-input ui-input--lg\" id=\"p\" name=\"p\" type=\"text\" /><span class=\"ui-input-group__text\">kg</span></div></div>")
           (html (ui/field req {:id "p" :label "Price" :size :lg :after "kg"})))
        "a part after alone draws the group too"))
  (testing "a nil among the controls, wherever it stands, and a size not the kit's are refused"
    (is (= ["uikit-base: an input-group holds one control or more, never nil" {}] (refusal #(ui/input-group {} [:input] nil))))
    (is (= ["uikit-base: an input-group holds one control or more, never nil" {}] (refusal #(ui/input-group {} nil [:input]))))
    (doseq [s [:md "sm" :xl]]
      (is (= ["uikit-base: an input-group's :size is :sm or :lg" {:size s}] (refusal #(ui/input-group {:size s} [:input]))) (pr-str s)))))

(deftest a-floating-label-is-the-controls-label-drawn-after-it
  (is (= (str "<div class=\"ui-field ui-field--floating\"><input aria-describedby=\"e-hint\" class=\"ui-input\" id=\"e\" name=\"e\" placeholder=\"a@b.test\" type=\"email\" value=\"x&lt;\" />"
              "<label class=\"ui-field__label\" for=\"e\">Email</label><span class=\"ui-field__hint\" id=\"e-hint\">H</span></div>")
         (html (ui/field req {:id "e" :label "Email" :type "email" :value "x<" :hint "H" :floating? true :attrs {:placeholder "a@b.test"}})))
      "control first, so CSS can float the label after it; still its label for")
  (is (str/starts-with? (html (ui/field req {:id "t" :label "T" :type "textarea" :floating? true :attrs {"PLACEHOLDER" "p"}}))
                        "<div class=\"ui-field ui-field--floating\"><textarea class=\"ui-input\" id=\"t\" name=\"t\" placeholder=\"p\"></textarea><label")
      "a textarea too, its placeholder however spelt")
  (doseq [a [nil {} {:placeholder " "} {:placeholder nil}]]
    (is (= ["uikit-base: a floating label needs a placeholder: it floats when the placeholder is not shown" {:id "e"}]
           (refusal #(ui/field req {:id "e" :label "E" :floating? true :attrs a}))) (pr-str a)))
  (doseq [t ["file" "checkbox" "switch" "radio" "range" "color"]]
    (is (= ["uikit-base: a floating label floats over a text control, a textarea or a select" {:type t}]
           (refusal #(ui/field req {:id "e" :label "E" :type t :floating? true :attrs {:placeholder "p"}}))) t))
  (is (= ["uikit-base: a floating label floats over its control alone, never an input-group" {}]
         (refusal #(ui/field req {:id "e" :label "E" :floating? true :before "€" :attrs {:placeholder "p"}})))))

(deftest a-floating-select-holds-one-value-and-is-refused-as-a-list
  (let [fsel (fn [opts] (ui/field req (merge {:id "s" :label "L" :type "select" :floating? true :options [["a" "A"] ["b" "B"]]} opts)))
        lists [[{:multiple? true} {}] [{} {:multiple true}] [{} {"MULTIPLE" "multiple"}] [{} {:size 4}] [{} {:size 1}] [{} {"SIZE" "3"}]]]
    (is (= (str "<div class=\"ui-field ui-field--floating\"><select aria-describedby=\"s-hint\" class=\"ui-input\" id=\"s\" name=\"s\">"
                "<option value=\"a\">A</option><option selected=\"selected\" value=\"b\">B</option></select>"
                "<label class=\"ui-field__label\" for=\"s\">L</label><span class=\"ui-field__hint\" id=\"s-hint\">H</span></div>")
           (html (fsel {:value "b" :hint "H"})))
        "a select of one value floats with no placeholder: control first, then its label for")
    (doseq [[opts attrs] lists]
      (is (nil? (refusal #(ui/field req (merge {:id "s" :label "L" :type "select" :options [["a" "A"]] :attrs attrs} opts))))
          (str "witness: without :floating? the list " (pr-str [opts attrs]) " is a field like any other"))
      (is (= ["uikit-base: a floating label floats over a select of one value, never a list" {:id "s"}]
             (refusal #(fsel (assoc opts :attrs attrs))))
          (str "a list under a floating label: " (pr-str [opts attrs]))))
    (doseq [[opts attrs] [[{:multiple? false} {}] [{:multiple? nil} {}] [{} {:multiple false}] [{} {:multiple nil}] [{} {:size nil}] [{} {:size false}]]]
      (is (nil? (refusal #(fsel (assoc opts :attrs attrs)))) (str "no list is drawn, none refused: " (pr-str [opts attrs]))))))

(deftest a-plaintext-field-is-read-only-whatever-the-attrs-say
  (let [pt (fn [opts] (html (ui/field req (merge {:id "n" :label "N" :value "v" :plaintext? true} opts))))]
    (is (= "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"n\">N</label><input class=\"ui-input\" id=\"n\" name=\"n\" type=\"text\" value=\"v\" /></div>"
           (html (ui/field req {:id "n" :label "N" :value "v"})))
        "witness: the same field without it")
    (is (= "<div class=\"ui-field\"><label class=\"ui-field__label\" for=\"n\">N</label><input class=\"ui-input ui-input--plaintext\" id=\"n\" name=\"n\" readonly=\"readonly\" type=\"text\" value=\"v\" /></div>"
           (pt {}))
        "read-only, its value still sent with the form, drawn as text")
    (doseq [a [{:readonly false} {"READONLY" nil} {:Readonly "no"}]]
      (is (= (pt {}) (pt {:attrs a})) (str (pr-str a) ": no attribute of the caller's makes it editable")))
    (is (str/includes? (pt {:size :sm :attrs {:class "mine"}}) "<input class=\"ui-input ui-input--sm ui-input--plaintext mine\"")
        "after the size's class, the caller's after both")
    (is (str/includes? (pt {:type "textarea"}) "<textarea class=\"ui-input ui-input--plaintext\" id=\"n\" name=\"n\" readonly=\"readonly\">v</textarea>")
        "a textarea too")
    (is (str/starts-with? (pt {:type "email" :floating? true :attrs {:placeholder "p"}})
                          "<div class=\"ui-field ui-field--floating\"><input class=\"ui-input ui-input--plaintext\" id=\"n\" name=\"n\" placeholder=\"p\" readonly=\"readonly\" type=\"email\" value=\"v\" />")
        "a floating label over it")
    (is (= (html (ui/field req {:id "n" :label "N" :value "v"})) (pt {:plaintext? false})) "false asks for nothing")))

(deftest plaintext-is-a-text-controls-and-has-no-edges-to-join
  (let [msg  "uikit-base: a plaintext field shows the value of a text control or a textarea, which read-only holds"
        bad  ["select" "file" "checkbox" "switch" "radio" "range" "color" "hidden" "submit" "button" "image" "reset"]
        good [nil "text" "search" "url" "tel" "email" "password" "date" "month" "week" "time" "datetime-local" "number" "textarea"]
        attempt (fn [t & [o]] (refusal #(ui/field req (merge {:id "p" :label "P" :type t :plaintext? true :options [["a" "A"]]} o))))]
    (doseq [t bad] (is (= [msg {:type t}] (attempt t)) (pr-str t)))
    (is (= 12 (count (filter some? (map attempt bad)))) "every type that read-only does not hold was tried and refused")
    (doseq [t good] (is (nil? (attempt t)) (str "control: " (pr-str t) " takes it")))
    (doseq [o [{:before "€"} {:after "€"}]]
      (is (= ["uikit-base: a plaintext value has no edges for an input-group to join" {}] (attempt "text" o)) (pr-str o)))))

;; --- K11: feedback ----------------------------------------------------------------------

(defn- dismiss [href word] (str/replace (L href nil (str "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#x\"></use></svg><span class=\"ui-sr-only\">" word "</span>"))
                                        "<a href" "<a class=\"ui-close ui-alert__dismiss\" href"))

(deftest an-alert-is-a-notice-with-a-heading-and-a-link-back-to-the-page-without-it
  (is (= (str "<div class=\"ui-notice ui-notice--ok ui-alert x\" id=\"flash\" role=\"status\">" (kind-icon :ok) "<div class=\"ui-alert__body\"><p class=\"ui-alert__heading\">Saved &lt;1&gt;</p>"
              "The order <b>A1</b></div>" (dismiss "/orders" "Close") "</div>")
         (html (ui/alert (served/served {}) :ok {:heading "Saved <1>" :dismiss-href "/orders" :class "x" :id "flash" :role "none"} "The order " [:b "A1"])))
      "heading, body and the way out; the caller's id and class kept, its role not")
  (is (= (str "<div class=\"ui-notice ui-notice--error ui-alert\" role=\"alert\">" (kind-icon :error) "<div class=\"ui-alert__body\">No</div></div>")
         (html (ui/alert (served/served {}) :error "No")))
      "a refusal is an alert; no heading, no way out, none drawn")
  (is (= (str "<div class=\"ui-notice ui-notice--info ui-alert\" role=\"status\">" (kind-icon :info) "<div class=\"ui-alert__body\">x</div>" (dismiss "/o?tab=a&amp;b=1" "Cerrar") "</div>")
         (html (ui/alert (served/served {:wb/tr (tr-for :es)}) :info {:dismiss-href "/o?tab=a&b=1"} "x")))
      "named in the reader's language")
  (is (str/includes? (html (ui/alert (served/served {}) :warning {:dismiss-href "/o" :dismiss-label "Hide &"} "x")) "<span class=\"ui-sr-only\">Hide &amp;</span>"))
  (is (str/includes? (html (ui/alert (served/served {}) :warning {:dismiss-href "/o" :dismiss-label " "} "x")) "<span class=\"ui-sr-only\">Close</span>") "a blank label is none")
  (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/alert (served/served {}) :ok {:dismiss-href "https://evil.test/"} "x"))))
  (is (= ["uikit-base: an alert is :ok, :info, :warning or :error" {:kind :success}] (refusal #(ui/alert (served/served {}) :success "x")))))

(deftest a-count-says-what-it-counts-and-a-corner-badge-sits-at-the-inline-end
  (is (= "<span class=\"ui-badge ui-badge--info\">3<span class=\"ui-sr-only\"> unread &lt;msgs&gt;</span></span>" (html (ui/badge :info {:label "unread <msgs>"} 3))))
  (is (= "<span class=\"ui-badge ui-badge--danger ui-badge--corner x\" id=\"b\">9+</span>" (html (ui/badge :danger {:corner? true :class "x" :id "b" :label " "} "9+")))
      "a corner badge; a blank label is none, and neither option is an attribute")
  (is (= [:span {:class "ui-badge"} "Open"] (ui/badge :neutral "Open")) "without a label, the Hiccup it was"))

(deftest a-progress-is-the-platforms-own-named-bar
  (is (= "<progress aria-label=\"Upload &lt;a&gt;\" class=\"ui-progress x\" id=\"p\" max=\"10\" value=\"4\"></progress>"
         (html (ui/progress {:label "Upload <a>" :value 4 :max 10 :attrs {:class "x" :id "p" :max 99 "VALUE" 9 :aria-label "o"}})))
      "its value, max and name are its own")
  (is (= "<progress aria-label=\"Sync\" class=\"ui-progress\" max=\"1\"></progress>" (html (ui/progress {:label "Sync" :attrs {:value 0.5}})))
      "no value, under way — and no caller's value makes it say how far")
  (is (= "<progress aria-label=\"S\" class=\"ui-progress ui-progress--striped\" max=\"1\" value=\"0.5\"></progress>" (html (ui/progress {:label "S" :value 0.5 :striped? true}))))
  (is (= "<progress aria-label=\"S\" class=\"ui-progress ui-progress--striped ui-progress--animated\" max=\"1\" value=\"1\"></progress>"
         (html (ui/progress {:label "S" :value 1 :animated? true})))
      "moving stripes are stripes")
  (doseq [l [nil "" " " :x]]
    (is (= ["uikit-base: a progress is named by its label" {:label l}] (refusal #(ui/progress {:label l :value 0}))) (pr-str l)))
  (doseq [m [0 -1 "10" ##Inf 1/2]]
    (is (= ["uikit-base: a progress's :max is a number above zero" {:max m}] (refusal #(ui/progress {:label "P" :max m}))) (pr-str m)))
  (doseq [v [-1 11 "4" ##NaN 1/3]]
    (is (= ["uikit-base: a progress's :value is a number from 0 to its :max" {:value v}] (refusal #(ui/progress {:label "P" :max 10 :value v}))) (pr-str v))))

(deftest a-progress-shows-its-name-and-whole-percent-when-asked
  (let [shown (fn [value text] (str "<div class=\"ui-progress-field\"><span aria-hidden=\"true\" class=\"ui-progress-field__head\"><span>Upload &lt;a&gt;</span>"
                                    "<span class=\"ui-progress-field__value\">" text "</span></span>"
                                    "<progress aria-describedby=\"d\" aria-label=\"Upload &lt;a&gt;\" class=\"ui-progress x\" id=\"p\" max=\"10\" value=\"" value "\"></progress></div>"))
        opts  {:label "Upload <a>" :value 4 :max 10 :show-label? true
               :attrs {:class "x" :id "p" :aria-label "o" "ARIA-LABELLEDBY" "y" :aria-describedby "d"}}
        es    "40 %"]
    (is (and (str/includes? es " ") (not (str/includes? es " "))) "witness: the Spanish percent's space is the no-break one")
    (is (= (shown 4 "40%") (html (ui/progress {:wb/tr (tr-for :en)} opts)))
        "the bar is named by the very text shown, what is shown is for the eye alone, and no host's name replaces the visible one")
    (is (= (shown 4 es) (html (ui/progress {:wb/tr (tr-for :es)} opts))) "in the reader's language")
    (doseq [p [(ui/progress opts) (ui/progress nil opts) (ui/progress {} opts)]]
      (is (= (shown 4 "40%") (html p)) "the kit's English without a translator")))
  (is (= (str "<div class=\"ui-progress-field\"><span aria-hidden=\"true\" class=\"ui-progress-field__head\"><span>Sync</span></span>"
              "<progress aria-label=\"Sync\" class=\"ui-progress\" max=\"1\"></progress></div>")
         (html (ui/progress {:label "Sync" :show-label? true :attrs {:value 0.5}})))
      "under way, so the name alone")
  (doseq [[v m want] [[0.29 1 "29%"] [0.58 1 "58%"] [0.57 1 "57%"] [0.995 1 "99%"] [0.999 1 "99%"] [0.005 1 "0%"]
                      [2 3 "66%"] [1 3 "33%"] [0.1 0.3 "33%"] [0 1 "0%"] [1 1 "100%"] [3 3 "100%"] [0.3 0.3 "100%"]
                      [999999999999999999 1000000000000000000 "99%"] [Long/MAX_VALUE Long/MAX_VALUE "100%"] [(dec Long/MAX_VALUE) Long/MAX_VALUE "99%"]]]
    (let [said (map second (re-seq #"ui-progress-field__value\">([^<]*)<" (html (ui/progress {:label "P" :value v :max m :show-label? true}))))]
      (is (= [want] said) (str "whole percent, rounded down and counted exactly, 100 only once full: " [v m]))))
  (is (= "<progress aria-label=\"S\" aria-labelledby=\"x\" class=\"ui-progress\" max=\"1\"></progress>"
         (html (ui/progress {:wb/tr (tr-for :en)} {:label "S" :attrs {:aria-labelledby "x"}})))
      "not shown, the bar is as it was: its aria-label, and a host's own aria-labelledby kept")
  (doseq [[o want] [[{:label nil :value 0} ["uikit-base: a progress is named by its label" {:label nil}]]
                    [{:label "P" :max 0} ["uikit-base: a progress's :max is a number above zero" {:max 0}]]
                    [{:label "P" :max 10 :value 11} ["uikit-base: a progress's :value is a number from 0 to its :max" {:value 11}]]]]
    (is (= want (refusal #(ui/progress (assoc o :show-label? true)))) (str "refused shown as when not " o))))

(deftest a-meter-is-a-named-measure-within-its-range
  (is (= "<meter aria-label=\"Places &lt;taken&gt;\" class=\"ui-meter x\" high=\"18\" low=\"5\" max=\"20\" min=\"0\" optimum=\"2\" value=\"17\"></meter>"
         (html (ui/meter {:label "Places <taken>" :value 17 :max 20 :low 5 :high 18 :optimum 2 :attrs {:class "x" :high 1 "MIN" 3 :value 0}})))
      "its range, its value and its name are its own")
  (is (= "<meter aria-label=\"M\" class=\"ui-meter\" max=\"1\" min=\"0\" value=\"0.2\"></meter>" (html (ui/meter {:label "M" :value 0.2})))
      "0 to 1 unless told, and no low, high or optimum unless given")
  (is (= ["uikit-base: a meter is named by its label" {:label nil}] (refusal #(ui/meter {:value 1}))))
  (doseq [[mn mx] [[1 1] [2 1] ["0" 1] [0 ##Inf]]]
    (is (= ["uikit-base: a meter's :min is a number below its :max" {:min mn :max mx}] (refusal #(ui/meter {:label "M" :value 1 :min mn :max mx}))) (pr-str [mn mx])))
  (doseq [o [{:value nil} {:value 2} {:value -0.1} {:low 3} {:high -1} {:optimum "1"}]]
    (is (= "uikit-base: a meter's :value, :low, :high and :optimum are numbers from its :min to its :max"
           (first (refusal #(ui/meter (merge {:label "M" :value 0.5} o))))) (pr-str o)))
  (is (= ["uikit-base: a meter's :low is not above its :high" {:low 0.8 :high 0.2}] (refusal #(ui/meter {:label "M" :value 0.5 :low 0.8 :high 0.2})))))

(deftest a-spinner-and-a-placeholder-say-loading-in-words
  (is (= "<span class=\"ui-spinner x\" role=\"status\"><span class=\"ui-sr-only\">Loading…</span></span>" (html (ui/spinner {} {:class "x" :role "img"}))))
  (is (= "<span class=\"ui-spinner\" role=\"status\"><span class=\"ui-sr-only\">Cargando…</span></span>" (html (ui/spinner {:wb/tr (tr-for :es)}))))
  (is (= "<span class=\"ui-spinner\" role=\"status\"><span class=\"ui-sr-only\">Saving &lt;x&gt;</span></span>" (html (ui/spinner {} {:label "Saving <x>"}))))
  (is (= (html (ui/spinner {})) (html (ui/spinner {} {:label ""}))) "a blank label is none")
  (is (= (str "<div aria-busy=\"true\" class=\"ui-placeholders x\" id=\"p\"><span class=\"ui-sr-only\">Loading…</span>"
              "<span aria-hidden=\"true\" class=\"ui-placeholder\"></span><span aria-hidden=\"true\" class=\"ui-placeholder\"></span></div>")
         (html (ui/placeholder {} {:lines 2 :class "x" :id "p" :aria-busy "false"})))
      "bars hidden from a screen reader, which hears the word; busy whatever the caller says")
  (is (= 3 (count (re-seq #"ui-placeholder\"" (html (ui/placeholder {:wb/tr (tr-for :es)}))))) "three bars unless told")
  (is (str/includes? (html (ui/placeholder {:wb/tr (tr-for :es)})) "<span class=\"ui-sr-only\">Cargando…</span>"))
  (doseq [n [0 -1 1.5 "2" nil]]
    (is (= ["uikit-base: a placeholder's :lines is a whole number from 1" {:lines n}] (refusal #(ui/placeholder {} {:lines n}))) (pr-str n))))

;; N5a: what a spinner and a placeholder take, each a class, never an attribute.
(deftest a-spinner-grows-and-sizes-and-a-placeholder-sets-its-bars-widths-and-height
  (is (= "<span class=\"ui-spinner ui-spinner--grow ui-spinner--lg\" role=\"status\"><span class=\"ui-sr-only\">Loading…</span></span>"
         (html (ui/spinner {} {:grow? true :size :lg}))))
  (is (= "<span class=\"ui-spinner ui-spinner--sm\" role=\"status\"><span class=\"ui-sr-only\">Loading…</span></span>"
         (html (ui/spinner {} {:size :sm}))))
  (is (= (html (ui/spinner {})) (html (ui/spinner {} {:grow? false}))) "not grown is the ring")
  (doseq [v [:xs :md "sm"]]
    (is (= ["uikit-base: a spinner's :size is :sm or :lg" {:size v}] (refusal #(ui/spinner {} {:size v}))) (pr-str v)))
  (is (= (str "<div aria-busy=\"true\" class=\"ui-placeholders ui-placeholders--xs\"><span class=\"ui-sr-only\">Loading…</span>"
              "<span aria-hidden=\"true\" class=\"ui-placeholder ui-placeholder--w100\"></span>"
              "<span aria-hidden=\"true\" class=\"ui-placeholder ui-placeholder--w25\"></span></div>")
         (html (ui/placeholder {} {:widths [100 25] :size :xs})))
      "a bar per width, in their order, and their number is the widths'")
  (is (= 2 (count (re-seq #"ui-placeholder--w" (html (ui/placeholder {} {:lines 2 :widths [50 75]}))))) "lines beside widths, the same number")
  (doseq [w [[] [60] [25 nil] #{25} 25 "25"]]
    (is (= ["uikit-base: a placeholder's :widths are one or more of 25, 50, 75 and 100" {:widths w}]
           (refusal #(ui/placeholder {} {:widths w}))) (pr-str w)))
  (is (= ["uikit-base: a placeholder's :lines is the number of its :widths" {:lines 3 :widths [25 50]}]
         (refusal #(ui/placeholder {} {:lines 3 :widths [25 50]}))))
  (doseq [v [:md :xl "sm"]]
    (is (= ["uikit-base: a placeholder's :size is :xs, :sm or :lg" {:size v}] (refusal #(ui/placeholder {} {:size v}))) (pr-str v))))

;; --- K12: lists, tables, navigation -----------------------------------------------------

(deftest an-alert-dismissed-by-its-param-goes-back-with-the-rest-of-the-query
  (doseq [[qs href why]
          [["day=2&outcome=saved&tab=a" "/orders?day=2&amp;tab=a" "the others kept, in their order"]
           ["outcome=a&x=1&outcome=b&outcome" "/orders?x=1" "every occurrence taken out, a bare name too"]
           ["outcomex=1&outcome=a&xoutcome=2&outcome.x=3" "/orders?outcomex=1&amp;xoutcome=2&amp;outcome.x=3" "a name is the whole name, never a prefix or a suffix"]
           ["q=a%20b&outcome=1&r=%C3%A9+x&s=%26" "/orders?q=a%20b&amp;r=%C3%A9+x&amp;s=%26" "the pairs copied as the query spelt them, nothing decoded"]
           ["a=1&b=x=y&c=" "/orders?a=1&amp;b=x=y&amp;c=" "without the param, the query as it came; a value holding = is the value"]
           ["outcome=saved" "/orders" "nothing left: the bare path"]
           [nil "/orders" "no query: the bare path"]
           ["" "/orders" "an empty query: the bare path"]
           ["&&a=1&&outcome=2&=v&b&" "/orders?a=1&amp;=v&amp;b" "malformed: empty pairs dropped, a pair with no name copied, not judged"]
           ["a=\\x&b=1&c=\tz&d=e f&g=1" "/orders?b=1&amp;g=1" "malformed: a pair a local path may not hold dropped, so the way out is never refused"]
           ["h=\u0001&b=1&i=\u007f" "/orders?b=1" "a control character that is no whitespace dropped too"]
           ["Outcome=1&outcome=2" "/orders?Outcome=1" "a name's case is kept, as Ring keeps it"]
           ["out%63ome=saved&b=1&outcome%3D=2" "/orders?b=1&amp;outcome%3D=2" "a name compared as Ring decodes it; one that decodes to another name stays"]
           ["%zz=1&outcome=2" "/orders?%zz=1" "a name that does not decode is kept, as spelt"]]]
    (is (= (str "<div class=\"ui-notice ui-notice--ok ui-alert\" role=\"status\">" (kind-icon :ok) "<div class=\"ui-alert__body\">x</div>" (dismiss href "Close") "</div>")
           (html (ui/alert (served/served {:uri "/orders" :query-string qs}) :ok {:dismiss-param "outcome"} "x")))
        (str why ": " (pr-str qs))))
  (is (= (str "<div class=\"ui-notice ui-notice--ok ui-alert\" role=\"status\">" (kind-icon :ok) "<div class=\"ui-alert__body\">x</div>" (dismiss "/?outcome=1" "Close") "</div>")
         (html (ui/alert (served/served {:uri "/" :query-string "outcome=1&day=3&day=4"}) :ok {:dismiss-param "day"} "x")))
      "the name is the caller's: here day goes, outcome stays")
  (is (= ["uikit-base: an alert's :dismiss-param builds its way out from the request's :uri, which this request lacks" {}]
         (refusal #(ui/alert (served/served {}) :ok {:dismiss-param "outcome"} "x")))
      "no :uri: refused, never an alert with no way out")
  (is (= ["uikit-base: an alert's way out is :dismiss-href or :dismiss-param, never both" {}]
         (refusal #(ui/alert (served/served {:uri "/o"}) :ok {:dismiss-href "/o" :dismiss-param "outcome"} "x"))))
  (doseq [p ["" "out come" "a&b" "a=b" :outcome 1]]
    (is (= ["uikit-base: an alert's :dismiss-param is a query parameter's name: letters, digits, -, ., _ or ~" {:dismiss-param p}]
           (refusal #(ui/alert (served/served {:uri "/o"}) :ok {:dismiss-param p} "x")))
        (pr-str p)))
  (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}]
         (refusal #(ui/alert (served/served {:uri "//evil.test/x" :query-string "outcome=1"}) :ok {:dismiss-param "outcome"} "x")))
      "the path is web-base's to judge, as for any link"))

(defn- with-class [link cls] (str/replace link "<a href" (str "<a class=\"" cls "\" href")))

(deftest a-list-group-links-its-items-marks-the-current-one-and-holds-the-rest
  (is (= (str "<ul class=\"ui-list-group x\" id=\"l\"><li class=\"ui-list-group__item\">" (with-class (L "/a" nil "A&lt;") "ui-list-group__action") "</li>"
              "<li class=\"ui-list-group__item\">" (str/replace (with-class (L "/b" nil "B") "ui-list-group__action") "<a class" "<a aria-current=\"page\" class") "</li>"
              "<li class=\"ui-list-group__item\"><b>C</b></li></ul>")
         (html (ui/list-group {:items [["/a" "A<"] ["/b" "B"] [nil [:b "C"]]] :current "/b" :attrs {:class "x" :id "l"}})))
      "a path is a link filling its row, the current one marked; nil, the content as it is")
  (is (str/starts-with? (html (ui/list-group {:items [[nil "x"]] :flush? true})) "<ul class=\"ui-list-group ui-list-group--flush\"><li")
      "flush is a class, never an attribute")
  (is (= ["uikit-base: a list-group's items are one or more" {}] (refusal #(ui/list-group {:items []}))))
  (is (= ["uikit-base: a list-group's current is one of its items' paths" {:current "/z"}] (refusal #(ui/list-group {:items [["/a" "A"]] :current "/z"}))))
  (is (= ["uikit-base: every item of a list-group has a label" {}] (refusal #(ui/list-group {:items [["/a" " "]]}))))
  (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/list-group {:items [["//evil" "A"]]})))))

(deftest a-list-group-item-carries-its-own-attributes-on-its-li
  (is (= (str "<ul class=\"ui-list-group\"><li class=\"ui-list-group__item product-1\" data-name=\"a&quot;&lt;b&gt;&amp;\" draggable=\"true\" id=\"p1\">"
              (with-class (L "/p/1" nil "One") "ui-list-group__action") "</li>"
              "<li class=\"ui-list-group__item\" data-role=\"admin\"><b>Two</b></li>"
              "<li class=\"ui-list-group__item\">Three</li></ul>")
         (html (ui/list-group {:items [["/p/1" "One" {:id "p1" :class "product-1" :data-name "a\"<b>&" "draggable" "true"}]
                                       [nil [:b "Two"] {:data-role "admin"}]
                                       [nil "Three" nil]]})))
      "an item's attrs on its li, escaped, the kit's class first and the caller's joined; the link inside as it was; nil attrs are none")
  (is (= ["uikit-base: a list-group item's attributes are a map" {:attributes "row-1"}]
         (refusal #(ui/list-group {:items [["/a" "A"] [nil "B" "row-1"]]}))))
  (is (= ["uikit-base: a list-group item's attributes are a map" {:attributes false}]
         (refusal #(ui/list-group {:items [[nil "B" false]]})))
      "false is not a map either, and is not read as none"))

(deftest a-tables-variants-are-classes-of-the-table
  (is (= "<table class=\"ui-table ui-table--striped ui-table--hover ui-table--bordered ui-table--compact x\"><tbody><tr><td>a</td></tr></tbody></table>"
         (html (ui/table {:rows [["a"]] :striped? true :hover? true :bordered? true :compact? true :attrs {:class "x"}}))))
  (is (= "<table class=\"ui-table ui-table--hover\"><tbody><tr><td>a</td></tr></tbody></table>" (html (ui/table {:rows [["a"]] :hover? true :striped? false})))))

(deftest a-pager-marks-the-runs-it-leaves-out
  (let [cur #(str/replace (L %1 nil %2) "<a href" "<a aria-current=\"page\" href")
        gap "<li aria-hidden=\"true\" class=\"ui-pager__gap\">…</li>"]
    (is (= (str "<nav aria-label=\"Pages\" class=\"ui-pager\"><ul class=\"ui-pager__pages\"><li>" (L "/l?p=1" nil "1") "</li>" gap
                "<li>" (L "/l?p=4" nil "4") "</li><li>" (cur "/l?p=5" "5") "</li>" gap "<li>" (L "/l?p=9" nil "9") "</li></ul></nav>")
           (html (ui/pager {} {:pages [["/l?p=1" 1] :ellipsis ["/l?p=4" 4] ["/l?p=5" 5] :ellipsis ["/l?p=9" 9]] :current 5})))
        "each run left out an ellipsis for the eye, no link, no current mark")
    (doseq [pages [[:ellipsis ["/a" 1]] [["/a" 1] :ellipsis] [:ellipsis]]]
      (is (= ["uikit-base: a pager's ellipsis stands between two pages, never at an end" {}] (refusal #(ui/pager {} {:pages pages}))) (pr-str pages)))
    (doseq [pages [[["/a" 1] :ellipsis :ellipsis ["/b" 2]] [:ellipsis :ellipsis ["/b" 2]]]]
      (is (= ["uikit-base: a pager's ellipsis stands between two pages, never beside another" {}] (refusal #(ui/pager {} {:pages pages}))) (pr-str pages)))
    (doseq [bad [:elipsis :gap "..." ["/a"] ["/a" 1 2]]]
      (is (= ["uikit-base: a pager's page is [path n] or :ellipsis" {:page bad}] (refusal #(ui/pager {} {:pages [["/a" 1] bad ["/b" 9]]})))
          (str "a page misspelt is refused by name, never a raw error " (pr-str bad))))
    (is (= ["uikit-base: a pager's current is one of its pages" {:current 5}] (refusal #(ui/pager {} {:pages [["/a" 1] :ellipsis ["/b" 9]] :current 5})))
        "a current in the run left out is no page")
    (is (= ["uikit-base: every item of a pager has a label" {}] (refusal #(ui/pager {} {:pages [["/a" 1] :ellipsis ["/b" nil]]})))
        "a page beside an ellipsis still needs its number")))

(deftest a-pager-numbers-its-pages-and-marks-the-current-one
  (let [cur #(str/replace (L %1 nil %2) "<a href" "<a aria-current=\"page\" href")]
    (is (= (str "<nav aria-label=\"Pages\" class=\"ui-pager ui-pager--sm\">" (L "/l?p=1" "prev" "Previous")
                "<ul class=\"ui-pager__pages\"><li>" (L "/l?p=1" nil "1") "</li><li>" (cur "/l?p=2" "2") "</li><li>" (L "/l?p=3" nil "3") "</li></ul>"
                (L "/l?p=3" "next" "Next") "</nav>")
           (html (ui/pager {} {:previous "/l?p=1" :next "/l?p=3" :pages [["/l?p=1" 1] ["/l?p=2" 2] ["/l?p=3" 3]] :current 2 :size :sm})))
        "the previous, the pages, the next, the current one marked"))
  (is (= (str "<nav aria-label=\"Pages\" class=\"ui-pager ui-pager--lg\"><ul class=\"ui-pager__pages\"><li>" (L "/l" nil "1") "</li></ul></nav>")
         (html (ui/pager {} {:pages [["/l" 1]] :size :lg})))
      "pages alone are a pager; no current, none marked")
  (is (= [:nav {:class "ui-pager" :aria-label "Pages"} (wb/link "/n" {:rel "prev"} "Previous") nil nil]
         (ui/pager {} {:previous "/n"}))
      "witness: without pages, the Hiccup's shape is 0.5.0's — one place for each of previous, where and next")
  (is (= ["uikit-base: a pager's current is one of its pages" {:current 4}] (refusal #(ui/pager {} {:pages [["/l" 1]] :current 4}))))
  (is (= ["uikit-base: a pager's :size is :sm or :lg" {:size :md}] (refusal #(ui/pager {} {:next "/n" :size :md}))))
  (is (= ["uikit-base: every item of a pager has a label" {}] (refusal #(ui/pager {} {:pages [["/l" nil]]}))))
  (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/pager {} {:pages [["https://e.test/" 1]]})))))

(deftest a-tabs-nav-may-be-pills-and-share-its-line
  (is (str/starts-with? (html (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :style :pills :fill? true})) "<nav aria-label=\"S\" class=\"ui-tabs ui-tabs--pills ui-tabs--fill\"><ul>"))
  (is (str/starts-with? (html (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :style :tabs :justify? true :attrs {:class "x"}})) "<nav aria-label=\"S\" class=\"ui-tabs ui-tabs--justify x\"><ul>"))
  (doseq [st [:pill "pills" :underline]]
    (is (= ["uikit-base: a tabs-nav's :style is :tabs or :pills" {:style st}] (refusal #(ui/tabs-nav req {:label "S" :items [["/a" "A"]] :style st}))) (pr-str st)))
  (is (= ["uikit-base: a tabs-nav is :fill? or :justify?, not both" {}] (refusal #(ui/tabs-nav req {:label "S" :items [["/a" "A"]] :fill? true :justify? true}))))
  (is (str/starts-with? (html (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :style :pills :vertical? true :attrs {:class "x"}}))
                        "<nav aria-label=\"S\" class=\"ui-tabs ui-tabs--pills ui-tabs--vertical x\"><ul>")
      "a column of pills")
  (is (str/starts-with? (html (ui/tabs-nav req {:label "S" :items [["/a" "A"]] :vertical? false})) "<nav aria-label=\"S\" class=\"ui-tabs\"><ul>")
      "false is the line")
  (doseq [o [{:fill? true} {:justify? true}]]
    (is (= ["uikit-base: a vertical tabs-nav neither fills nor justifies" {}] (refusal #(ui/tabs-nav req (merge {:label "S" :items [["/a" "A"]] :vertical? true} o))))
        (pr-str o))))

;; --- K13: cards and media ---------------------------------------------------------------

(deftest a-cards-image-says-what-it-shows-unless-it-says-it-shows-nothing
  (is (= (str "<div class=\"ui-card\"><img alt=\"A &lt;lake&gt;\" class=\"ui-card__img x\" height=\"90\" src=\"/l.png?a=1&amp;b=2\" width=\"160\" />"
              "<h3 class=\"ui-card__head\">T</h3>b</div>")
         (html (ui/card {:image {:src "/l.png?a=1&b=2" :alt "A <lake>" :attrs {:class "x" :width 160 :height 90 :src "/evil.png" "ALT" ""}} :title "T" :level 3} "b")))
      "the image first, edge to edge; its src and alt are its own")
  (is (str/includes? (html (ui/card {:image {:src "/d.png" :decorative? true}} "b")) "<img alt=\"\" class=\"ui-card__img\" src=\"/d.png\" />")
      "decorative, and said so: an empty alt")
  (is (= [:div {:class "ui-card"} "b"] (ui/card {:image nil :nav nil} "b")) "no image and no nav, the card it was")
  (doseq [im [{:src "/a.png"} {:src "/a.png" :alt ""} {:src "/a.png" :alt "  "} {:src "/a.png" :alt :k}]]
    (is (= ["uikit-base: a card's image has an alt that says what it shows, or is :decorative? true" {:alt (:alt im)}]
           (refusal #(ui/card {:image im} "b"))) (pr-str im)))
  (is (= ["uikit-base: a card's decorative image has an empty alt" {:alt "A lake"}] (refusal #(ui/card {:image {:src "/a.png" :alt "A lake" :decorative? true}} "b"))))
  (doseq [src [nil "" " " :a]]
    (is (= ["uikit-base: a card's image has a src" {:src src}] (refusal #(ui/card {:image {:src src :alt "a"}} "b"))) (pr-str src))))

(deftest a-cards-nav-sits-in-a-header-strip-above-its-title
  (is (= (str "<div class=\"ui-card\"><img alt=\"i\" class=\"ui-card__img\" src=\"/i.png\" /><div class=\"ui-card__nav\"><nav>n</nav></div>"
              "<h2 class=\"ui-card__head\">T</h2>b<div class=\"ui-card__foot\">f</div></div>")
         (html (ui/card {:image {:src "/i.png" :alt "i"} :nav [:nav "n"] :title "T" :footer "f"} "b")))
      "image, nav, title, body, footer; neither option an attribute"))

(def ^:private card-img "<img alt=\"i\" class=\"ui-card__img\" src=\"/i.png\" />")

(deftest a-cards-subtitle-sits-under-its-title-in-its-own-paragraph
  (is (= "<div class=\"ui-card\"><h2 class=\"ui-card__head\">T</h2><p class=\"ui-card__subtitle\">S&lt;</p>b</div>" (html (ui/card {:title "T" :subtitle "S<"} "b"))))
  (doseq [sub [nil "" "  "]]
    (is (= "<div class=\"ui-card\"><h2 class=\"ui-card__head\">T</h2>b</div>" (html (ui/card {:title "T" :subtitle sub} "b"))) (str "nothing to say, no paragraph " (pr-str sub))))
  (is (= (str "<div class=\"ui-card\">" card-img "<div class=\"ui-card__nav\">n</div><h2 class=\"ui-card__head\">T</h2><p class=\"ui-card__subtitle\">S</p>b<div class=\"ui-card__foot\">f</div></div>")
         (html (ui/card {:image {:src "/i.png" :alt "i"} :nav "n" :title "T" :subtitle "S" :footer "f"} "b")))
      "image, nav, title, subtitle, body, footer, in that order")
  (is (= "<div class=\"ui-card\"><p class=\"ui-card__subtitle\">S</p>b</div>" (html (ui/card {:subtitle "S"} "b"))) "a subtitle may stand without a title, as Bootstrap's"))

(deftest a-horizontal-card-wraps-its-content-beside-its-image
  (doseq [[h class] [[true "ui-card--horizontal"] [:sm "ui-card--horizontal-sm"] [:md "ui-card--horizontal-md"] [:lg "ui-card--horizontal-lg"]]]
    (is (= (str "<div class=\"ui-card " class " x\" id=\"c\">" card-img "<div class=\"ui-card__body\"><h2 class=\"ui-card__head\">T</h2><p class=\"ui-card__subtitle\">S</p><p>b</p><div class=\"ui-card__foot\">f</div></div></div>")
           (html (ui/card {:image {:src "/i.png" :alt "i"} :horizontal h :title "T" :subtitle "S" :footer "f" :class "x" :id "c"} [:p "b"])))
        (pr-str h)))
  (doseq [h [false nil]]
    (is (= (str "<div class=\"ui-card\">" card-img "b</div>") (html (ui/card {:image {:src "/i.png" :alt "i"} :horizontal h} "b"))) (str "a plain card unless asked " h)))
  (let [plain (html (ui/card {} {:data-x "1"} [:p "b"]))
        body  (subs plain (count "<div class=\"ui-card\">") (- (count plain) (count "</div>")))]
    (is (str/starts-with? plain "<div class=\"ui-card\">{") "witness: a plain card holds a map in its body as content")
    (is (= (str "<div class=\"ui-card ui-card--horizontal\">" card-img "<div class=\"ui-card__body\">" body "</div></div>")
           (html (ui/card {:image {:src "/i.png" :alt "i"} :horizontal true} {:data-x "1"} [:p "b"])))
        "the wrapper has its own attributes, so a body opening with a map is content there too, never the wrapper's attributes")))

(deftest an-overlaid-card-lays-its-content-in-a-band-over-its-image
  (is (= (str "<div class=\"ui-card ui-card--overlay\">" card-img "<div class=\"ui-card__overlay\"><h2 class=\"ui-card__head\">T</h2><p class=\"ui-card__subtitle\">S</p><p>b</p></div></div>")
         (html (ui/card {:image {:src "/i.png" :alt "i"} :overlay? true :title "T" :subtitle "S"} [:p "b"]))))
  (doseq [o [false nil]]
    (is (= (str "<div class=\"ui-card\">" card-img "<div class=\"ui-card__foot\">f</div></div>") (html (ui/card {:image {:src "/i.png" :alt "i"} :overlay? o :footer "f"})))
        (str "a plain card unless asked " o)))
  (is (= "<div class=\"ui-card ui-card--overlay\"><img alt=\"\" class=\"ui-card__img\" src=\"/d.png\" /><div class=\"ui-card__overlay\"><h2 class=\"ui-card__head\">T</h2></div></div>"
         (html (ui/card {:image {:src "/d.png" :decorative? true} :overlay? true :title "T"})))
      "a decorative image under a band says nothing, as any card's"))

(deftest a-card-refuses-a-layout-it-cannot-draw
  (let [im {:src "/i.png" :alt "i"}]
    (doseq [h ["sm" :xl 1 :true 'sm []]]
      (is (= ["uikit-base: a card's :horizontal is true or false, :sm, :md or :lg" {:horizontal h}] (refusal #(ui/card {:image im :horizontal h} "b"))) (pr-str h)))
    (doseq [o [{:horizontal true} {:horizontal :md} {:overlay? true} {:horizontal true :image nil} {:overlay? true :image false}]]
      (is (= ["uikit-base: a horizontal or overlaid card lays its content against its :image, so it has one" {}] (refusal #(ui/card o "b"))) (pr-str o)))
    (is (= ["uikit-base: a card is horizontal or overlaid, not both" {}] (refusal #(ui/card {:image im :horizontal true :overlay? true} "b"))))
    (doseq [o [{:horizontal true} {:overlay? true}]]
      (is (= ["uikit-base: a horizontal or overlaid card has no :nav: its top is its image's" {}] (refusal #(ui/card (merge {:image im :nav "n"} o) "b"))) (pr-str o)))
    (is (= ["uikit-base: an overlaid card has no :footer: its foot is its image's" {}] (refusal #(ui/card {:image im :overlay? true :footer "f"} "b"))))
    (doseq [o [{:horizontal true} {:overlay? true}]]
      (is (= ["uikit-base: a card's image has an alt that says what it shows, or is :decorative? true" {:alt nil}] (refusal #(ui/card (merge {:image {:src "/a.png"}} o) "b")))
          (str "its image is checked as any card's " o)))
    (doseq [o [{:image im :horizontal true :footer "f"} {:horizontal false :nav "n"} {:overlay? false :footer "f"}]]
      (is (nil? (refusal #(ui/card o "b"))) (str "drawn " o)))))

(deftest a-card-group-holds-cards-side-by-side
  (is (= "<div class=\"ui-card-group x\"><div class=\"ui-card\">a</div><div class=\"ui-card\">b</div></div>"
         (html (ui/card-group {:class "x"} (ui/card "a") (ui/card "b"))))))

(deftest a-figure-is-an-image-and-the-caption-that-says-what-it-is
  (is (= "<figure class=\"ui-figure x\"><img alt=\"Chart\" class=\"ui-figure__img\" src=\"/c.svg\" /><figcaption class=\"ui-figure__caption\">Sales &lt;2026&gt;</figcaption></figure>"
         (html (ui/figure {:image {:src "/c.svg" :alt "Chart"} :caption "Sales <2026>" :attrs {:class "x"}}))))
  (doseq [c [nil "" " "]]
    (is (= ["uikit-base: a figure has a caption" {}] (refusal #(ui/figure {:image {:src "/c.svg" :alt "C"} :caption c}))) (pr-str c)))
  (is (= ["uikit-base: a figure's image has an alt that says what it shows, or is :decorative? true" {:alt nil}]
         (refusal #(ui/figure {:image {:src "/c.svg"} :caption "c"})))))

(deftest a-collapse-is-a-details-whose-summary-opens-it
  (is (= "<details class=\"ui-collapse x\"><summary class=\"ui-collapse__summary\">More &lt;info&gt;</summary><div class=\"ui-collapse__body\"><p>b</p></div></details>"
         (html (ui/collapse {:summary "More <info>" :attrs {:class "x" :open true "OPEN" true}} [:p "b"])))
      "closed unless asked, whatever the attrs say")
  (is (= "<details class=\"ui-collapse\" name=\"faq\" open=\"open\"><summary class=\"ui-collapse__summary\">S</summary><div class=\"ui-collapse__body\">b</div></details>"
         (html (ui/collapse {:summary "S" :open? true :name "faq" :attrs {:name "other"}} "b")))
      "open when asked; its group's name its own")
  (doseq [n ["" " " :faq]]
    (is (= ["uikit-base: a collapse's :name is the text that joins its details into one group" {:name n}] (refusal #(ui/collapse {:summary "S" :name n} "b"))) (pr-str n)))
  (doseq [s [nil "" " "]]
    (is (= ["uikit-base: a collapse has a summary" {}] (refusal #(ui/collapse {:summary s} "b"))) (pr-str s))))

(deftest an-accordion-drawn-flush-says-so
  (let [one "<details class=\"ui-accordion__item\"><summary class=\"ui-accordion__summary\">A</summary><div class=\"ui-accordion__body\">a</div></details>"]
    (is (= (str "<div class=\"ui-accordion ui-accordion--flush x\">" one "</div>") (html (ui/accordion {:items [["A" "a"]] :flush? true :attrs {:class "x"}}))))
    (doseq [f [false nil]]
      (is (= (str "<div class=\"ui-accordion\">" one "</div>") (html (ui/accordion {:items [["A" "a"]] :flush? f}))) (str "not unless asked " f)))))

(deftest a-numbered-list-group-is-an-ordered-list
  (let [items (str "<li class=\"ui-list-group__item\">" (with-class (L "/a" nil "A") "ui-list-group__action") "</li><li class=\"ui-list-group__item\">B</li>")]
    (is (= (str "<ol class=\"ui-list-group ui-list-group--numbered\">" items "</ol>") (html (ui/list-group {:items [["/a" "A"] [nil "B"]] :numbered? true}))))
    (doseq [n [false nil]]
      (is (= (str "<ul class=\"ui-list-group\">" items "</ul>") (html (ui/list-group {:items [["/a" "A"] [nil "B"]] :numbered? n}))) (str "an unordered one unless asked " n)))))

(deftest a-list-group-lies-in-a-row-always-or-from-a-breakpoint-and-refuses-any-other
  (doseq [[h class] [[true "ui-list-group ui-list-group--horizontal"] [:sm "ui-list-group ui-list-group--horizontal-sm"]
                     [:md "ui-list-group ui-list-group--horizontal-md"] [:lg "ui-list-group ui-list-group--horizontal-lg"]
                     [nil "ui-list-group"] [false "ui-list-group"]]]
    (is (= (str "<ul class=\"" class "\"><li class=\"ui-list-group__item\">B</li></ul>") (html (ui/list-group {:items [[nil "B"]] :horizontal h}))) (pr-str h)))
  (doseq [v [:xl :xs "sm" 1 :true]]
    (is (= ["uikit-base: a list-group's :horizontal is true or false, :sm, :md or :lg" {:horizontal v}] (refusal #(ui/list-group {:items [[nil "B"]] :horizontal v})))
        (pr-str v))))

(deftest a-disabled-linked-item-is-a-link-that-goes-nowhere
  (is (= (str "<ul class=\"ui-list-group\"><li class=\"ui-list-group__item row\" id=\"r\"><a aria-disabled=\"true\" class=\"ui-list-group__action\" role=\"link\">A&lt;</a></li>"
              "<li class=\"ui-list-group__item\">" (with-class (L "/b" nil "B") "ui-list-group__action") "</li></ul>")
         (html (ui/list-group {:items [["/a" "A<" {:disabled? true :id "r" :class "row"}] ["/b" "B" {:disabled? false}]]})))
      "no address and none of a link's swap attributes, said unavailable; the host's attrs stay on its li, and false is no disabling")
  (is (= ["uikit-base: a list-group item without a path is not disabled: its own controls say what they allow" {}]
         (refusal #(ui/list-group {:items [[nil "B" {:disabled? true}]]}))))
  (is (= "<ul class=\"ui-list-group\"><li class=\"ui-list-group__item\">B</li></ul>" (html (ui/list-group {:items [[nil "B" {:disabled? false}]]})))
      "a path-less item merely not disabled is held as it is")
  (is (= ["uikit-base: a list-group's current item is not disabled: it is where the reader is" {:current "/a"}]
         (refusal #(ui/list-group {:items [["/a" "A" {:disabled? true}]] :current "/a"}))))
  (is (= (str "<ul class=\"ui-list-group\"><li class=\"ui-list-group__item\">" (str/replace (with-class (L "/a" nil "A") "ui-list-group__action") "<a class" "<a aria-current=\"page\" class") "</li></ul>")
         (html (ui/list-group {:items [["/a" "A" {:disabled? false}]] :current "/a"})))
      "the current item merely not disabled is current")
  (is (= ["uikit-base: a list-group item's attributes are a map" {:attributes "x"}] (refusal #(ui/list-group {:items [[nil "B" "x"]]})))
      "witness: a non-map's refusal still comes first"))

(deftest a-list-group-combines-its-options
  (is (= (str "<ol class=\"ui-list-group ui-list-group--numbered ui-list-group--horizontal-md ui-list-group--flush x\" id=\"l\">"
              "<li class=\"ui-list-group__item\">" (str/replace (with-class (L "/a" nil "A") "ui-list-group__action") "<a class" "<a aria-current=\"page\" class") "</li>"
              "<li class=\"ui-list-group__item\"><a aria-disabled=\"true\" class=\"ui-list-group__action\" role=\"link\">B</a></li></ol>")
         (html (ui/list-group {:numbered? true :horizontal :md :flush? true :current "/a" :attrs {:class "x" :id "l"}
                               :items [["/a" "A"] ["/b" "B" {:disabled? true}]]})))))

(deftest only-an-action-showing-its-button-alone-fills-its-row
  (let [li  (fn [items] (re-seq #"<li class=\"([^\"]*)\"" (html (ui/list-group {:items items}))))
        act (fn [opts] (ui/action req "/do" (merge {:label "X" :subject "s" :hidden {:id 1}} opts)))]
    (is (str/includes? (html (act {})) "type=\"hidden\"") "witness: the action carries hidden fields beside its button")
    (is (= [["<li class=\"ui-list-group__item ui-list-group__item--action\"" "ui-list-group__item ui-list-group__item--action"]] (li [[nil (act {})]])) "an action alone")
    (is (= [["<li class=\"ui-list-group__item ui-list-group__item--action\"" "ui-list-group__item ui-list-group__item--action"]] (li [[nil (act {:variant :danger})]])) "a variant one too")
    (doseq [[why c] [["text beside it" (list "Report 7 " (act {}))] ["a sentence before its button" (act {:before "Sure?"})]
                     ["a form of the host's" [:form {:class "ui-action"} [:input {:type "text"}] [:button "X"]]] ["plain text" "B"]
                     ["a host's form without the kit's class" [:form {} [:input {:type "hidden"}] [:button "X"]]]
                     ["a kit form whose one shown child is no button" [:form {:class "ui-action"} [:input {:type "hidden"}] [:input {:type "text"}]]]
                     ["a confirm, which shows its first step" (ui/confirm req "/do" {:label "Delete" :confirm-label "Yes, delete" :subject "s"})]]]
      (is (= [["<li class=\"ui-list-group__item\"" "ui-list-group__item"]] (li [[nil c]])) (str "not when it holds " why)))
    (is (= [["<li class=\"ui-list-group__item\"" "ui-list-group__item"]] (li [["/a" (act {})]])) "a linked item is a link, whatever it shows")))

(deftest an-accordion-is-one-group-of-details-one-open-at-a-time
  (is (= (str "<div class=\"ui-accordion x\"><details class=\"ui-accordion__item\" name=\"faq\"><summary class=\"ui-accordion__summary\">A&lt;</summary><div class=\"ui-accordion__body\">a</div></details>"
              "<details class=\"ui-accordion__item\" name=\"faq\" open=\"open\"><summary class=\"ui-accordion__summary\">B</summary><div class=\"ui-accordion__body\"><p>b</p></div></details></div>")
         (html (ui/accordion {:items [["A<" "a"] ["B" [:p "b"]]] :name "faq" :open 1 :attrs {:class "x"}})))
      "one name, so the platform keeps one open; the one asked for open")
  (is (= "<div class=\"ui-accordion\"><details class=\"ui-accordion__item\"><summary class=\"ui-accordion__summary\">A</summary><div class=\"ui-accordion__body\">a</div></details></div>"
         (html (ui/accordion {:items [["A" "a"]]})))
      "no name, each opens alone; no open, all closed")
  (doseq [o [2 -1 "0" 0.0]]
    (is (= ["uikit-base: an accordion's :open is the index of one of its items" {:open o}] (refusal #(ui/accordion {:items [["A" "a"] ["B" "b"]] :open o}))) (pr-str o)))
  (is (= ["uikit-base: an accordion's items are one or more" {}] (refusal #(ui/accordion {:items []}))))
  (is (= ["uikit-base: every item of an accordion has a summary" {}] (refusal #(ui/accordion {:items [["A" "a"] [" " "b"]]}))))
  (is (= ["uikit-base: an accordion's :name is the text that joins its details into one group" {:name ""}] (refusal #(ui/accordion {:items [["A" "a"]] :name ""})))))

(deftest a-scroller-is-a-named-region-the-keyboard-reaches
  (is (= (str "<div aria-label=\"Courses &lt;new&gt;\" class=\"ui-scroller x\" id=\"s\" role=\"region\" tabindex=\"0\"><ul class=\"ui-scroller__list\">"
              "<li class=\"ui-scroller__item\">a</li><li class=\"ui-scroller__item\"><b>b</b></li></ul></div>")
         (html (ui/scroller {:label "Courses <new>" :attrs {:class "x" :id "s" :role "list" :tabindex "-1" "ARIA-LABEL" "o"}} "a" [:b "b"])))
      "its role, name and place in the tab order are its own")
  (doseq [l [nil "" " " :k]]
    (is (= ["uikit-base: a scroller is named by its label" {:label l}] (refusal #(ui/scroller {:label l} "a"))) (pr-str l))))

(deftest a-blank-label-of-the-callers-never-leaves-a-kit-component-unnamed
  (let [r {:wb/tr (fn [k _] (str "tr:" k))}
        pager (html (ui/pager r {:previous "/l?p=1" :next "/l?p=3" :label "" :previous-label " " :next-label ""}))
        crumbs (html (ui/crumbs r {:label "  " :items [[nil "H"]]}))]
    (is (not (str/includes? (str pager crumbs) "aria-label=\"\"")) "no landmark is named by nothing")
    (is (str/includes? pager "aria-label=\"tr::uikit-base/pages\"") "the pager's name is the kit's word")
    (is (str/includes? pager ">tr::uikit-base/previous</a>") "the previous link reads the kit's word")
    (is (str/includes? pager ">tr::uikit-base/next</a>") "the next link reads the kit's word")
    (is (str/includes? crumbs "aria-label=\"tr::uikit-base/breadcrumbs\"") "the crumbs' name is the kit's word")))

;; --- K16: dialogs -----------------------------------------------------------------------

(def ^:private close-en "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#x\"></use></svg><span class=\"ui-sr-only\">Close</span></button>")

(deftest a-dialog-is-a-modal-named-by-its-title-that-its-close-button-closes
  (is (= (str "<dialog aria-labelledby=\"edit-title\" class=\"ui-dialog x\" closedby=\"any\" id=\"edit\"><div class=\"ui-dialog__head\">"
              "<h2 class=\"ui-dialog__title\" id=\"edit-title\">Edit &lt;it&gt;</h2>"
              "<button class=\"ui-close\" command=\"close\" commandfor=\"edit\" type=\"button\">" close-en "</div>"
              "<div class=\"ui-dialog__body\"><p>body</p></div><div class=\"ui-dialog__foot\"><b>f</b></div></dialog>")
         (html (ui/dialog (served/served {}) {:id "edit" :title "Edit <it>" :footer [:b "f"] :attrs {:class "x" :open true "ID" "o" :aria-labelledby "o"}} [:p "body"])))
      "named by its heading, closed by its button, Esc or the backdrop; never drawn open, its id and name its own")
  (is (= (str "<dialog aria-labelledby=\"d-title\" class=\"ui-dialog ui-dialog--lg ui-dialog--fullscreen ui-dialog--scrollable\" closedby=\"none\" id=\"d\">"
              "<div class=\"ui-dialog__head\"><h2 class=\"ui-dialog__title\" id=\"d-title\">T</h2>"
              "<button class=\"ui-close\" command=\"close\" commandfor=\"d\" type=\"button\">" close-en "</div>"
              "<div class=\"ui-dialog__body\" tabindex=\"0\">b</div></dialog>")
         (html (ui/dialog (served/served {}) {:id "d" :title "T" :size :lg :fullscreen? true :scrollable? true :static? true :attrs {:closedby "any"}} "b")))
      "static: neither Esc nor the backdrop closes it, whatever the attrs say; a scrolling body the keyboard reaches")
  (is (str/includes? (html (ui/dialog (served/served {:wb/tr (tr-for :es)}) {:id "d" :title "T"})) "<span class=\"ui-sr-only\">Cerrar</span>")
      "its close button speaks the reader's language")
  (doseq [id [nil "" "two words" "1d" :d "a\"b"]]
    (is (= ["uikit-base: a dialog's :id is one word, a letter first, that an element carries as its id" {:id id}]
           (refusal #(ui/dialog (served/served {}) {:id id :title "T"}))) (pr-str id)))
  (doseq [t [nil "" "  "]]
    (is (= ["uikit-base: a dialog has a title, which names it" {:id "d"}] (refusal #(ui/dialog (served/served {}) {:id "d" :title t}))) (pr-str t)))
  (is (= ["uikit-base: a dialog's :size is :sm, :lg or :xl" {:size :md}] (refusal #(ui/dialog (served/served {}) {:id "d" :title "T" :size :md}))))
  (doseq [f [nil "" " " [] () [nil] (list nil " ") [nil ""]]]
    (is (not (str/includes? (html (ui/dialog (served/served {}) {:id "d" :title "T" :footer f} "b")) "ui-dialog__foot")) (str "a footer of nothing draws no foot " (pr-str f))))
  (is (str/includes? (html (ui/dialog (served/served {}) {:id "d" :title "T" :footer 0} "b")) "<div class=\"ui-dialog__foot\">0</div>") "witness: a footer of something is drawn"))

(deftest a-dialog-is-extra-large-full-screen-below-a-breakpoint-or-at-the-top-and-refuses-the-rest
  (let [tag #(re-find #"<dialog[^>]*>" (html (ui/dialog (served/served {}) (merge {:id "d" :title "T"} %) "b")))]
    (is (= "<dialog aria-labelledby=\"d-title\" class=\"ui-dialog\" closedby=\"any\" id=\"d\">" (tag {})) "witness: a plain dialog's class is the kit's alone")
    (is (= "<dialog aria-labelledby=\"d-title\" class=\"ui-dialog ui-dialog--xl ui-dialog--top ui-dialog--fullscreen-md ui-dialog--scrollable\" closedby=\"any\" id=\"d\">"
           (tag {:size :xl :align :top :fullscreen :md :scrollable? true}))
        "each option its class")
    (doseq [bp [:sm :md :lg]]
      (is (= (str "<dialog aria-labelledby=\"d-title\" class=\"ui-dialog ui-dialog--fullscreen-" (name bp) "\" closedby=\"any\" id=\"d\">") (tag {:fullscreen bp})) (name bp))))
  (doseq [v [:xl true "sm" :xs]]
    (is (= ["uikit-base: a dialog's :fullscreen is :sm, :md or :lg, the breakpoint it fills the screen below" {:fullscreen v}]
           (refusal #(ui/dialog (served/served {}) {:id "d" :title "T" :fullscreen v}))) (pr-str v)))
  (is (= ["uikit-base: a dialog fills the screen always (:fullscreen? true) or below a breakpoint (:fullscreen), not both" {}]
         (refusal #(ui/dialog (served/served {}) {:id "d" :title "T" :fullscreen? true :fullscreen :md}))))
  (doseq [v [:center :bottom "top"]]
    (is (= ["uikit-base: a dialog's :align is :top, or none for the middle of the screen" {:align v}]
           (refusal #(ui/dialog (served/served {}) {:id "d" :title "T" :align v}))) (pr-str v))))

(deftest a-replacing-dialog-button-says-so-whatever-the-attrs-and-a-plain-one-does-not
  (is (= "<button class=\"ui-btn\" command=\"show-modal\" commandfor=\"b\" data-ui-replace=\"data-ui-replace\" type=\"button\">x</button>"
         (html (ui/dialog-button {:dialog "b" :replace? true :data-ui-replace false "DATA-UI-REPLACE" nil} "x")))
      "the mark ui.js closes its dialog by, which no attribute of the caller's removes")
  (is (= "<button class=\"ui-btn\" command=\"show-modal\" commandfor=\"b\" type=\"button\">x</button>"
         (html (ui/dialog-button {:dialog "b"} "x"))
         (html (ui/dialog-button {:dialog "b" :replace? false} "x")))
      "without it, or false, nothing of it"))

(deftest a-dialog-button-opens-its-dialog-by-the-platforms-invoker-command
  (is (= "<button class=\"ui-btn ui-btn--primary ui-btn--sm x\" command=\"show-modal\" commandfor=\"edit\" type=\"button\">Open <b>it</b></button>"
         (html (ui/dialog-button {:dialog "edit" :variant :primary :size :sm :class "x" :command "close" "COMMANDFOR" "other" :type "submit"} "Open " [:b "it"])))
      "its target, command and type are its own")
  (is (= ["uikit-base: a dialog-button's :dialog is one word, a letter first, that an element carries as its id" {:dialog nil}]
         (refusal #(ui/dialog-button {} "Open"))))
  (is (= ["uikit-base: a button's :variant is one of the kit's" {:variant :huge}] (refusal #(ui/dialog-button {:dialog "d" :variant :huge} "x")))))

;; --- K17: offcanvas, dropdown, popover, tooltip -------------------------------------------

(deftest an-offcanvas-is-a-dialog-drawn-along-one-side-whose-body-scrolls
  (is (= (str "<dialog aria-labelledby=\"nav-title\" class=\"ui-dialog ui-dialog--scrollable ui-offcanvas ui-offcanvas--end x\" closedby=\"any\" id=\"nav\">"
              "<div class=\"ui-dialog__head\"><h2 class=\"ui-dialog__title\" id=\"nav-title\">Menu</h2>"
              "<button class=\"ui-close\" command=\"close\" commandfor=\"nav\" type=\"button\">" close-en "</div>"
              "<div class=\"ui-dialog__body\" tabindex=\"0\"><p>b</p></div></dialog>")
         (html (ui/offcanvas (served/served {}) {:id "nav" :title "Menu" :side :end :attrs {:class "x"}} [:p "b"]))))
  (is (str/includes? (html (ui/offcanvas (served/served {}) {:id "nav" :title "Menu"} "b")) "class=\"ui-dialog ui-dialog--scrollable ui-offcanvas ui-offcanvas--start\"")
      "the inline start unless told")
  (is (str/includes? (html (ui/offcanvas (served/served {}) {:id "nav" :title "Menu" :static? true} "b")) "closedby=\"none\"") "static as a dialog is")
  (doseq [side [:left :right "end" :middle]]
    (is (= ["uikit-base: an offcanvas's :side is :start, :end, :top or :bottom" {:side side}] (refusal #(ui/offcanvas (served/served {}) {:id "n" :title "M" :side side}))) (pr-str side)))
  (doseq [side [:top :bottom]]
    (is (str/includes? (html (ui/offcanvas (served/served {}) {:id "n" :title "M" :side side} "b")) (str "class=\"ui-dialog ui-dialog--scrollable ui-offcanvas ui-offcanvas--" (name side) "\""))
        (pr-str side)))
  (is (str/includes? (html (ui/offcanvas (served/served {}) {:id "n" :title "M" :side :end :responsive :md :attrs {:class "x"}} "b"))
                     "class=\"ui-dialog ui-dialog--scrollable ui-offcanvas ui-offcanvas--end ui-offcanvas--responsive-md x\"")
      "inline from md up")
  (doseq [r [:xl :xs "md" true]]
    (is (= ["uikit-base: an offcanvas's :responsive is :sm, :md or :lg" {:responsive r}] (refusal #(ui/offcanvas (served/served {}) {:id "n" :title "M" :responsive r}))) (pr-str r)))
  (is (= ["uikit-base: an offcanvas has a title, which names it" {:id "n"}] (refusal #(ui/offcanvas (served/served {}) {:id "n"})))))

(def ^:private nav-attrs "hx-push-url=\"true\" hx-select=\"main\" hx-swap=\"outerHTML show:top showTarget:body\" hx-target=\"main\"")

(deftest a-dropdown-is-a-button-and-a-popover-of-links-and-actions
  (is (= (str "<div class=\"ui-dropdown x\"><button class=\"ui-btn ui-btn--secondary ui-btn--sm\" popovertarget=\"acts\" type=\"button\">Actions &lt;x&gt;</button>"
              "<div class=\"ui-dropdown__menu\" id=\"acts\" popover=\"auto\"><ul class=\"ui-dropdown__items\">"
              "<li><a class=\"ui-dropdown__item\" href=\"/a\" hx-get=\"/a\" " nav-attrs ">Edit &lt;it&gt;</a></li><li><b>act</b></li></ul></div></div>")
         (html (ui/dropdown {:id "acts" :label "Actions <x>" :variant :secondary :size :sm :attrs {:class "x"} :items [["/a" "Edit <it>"] [nil [:b "act"]]]})))
      "a link swaps <main> as every link does; a nil path holds its content; no role=menu")
  (is (= ["uikit-base: a dropdown's items are one or more" {}] (refusal #(ui/dropdown {:id "m" :label "M" :items []}))))
  (is (= ["uikit-base: every item of a dropdown has a label" {}] (refusal #(ui/dropdown {:id "m" :label "M" :items [["/a" " "]]}))))
  (is (= ["uikit-base: a dropdown's label is the text its button shows" {:label ""}] (refusal #(ui/dropdown {:id "m" :label "" :items [["/a" "A"]]}))))
  (is (= ["uikit-base: a dropdown's :id is one word, a letter first, that an element carries as its id" {:id "a b"}]
         (refusal #(ui/dropdown {:id "a b" :label "M" :items [["/a" "A"]]})))))

(deftest a-dropdowns-items-may-be-current-disabled-headed-and-divided
  (let [menu (fn [opts] (let [h (html (ui/dropdown (merge {:id "m" :label "M"} opts)))] (subs h (str/index-of h "<ul") (str/index-of h "</ul>"))))]
    (is (= (str "<ul class=\"ui-dropdown__items\"><li class=\"ui-dropdown__header\">Go &lt;to&gt;</li>"
                "<li><a class=\"ui-dropdown__item\" href=\"/a\" hx-get=\"/a\" " nav-attrs ">A</a></li>"
                "<li><a aria-current=\"page\" class=\"ui-dropdown__item x\" href=\"/b\" hx-get=\"/b\" " nav-attrs " id=\"b\">B</a></li>"
                "<li class=\"ui-dropdown__divider\" role=\"separator\"></li>"
                "<li><a aria-disabled=\"true\" class=\"ui-dropdown__item\" id=\"c\" role=\"link\">C</a></li>")
           (menu {:current "/b" :items [[:header "Go <to>"] ["/a" "A"] ["/b" "B" {:class "x" :id "b"}] :divider ["/c" "C" {:disabled? true :id "c" :role "menuitem"}]]}))
        "a header, a link, the current one with its attrs, a line, and a disabled one with no address, its role and state its own")
    (is (not (str/includes? (menu {:current "/zz" :items [["/a" "A"] ["/b" "B"]]}) "aria-current")) "a current no item has marks none")
    (is (str/includes? (menu {:items [["/a" "A" {:aria-current "true"}]]}) "<a aria-current=\"true\" class=\"ui-dropdown__item\"") "a section, marked by its attrs"))
  (let [wrap (fn [opts] (let [h (html (ui/dropdown (merge {:id "m" :label "M" :items [["/a" "A"]]} opts)))] (subs h 0 (str/index-of h "><button"))))]
    (is (= "<div class=\"ui-dropdown\"" (wrap {}) (wrap {:direction :down :align :start})) "down and at the start, as unless told")
    (doseq [[o c] [[{:direction :up} "ui-dropdown ui-dropdown--up"] [{:direction :start} "ui-dropdown ui-dropdown--start"]
                   [{:direction :end} "ui-dropdown ui-dropdown--end"] [{:align :end} "ui-dropdown ui-dropdown--align-end"]
                   [{:direction :up :align :end :attrs {:class "x"}} "ui-dropdown ui-dropdown--up ui-dropdown--align-end x"]]]
      (is (= (str "<div class=\"" c "\"") (wrap o)) (pr-str o))))
  (doseq [d [:left "up" :above true]]
    (is (= ["uikit-base: a dropdown's :direction is :down, :up, :start or :end" {:direction d}] (refusal #(ui/dropdown {:id "m" :label "M" :items [["/a" "A"]] :direction d}))) (pr-str d)))
  (doseq [a [:center "end" true]]
    (is (= ["uikit-base: a dropdown's :align is :start or :end" {:align a}] (refusal #(ui/dropdown {:id "m" :label "M" :items [["/a" "A"]] :align a}))) (pr-str a)))
  (doseq [d [:start :end]]
    (is (= ["uikit-base: a dropdown aligns its menu only when it opens down or up" {:direction d}]
           (refusal #(ui/dropdown {:id "m" :label "M" :items [["/a" "A"]] :direction d :align :end}))) (pr-str d)))
  (doseq [items [[:line] [["/a" "A"] "B"] [:header]]]
    (is (= ["uikit-base: a dropdown's items are [path content attrs?], :divider or [:header content]" {}] (refusal #(ui/dropdown {:id "m" :label "M" :items items}))) (pr-str items)))
  (doseq [items [[[:header " "] ["/a" "A"]] [:divider ["/a" nil]]]]
    (is (= ["uikit-base: every item of a dropdown has a label" {}] (refusal #(ui/dropdown {:id "m" :label "M" :items items}))) (pr-str items)))
  (is (= ["uikit-base: a dropdown item's attributes are a map" {:attributes "x"}] (refusal #(ui/dropdown {:id "m" :label "M" :items [["/a" "A" "x"]]})))))

(deftest a-popover-is-a-button-and-the-box-it-opens
  (is (= (str "<div class=\"ui-popover-wrap\" id=\"w\"><button class=\"ui-btn\" popovertarget=\"p\" type=\"button\">Info</button>"
              "<div class=\"ui-popover\" id=\"p\" popover=\"auto\"><p class=\"ui-popover__head\">About &lt;it&gt;</p><p>b</p></div></div>")
         (html (ui/popover {:id "p" :label "Info" :title "About <it>" :attrs {:id "w"}} [:p "b"]))))
  (is (= "<div class=\"ui-popover-wrap\"><button class=\"ui-btn\" popovertarget=\"p\" type=\"button\">Info</button><div class=\"ui-popover\" id=\"p\" popover=\"auto\">b</div></div>"
         (html (ui/popover {:id "p" :label "Info" :title " "} "b")))
      "a blank title draws no head")
  (is (= ["uikit-base: a popover's label is the text its button shows" {:label nil}] (refusal #(ui/popover {:id "p"} "b")))))

(deftest a-tooltip-describes-its-trigger-with-the-servers-text
  (is (= (str "<span class=\"ui-tooltip-wrap\"><button aria-describedby=\"tip hint\" class=\"ui-btn y\" type=\"button\">Save</button>"
              "<span class=\"ui-tooltip\" id=\"tip\" popover=\"manual\" role=\"tooltip\">Saves &lt;now&gt;</span></span>")
         (html (ui/tooltip {:id "tip" :text "Saves <now>"} (ui/button {:type "button" :aria-describedby "hint tip" :class "y"} "Save"))))
      "its text first among the trigger's descriptions, once")
  (is (= "<span class=\"ui-tooltip-wrap\"><a aria-describedby=\"tip\" href=\"/x\">x</a><span class=\"ui-tooltip\" id=\"tip\" popover=\"manual\" role=\"tooltip\">T</span></span>"
         (html (ui/tooltip {:id "tip" :text "T"} [:a {"HREF" "/x"} "x"]))))
  (is (= ["uikit-base: a tooltip's :text is what it says about its trigger" {:text " "}] (refusal #(ui/tooltip {:id "t" :text " "} [:a "x"]))))
  (doseq [t ["x" nil [[:a "x"]]]]
    (is (= ["uikit-base: a tooltip's trigger is one element, which it describes" {}] (refusal #(ui/tooltip {:id "t" :text "T"} t))) (pr-str t)))
  (doseq [id [nil "" "a b" "1t" :t]]
    (is (= ["uikit-base: a tooltip's :id is one word, a letter first, that an element carries as its id" {:id id}]
           (refusal #(ui/tooltip {:id id :text "T"} [:button "x"]))) (pr-str id)))
  (doseq [[t el] [[[:a "x"] :a] [[:span "x"] :span] [[:div.icon {:class "y"} "x"] :div] [[:img {:src "/i.png" :alt "i"}] :img]
                  [[:a {:href nil} "x"] :a] [[:span {:tabindex nil} "x"] :span] [[:span {:tabindex "-1"} "x"] :span] [[:span {:tabindex -2} "x"] :span]
                  [[:span {:tabindex "x"} "x"] :span] [[:button {:tabindex "-1"} "x"] :button] [[:button {:disabled true} "x"] :button]
                  [[:input {"DISABLED" "disabled"}] :input] [[:input {:type "hidden"}] :input] [[:input {:type "HIDDEN"}] :input]
                  [[:SPAN "x"] :span] [[:input {:type :hidden}] :input] [[:a {:href false} "x"] :a] [[(keyword ".") "x"] (keyword "")]]]
    (is (= ["uikit-base: a tooltip's trigger takes the focus by Tab: a button, a link with an href, a form control that is neither hidden nor disabled, a summary, or an element with a tabindex of 0 or more" {:trigger el}]
           (refusal #(ui/tooltip {:id "t" :text "T"} t))) (pr-str t)))
  (doseq [t [[:button "x"] [:a {:href "/x"} "x"] [:input {:type "text"}] [:input] [:select] [:textarea] [:summary "s"] [:span {"TABINDEX" "0"} "i"]
             [:span {:tabindex 2} "i"] [:button#b.c "x"] [:BUTTON "x"] [:A {:href "/x"} "x"] [:button {:disabled false} "x"]
             [:span {:tabindex 0 :disabled true} "i"] [:a {:href "/x" :disabled true} "x"] [:input {:type 5}] [:input {:type true}]]]
    (is (str/includes? (html (ui/tooltip {:id "t" :text "T"} t)) "aria-describedby=\"t\"") (str "a trigger that takes the focus is described " (pr-str t))))
  (let [d (java.util.Locale/getDefault)]
    (try (java.util.Locale/setDefault (java.util.Locale. "tr" "TR"))
         (is (= "uikit-base: a tooltip's trigger takes the focus by Tab: a button, a link with an href, a form control that is neither hidden nor disabled, a summary, or an element with a tabindex of 0 or more"
                (first (refusal #(ui/tooltip {:id "t" :text "T"} [:input {:type "HIDDEN"}]))))
             "a hidden input is hidden in a Turkish JVM too, where I lower-cases to a dotless ı")
         (finally (java.util.Locale/setDefault d)))))

;; --- K18: toasts and carousels -----------------------------------------------------------

(deftest toasts-are-a-polite-live-region-and-a-toast-says-its-message-with-a-way-out
  (is (= (str "<div aria-live=\"polite\" class=\"ui-toasts x\"><div class=\"ui-toast ui-toast--ok\" data-timeout-ms=\"4000\" id=\"t1\">"
              (kind-icon :ok) "<div class=\"ui-toast__body\"><p class=\"ui-toast__heading\">Saved &lt;it&gt;</p>Body</div>"
              "<button class=\"ui-close ui-toast__close\" type=\"button\">" close-en "</div></div>")
         (html (ui/toasts {:class "x" :aria-live "off"} (ui/toast (served/served {}) {:kind :ok :heading "Saved <it>" :timeout-ms 4000 :attrs {:id "t1" "DATA-TIMEOUT-MS" 1}} "Body"))))
      "the region is live whatever the attrs say; the timeout is the toast's own, a number")
  (is (= "<div aria-live=\"polite\" class=\"ui-toasts\"></div>" (html (ui/toasts))) "on the page before any toast")
  (is (= (str "<div class=\"ui-toast\"><div class=\"ui-toast__body\">B</div><button class=\"ui-close ui-toast__close\" type=\"button\">"
              "<svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#x\"></use></svg><span class=\"ui-sr-only\">Cerrar</span></button></div>")
         (html (ui/toast (served/served {:wb/tr (tr-for :es)}) {:heading " "} "B")))
      "no kind, no timeout, no blank heading; its close button in the reader's language")
  (is (= (str "<div class=\"ui-toast\" id=\"t\"><div class=\"ui-toast__body\">x</div><button class=\"ui-close ui-toast__close\" type=\"button\">" close-en "</div>")
         (html (ui/toast (served/served {}) {:attrs {:id "t" :data-timeout-ms 10 "data-TIMEOUT-ms" 20}} "x")))
      "a host's own data-timeout-ms, without :timeout-ms, gives the toast no timeout")
  (doseq [k [:success "ok" :danger]]
    (is (= ["uikit-base: a toast's :kind is :ok, :info, :warning or :error" {:kind k}] (refusal #(ui/toast (served/served {}) {:kind k} "x"))) (pr-str k)))
  (doseq [t [0 -1 1.5 "5000" 5000N]]
    (is (= ["uikit-base: a toast's :timeout-ms is a whole number of milliseconds above zero" {:timeout-ms t}] (refusal #(ui/toast (served/served {}) {:timeout-ms t} "x"))) (pr-str t))))

(deftest toasts-stand-where-placement-says-and-placement-is-never-an-attribute
  ;; Literal classes, not built from the keyword the way the source builds them, so a shared
  ;; misspelling cannot agree with itself.
  (let [placed {:top-start "ui-toasts ui-toasts--top-start" :top-center "ui-toasts ui-toasts--top-center" :top-end "ui-toasts ui-toasts--top-end"
                :middle-start "ui-toasts ui-toasts--middle-start" :middle-center "ui-toasts ui-toasts--middle-center" :middle-end "ui-toasts ui-toasts--middle-end"
                :bottom-start "ui-toasts ui-toasts--bottom-start" :bottom-center "ui-toasts ui-toasts--bottom-center" :bottom-end "ui-toasts"}]
    (doseq [[p class] placed]
      (is (= (str "<div aria-live=\"polite\" class=\"" class "\"></div>") (html (ui/toasts {:placement p}))) (pr-str p))))
  (doseq [attrs [{} {:placement nil}]]
    (is (= "<div aria-live=\"polite\" class=\"ui-toasts\"></div>" (html (ui/toasts attrs))) (str "the default is the block end and the inline end " (pr-str attrs))))
  (is (= "<div aria-live=\"polite\" class=\"ui-toasts ui-toasts--top-start x\" id=\"r\"></div>"
         (html (ui/toasts {:placement :top-start :class "x" :id "r" :aria-live "off"})))
      "the host's class follows the kit's, its id passes, it stays live, and the placement is no attribute")
  (doseq [v [:top :middle :bottom :start :center :end :top-left :bottom_end :TOP-START "top-start" 'top-start false]]
    (is (= ["uikit-base: toasts' :placement is :top-, :middle- or :bottom- and -start, -center or -end" {:placement v}] (refusal #(ui/toasts {:placement v})))
        (pr-str v))))

(deftest a-filled-toast-says-so-in-its-class-and-needs-a-kind
  (doseq [[kind class] {:ok "ui-toast ui-toast--ok ui-toast--filled" :info "ui-toast ui-toast--info ui-toast--filled"
                        :warning "ui-toast ui-toast--warning ui-toast--filled" :error "ui-toast ui-toast--error ui-toast--filled"}]
    (is (= (str "<div class=\"" class "\">" (kind-icon kind) "<div class=\"ui-toast__body\">x</div><button class=\"ui-close ui-toast__close\" type=\"button\">" close-en "</div>")
           (html (ui/toast (served/served {}) {:kind kind :filled? true} "x")))
        (str "filled, and its kind kept, which the filled rule needs beside it " kind)))
  (is (= (str "<div class=\"ui-toast ui-toast--ok\">" (kind-icon :ok) "<div class=\"ui-toast__body\">x</div><button class=\"ui-close ui-toast__close\" type=\"button\">" close-en "</div>")
         (html (ui/toast (served/served {}) {:kind :ok :filled? false} "x")) (html (ui/toast (served/served {}) {:kind :ok :filled? nil} "x")) (html (ui/toast (served/served {}) {:kind :ok} "x")))
      "not filled unless asked")
  (is (= (html (ui/toast (served/served {}) {} "x")) (html (ui/toast (served/served {}) {:filled? false} "x"))) "an unfilled toast needs no kind")
  (is (= ["uikit-base: a filled toast is filled with its :kind's colour, so it needs one" {}] (refusal #(ui/toast (served/served {}) {:filled? true} "x"))))
  (is (= ["uikit-base: a toast's :kind is :ok, :info, :warning or :error" {:kind :bogus}] (refusal #(ui/toast (served/served {}) {:kind :bogus :filled? true} "x")))))

(deftest a-carousel-is-a-named-region-of-numbered-slides-whose-buttons-wait-for-the-script
  (is (= (str "<section aria-label=\"Featured &lt;new&gt;\" aria-roledescription=\"carousel\" class=\"ui-carousel x\" data-interval-ms=\"5000\">"
              "<div class=\"ui-carousel__controls\" hidden=\"hidden\"><button class=\"ui-btn ui-btn--sm ui-carousel__rotate\" type=\"button\">"
              "<span class=\"ui-carousel__stop\">Stop automatic slide show</span><span class=\"ui-carousel__start\">Start automatic slide show</span></button>"
              "<button class=\"ui-btn ui-btn--sm ui-carousel__prev\" type=\"button\"><svg aria-hidden=\"true\" class=\"ui-icon ui-icon--flip\"><use href=\"/wb/svg/icons.lucide.svg#chevron-left\"></use></svg><span class=\"ui-sr-only\">Previous slide</span></button>"
              "<button class=\"ui-btn ui-btn--sm ui-carousel__next\" type=\"button\"><svg aria-hidden=\"true\" class=\"ui-icon ui-icon--flip\"><use href=\"/wb/svg/icons.lucide.svg#chevron-right\"></use></svg><span class=\"ui-sr-only\">Next slide</span></button></div>"
              "<div aria-live=\"polite\" class=\"ui-carousel__viewport\" tabindex=\"0\">"
              "<div aria-label=\"1 of 2\" aria-roledescription=\"slide\" class=\"ui-carousel__slide\" role=\"group\">A</div>"
              "<div aria-label=\"2 of 2\" aria-roledescription=\"slide\" class=\"ui-carousel__slide\" role=\"group\"><b>B</b></div></div></section>")
         (html (ui/carousel (served/served {}) {:label "Featured <new>" :slides ["A" [:b "B"]] :interval-ms 5000
                                :attrs {:class "x" "ARIA-LABEL" "o" :aria-roledescription "o" :data-interval-ms 1}})))
      "the rotation button first, then previous and next, all hidden until the script; each slide numbered")
  (let [es (html (ui/carousel (served/served {:wb/tr (tr-for :es)}) {:label "Destacados" :slides ["A" "B" "C"]}))]
    (is (not (str/includes? es "ui-carousel__rotate")) "no interval, no rotation button")
    (is (not (str/includes? es "data-interval-ms")) "and no interval")
    (doseq [w ["aria-roledescription=\"carrusel\"" "aria-label=\"3 de 3\"" "aria-roledescription=\"diapositiva\"" ">Diapositiva anterior<" ">Diapositiva siguiente<"]]
      (is (str/includes? es w) (str "in Spanish: " w))))
  (is (str/includes? (html (ui/carousel (served/served {:wb/tr (tr-for :es)}) {:label "D" :slides ["A"] :interval-ms 334})) ">Detener el pase automático</span><span class=\"ui-carousel__start\">Iniciar el pase automático<")
      "the rotation's two labels in Spanish")
  (is (str/includes? (html (ui/carousel (served/served {:wb/tr (fn [k args] (str "tr:" k ":" (pr-str args)))}) {:label "D" :slides ["A" "B"]})) "aria-label=\"tr::uikit-base/slide-of:[2 2]\"")
      "a slide's number goes to the translator as the word's two arguments")
  (doseq [l [nil "" " "]]
    (is (= ["uikit-base: a carousel is named by its label" {:label l}] (refusal #(ui/carousel (served/served {}) {:label l :slides ["A"]}))) (pr-str l)))
  (is (= ["uikit-base: a carousel's slides are one or more" {}] (refusal #(ui/carousel (served/served {}) {:label "C" :slides []}))))
  (doseq [i [0 333 2147483648 "5" 2.5 400N]]
    (is (= ["uikit-base: a carousel's :interval-ms is a whole number of milliseconds from 334 to 2147483647" {:interval-ms i}]
           (refusal #(ui/carousel (served/served {}) {:label "C" :slides ["A"] :interval-ms i}))) (pr-str i)))
  (doseq [i [334 2147483647]]
    (is (str/includes? (html (ui/carousel (served/served {}) {:label "C" :slides ["A"] :interval-ms i})) (str "data-interval-ms=\"" i "\""))
        (str "the edge " i " is taken: three changes a second at most, and the most a browser's timer holds")))
  (doseq [sl ["AB" [:div "x"] [:img {:src "/a.png"}] {:a 1} 7]]
    (is (= ["uikit-base: a carousel's :slides is a sequence of slides, never one element or a string" {}]
           (refusal #(ui/carousel (served/served {}) {:label "C" :slides sl}))) (pr-str sl)))
  (is (str/includes? (html (ui/carousel (served/served {}) {:label "C" :slides (list [:div "x"] [:div "y"])})) "aria-label=\"2 of 2\"")
      "a list of elements is a sequence of slides"))

(deftest a-carousels-indicators-are-a-hidden-button-per-slide-named-as-its-slide
  (let [opts  {:label "C" :slides ["A" [:b "B"]]}
        plain (html (ui/carousel (served/served {}) opts))
        dots  (html (ui/carousel (served/served {}) (assoc opts :indicators? true)))]
    (is (str/ends-with? plain "<b>B</b></div></div></section>") "witness: the plain carousel ends at its viewport")
    (is (= (str (subs plain 0 (- (count plain) (count "</section>")))
                "<div class=\"ui-carousel__indicators\" hidden=\"hidden\">"
                "<button aria-label=\"1 of 2\" class=\"ui-carousel__indicator\" data-ui-slide=\"0\" type=\"button\"></button>"
                "<button aria-label=\"2 of 2\" class=\"ui-carousel__indicator\" data-ui-slide=\"1\" type=\"button\"></button></div></section>")
           dots)
        "after the viewport, hidden until the script, a button per slide: its index from 0, its slide's name, and nothing else changes")
    (doseq [v [nil false]]
      (is (= plain (html (ui/carousel (served/served {}) (assoc opts :indicators? v)))) (str "no indicators with " (pr-str v)))))
  (let [es (html (ui/carousel (served/served {:wb/tr (tr-for :es)}) {:label "D" :slides ["A" "B" "C"] :indicators? true}))
        named (fn [cls] (map second (re-seq (re-pattern (str "<[a-z]+ aria-label=\"([^\"]+)\"[^>]*class=\"" cls "\"")) es)))]
    (is (= ["1 de 3" "2 de 3" "3 de 3"] (named "ui-carousel__indicator")) "in Spanish, each indicator named as its slide")
    (is (= ["1 de 3" "2 de 3" "3 de 3"] (named "ui-carousel__slide")) "witness: the slides' own names, read from their own markup"))
  (let [marked (html (ui/carousel (served/served {:wb/tr (fn [k args] (str "tr:" k ":" (pr-str args)))}) {:label "D" :slides ["A" "B"] :indicators? true}))]
    (is (= 2 (count (re-seq #"aria-label=\"tr::uikit-base/slide-of:\[2 2\]\"" marked)))
        "the indicator's name is the slide's word with the same two arguments, translated once for each")))

(deftest a-fading-carousel-differs-from-a-scrolling-one-only-by-its-class
  (let [opts   {:label "C" :slides ["A" "B"] :indicators? true :attrs {:class "x"}}
        plain  (html (ui/carousel (served/served {}) opts))
        faded  (html (ui/carousel (served/served {}) (assoc opts :fade? true)))]
    (is (not= plain faded) "witness: the option changes something")
    (is (= faded (str/replace-first plain "class=\"ui-carousel x\"" "class=\"ui-carousel ui-carousel--fade x\""))
        "the region's class gains the fade's, before the host's, and nothing else changes: the fade is the script's and the stylesheet's")
    (doseq [v [nil false]]
      (is (= plain (html (ui/carousel (served/served {}) (assoc opts :fade? v)))) (str "no fade with " (pr-str v))))))

(deftest every-word-of-the-kit-is-spoken-in-both-its-languages
  (let [ks (fn [l] (set (keys (get-in ui/words [l :uikit-base]))))]
    (is (= 16 (count (ks :en))) "witness: the kit's words, a count measured once — N1's :menu, the navbar toggle's name, the fifteenth, and N5c's :percent, a shown progress's value")
    (is (= (ks :en) (ks :es)) "a word missing in Spanish would fall back to English mid-page")))

;; --- K19: scrollspy ------------------------------------------------------------------------

(deftest a-scrollspy-is-a-named-nav-of-this-pages-sections
  (is (= "<nav aria-label=\"On this page &lt;x&gt;\" class=\"ui-scrollspy x\"><ul><li><a href=\"#intro\">Intro &lt;1&gt;</a></li><li><a href=\"#usage\">Usage</a></li></ul></nav>"
         (html (ui/scrollspy {:label "On this page <x>" :items [["#intro" "Intro <1>"] ["#usage" "Usage"]] :attrs {:class "x" "ARIA-LABEL" "o"}})))
      "plain fragment links, which work without a script; its name its own; nothing marked current until the script sees a section")
  (doseq [l [nil "" " "]]
    (is (= ["uikit-base: a scrollspy is named by its label" {:label l}] (refusal #(ui/scrollspy {:label l :items [["#a" "A"]]}))) (pr-str l)))
  (is (= ["uikit-base: a scrollspy's items are one or more" {}] (refusal #(ui/scrollspy {:label "S" :items []}))))
  (is (= ["uikit-base: every item of a scrollspy has a label" {}] (refusal #(ui/scrollspy {:label "S" :items [["#a" " "]]}))))
  (doseq [f ["/page#a" "a" "#" "#1a" "#a b" "#a\"" nil]]
    (is (= ["uikit-base: a scrollspy's items are #fragments of this page, each one word, a letter first" {:items [f]}]
           (refusal #(ui/scrollspy {:label "S" :items [["#ok" "OK"] [f "X"]]}))) (pr-str f)))
  (is (= ["uikit-base: a scrollspy's items are each its own section" {}] (refusal #(ui/scrollspy {:label "S" :items [["#a" "A"] ["#a" "B"]]})))))

;; --- N1: navbar ----------------------------------------------------------------------------

(defn- nav-link
  "A wb/link as hiccup2 writes it, its attributes in the order they sort: `before` href,
  `after` the htmx ones."
  ([before path body] (nav-link before path body ""))
  ([before path body after]
   (str "<a " before "href=\"" path "\" hx-get=\"" path "\" " nav-attrs after ">" body "</a>")))

(def ^:private toggle-html
  "<div class=\"ui-navbar__collapse\"><button class=\"ui-btn ui-navbar__toggle\" popovertarget=\"nav\" type=\"button\"><svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#menu\"></use></svg><span class=\"ui-sr-only\">Menu</span></button>")

(deftest a-navbar-is-a-brand-a-toggle-and-a-panel-of-one-named-nav
  (is (= (str "<div class=\"ui-navbar ui-navbar--expand-md ui-navbar--sticky mine\" data-x=\"1\">"
              (nav-link "class=\"ui-navbar__brand\" " "/" "Sh&lt;op")
              toggle-html
              "<div class=\"ui-navbar__panel\" id=\"nav\" popover=\"auto\"><nav aria-label=\"Main &lt;&quot;x\" data-wb-nav=\"data-wb-nav\"><ul class=\"ui-navbar__items\">"
              "<li>" (nav-link "class=\"ui-navbar__link\" " "/" "Home") "</li>"
              "<li>" (nav-link "aria-current=\"page\" class=\"ui-navbar__link x\" " "/cart" "Ca&lt;rt") "</li>"
              "<li><a href=\"/o\" hx-swap-oob=\"true\" id=\"cart\">O</a></li></ul></nav>"
              "<div class=\"ui-navbar__end\"><b>me</b></div></div></div></div>")
         (html (ui/navbar (served/served {}) {:id "nav" :brand ["/" "Sh<op"] :label "Main <\"x" :current "/cart" :end [:b "me"] :sticky? true
                              :attrs {:class "mine" :data-x 1}
                              :items [["/" "Home"] ["/cart" "Ca<rt" {"CLASS" "x"}] [nil [:a {:href "/o" :hx-swap-oob "true" :id "cart"} "O"]]]})))
      "the brand, the toggle naming its panel, one nav handed to nav.js, the current item marked, a raw item as it is, the end")
  (is (= (str "<div class=\"ui-navbar ui-navbar--expand-lg\">" toggle-html
              "<div class=\"ui-navbar__panel\" id=\"nav\" popover=\"auto\"><nav aria-label=\"M\" data-wb-nav=\"data-wb-nav\"><ul class=\"ui-navbar__items\">"
              "<li>" (nav-link "class=\"ui-navbar__link\" " "/h" "H" " id=\"home\"") "</li></ul></nav></div></div></div>")
         (html (ui/navbar (served/served {}) {:id "nav" :label "M" :expand :lg :end " " :items [["/h" "H" {:id "home"}]]})))
      "no brand, no current, a blank end left out; an item's id kept for an out-of-band swap")
  (doseq [[x c] [[:sm "ui-navbar--expand-sm"] [:md "ui-navbar--expand-md"] [nil "ui-navbar--expand-md"]]]
    (is (str/starts-with? (html (ui/navbar (served/served {}) {:id "n" :label "M" :expand x :items [["/" "H"]]})) (str "<div class=\"ui-navbar " c "\">")) (pr-str x)))
  (is (str/includes? (html (ui/navbar (served/served {:wb/tr (tr-for :es)}) {:id "n" :label "M" :items [["/" "H"]]})) "<span class=\"ui-sr-only\">Menú</span>")
      "the toggle is named in the reader's language"))

(deftest a-sidenav-is-one-named-nav-of-links-headers-and-groups
  (is (= (str "<nav aria-label=\"Site &lt;&quot;x\" class=\"ui-sidenav mine\" data-wb-nav=\"data-wb-nav\" id=\"s\"><ul class=\"ui-sidenav__items\">"
              "<li>" (nav-link "class=\"ui-sidenav__link\" " "/" "Ho&lt;me") "</li>"
              "<li class=\"ui-sidenav__header\">Gu&lt;ides</li>"
              "<li>" (nav-link "aria-current=\"page\" class=\"ui-sidenav__link x\" " "/two" "Two" " id=\"t\"") "</li>"
              "<li><details class=\"ui-sidenav__group\"><summary class=\"ui-sidenav__summary\">Re&lt;f</summary><ul class=\"ui-sidenav__items\">"
              "<li>" (nav-link "class=\"ui-sidenav__link\" " "/r/a" "A") "</li>"
              "<li>" (nav-link "class=\"ui-sidenav__link\" " "/r/b" "B") "</li></ul></details></li></ul></nav>")
         (html (ui/sidenav {} {:label "Site <\"x" :current "/two" :attrs {:class "mine" :id "s" :aria-label "no" :data-wb-nav false}
                               :items [["/" "Ho<me"] [:header "Gu<ides"] ["/two" "Two" {"CLASS" "x" :id "t"}]
                                       [:group "Re<f" [["/r/a" "A"] ["/r/b" "B"]]]]})))
      "one nav handed to nav.js, named by its label whatever the attrs say; a link, a header, the current link with its attrs, a closed group"))

(deftest a-sidenav-marks-its-current-link-and-opens-only-the-group-that-holds-it
  (let [items [["/a" "A"] [:group "G1" [["/a/b" "AB"] ["/c" "C"]]] [:group "G2" [["/d" "D"] ["/e" "E"]]]]
        h     (fn [current] (html (ui/sidenav {} {:label "S" :items items :current current})))
        count-of (fn [re s] (count (re-seq re s)))]
    (is (= 2 (count-of #"<details" (h nil))) "witness: two groups rendered")
    (doseq [[current marked open] [["/a" "/a" nil] ["/e" "/e" "G2"] ["/a/b" "/a/b" "G1"] ["/nowhere" nil nil] [nil nil nil]]]
      (let [html (h current)]
        (is (= [(if marked 1 0) (if open 1 0)] [(count-of #"aria-current" html) (count-of #"<details[^>]* open" html)]) (pr-str current))
        (when marked
          (is (str/includes? html (str "aria-current=\"page\" class=\"ui-sidenav__link\" href=\"" marked "\"")) (str "the link of " marked " is the one marked")))
        (when open
          (is (str/includes? html (str "<details class=\"ui-sidenav__group\" open=\"open\"><summary class=\"ui-sidenav__summary\">" open "</summary>"))
              (str "the group " open " is the one open")))))))

(deftest a-sidenav-refuses-what-would-leave-it-unnamed-empty-or-ambiguous
  (let [ok {:label "S" :items [["/a" "A"] [:header "H"] [:group "G" [["/b" "B"]]]]}]
    (is (some? (ui/sidenav {} ok)) "witness: the base options are taken")
    (doseq [l [nil "" " " :k [:b]]]
      (is (= ["uikit-base: a sidenav is named by its label" {:label l}] (refusal #(ui/sidenav {} (assoc ok :label l)))) (pr-str l)))
    (doseq [items [[] nil]]
      (is (= ["uikit-base: a sidenav's items are one or more" {}] (refusal #(ui/sidenav {} (assoc ok :items items)))) (pr-str items)))
    (doseq [l [nil "" " "]]
      (is (= ["uikit-base: every item of a sidenav has a label" {}] (refusal #(ui/sidenav {} (assoc ok :items [["/a" l]])))) (str "a link " (pr-str l)))
      (is (= ["uikit-base: every item of a sidenav has a label" {}] (refusal #(ui/sidenav {} (assoc ok :items [[:group "G" [["/b" l]]]])))) (str "a link in a group " (pr-str l))))
    (is (= ["uikit-base: a sidenav link's attributes are a map" {:attributes "x"}] (refusal #(ui/sidenav {} (assoc ok :items [["/a" "A" "x"]])))))
    (is (= ["uikit-base: a sidenav link's attributes are a map" {:attributes "x"}] (refusal #(ui/sidenav {} (assoc ok :items [[:group "G" [["/b" "B" "x"]]]])))) "a link in a group too")
    (doseq [items [[["/a" "A"] ["/a" "B"]] [["/a" "A"] [:group "G" [["/a" "B"]]]] [[:group "G" [["/a" "A"]]] [:group "H" [["/a" "B"]]]]]]
      (is (= ["uikit-base: a sidenav's links are each its own path" {}] (refusal #(ui/sidenav {} (assoc ok :items items)))) (str "duplicate across levels " (pr-str items))))
    (doseq [t [nil "" " "]]
      (is (= ["uikit-base: a sidenav's header has text" {:item [:header t]}] (refusal #(ui/sidenav {} (assoc ok :items [[:header t]])))) (pr-str t)))
    (doseq [l [nil "" " "]]
      (is (= ["uikit-base: a sidenav's group has a label" {:item [:group l [["/b" "B"]]]}] (refusal #(ui/sidenav {} (assoc ok :items [[:group l [["/b" "B"]]]])))) (pr-str l)))
    (doseq [ls [[] nil "x"]]
      (is (= ["uikit-base: a sidenav's group holds one or more links" {:item [:group "G" ls]}] (refusal #(ui/sidenav {} (assoc ok :items [[:group "G" ls]])))) (pr-str ls)))
    (doseq [inner [[:header "H"] [:group "I" [["/c" "C"]]]]]
      (is (= ["uikit-base: a sidenav's group holds links only, one level deep" {:item inner}] (refusal #(ui/sidenav {} (assoc ok :items [[:group "G" [["/b" "B"] inner]]])))) (pr-str inner)))
    (is (= [nil false] (let [r (refusal #(html (ui/sidenav {} (assoc ok :current "/nowhere"))))]
                         [r (str/includes? (html (ui/sidenav {} (assoc ok :current "/nowhere"))) "aria-current")]))
        "a current that is no link's path, a page the menu does not list, is taken and marks none")))

(deftest a-navbar-refuses-what-would-leave-it-unnamed-ambiguous-or-unplaced
  (let [ok {:id "n" :label "Main" :items [["/a" "A"]]}]
    (is (some? (ui/navbar (served/served {}) ok)) "witness: the base options are taken")
    (doseq [l [nil "" " " :main]]
      (is (= ["uikit-base: a navbar is named by its label" {:label l}] (refusal #(ui/navbar (served/served {}) (assoc ok :label l)))) (pr-str l)))
    (doseq [id [nil "" "two words" "1n"]]
      (is (= ["uikit-base: a navbar's :id is one word, a letter first, that an element carries as its id" {:id id}]
             (refusal #(ui/navbar (served/served {}) (assoc ok :id id)))) (pr-str id)))
    (doseq [x [:xl :xs "md" 768]]
      (is (= ["uikit-base: a navbar's :expand is :sm, :md or :lg" {:expand x}] (refusal #(ui/navbar (served/served {}) (assoc ok :expand x)))) (pr-str x)))
    (is (= ["uikit-base: every item of a navbar has a label" {}] (refusal #(ui/navbar (served/served {}) (assoc ok :items [["/a" " "]])))))
    (is (= ["uikit-base: every item of a navbar has a label" {}] (refusal #(ui/navbar (served/served {}) (assoc ok :items [[nil nil]])))) "a raw item holds something")
    (is (= ["uikit-base: a navbar item's attributes are a map" {:attributes "x"}] (refusal #(ui/navbar (served/served {}) (assoc ok :items [["/a" "A" "x"]])))))
    (is (= ["uikit-base: a navbar's items are each its own path" {}] (refusal #(ui/navbar (served/served {}) (assoc ok :items [["/a" "A"] ["/a" "B"]])))))
    (is (some? (ui/navbar (served/served {}) (assoc ok :items [[nil "x"] [nil "y"] ["/a" "A"]]))) "raw items have no path, and two are no duplicate")
    (doseq [c ["/b" "" 404]]
      (is (= [nil false] (let [r (refusal #(html (ui/navbar (served/served {}) (assoc ok :current c))))]
                           [r (str/includes? (html (ui/navbar (served/served {}) (assoc ok :current c))) "aria-current")]))
          (str "a current that is no item's path — a page the nav does not list, a 404 — is taken and marks none: " (pr-str c))))
    (is (str/includes? (html (ui/navbar (served/served {}) (assoc ok :current "/a"))) "aria-current=\"page\"") "witness: an item's own path marks it")
    (let [h (html (ui/navbar (served/served {}) (assoc ok :current "/a" :items [["/a" "A" {:aria-current "true"}] ["/s" "S" {:aria-current "true"}] ["/l" "L" {:aria-current "location"}]])))]
      (is (= ["true" "true" "location"] (map second (re-seq #"aria-current=\"([^\"]+)\"" h)))
          "a section the host marks true or location is kept, on the current page too, as nav.js keeps it (since 0.8.0; the page's mark used to replace it)"))
    (doseq [b [["/"] ["/" ""] ["/" nil] "/" ["/" "B" "C"]]]
      (is (= ["uikit-base: a navbar's brand is [path label], the label something to read" {}] (refusal #(ui/navbar (served/served {}) (assoc ok :brand b)))) (pr-str b)))
    (is (= ["web-base: link's href must be a path on this origin" {:wb/link :href}] (refusal #(ui/navbar (served/served {}) (assoc ok :items [["https://x.test/" "X"]])))))
    (is (= ["web-base: link's attrs may not give an href or an htmx attribute" {:wb/link :attrs}]
           (refusal #(ui/navbar (served/served {}) (assoc ok :items [["/a" "A" {:hx-swap-oob "true"}]]))))
        "an item that needs htmx of its own is a raw [:a]")))

(deftest a-navbar-with-no-items-is-its-brand-and-its-end-and-no-nav
  ;; No :id or :label in any fixture here: either one present would hide a requirement left
  ;; on a bar that draws neither the panel nor the nav they name.
  (let [brand (nav-link "class=\"ui-navbar__brand\" " "/" "Sh&lt;op")
        end   "<div class=\"ui-navbar__end\"><b>me</b></div>"]
    (doseq [items [[] nil]]
      (is (= (str "<div class=\"ui-navbar ui-navbar--expand-md ui-navbar--sticky\">" brand end "</div>")
             (html (ui/navbar (served/served {}) {:brand ["/" "Sh<op"] :end [:b "me"] :sticky? true :items items}))) (str "brand and end, " (pr-str items)))
      (doseq [e [nil "" " "]]
        (is (= (str "<div class=\"ui-navbar ui-navbar--expand-md\">" brand "</div>")
               (html (ui/navbar (served/served {}) {:brand ["/" "Sh<op"] :end e :items items})))
            (str "brand alone, as an error page's, with no end drawn for end " (pr-str e) ", items " (pr-str items))))
      (is (= (str "<div class=\"ui-navbar ui-navbar--expand-lg\">" end "</div>")
             (html (ui/navbar (served/served {}) {:end [:b "me"] :expand :lg :items items}))) (str "end alone, " (pr-str items)))
      (doseq [e [nil "" " "]]
        (is (= ["uikit-base: a navbar holds a brand, items or an end" {}] (refusal #(ui/navbar (served/served {}) {:end e :items items})))
            (str "a bar that would draw nothing, end " (pr-str e) ", items " (pr-str items))))
      (is (= ["uikit-base: a navbar's :expand is :sm, :md or :lg" {:expand :xl}] (refusal #(ui/navbar (served/served {}) {:brand ["/" "B"] :expand :xl :items items})))
          "its :expand is still checked")
      (is (= ["uikit-base: a navbar's brand is [path label], the label something to read" {}] (refusal #(ui/navbar (served/served {}) {:brand ["/" ""] :end "x" :items items})))
          "its brand is still checked"))
    ;; Paired witnesses: with items the panel and nav are drawn, so their id and name are still
    ;; demanded; a bar with no items passing would otherwise prove only that the checks were deleted.
    (is (= ["uikit-base: a navbar is named by its label" {:label nil}] (refusal #(ui/navbar (served/served {}) {:id "n" :items [["/a" "A"]]}))))
    (is (= ["uikit-base: a navbar's :id is one word, a letter first, that an element carries as its id" {:id nil}]
           (refusal #(ui/navbar (served/served {}) {:label "M" :items [["/a" "A"]]}))))))

(deftest a-navbar-link-is-the-bars-own-link-and-out-of-band-differs-by-one-attribute
  (let [plain   (nav-link "class=\"ui-navbar__link x\" " "/cart" "Ca&lt;rt" " id=\"cart\"")
        current (nav-link "aria-current=\"page\" class=\"ui-navbar__link x\" " "/cart" "Ca&lt;rt" " id=\"cart\"")
        item    ["/cart" "Ca<rt" {:id "cart" :class "x"}]
        bar     (fn [c] (html (ui/navbar (served/served {}) {:id "n" :label "M" :current c :items [["/" "H"] item]})))]
    (is (= plain (html (ui/navbar-link item))) "no opts: the kit's class joined to the item's, its id, the link's htmx")
    (is (= plain (html (ui/navbar-link item {:current "/other" :oob? false}))) "another page, and no oob")
    (is (= current (html (ui/navbar-link item {:current "/cart"}))) "the page's own, marked")
    (doseq [[c want] [["/other" plain] ["/cart" current]]]
      (is (str/includes? (bar c) (str "<li>" want "</li>")) (str "the bar draws that very link on " c)))
    (let [oob (ui/navbar-link item {:current "/cart" :oob? true})]
      (is (= "true" (get-in oob [1 :hx-swap-oob])) "out of band, it carries hx-swap-oob")
      (is (= (ui/navbar-link item {:current "/cart"}) (update oob 1 dissoc :hx-swap-oob))
          "and nothing else differs from the bar's link: class, id, htmx and mark"))
    (doseq [[item c want why] [[["/a?x=1" "A"] "/a" "page" "a query is no part of the page, as nav.js reads a link"]
                               [["/a" "A" {:aria-current "location"}] "/a" "location" "a host's location stays, as nav.js keeps it"]
                               [["/a" "A" {:aria-current "true"}] "/a" "true" "and a host's true"]
                               [["/a" "A" {:aria-current "false"}] "/a" "page" "false is no mark: the page's mark replaces it"]
                               [["/a?x#f" "A"] "/a" nil "a link to a fragment is never the page, a query before it notwithstanding"]]]
      (is (= want (get-in (ui/navbar-link item {:current c}) [1 :aria-current])) why))
    (is (= ["uikit-base: a navbar-link has a path" {}] (refusal #(ui/navbar-link [nil "x"]))))
    (is (= ["uikit-base: a navbar item's attributes are a map" {:attributes "x"}] (refusal #(ui/navbar-link ["/a" "A" "x"]))))
    (is (= ["web-base: link's attrs may not give an href or an htmx attribute" {:wb/link :attrs}]
           (refusal #(ui/navbar-link ["/a" "A" {:hx-swap-oob "true"}])))
        "out of band is the option's, never an attribute a host spells")))

(def ^:private section-items
  "The links of web-base 0.28.0's nav probe (`/sec`), in its order, as navbar items: a root, a
  boundary decoy, a deeper prefix before a shallower one, a trailing slash before a longer
  prefix, and a host's location."
  [["/" "Root"] ["/sec/course" "Course"] ["/sec/courses/7/lessons" "Lessons"] ["/sec/courses" "Courses"]
   ["/sec/catalogue/" "Catalogue"] ["/sec/catalogue/3" "Catalogue 3"] ["/sec/loc" "Loc" {:aria-current "location"}]])

(defn- marks-of
  "Every link's mark in a rendered bar, `{href mark}`, unmarked links left out."
  [h]
  (into {} (for [[_ as] (re-seq #"<a ([^>]*)>" h)
                 :let [href (second (re-find #"href=\"([^\"]*)\"" as)) m (second (re-find #"aria-current=\"([^\"]*)\"" as))]
                 :when m] [href m])))

(deftest a-navbar-with-sections-marks-by-the-rule-on-web-base-0-28-0s-cases
  ;; The cases nav-check.mjs runs against nav.js. That nav.js leaves the server's marks as they
  ;; are is the gallery's browser check; here, the rule itself.
  (let [bar (fn [c & [sections?]] (html (ui/navbar (served/served {}) {:id "n" :label "M" :current c :sections? sections? :items section-items})))
        loc {"/sec/loc" "location"}]
    (is (str/includes? (bar "/x" true) "data-wb-nav=\"sections\"") "the nav asks nav.js for its section marks")
    (is (str/includes? (bar "/x") "data-wb-nav=\"data-wb-nav\"") "witness: without the option it asks only for the page's")
    (doseq [[c want] [["/sec/courses/7" {"/sec/courses" "true"}]
                      ["/sec/courses/7/lessons/2" {"/sec/courses/7/lessons" "true"}]
                      ["/sec/catalogue/3" {"/sec/catalogue/3" "page"}]
                      ["/sec/catalogue/3/x" {"/sec/catalogue/3" "true"}]
                      ["/sec/catalogue/9" {"/sec/catalogue/" "true"}]
                      ["/sec/coursesx/1" {}]
                      ["/sec/courses" {"/sec/courses" "page"}]
                      ["/sec/loc/1" {}]
                      ["/sec/other" {}]
                      [nil {}]]]
      (is (= (merge loc want) (marks-of (bar c true))) (str "on " (pr-str c)))
      (is (= (merge loc (into {} (filter #(= "page" (val %)) want))) (marks-of (bar c)))
          (str "control, without :sections?: the page's mark alone, on " (pr-str c))))
    (is (= {"/a" "true"} (marks-of (html (ui/navbar (served/served {}) {:id "n" :label "M" :current "/a/b" :sections? true :items [["/a" "A"] ["/a/" "A/"]]}))))
        "of two equal prefixes, the first")
    (is (= {"/a" "true"} (marks-of (html (ui/navbar (served/served {}) {:id "n" :label "M" :current "/a/b" :sections? true :items [["/a/b#top" "Top"] ["/a" "A"]]}))))
        "a path with a fragment is neither the page nor a section")
    (is (= {"/a/b?x" "page"} (marks-of (html (ui/navbar (served/served {}) {:id "n" :label "M" :current "/a/b" :sections? true :items [["/a/b?x" "X"] ["/a" "A"]]}))))
        "an item that is the page but for its query is the page, so no section is marked")
    (is (= {} (marks-of (html (ui/navbar (served/served {}) {:id "n" :label "M" :current "/a/c" :sections? true :items [["/a?x#f" "F"] ["/b" "B"]]}))))
        "a path with a query and a fragment is no section either")
    (is (= {"/a?x=1" "true"} (marks-of (html (ui/navbar (served/served {}) {:id "n" :label "M" :current "/a/b" :sections? true :items [["/a?x=1" "A"]]}))))
        "a path's query is no part of its prefix")
    (is (= (html (ui/navbar (served/served {}) {:brand ["/" "B"] :end "x"})) (html (ui/navbar (served/served {}) {:brand ["/" "B"] :end "x" :sections? true})))
        "on a bar with no items the option does nothing: one bar drawn for every page passes it where there are no links (0.8.1)")
    (is (str/includes? (html (ui/navbar (served/served {}) {:brand ["/" "B"] :end "x" :sections? true})) "<div class=\"ui-navbar__end\">x</div>")
        "witness: that bar is drawn, its end in it")
    (is (= ["uikit-base: with :sections? the section mark is the bar's, so no item carries aria-current \"true\" of its own" {:item "/s"}]
           (refusal #(ui/navbar (served/served {}) {:id "n" :label "M" :sections? true :items [["/s" "S" {:aria-current "true"}]]}))))
    (is (some? (ui/navbar (served/served {}) {:id "n" :label "M" :items [["/s" "S" {:aria-current "true"}]]})) "witness: without the option a host's true is its own")))

(def ^:private taking-attributes
  "`{component (fn [attrs] drawings)}`: every public component, given a caller's attributes
  at each place it takes them."
  (let [item (fn [a] [["/a" "A" a]])]
    {'button        (fn [a] [(ui/button a "x")])
     'toggle-button (fn [a] [(ui/toggle-button req "/a" {:label "x" :pressed? true :attrs a}) (ui/toggle-button req "/a" {:label "x" :pressed? true :button a})])
     'button-group  (fn [a] [(ui/button-group (assoc a :label "g") (ui/button "x"))])
     'close-button  (fn [a] [(ui/close-button req a)])
     'link-button   (fn [a] [(ui/link-button "/a" a "x") (ui/link-button "/f.csv" (assoc a :download? true) "x")])
     'action        (fn [a] [(ui/action req "/a" {:label "x" :attrs a}) (ui/action req "/a" {:label "x" :button a})])
     'confirm       (fn [a] (for [k [:attrs :button :first :details]] (ui/confirm req "/a" {:label "x" :confirm-label "y" k a})))
     'empty         (fn [a] [(ui/empty a "x")])
     'pairs         (fn [a] [(ui/pairs a [["a" "b"]])])
     'time          (fn [a] [(ui/time (java.time.LocalDate/of 2026 1 15) a "x")])
     'page-head     (fn [a] [(ui/page-head {:title "t" :attrs a})])
     'crumbs        (fn [a] [(ui/crumbs req {:items [["/a" "A"] [nil "B"]] :attrs a})])
     'tabs-nav      (fn [a] [(ui/tabs-nav req {:label "S" :items [["/a" "A"]] :current "/a" :attrs a})])
     'list-group    (fn [a] [(ui/list-group {:items [["/a" "A"]] :attrs a}) (ui/list-group {:items (item a)})])
     'secret        (fn [a] [(ui/secret req {:id "s" :label "S" :value "v" :attrs a})])
     'thread        (fn [a] [(ui/thread a (ui/message {:meta "m"} "x"))])
     'message       (fn [a] [(ui/message {:meta "m" :attrs a} "x")])
     'post-form     (fn [a] [(ui/post-form req "/a" a (ui/button "x"))])
     'field         (fn [a] (for [t [nil "select" "textarea" "file" "checkbox" "radio" "switch" "range"]]
                              (ui/field req {:id "f" :label "F" :type t :options [["a" "A"]] :attrs a})))
     'input-group   (fn [a] [(ui/input-group {:before "€" :attrs a} [:input {:class "ui-input"}])])
     'notice        (fn [a] [(ui/notice req :ok a "x")])
     'icon          (fn [a] [(ui/icon req :icons.lucide/x a)])
     'svg           (fn [a] [(ui/svg req :scenes/sunrise a)])
     'table         (fn [a] [(ui/table {:head ["h"] :rows [["a"]] :attrs a}) (ui/table {:head ["h"] :rows [["a"]] :row-attrs (constantly a)})])
     'cell          (fn [a] [(ui/table {:head [(ui/cell a "h")] :rows [["a"]]}) (ui/table {:head ["h"] :rows [[(ui/cell a "a")]]})])
     'rows          (fn [a] [(ui/rows a (ui/row "x"))])
     'row           (fn [a] [(ui/row a "x")])
     'pager         (fn [a] [(ui/pager req {:next "/b" :attrs a})])
     'badge         (fn [a] [(ui/badge :info a "x")])
     'card          (fn [a] [(ui/card a "x") (ui/card {:image {:src "/i.png" :alt "i" :attrs a}} "x")])
     'card-group    (fn [a] [(ui/card-group a (ui/card "x"))])
     'figure        (fn [a] [(ui/figure {:image {:src "/i.png" :alt "i"} :caption "c" :attrs a}) (ui/figure {:image {:src "/i.png" :alt "i" :attrs a} :caption "c"})])
     'collapse      (fn [a] [(ui/collapse {:summary "s" :attrs a} "x")])
     'accordion     (fn [a] [(ui/accordion {:items [["a" "x"]] :attrs a})])
     'scroller      (fn [a] [(ui/scroller {:label "s" :attrs a} "x")])
     'alert         (fn [a] [(ui/alert req :ok a "x")])
     'progress      (fn [a] [(ui/progress {:label "p" :value 1 :attrs a})])
     'meter         (fn [a] [(ui/meter {:label "m" :value 0.5 :attrs a})])
     'spinner       (fn [a] [(ui/spinner req a)])
     'placeholder   (fn [a] [(ui/placeholder req a)])
     'dialog        (fn [a] [(ui/dialog req {:id "d" :title "t" :attrs a} "x")])
     'dialog-button (fn [a] [(ui/dialog-button (assoc a :dialog "d") "x")])
     'offcanvas     (fn [a] [(ui/offcanvas req {:id "o" :title "t" :attrs a} "x")])
     'dropdown      (fn [a] [(ui/dropdown {:id "m" :label "m" :items [["/a" "A"]] :attrs a}) (ui/dropdown {:id "m" :label "m" :items (item a)})])
     'popover       (fn [a] [(ui/popover {:id "p" :label "p" :title "t" :attrs a} "x")])
     'tooltip       (fn [a] [(ui/tooltip {:id "tt" :text "t"} [:button a "x"])])
     'toasts        (fn [a] [(ui/toasts a (ui/toast req {:kind :ok} "x"))])
     'toast         (fn [a] [(ui/toast req {:kind :ok :attrs a} "x")])
     'carousel      (fn [a] [(ui/carousel req {:label "c" :slides ["a"] :attrs a})])
     'scrollspy     (fn [a] [(ui/scrollspy {:label "s" :items [["#a" "A"]] :attrs a})])
     'sidenav       (fn [a] [(ui/sidenav req {:label "S" :items [["/a" "A"]] :attrs a}) (ui/sidenav req {:label "S" :items (item a)})])
     'navbar-link   (fn [a] [(ui/navbar-link ["/x" "X" a])])
     'navbar        (fn [a] [(ui/navbar req {:id "n" :brand ["/" "B"] :label "M" :items (item a)})])}))

(defn- not-a-name [k n]
  [(str "uikit-base: " (pr-str n) " names no attribute: a name is not empty and has no space, control character, quote, >, / or =")
   {:attribute k}])

(deftest a-name-a-browser-would-not-read-as-one-is-refused-wherever-a-component-takes-attributes
  (is (= (set (keys taking-attributes)) (set (remove '#{words sentence} (keys (ns-publics 'dev.arkaitz.uikit-base)))))
      "every public component takes a caller's attributes here, a sentence apart, so a new one needs its row")
  (doseq [[component draw] taking-attributes
          place (range (count (draw {})))
          :let [where (str component ", place " place)]]
    (is (str/includes? (html (nth (draw {:data-x "v"}) place)) " data-x=\"v\"") (str "witness: " where " writes the caller's attribute"))
    (is (= (not-a-name " data-x" " data-x") (refusal #(html (nth (draw {" data-x" "v"}) place)))) (str where ": the same name after a space is refused")))
  (doseq [n (concat ["" " " " aria-label" "x aria-label" "aria-label " "/aria-label" "aria-label=x"]
                    (for [c ["\t" "\n" "\f" "\r" "\u0000" "\u001f" "\u007f" "\u0085" "\"" "'" ">" "/" "="], place ["%sa" "a%sb" "a%s"]] (format place c)))
          k [n (keyword nil n)]]
    (is (= (not-a-name k n) (refusal #(ui/button {k "v"} "Go"))) (str (pr-str k) ": refused, and named")))
  (doseq [k [:hx-on:click "hx-on::after-request" "@click" ":class" "x-on:click.prevent" "xlink:href" :hx-get:inherited "data-ñ" "_"]]
    (is (= #{"<button" "class=\"ui-btn\"" "type=\"submit\"" (str (name k) "=\"v\"")}
           (set (str/split (first (str/split (html (ui/button {k "v"} "Go")) #">")) #" ")))
        (str (name k) ": a name like any other"))))
