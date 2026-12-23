(ns dev.arkaitz.uikit-base.testing-test
  "The kit's actions read back from markup web-base's renderer wrote, for a session that
  holds a token, so its CSRF field is there to be left out."
  (:require [dev.arkaitz.uikit-base.served-svg :as served]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base :as ui]
            [dev.arkaitz.uikit-base.testing :as ut]
            [dev.arkaitz.web-base.render :as render]
            [dev.arkaitz.web-base.security :as security])
  (:import [clojure.lang ExceptionInfo]))

(defn- page-of
  "`content` as web-base's renderer writes it (HTML, not hiccup2's XHTML), for a request
  whose session holds a token."
  [content]
  (str (render/html (content (served/served {::security/csrf-stored true :anti-forgery-token "T<&" ::security/csrf-used (volatile! false)})))))

(def ^:private body
  (fn [q] (list (ui/action q "/a?x=1&y=2" {:label "Remove" :subject "Ada <x> & \"q\"" :hidden {:q "a&b \"c\""}})
                (ui/confirm q "/d" {:label "Delete" :confirm-label "Yes" :subject "W" :hidden {:l 3}})
                (ui/post-form q "/o" [:button "Plain"])
                [:details [:summary "more"] (ui/action q "/inner" {:label "Mark"})])))

(deftest the-kits-actions-read-back-as-a-reader-meets-them
  (let [html (page-of body)]
    (is (str/includes? html "name=\"__anti-forgery-token\"") "witness: the page carries a token")
    (is (= [{:path "/a?x=1&y=2" :hidden {"q" "a&b \"c\""} :label "Remove" :name "Remove Ada <x> & \"q\"" :first nil}
            {:path "/d" :hidden {"l" "3"} :label "Yes" :name "Yes W" :first {:label "Delete" :name "Delete W"}}
            {:path "/inner" :hidden {} :label "Mark" :name "Mark" :first nil}]
           (vec (ut/actions html)))
        "in page order: what each posts, its fields but the token, the label the eye reads and the name a reader hears; a confirm's first step; a plain form is none; an action inside another details is found")))

(deftest a-confirm-without-its-form-is-refused-and-a-name-is-read-as-a-reader-does
  (is (= "uikit-base: a confirm on the page has no form: it is not the kit's"
         (try (doall (ut/actions "<details class=\"ui-confirm\"><summary>x</summary></details>")) nil (catch ExceptionInfo e (ex-message e)))))
  (is (= "a&lt;b c d" (ut/accessible-name "a&amp;lt;b <b>c</b>\n d")) "entities read once, tags dropped, space collapsed"))

(def ^:private colour-classes
  "The colour utilities as the shipped file declares them, read here by the test's own
  pattern: text inks, canvases and fills, by class."
  (let [css (slurp (clojure.java.io/resource "dev/arkaitz/uikit_base/public/ui-utilities.css"))
        rules (for [[_ c body] (re-seq #"(?m)^\.(ui-[\w-]+)\{([^}]*)\}$" css)] [c body])
        sets (fn [body prop] (second (re-find (re-pattern (str "(?:^|;)" prop ":var\\(--ui-([a-z-]+)\\)")) body)))]
    {:inks  (vec (for [[c b] rules :when (re-matches #"ui-(text|link)-.*" c) :when (not (str/starts-with? c "ui-text-bg-")) :let [t (sets b "color")] :when t] [c (keyword t)]))
     :bgs   (vec (for [[c b] rules :when (str/starts-with? c "ui-bg-") :let [t (sets b "background-color")] :when t] [c (keyword t)]))
     :fills (vec (for [[c b] rules :when (str/starts-with? c "ui-text-bg-")] [c [(keyword (sets b "background-color")) (keyword (sets b "color"))]]))}))

(deftest unaudited-pairs-names-every-colour-combination-basaku-never-audited
  (let [{:keys [inks bgs fills]} colour-classes
        p (fn [cls] (str "<div><p class=\"" cls "\">x</p></div>"))]
    (is (= [13 5 7] (mapv count [inks bgs fills])) "witness: thirteen text utilities, eight canvases, seven fills")
    (is (= [] (for [[i] inks [b] bgs :let [r (ut/unaudited-pairs (p (str i " " b)))] :when (seq r)] [i b r]))
        "a text utility on a background utility is an audited pair, every one of the 104")
    (is (= [] (for [[f] fills :let [r (ut/unaudited-pairs (p (str "ui-p-2 " f)))] :when (seq r)] [f r]))
        "a fill with its own ink is one, beside a utility that paints nothing")
    (is (= [] (ut/unaudited-pairs (p "ui-text-muted ui-text-danger"))) "two inks with no background are no pair")
    (is (= (vec (for [[i ink] inks [f [fill own]] fills] {:tag "p" :class (str i " " f) :pairs [[fill ink]]}))
           (vec (mapcat #(ut/unaudited-pairs (p (str (first %) " " (second %)))) (for [[i] inks [f] fills] [i f]))))
        "a text utility on a fill is named, the fill's background against the utility's ink, all 91")
    (is (= [{:tag "p" :class "ui-text-bg-primary ui-bg-surface" :pairs [[:surface :on-primary]]}]
           (ut/unaudited-pairs (p "ui-text-bg-primary ui-bg-surface")))
        "a fill on a background utility: its ink on the other background")
    (is (= [{:tag "span" :class "ui-text-bg-primary ui-text-bg-dark" :pairs [[:primary :on-surface-inverse] [:surface-inverse :on-primary]]}]
           (ut/unaudited-pairs "<span class=\"ui-text-bg-primary ui-text-bg-dark\"></span>"))
        "two fills: each ink on the other's ground, whichever the cascade lets win")
    (is (= [{:tag "a" :class "x ui-link-primary  ui-text-bg-info" :pairs [[:info :link]]}]
           (ut/unaudited-pairs (str "<p class=\"ui-text-muted\">ok</p><a href=\"/\" class=\"x ui-link-primary  ui-text-bg-info\">" "</a><div class=\"ui-bg-surface\"></div>")))
        "only the element that combines them, read among others, its class kept as written")))

(def ^:private alerts-page
  (fn [q] (list (ui/notice q :error "Refused <x> &" [:b " now"])
                [:div {:role "alert"} "Not the kit's"]
                [:p {:class "ui-notice-like" :role "status"} "Nor this"]
                (ui/alert q :ok {:heading "Saved & sent" :dismiss-href "/orders?day=2&tab=a"} "The order " [:b "A1"] [:div [:div "nested"] "after"])
                (ui/alert q :warning "Heads up")
                (ui/alert q :info {:dismiss-href "/" :dismiss-label "Hide"} "Plain")
                (ui/notice q :ok {:role "none"} "Done."))))

(deftest alerts-reads-every-kit-notice-and-alert-as-a-reader-meets-it
  (let [html (page-of alerts-page)]
    (is (str/includes? html "<div role=\"alert\">Not the kit&apos;s</div>") "witness: a role=alert the kit did not draw is on the page")
    (is (= [{:kind :error :role "alert" :heading nil :text "Refused <x> & now" :dismiss nil}
            {:kind :ok :role "status" :heading "Saved & sent" :text "The order A1 nested after" :dismiss {:href "/orders?day=2&tab=a" :name "Close"}}
            {:kind :warning :role "status" :heading nil :text "Heads up" :dismiss nil}
            {:kind :info :role "status" :heading nil :text "Plain" :dismiss {:href "/" :name "Hide"}}
            {:kind :ok :role "status" :heading nil :text "Done." :dismiss nil}]
           (ut/alerts html))
        "in page order, notices and alerts alike: kind, role, heading, the body's text without heading or way out, and the way out's path and spoken name; a role=alert or a lookalike class is none")))

(deftest a-ui-notice-the-kit-did-not-draw-is-refused
  (doseq [[html why] [["<div class=\"ui-notice ui-notice--ok\">x</div>" "a div without ui-alert"]
                      ["<p class=\"ui-notice ui-notice--ok ui-alert\">x</p>" "an alert drawn as a p"]
                      ["<p class=\"ui-notice ui-notice--success\">x</p>" "a kind the kit has not"]
                      ["<div class=\"ui-notice ui-notice--ok ui-alert\"><p>x</p></div>" "an alert without its body"]]]
    (is (= "uikit-base: a ui-notice on the page is neither the kit's notice nor its alert"
           (try (doall (ut/alerts html)) nil (catch ExceptionInfo e (ex-message e))))
        why))
  (is (= "uikit-base: an element the kit draws is never closed on the page: it is not the kit's"
         (try (doall (ut/alerts "<p class=\"ui-notice ui-notice--ok\">x")) nil (catch ExceptionInfo e (ex-message e))))))

(deftest alerts-reads-past-the-kinds-icon-and-keeps-what-the-body-says
  ;; Literal maps, never alerts of the same page with its icon stripped: that oracle would agree
  ;; with a reader that drops the same text from both.
  (let [one (fn [f] (page-of f))
        dismissed (one #(ui/alert % :ok {:heading "H" :dismiss-href "/d" :dismiss-label "Hide"} "Body"))]
    (is (str/includes? dismissed "role=\"status\"><svg aria-hidden=\"true\" class=\"ui-icon\"><use href=\"/wb/svg/icons.lucide.svg#circle-check\"></use></svg><div class=\"ui-alert__body\">")
        "witness: the kit draws the kind's icon first, before the alert's body")
    (is (= [{:kind :ok :role "status" :heading "H" :text "Body" :dismiss {:href "/d" :name "Hide"}}] (ut/alerts dismissed))
        "an alert's kind icon is read past: its heading, body and way out intact")
    (is (= [{:kind :info :role "status" :heading "H" :text "Before after" :dismiss nil}]
           (ut/alerts (one #(ui/alert % :info {:heading "H"} "Before " (ui/icon % :icons.lucide/star) " after"))))
        "an icon inside the body costs none of the words around it")
    (is (= [{:kind :error :role "alert" :heading nil :text "Lead" :dismiss nil}]
           (ut/alerts (one #(ui/alert % :error (ui/icon % :icons.lucide/star {:class "mine"}) "Lead"))))
        "nor one that opens the body")
    (is (= [{:kind :ok :role "status" :heading nil :text "Before after" :dismiss nil}]
           (ut/alerts (one #(ui/notice % :ok "Before " (ui/icon % :icons.lucide/star) " after"))))
        "a notice's body, an icon inside it, read whole")
    (let [fp (one #(ui/alert (assoc % :wb/files {"/wb/svg/icons.lucide.svg" "/wb/svg/icons.lucide.1a2b3c4d.svg"}) :warning
                             {:heading "H" :dismiss-href "/d" :dismiss-label "Hide"} "Body"))]
      (is (str/includes? fp "/wb/svg/icons.lucide.1a2b3c4d.svg#triangle-alert") "witness: the icon under a release's fingerprint")
      (is (= [{:kind :warning :role "status" :heading "H" :text "Body" :dismiss {:href "/d" :name "Hide"}}] (ut/alerts fp))
          "read past under its fingerprint too"))
    (is (= [{:kind :ok :role "status" :heading nil :text "Rated five <stars> & up" :dismiss nil}]
           (ut/alerts (one #(ui/notice % :ok "Rated " (ui/icon % :icons.lucide/star {:label "five <stars>"}) " & up"))))
        "a named icon in the body is read as its name, as a screen reader says it, its < kept as text")))

(deftest accessible-name-reads-a-named-icon-as-its-name-and-a-decorative-one-as-nothing
  (let [one (fn [f] (str (render/html (f (served/served {})))))]
    (is (= "Save" (ut/accessible-name (one #(list (ui/icon % :icons.lucide/save) "Save")))) "a decorative icon says nothing")
    (is (= "Save file" (ut/accessible-name (one #(list (ui/icon % :icons.lucide/save {:label "Save"}) " file")))) "a named one says its name")
    (is (= "a < b & c" (ut/accessible-name (one #(ui/icon % :icons.lucide/x {:label "a < b & c"})))) "its name's entities read once")
    (is (= "" (ut/accessible-name "<svg role=\"presentation\" aria-label=\"No\"><title>T</title></svg>"))
        "an svg that is no image says nothing, whatever it holds")
    (is (= "Dawn < day" (ut/accessible-name (one #(list (ui/svg % :scenes/sunrise {:label "Dawn <"}) " day"))))
        "a drawing in its own colours, named, says its alt, its entities read once")
    (is (= "day" (ut/accessible-name (one #(list (ui/svg % :scenes/sunrise) " day")))) "a decorative one, its alt empty, says nothing")))

(deftest alerts-reads-a-heading-only-when-the-kit-drew-one-and-a-way-out-only-when-it-is-the-alerts
  ;; Both found by a Phase-3 panel: a body that opens with a paragraph of its own is no
  ;; heading, and a link after an alert with no way out is the page's, not the alert's.
  (is (= [{:kind :ok :role "status" :heading nil :text "First para rest" :dismiss nil}]
         (ut/alerts (page-of (fn [q] (ui/alert q :ok [:p "First para"] "rest")))))
      "a body's own first paragraph is its text")
  (is (= [{:kind :ok :role "status" :heading nil :text "Saved" :dismiss nil}]
         (ut/alerts (page-of (fn [q] (list (ui/alert q :ok "Saved") [:a {:href "/x"} "y"])))))
      "a link after the alert, the page's own, is no way out"))

(deftest navbar-reads-the-bar-the-kit-drew-as-a-reader-meets-it
  (let [full (page-of (fn [q] (list [:main "x"]
                                    (ui/navbar q {:id "n" :brand ["/" "Sh<op"] :label "Main <\"x" :current "/cart"
                                                  :items [["/" "Home"] ["/cart" "Ca<rt" {:id "cart"}] ["/s" "Sec" {:aria-current "true"}]
                                                          ["/l" "Loc" {:aria-current "location"}] [nil [:a {:href "/raw"} "Raw <a>"]]
                                                          [nil [:a {:href "/r2" :aria-current "location"} "R2"]] [nil (list [:a {:href "/p"} "P"] " " [:a {:href "/q"} "Q"])]
                                                          [nil (ui/dropdown {:id "more" :label "More" :items [["/m1" "M1"]]})]]
                                                  :end [:span "me " [:a {:href "/out"} "Out"] [:ul [:li "Ada"]]]}))))]
    (is (str/includes? full "ui-navbar__panel") "witness: the page holds the kit's bar with its panel")
    (is (= {:brand {:href "/" :text "Sh<op"} :label "Main <\"x"
            :items [{:href "/" :text "Home" :current nil} {:href "/cart" :text "Ca<rt" :current "page"}
                    {:href "/s" :text "Sec" :current "true"} {:href "/l" :text "Loc" :current "location"}
                    {:href "/raw" :text "Raw <a>" :current nil} {:href "/r2" :text "R2" :current "location"}
                    {:href nil :text "P Q" :current nil} {:href nil :text "More M1" :current nil}]
            :end "me Out Ada"}
           (ut/navbar full))
        "the brand, the nav's name, every item in order with its mark — a host's link and a dropdown included — and the end's text, the toggle's word in none of them"))
  (is (= {:brand {:href "/" :text "Shop"} :label nil :items [] :end "Sign in"}
         (ut/navbar (page-of (fn [q] (ui/navbar q {:brand ["/" "Shop"] :end [:a {:href "/login"} "Sign in"]})))))
      "a bar with no items: no nav, its end read")
  (is (= {:brand {:href "/" :text "B"} :label "M" :items [{:href "/a" :text "A" :current "page"}] :end nil}
         (ut/navbar (page-of (fn [q] (ui/navbar q {:id "n" :brand ["/" "B"] :label "M" :current "/a" :items [["/a" "A"]]
                                                   :attrs (into {:id "bar" :aria-label "Site bar"} (for [i (range 12)] [(keyword (str "data-k" i)) "v"]))})))))
      "a bar whose attributes put its class anywhere in its tag is read all the same")
  (is (= {:brand {:href "/" :text "Shop"} :label nil :items [] :end "A"}
         (ut/navbar (page-of (fn [q] (ui/navbar q {:brand ["/" "Shop"] :end [:nav {:aria-label "Help"} [:ul [:li [:a {:href "/h"} "A"]]]]})))))
      "a nav and a list in the end are the end's, not the bar's items")
  (is (= {:brand nil :label "M" :items [{:href "/a" :text "A" :current nil}] :end nil}
         (ut/navbar (page-of (fn [q] (ui/navbar q {:id "n" :label "M" :items [["/a" "A"]]})))))
      "no brand, no end: both nil")
  (is (nil? (ut/navbar (page-of (fn [q] (list [:main "x"] (ui/sidenav q {:label "Site" :items [["/a" "A"]]}))))))
      "a page with no bar, a sidenav's links notwithstanding, has none")
  (is (= "uikit-base: a page holds two navbars, so a test cannot tell which it reads"
         (ex-message (try (ut/navbar (page-of (fn [q] (list (ui/navbar q {:brand ["/" "A"]}) (ui/navbar q {:brand ["/" "B"]})))))
                          (catch ExceptionInfo e e))))
      "two bars are refused, never one read for the other"))

(deftest svgs-reads-the-svgs-a-page-draws-from-web-bases-sprites
  (let [drawn (fn [q] (list (ui/close-button q) (ui/icon q :icons.lucide/info {:label "Note"}) (ui/icon q :icons.lucide/info)
                            (ui/svg q :scenes/sunrise)))
        plain (page-of drawn)
        cut   (str (render/html (drawn (served/served {:wb/files {"/wb/svg/icons.lucide.svg" "/wb/svg/icons.lucide.1a2b3c4d.svg"
                                                                  "/wb/svg/scenes.svg" "/wb/svg/scenes.0f9e8d7c.svg"}}))))]
    (is (= [true true] [(str/includes? cut "/wb/svg/icons.lucide.1a2b3c4d.svg#x") (str/includes? cut "/wb/svg/scenes.0f9e8d7c.svg#sunrise")])
        "witness: the second page refers to each sprite under its fingerprint")
    (is (= #{:icons.lucide/x :icons.lucide/info :scenes/sunrise} (ut/svgs plain))
        "the SVGs the kit drew on a page that serves the sprites as they are, each as the keyword that names it")
    (is (= #{:icons.lucide/x :icons.lucide/info :scenes/sunrise} (ut/svgs cut))
        "and on one that serves them under their fingerprints, as a release does")
    (is (= #{} (ut/svgs (str "<svg><use href=\"/img/other.svg#y\"></use></svg><a href=\"/wb/svg/icons.lucide.svg#z\">z</a>"
                             "<svg><use href=\"/wb/svg/icons.lucide.svg\"></use></svg><svg><use href=\"/ui/icons.svg#q\"></use></svg>"
                             "<img src=\"/img/other.svg#y\" /><script src=\"/wb/svg/scenes.svg#q\"></script><img src=\"/wb/svg/scenes.svg\" />"
                             "<img data-src=\"/wb/svg/scenes.svg#lazy\" src=\"/img/p.png\" /><svg><use data-href=\"/wb/svg/icons.lucide.svg#d\"></use></svg>")))
        "another sprite's symbol, a link into a sprite, a use of one with no symbol name, the kit's old sprite, another file's image, a script's source, an image of a stack with no name, and a data- attribute that only ends in src or href: none")
    (is (= #{:icons.my-brand/dot :my-art/sun} (ut/svgs "<svg><use class=\"x\" href=\"/wb/svg/icons.my-brand.svg#dot\"></use></svg><img alt=\"\" src=\"/wb/svg/my-art.0f9e8d7c.svg#sun\" />"))
        "a group of a hyphenated name, plain and under a fingerprint, its href or src after another attribute")
    (is (= #{} (ut/svgs (page-of (fn [q] (ui/button {} "Go"))))) "a page that draws none reads none")))
