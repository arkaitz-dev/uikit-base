(ns dev.arkaitz.uikit-base.testing
  "For a host's tests: the kit's actions on a rendered page, as data. A test of a button
  the kit drew holds the name a screen reader hears — the label and, when the call gave
  one, the subject — never the visible label alone, which stays the same when the subject
  is lost. A `confirm` is read in two places: its opening step, a `<summary>`, and the
  form its second step posts; `actions` answers both in one map. It reads the markup the
  kit writes, and needs nothing but Clojure.

  `alerts` reads a page's notices and alerts the same way: what each tells the reader, and
  where its way out goes.

  `navbar` reads the page's bar: its brand, its nav's name, each item and its mark, and what
  its end says.

  `unaudited-pairs` reads a page for colour utilities combined on one element into a pair
  basaku never audited: a text utility on a `ui-text-bg-*` fill, a fill on a background
  utility, two fills. A text utility on a background utility is always an audited pair,
  which the kit's own tests prove in every palette.

  `svgs` reads which SVGs a page draws from web-base, icons and drawings in their own
  colours alike, for a test that holds them to the set a release's cut keeps."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]))

(defn- unescape [s]
  (-> s (str/replace "&lt;" "<") (str/replace "&gt;" ">") (str/replace "&quot;" "\"")
      (str/replace "&#39;" "'") (str/replace "&apos;" "'") (str/replace "&amp;" "&")))

(defn- named-images
  "`html` with each `<svg>` and `<img>` read as a reader reads it: an svg image
  (`role=\"img\"`) as its `aria-label`, an `<img>` as its `alt`, any other svg as nothing.
  The name stays escaped, so the tags dropped after it cannot take a `<` it spells for one."
  [html]
  (-> html
      (str/replace #"(?s)<svg(\s[^>]*)?>.*?</svg>"
                   (fn [[_ as]]
                     (let [as (or as "")]
                       (str " " (when (re-find #"\srole=\"img\"" as) (second (re-find #"\saria-label=\"([^\"]*)\"" as))) " "))))
      (str/replace #"<img(\s[^>]*)?>"
                   (fn [[_ as]] (str " " (second (re-find #"\salt=\"([^\"]*)\"" (or as ""))) " ")))))

(defn accessible-name
  "The text of an HTML fragment as a screen reader reads it: tags dropped, a named image read
  as its name, whitespace collapsed, entities read."
  [html]
  (str/trim (str/replace (unescape (str/replace (named-images (str html)) #"<[^>]*>" " ")) #"\s+" " ")))

(defn- visible-label
  "What the eye reads: the fragment without the kit's screen-reader text."
  [html]
  (accessible-name (str/replace (str html) #"<span class=\"ui-sr-only\">.*?</span>" "")))

(defn- attrs [tag]
  (into {} (map (fn [[_ k v]] [k (unescape v)])) (re-seq #"([a-zA-Z][\w:-]*)=\"([^\"]*)\"" tag)))

(defn- classes [as] (set (str/split (get as "class" "") #"\s+")))

(defn- form-of
  "One `<form>`'s open tag and body, as an action."
  [open body]
  (let [as     (attrs open)
        button (second (re-find #"(?s)<button[^>]*>(.*?)</button>" body))]
    {:path   (get as "action")
     :hidden (into {} (for [input (re-seq #"<input[^>]*>" body)
                            :let [ia (attrs input)]
                            :when (= "hidden" (get ia "type"))
                            :when (not= "__anti-forgery-token" (get ia "name"))]
                        [(get ia "name") (get ia "value")]))
     :label  (some-> button visible-label)
     :name   (some-> button accessible-name)}))

(defn svgs
  "The SVGs `html` draws from web-base's sprites, as the keywords that name them —
  `:icons.lucide/x`, `:flags/es`: each `<use>` whose `href`, and each `<img>` whose `src`, is
  `/wb/svg/<group>.svg#name`, under the fingerprint a release serves it at or not: the two are
  told apart because web-base (since 0.35.0) serves no group whose name ends in what reads as
  a fingerprint. A test of a host holds them to the `:svg` `:kept` of the release's cut, since
  one it left out paints nothing."
  [html]
  (set (for [[_ group n] (re-seq #"<(?:use\s(?:[^>]*\s)?href|img\s(?:[^>]*\s)?src)=\"[^\"#]*/wb/svg/([a-z0-9][a-z0-9.-]*?)(?:\.[0-9a-f]{8})?\.svg#([^\"]+)\"" (str html))]
         (keyword group n))))

(defn actions
  "Every `action` and `confirm` the kit drew on `html`, in page order, each
  `{:path :hidden {name value} :label :name :first}`: where it posts, its hidden fields but
  the CSRF one, its button's visible label and the name a screen reader hears, and — for a
  confirm — its opening step's `{:label :name}`, nil for an action. A form the kit's
  `action` did not draw is not one."
  [html]
  (let [html (str html)]
    (for [[whole details-open inner form-open form-body]
          ;; Only a confirm's details is read whole: any other details is looked into, so an
          ;; action inside it is still found.
          (re-seq #"(?s)<details([^>]*\bclass=\"(?:[^\"]*\s)?ui-confirm(?:\s[^\"]*)?\"[^>]*)>(.*?)</details>|<form([^>]*)>(.*?)</form>" html)
          :let [confirm? (some? details-open)]
          :when (or confirm? (contains? (classes (attrs form-open)) "ui-action"))]
      (if confirm?
        (let [summary (second (re-find #"(?s)<summary[^>]*>(.*?)</summary>" inner))
              [_ fo fb] (or (re-find #"(?s)<form([^>]*)>(.*?)</form>" inner)
                            (throw (ex-info "uikit-base: a confirm on the page has no form: it is not the kit's" {:html whole})))]
          (assoc (form-of fo fb) :first {:label (visible-label summary) :name (accessible-name summary)}))
        (assoc (form-of form-open form-body) :first nil)))))

(defn- inner-end
  "Where the element of `tag` whose open tag ends at `from` closes, as the index of its close
  tag, counting the ones of the same tag nested in it."
  [html tag from]
  (let [m (re-matcher (re-pattern (str "(?i)<(/?)" tag "(?=[\\s>/])[^>]*>")) html)]
    (.region m from (count html))
    (loop [depth 1]
      (if-not (.find m)
        (throw (ex-info "uikit-base: an element the kit draws is never closed on the page: it is not the kit's" {:tag tag}))
        (let [depth (if (= "/" (.group m 1)) (dec depth) (inc depth))]
          (if (zero? depth) (.start m) (recur depth)))))))

(defn- spoken
  "What a screen reader says of a fragment: its accessible name, without what it hides."
  [html]
  (accessible-name (str/replace html #"(?s)<([a-zA-Z][\w-]*)[^>]*\saria-hidden=\"true\"[^>]*>.*?</\1>" "")))

(defn- without-kind-icon
  "`inner` without the kind's icon the kit draws first, which says nothing to a reader."
  [inner]
  (str/replace-first inner #"(?s)^<svg(\s[^>]*)?\sclass=\"ui-icon(\s[^\"]*)?\"[^>]*>.*?</svg>" ""))

(defn- alert-of
  "One `ui-notice` element, its open tag read into `tag` and `as`, its content `inner`."
  [tag as inner]
  (let [inner  (without-kind-icon inner)
        cls    (classes as)
        kind   (some #(when (cls (str "ui-notice--" (name %))) %) [:ok :info :warning :error])
        alert? (contains? cls "ui-alert")
        not-kits! #(throw (ex-info "uikit-base: a ui-notice on the page is neither the kit's notice nor its alert" {:tag tag :class (get as "class")}))]
    (when-not (and kind (if alert? (= "div" tag) (= "p" tag))) (not-kits!))
    (if-not alert?
      {:kind kind :role (get as "role") :heading nil :text (accessible-name inner) :dismiss nil}
      (let [[open body-attrs] (or (re-find #"^<div(\s[^>]*)?>" inner) (not-kits!))
            _        (when-not (contains? (classes (attrs (or body-attrs ""))) "ui-alert__body") (not-kits!))
            body-end (inner-end inner "div" (count open))
            body     (subs inner (count open) body-end)
            [whole heading-attrs heading] (re-find #"(?s)^<p(\s[^>]*)?>(.*?)</p>" body)
            heading? (contains? (classes (attrs (or heading-attrs ""))) "ui-alert__heading")
            [_ link-attrs link-body] (re-find #"(?s)<a(\s[^>]*)>(.*?)</a>" (subs inner body-end))
            link-as  (attrs (or link-attrs ""))]
        {:kind    kind
         :role    (get as "role")
         :heading (when heading? (accessible-name heading))
         :text    (accessible-name (if heading? (subs body (count whole)) body))
         :dismiss (when (contains? (classes link-as) "ui-alert__dismiss")
                    {:href (get link-as "href") :name (spoken link-body)})}))))

(defn alerts
  "Every `notice` and `alert` the kit drew on `html`, in page order, each `{:kind :role
  :heading :text :dismiss}`: its kind (`:ok`, `:info`, `:warning`, `:error`), its role, an
  alert's heading or nil, the text of its body as a reader reads it — tags dropped,
  whitespace collapsed, without the heading and without the way out — and its way out,
  `{:href :name}` (the path it goes back to and the name a screen reader hears), or nil.
  An element is one by the kit's class, never by its role: a `role=alert` the kit did not
  draw is not one, and a `ui-notice` drawn in another shape is refused.

  A host's test pins this answer — what the reader is told, and where dismissing it goes —
  rather than the markup, which is the kit's to change."
  [html]
  (let [html (str html)
        m    (re-matcher #"<(p|div)(\s[^>]*)?>" html)]
    (loop [found []]
      (if-not (.find m)
        found
        (let [tag (.group m 1)
              as  (attrs (or (.group m 2) ""))]
          (recur (if (contains? (classes as) "ui-notice")
                   (conj found (alert-of tag as (subs html (.end m) (inner-end html tag (.end m)))))
                   found)))))))

(defn- element-at
  "The element of `tag` whose open tag `m` just found: its attributes and its content."
  [html tag ^java.util.regex.Matcher m]
  [(attrs (or (.group m 1) "")) (subs html (.end m) (inner-end html tag (.end m)))])

(defn- navbar-item
  "One item of a bar, from its `<li>`'s content: a link — the kit's, or a host's own `<a>` —
  read as `{:href :text :current}`, anything else as its text with no href."
  [inner]
  (if-let [[_ a-attrs body] (and (= 1 (count (re-seq #"<a[\s>]" inner))) (re-find #"(?s)^<a(\s[^>]*)?>(.*)</a>$" inner))]
    (let [as (attrs (or a-attrs ""))]
      {:href (get as "href") :text (spoken body) :current (get as "aria-current")})
    {:href nil :text (spoken inner) :current nil}))

(defn navbar
  "The bar the kit's `navbar` drew on `html`, as a reader meets it, or nil when the page has
  none: `{:brand {:href :text} :label :items [{:href :text :current}] :end}` — the brand's
  link (nil without one), the nav's name (nil, and no items, for a bar with no items), each
  item in order with its link's href, its text as a screen reader hears it and its
  `aria-current` (`\"page\"`, `\"true\"`, `\"location\"` or nil; an item that is no link has no
  href), and the end's text (nil without one). Two bars on one page are refused, since a
  test of one would read the other.

  A host's test pins this answer — which links the bar offers and which one is marked —
  rather than the markup, which is the kit's to change."
  [html]
  (let [html  (str html)
        bars  (re-seq #"<div(?:\s[^>]*)?\sclass=\"ui-navbar[ \"]" html)]
    (when (< 1 (count bars))
      (throw (ex-info "uikit-base: a page holds two navbars, so a test cannot tell which it reads" {})))
    (when (seq bars)
      (let [m (re-matcher #"<div(\s[^>]*\bclass=\"ui-navbar[ \"][^>]*)>" html)
            _ (.find m)
            [_ bar] (element-at html "div" m)
            [_ b-attrs b-body] (re-find #"(?s)^<a(\s[^>]*\bclass=\"ui-navbar__brand\"[^>]*)>(.*?)</a>" bar)
            pm (re-matcher #"<div(\s[^>]*\bclass=\"ui-navbar__panel\"[^>]*)>" bar)
            panel (when (.find pm) (second (element-at bar "div" pm)))
            nm (re-matcher #"<nav(\s[^>]*)?>" (or panel ""))
            [n-attrs nav] (when (and panel (.find nm)) (element-at panel "nav" nm))
            ul (re-matcher #"<li(\s[^>]*)?>" (or nav ""))
            items (loop [found [] from 0]
                    (.region ul from (count nav))
                    (if (and nav (.find ul))
                      (let [end (inner-end nav "li" (.end ul))]
                        (recur (conj found (navbar-item (subs nav (.end ul) end))) end))
                      found))
            em (re-matcher #"<div(\s[^>]*\bclass=\"ui-navbar__end\"[^>]*)>" bar)
            end (when (.find em) (second (element-at bar "div" em)))]
        {:brand (when b-attrs {:href (get (attrs b-attrs) "href") :text (spoken b-body)})
         :label (get n-attrs "aria-label")
         :items items
         :end   (some-> end spoken)}))))

(def ^:private utility-colours
  "Each colour utility of the kit's file, by class, as the tokens it sets: `{\"color\"
  :link}`, `{\"background-color\" :surface}`, or both for a fill. Read from the file
  the kit ships, so the two never disagree."
  (delay
    (let [css (slurp (io/resource "dev/arkaitz/uikit_base/public/ui-utilities.css"))]
      (into {} (for [[_ c body] (re-seq #"(?m)^\.(ui-(?:text|link|bg)-[\w-]+)\{([^}]*)\}$" css)
                     :let [d (into {} (for [[_ k t] (re-seq #"(?<![\w-])(color|background-color):var\(--ui-([a-z-]+)\)" body)] [k (keyword t)]))]
                     :when (seq d)]
                 [c d])))))

(defn unaudited-pairs
  "Every element of `html` whose own class list combines the kit's colour utilities into a
  pair basaku does not audit, in page order, each `{:tag :class :pairs}`: its tag, its class
  attribute, and each `[background ink]` its utilities could paint together that is not one
  of them — every ink against every background its classes set, so a pair is reported even
  where the cascade happens to hide it. A text utility (`ui-text-*`, `ui-link-*`) on a
  background utility (`ui-bg-*`) is audited, and a fill (`ui-text-bg-*`) with its own ink;
  nothing else combined is. An element with one colour utility, or none, is never one."
  [html]
  (let [colours @utility-colours
        fills   (set (for [[_ d] colours :when (= 2 (count d))] [(d "background-color") (d "color")]))
        inks    (set (for [[_ d] colours :when (= ["color"] (keys d))] (d "color")))
        grounds (set (for [[_ d] colours :when (= ["background-color"] (keys d))] (d "background-color")))
        audited? (fn [[bg fg :as pair]] (or (fills pair) (and (grounds bg) (inks fg))))]
    (for [[_ tag attr-text] (re-seq #"<([a-zA-Z][\w-]*)(\s[^>]*)?>" (str html))
          :let [cls  (get (attrs (or attr-text "")) "class" "")
                own  (keep colours (str/split (str/trim cls) #"\s+"))
                bgs  (distinct (keep #(get % "background-color") own))
                fgs  (distinct (keep #(get % "color") own))
                bad  (vec (for [bg bgs fg fgs :when (not (audited? [bg fg]))] [bg fg]))]
          :when (seq bad)]
      {:tag tag :class cls :pairs bad})))
