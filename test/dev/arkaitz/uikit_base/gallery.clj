(ns dev.arkaitz.uikit-base.gallery
  "Every component of the kit on one page, served by a real web-base handler under the
  template's own CSP, for the eye and for a browser's checks: `clojure -M:gallery [port]`.
  Each fixture is a section whose id names it; `gallery_test` holds that every public
  component appears here, that the page breaks no rule of the CSP, and that every class it
  draws is one the kit's stylesheets define."
  (:require [dev.arkaitz.uikit-base :as ui]
            [dev.arkaitz.uikit-base.web :as web]
            [clojure.string :as str]
            [dev.arkaitz.web-base :as wb]
            [dev.arkaitz.web-base.htmx :as htmx]
            [dev.arkaitz.web-base.response :as response]
            [dev.arkaitz.web-base.server :as server]
            [dev.arkaitz.web-base.shell :as shell])
  (:import (java.net URI URISyntaxException)))

(def csp
  "The template's policy, verbatim: no inline style, scripts only under the nonce."
  "default-src 'self'; script-src 'nonce-{nonce}'; style-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'")

(def ^:private image
  "A picture that needs no file: the CSP allows `data:` images."
  "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='320' height='160'%3E%3Crect width='320' height='160' fill='%23888'/%3E%3C/svg%3E")

(def ^:private dict
  {:en {:gallery {:due "Due %1" :saved "Saved." :needed "Fill this in."}}
   :es {:gallery {:due "Vence el %1" :saved "Guardado." :needed "Rellena esto."}}})

(defn- fixtures [r]
  [["buttons"
    (into [:div.ui-cluster]
          (concat (for [v [:primary :secondary :success :danger :warning :info :link]] (ui/button {:variant v :type "button"} (name v)))
                  (for [v [:outline-primary :outline-danger]] (ui/button {:variant v :type "button"} (name v)))
                  [(ui/button {:size :sm :type "button"} "sm") (ui/button {:size :lg :type "button"} "lg")
                   (ui/link-button "/" {:variant :secondary :subject "the gallery"} "Home")
                   (ui/close-button r {:id "g-close-on"}) (ui/close-button r {:id "g-close-off" :disabled true})]))
    (ui/button {:block? true :type "button"} "block")
    (ui/button-group {:label "Alignment"} (ui/button {:type "button"} "Start") (ui/button {:type "button"} "Centre") (ui/button {:type "button"} "End"))
    (ui/button-group {:label "Lesson" :id "g-group-confirm"}
      (ui/link-button "/" {:variant :secondary} "Edit")
      (ui/confirm r "/do" {:label "Delete" :confirm-label "Yes, delete" :subject "the lesson"}))
    (ui/toggle-button r "/do" {:label "Bold" :pressed? true :hidden {:on "false"}})]
   ["forms"
    (ui/post-form r "/do"
      (ui/field r {:id "name" :label "Name" :hint "As it appears on your card." :required? true})
      (ui/field r {:id "bad" :label "Email" :error :gallery/saved :value "x"})
      (ui/field r {:id "ro" :label "Read-only" :value "Fixed" :attrs {:readonly true}})
      (ui/field r {:id "pt" :label "Plaintext" :value "ada@example.test" :plaintext? true})
      (ui/field r {:id "ptbad" :label "Refused plaintext" :value "x" :plaintext? true :error :gallery/saved})
      (ui/field r {:id "ptreq" :label "Required plaintext" :plaintext? true :required? true})
      (ui/field r {:id "ptsm" :label "Small plaintext" :value "small" :size :sm :plaintext? true})
      (ui/field r {:id "ptnotes" :label "Plaintext notes" :type "textarea" :value "Read as text." :plaintext? true})
      (ui/field r {:id "small" :label "Small" :size :sm})
      (ui/field r {:id "price" :label "Price in euros" :before "€" :after ".00"})
      (ui/field r {:id "float" :label "Floating" :floating? true :attrs {:placeholder "Floating"}})
      (ui/field r {:id "fsel" :label "Floating select" :type "select" :floating? true :options [["a" "Alpha"] ["b" "Beta"]] :value "b"})
      (ui/field r {:id "fseloff" :label "Disabled select" :type "select" :options [["a" "Alpha"]] :attrs {:disabled true}})
      (ui/field r {:id "fsellist" :label "Listed select" :type "select" :options [["a" "Alpha"] ["b" "Beta"]] :attrs {:size 3}})
      (ui/field r {:id "fselsm" :label "Small select" :type "select" :size :sm :options [["a" "Alpha"]]})
      (ui/field r {:id "large" :label "Large" :size :lg})
      (ui/field r {:id "fsellg" :label "Large select" :type "select" :size :lg :options [["a" "Alpha"]]})
      [:div {:dir "rtl"} (ui/field r {:id "fselrtl" :label "RTL select" :type "select" :options [["a" "Alpha"]]})]
      (ui/field r {:id "upload" :label "Attachment" :type "file"})
      (ui/field r {:id "uploadsm" :label "Small attachment" :type "file" :size :sm})
      (ui/field r {:id "uploadlg" :label "Large attachment" :type "file" :size :lg})
      (ui/field r {:id "uploadoff" :label "Disabled attachment" :type "file" :attrs {:disabled true}})
      [:div {:dir "rtl"} (ui/field r {:id "uploadrtl" :label "RTL attachment" :type "file"})]
      (ui/field r {:id "tint" :label "Tint" :type "color" :value "#2f6f4f"})
      (ui/field r {:id "tintsm" :label "Small tint" :type "color" :size :sm :value "#2f6f4f"})
      (ui/field r {:id "tintlg" :label "Large tint" :type "color" :size :lg :value "#2f6f4f"})
      (ui/field r {:id "tintoff" :label "Disabled tint" :type "color" :value "#2f6f4f" :attrs {:disabled true}})
      (ui/field r {:id "upgroup" :label "Grouped attachment" :type "file" :before "Doc"})
      (ui/field r {:id "upgroupsm" :label "Small grouped attachment" :type "file" :size :sm :before "Doc"})
      (ui/field r {:id "upgrouplg" :label "Large grouped attachment" :type "file" :size :lg :before "Doc"})
      (ui/field r {:id "tintgroup" :label "Grouped tint" :type "color" :value "#2f6f4f" :before "Tint"})
      (ui/input-group {:size :sm :before "Doc"} [:input.ui-input {:type "file" :id "uprawsm" :name "uprawsm" :aria-label "Small raw attachment"}])
      (ui/input-group {:size :lg :before "Doc"} [:input.ui-input {:type "file" :id "uprawlg" :name "uprawlg" :aria-label "Large raw attachment"}])
      (ui/field r {:id "notes" :label "Notes" :type "textarea"})
      (ui/field r {:id "kind" :label "Kind" :type "select" :options [["a" "A"] ["b" "B"]] :value "b"})
      (ui/field r {:id "tags" :label "Tags" :type "select" :multiple? true :options [["a" "Urgent"] ["b" "Billing"] ["c" "Bug"]] :value ["a" "c"]})
      (ui/field r {:id "agree" :label "I agree" :type "checkbox" :value true})
      (ui/field r {:id "wifi" :label "Wi-Fi" :type "switch" :value true})
      (ui/field r {:id "agreeoff" :label "Not agreed" :type "checkbox"})
      (ui/field r {:id "agreebad" :label "Terms refused" :type "checkbox" :error :gallery/saved})
      (ui/field r {:id "agreebadon" :label "Terms refused, ticked" :type "checkbox" :value true :error :gallery/saved})
      (ui/field r {:id "wifibad" :label "Wi-Fi refused" :type "switch" :value true :error :gallery/saved})
      (ui/field r {:id "agreereq" :label "Required agreement" :type "checkbox" :required? true})
      (ui/field r {:id "agreeoffd" :label "Disabled agreement" :type "checkbox" :value true :attrs {:disabled true}})
      [:div {:dir "rtl"} (ui/field r {:id "agreertl" :label "RTL agreement" :type "checkbox" :value true})]
      (ui/field r {:id "vol" :label "Volume" :type "range" :attrs {:min 0 :max 10 :value 4}})
      (ui/field r {:id "size" :label "Size" :type "radio" :options [["s" "S"] ["m" "M"]] :value "m"})
      (ui/field r {:id "plan" :label "Plan" :type "radio" :inline? true :hint "Billed monthly." :error :gallery/saved
                   :options [["a" "Basic"] ["b" "Professional"] ["c" "Team plus"]]})
      (ui/field r {:id "find" :label "Find" :inline? true})
      (ui/input-group {:after (ui/button {:type "button"} "Go")} [:input.ui-input {:aria-label "Search" :name "q"}])
      (ui/input-group {:before "Name" :after ["@" (ui/button {:type "button"} "Add")] :attrs {:id "g-two"}}
                      [:input.ui-input {:aria-label "First name" :name "first"}] [:input.ui-input {:aria-label "Last name" :name "last"}])
      (ui/field r {:id "gsm" :label "Small price" :size :sm :before ["€" "0.00"] :after (ui/button {:type "button"} "Set")})
      (ui/input-group {:size :sm :before "@" :attrs {:id "g-sm"}} [:input.ui-input {:aria-label "Small handle" :name "smhandle"}])
      (ui/field r {:id "gselsm" :label "Small kind" :type "select" :size :sm :before "Kind" :options [["a" "Alpha"]]})
      [:div {:dir "rtl"} (ui/input-group {:before "@" :after (ui/button {:type "button"} "Add") :attrs {:id "g-rtl"}}
                                         [:input.ui-input {:aria-label "RTL handle" :name "rtlhandle"}])]
      (ui/input-group {:size :lg :before "€" :after (ui/button {:type "button"} "Set") :attrs {:id "g-lg"}}
                      [:input.ui-input {:aria-label "Large price" :name "lgprice"}])
      (ui/button {:variant :primary} "Save"))
    ;; Its own form: a blocked send judges every control in it, and the first form's own
    ;; required fields would be judged with these.
    (ui/post-form r "/do" {:id "g-im"}
      (ui/field r {:id "im-text" :label "Code" :required? true :invalid-message :gallery/needed})
      (ui/field r {:id "im-notes" :label "Needed notes" :type "textarea" :required? true :invalid-message :gallery/needed})
      (ui/field r {:id "im-kind" :label "Needed kind" :type "select" :required? true :options [["" "Choose"] ["a" "Alpha"]] :invalid-message :gallery/needed})
      (ui/field r {:id "im-agree" :label "Needed agreement" :type "checkbox" :required? true :invalid-message :gallery/needed})
      (ui/field r {:id "im-wifi" :label "Needed switch" :type "switch" :required? true :invalid-message :gallery/needed})
      (ui/field r {:id "im-plan" :label "Needed plan" :type "radio" :inline? true :required? true :options [["a" "Basic"] ["b" "Team"]] :invalid-message :gallery/needed})
      (ui/field r {:id "im-price" :label "Needed amount" :before "€" :required? true :invalid-message :gallery/needed})
      (ui/field r {:id "im-bad" :label "Refused code" :required? true :error :gallery/saved :invalid-message :gallery/needed})
      (ui/field r {:id "im-ok" :label "Given code" :required? true :value "x" :invalid-message :gallery/needed})
      (ui/field r {:id "im-mail" :label "Optional address" :type "email" :invalid-message :gallery/needed})
      (ui/button {:variant :primary :id "im-send"} "Send"))]
   ["feedback"
    (ui/notice r :ok "Saved.") (ui/notice r :error "Refused.")
    (ui/alert r :warning {:heading "Heads up" :dismiss-href "/"} "Something to read.")
    (ui/alert r :ok {:dismiss-param "outcome"} "Dismissed back to this page, its other parameters kept.")
    [:p (ui/badge :neutral "draft") " " (ui/badge :primary "new") " " (ui/badge :success "paid") " " (ui/badge :info {:label "unread"} 3)]
    [:p.ui-position-relative "Inbox" (ui/badge :danger {:corner? true :label "new"} 9)]
    (ui/progress {:value 0.4 :label "Upload"}) (ui/progress {:label "Working" :striped? true :animated? true})
    (ui/progress {:label "Waiting" :striped? true :attrs {:id "g-progress-striped-busy"}})
    (ui/progress r {:value 0.4 :label "Upload" :show-label? true :attrs {:id "g-progress-shown"}})
    (ui/progress r {:label "Working" :show-label? true :attrs {:id "g-progress-shown-busy"}})
    (ui/meter {:value 7 :max 10 :low 3 :high 8 :optimum 10 :label "Places taken"})
    (ui/spinner r) (ui/placeholder r {:lines 2 :id "g-ph"})
    [:p (ui/spinner r {:size :sm :id "g-spin-sm"}) " " (ui/spinner r {:size :lg :id "g-spin-lg"}) " "
     (ui/spinner r {:grow? true :id "g-grow"}) " " (ui/spinner r {:grow? true :size :lg :id "g-grow-lg"})]
    (ui/placeholder r {:widths [100 50 100] :id "g-ph-w"})
    (ui/placeholder r {:size :xs :id "g-ph-xs"}) (ui/placeholder r {:size :sm :id "g-ph-sm"}) (ui/placeholder r {:size :lg :id "g-ph-lg"})]
   ["lists"
    (ui/list-group {:items [["/" "Home"] ["/l" "List" {:id "g-row-list" :data-row "list"}] [nil "Plain"]] :current "/"})
    (ui/rows (ui/row "A row") (ui/row "Another"))
    (ui/empty "Nothing here yet.")
    (ui/pairs [["Status" "Open"] ["Owner" "Ada"]])
    (ui/thread (ui/message {:meta "Ada, today"} "Hello.") (ui/message {:meta "Bob, today"} "Hi."))
    (ui/secret r {:id "tok" :label "Token" :value "abc123"})]
   ["tables"
    (ui/table {:caption "Orders" :head ["Id" (ui/cell {:class "ui-num"} "Total")] :rows [["1" (ui/cell {:class "ui-num"} "12.00")] ["2" (ui/cell {:class "ui-num"} "7.50")]]
               :striped? true :hover? true :scroll-label "Orders"})]
   ["navigation"
    (ui/page-head {:title "A page" :subtitle "Its subtitle" :actions [(ui/link-button "/" {} "Back")]})
    (ui/crumbs r {:items [["/" "Home"] [nil "Gallery"]]})
    (ui/tabs-nav r {:label "Views" :items [["/" "All"] ["/open" "Open"]] :current "/"})
    (ui/tabs-nav r {:label "Pills" :style :pills :fill? true :items [["/" "All"] ["/open" "Open"]] :current "/"})
    [:div.ui-cluster
     (ui/tabs-nav r {:label "Vertical views" :vertical? true :items [["/" "All"] ["/open" "Open"] ["/closed" "Closed"]] :current "/open"})
     (ui/tabs-nav r {:label "Vertical pills" :style :pills :vertical? true :items [["/" "All"] ["/open" "Open"] ["/closed" "Closed"]] :current "/open"})]
    (ui/pager r {:previous "/?p=1" :next "/?p=3" :pages [["/?p=1" 1] ["/?p=2" 2] ["/?p=3" 3]] :current 2})
    (ui/dialog-button {:dialog "g-side" :class "ui-d-md-none"} "Sections")
    (ui/offcanvas r {:id "g-side" :title "Sections" :responsive :md} (ui/list-group {:items [["/" "Home"] ["/open" "Open items"]]}))]
   ["cards"
    (ui/card-group
      (ui/card {:title "With image" :image {:src image :alt "A grey rectangle"} :footer "Footer"} "Body.")
      (ui/card {:title "With nav" :nav (ui/tabs-nav r {:label "Card views" :items [["/" "One"] ["/two" "Two"]] :current "/"})} "Body."))
    (ui/figure {:image {:src image :alt "A grey rectangle"} :caption "A figure."})
    (ui/collapse {:summary "More"} "Hidden until opened.")
    (ui/accordion {:name "faq" :open 0 :items [["First" "One."] ["Second" "Two."]]})
    (ui/scroller {:label "Cards"} "One" "Two" "Three")]
   ["overlays"
    [:div.ui-cluster
     (ui/dialog-button {:dialog "g-dialog" :variant :primary} "Open a dialog")
     (ui/dialog-button {:dialog "g-static"} "Open a static dialog")
     (ui/dialog-button {:dialog "g-start" :id "g-start-open"} "Open a sheet at the start")
     (ui/dialog-button {:dialog "g-end"} "Open a sheet at the end")
     (ui/dropdown {:id "g-menu" :label "Actions" :items [["/" "Home"] ["/open" "Open items"] [nil (ui/action r "/do" {:label "Archive" :subject "the gallery"})]]})
     (ui/popover {:id "g-pop" :label "What is this?" :title "The gallery"} [:p "Every component of the kit on one page."])
     (ui/tooltip {:id "g-tip" :text "Saves the draft, not the page"} (ui/button {:type "button"} "Save draft"))]
    [:div.ui-cluster
     (ui/dialog-button {:dialog "g-top"} "Open a sheet at the top")
     (ui/dialog-button {:dialog "g-bottom"} "Open a sheet at the bottom")
     (ui/dropdown {:id "g-up" :label "Up, at the end" :direction :up :align :end :current "/"
                   :items [[:header "Go to"] ["/" "Home"] ["/open" "Open items"] :divider ["/closed" "Closed items" {:disabled? true}]]})
     (ui/dropdown {:id "g-up-start" :label "Up" :direction :up :items [["/" "Home"] ["/open" "Open items"]]})
     (ui/dropdown {:id "g-down-end" :label "Down, at the end" :align :end :items [["/" "Home"] ["/open" "Open items"]]})
     (ui/dropdown {:id "g-beside-start" :label "Beside, at the start" :direction :start :items [["/" "Home"] ["/open" "Open items"]]})
     (ui/dropdown {:id "g-beside-end" :label "Beside, at the end" :direction :end :items [["/" "Home"] ["/open" "Open items"]]})]
    (ui/offcanvas r {:id "g-top" :title "Notices" :side :top} [:p "A notice across the top."])
    (ui/offcanvas r {:id "g-bottom" :title "Cookies" :side :bottom} [:p "A sheet along the bottom."])
    (ui/offcanvas r {:id "g-start" :title "Navigation"} (ui/list-group {:items [["/" "Home"] ["/open" "Open items"]]}))
    (ui/offcanvas r {:id "g-end" :title "Filters" :side :end} [:p "Filters would go here."])
    (ui/dialog r {:id "g-dialog" :title "Rename" :footer (ui/button {:type "button" :commandfor "g-dialog" :command "close"} "Cancel")}
      (ui/post-form r "/do" {:class "ui-form"} (ui/field r {:id "g-name" :label "Name"}) (ui/button {:variant :primary} "Save")))
    (ui/dialog r {:id "g-static" :title "Answer first" :static? true :scrollable? true :size :sm}
      (for [i (range 1 13)] [:p "Paragraph " i "."]))
    (ui/dialog-button {:dialog "g-xl" :id "g-xl-open"} "Open an extra large dialog")
    (ui/dialog r {:id "g-xl" :title "Wide" :size :xl} [:p "As wide as a wide screen allows."])
    (for [bp [:sm :md :lg]]
      (list (ui/dialog-button {:dialog (str "g-fs-" (name bp)) :id (str "g-fs-" (name bp) "-open")} (str "Full screen below " (name bp)))
            (ui/dialog r {:id (str "g-fs-" (name bp)) :title (str "Below " (name bp)) :fullscreen bp :align :top} [:p "A step of a form."])))
    (ui/dialog-button {:dialog "g-first" :id "g-first-open"} "Open the first step")
    (ui/dialog r {:id "g-first" :title "First step" :footer (ui/dialog-button {:dialog "g-second" :replace? true :id "g-next"} "Next")}
      [:p "The first of two."])
    (ui/dialog r {:id "g-second" :title "Second step"} [:p "The second of two."])
    (ui/dialog-button {:dialog "g-host" :id "g-host-open"} "Open the steps from another dialog")
    (ui/dialog r {:id "g-host" :title "Steps from here"} (ui/dialog-button {:dialog "g-first" :id "g-host-first"} "Open the first step"))
    (ui/dialog-button {:dialog "g-top-tall" :id "g-top-tall-open"} "Open a long dialog at the top")
    (ui/dialog r {:id "g-top-tall" :title "Long" :align :top :scrollable? true :footer (ui/button {:type "button" :commandfor "g-top-tall" :command "close"} "Done")}
      (for [i (range 1 41)] [:p "Paragraph " i "."]))]
   ["motion"
    (ui/carousel r {:label "Featured" :interval-ms 5000 :indicators? true :slides [(ui/card {:title "One"} "The first slide.") (ui/card {:title "Two"} "The second slide.")
                                                                 (ui/card {:title "Three"} "The third slide.")]})
    (ui/carousel r {:label "Still" :slides ["A slide that waits." "Another."]})
    (ui/carousel r {:label "Dotted" :indicators? true :attrs {:id "g-carousel-dots"} :slides ["The first of three." "The second." "The third."]})
    (ui/carousel r {:label "Faded" :fade? true :indicators? true :attrs {:id "g-carousel-fade"}
                    :slides [(ui/card {:title "One"} "The first, short.") (ui/card {:title "Two"} [:p "The second, taller:"] [:p "a second line."]) (ui/card {:title "Three"} "The third.")]})
    (ui/toasts (ui/toast r {:kind :ok :heading "Saved" :timeout-ms 8000} "Your draft was saved; it is in Drafts too.")
               (ui/toast r {:kind :error} "This one stays until it is closed."))]
   ["text"
    [:p (ui/sentence r :gallery/due (ui/time 1763200000000 "15 Nov"))]
    [:p#g-icons (ui/icon r :icons.lucide/star) " In the text's colour "
     (ui/icon r :icons.lucide/arrow-right {:flip? true :label "Next"})]
    [:p#g-svgs (ui/svg r :scenes/sunrise {:width 48 :height 32}) " In its own colours "
     (ui/svg r :scenes/sunrise {:width 48 :height 32 :border? true :label "Sunrise"})]
    (ui/action r "/do" {:label "Archive" :subject "order 1" :hidden {:id "1"}})
    (ui/confirm r "/do" {:label "Delete" :confirm-label "Yes, delete" :subject "order 1" :hidden {:id "1"}})]])

(defn- header
  "The navbar every gallery page carries as the shell's header, the page's own link current,
  so a wb/link swap between the two pages shows nav.js moving the mark. Sticky, with a host's
  own plain link among its items, so the browser checks see both. `extra` items go after
  them and `expand` is the navbar's own: `/second` loaded as a page draws its bar from `:sm`
  with more items than its row holds below their need, so it collapses by fit from 640px
  up to that need. A swap keeps the header it came from, as any host's."
  [request expand extra]
  (ui/navbar request {:id "g-nav" :brand ["/" "uikit-base"] :label "Gallery pages" :current (:uri request) :expand expand
                      :items (into [["/" "Gallery"] ["/second" "Second page"]
                                    [nil (ui/dropdown {:id "g-nav-more" :label "More" :items [["/" "Back to the gallery"] ["/second" "The second page"] ["/third" "The third page"]]})]
                                    [nil [:a {:id "g-nav-raw" :href "/second#second"} "A host's own link"]]]
                                   extra)
                      :sticky? true
                      :end (ui/button {:type "button" :variant :outline-primary :size :sm} "Sign out")}))

(def ^:private aside-pages
  "The pages of `/aside`'s sidenav: one at the top, one under a header, two in a group."
  [["/aside" "Overview"] [:header "Guides"] ["/aside/two" "Second guide"]
   [:group "Reference" [["/aside/three" "Third page"] ["/aside/four" "Fourth page"]]]])

(defn aside-page
  "A page with web-base's `:aside` holding a sidenav in a responsive offcanvas, as the
  sidenav's docstring writes the recipe: from :md beside <main>, below it a sheet that a
  button in the aside, above <main> there, opens. Tall, so the menu's stickiness shows; a link in <main> reaches a page
  of the group. `/aside/bare` puts the sidenav in the aside with no offcanvas; `/aside/plain`
  draws the navbar not sticky, so the menu sticks to the window's top; `/aside/themed` links a
  host's own gap and measure, which the menu's sticky stop follows."
  [request]
  (let [uri (:uri request) bare? (= uri "/aside/bare") plain? (= uri "/aside/plain") themed? (= uri "/aside/themed")
        nav (ui/sidenav request {:label "Site" :current uri :items aside-pages :attrs {:id "g-sidenav"}})]
  (response/ok
    (shell/page {:request request :title "uikit-base aside"
                 :head (when themed? [:link {:rel "stylesheet" :href "/width-themed.css"}])
                 :header (ui/navbar request {:id "g-nav" :brand ["/" "uikit-base"] :label "Gallery pages" :current (:uri request)
                                             :items [["/" "Gallery"] ["/aside" "Aside"]] :sticky? (not plain?)})
                 :aside (if bare?
                          nav
                          (list (ui/dialog-button {:dialog "g-aside" :class "ui-d-md-none" :id "g-aside-open"} "Site menu")
                                (ui/offcanvas request {:id "g-aside" :title "Site menu" :responsive :md} nav)))
                 :content (into [:div.ui-stack [:h1 {:id "g-aside-heading"} (str "Page " (:uri request))]
                                 (wb/link "/aside/three" {:id "g-aside-main-link"} "The third page, from main")]
                                (for [i (range 60)] [:p (str "Paragraph " i " of a page tall enough to scroll.")]))}))))

(defn- contents
  "`/`'s aside: its sections in a scrollspy, as the sidenav's recipe holds a menu — from :md
  beside <main>, below it a sheet the aside's button opens. The links are this page's own, so
  `aside-group` keeps any other page from swapping in beside them."
  [request]
  (list (ui/dialog-button {:dialog "g-contents" :class "ui-d-md-none" :id "g-contents-open"} "On this page")
        (ui/offcanvas request {:id "g-contents" :title "Contents" :responsive :md}
          (ui/scrollspy {:label "On this page" :attrs {:id "g-scrollspy"}
                         :items [["#buttons" "Buttons"] ["#forms" "Forms"] ["#feedback" "Feedback"] ["#lists" "Lists"] ["#tables" "Tables"]
                                 ["#navigation" "Navigation"] ["#cards" "Cards"] ["#overlays" "Overlays"] ["#motion" "Motion"] ["#text" "Text"]]}))))

(defn page [request]
  (response/ok
    (shell/page {:request request :title "uikit-base gallery" :header (header request :md nil) :aside (contents request)
                 :content (into [:div.ui-stack]
                                (for [[id & body] (fixtures request)]
                                  (into [:section {:id id :class "ui-stack"} [:h2 id]] body)))})))

(defn- second-page
  "A small page, so a link of the navbar has somewhere to swap to and back."
  [request]
  (response/ok
    (shell/page {:request request :title "uikit-base gallery: second page"
                 :header (header request :sm [[nil [:a {:href "#more"} "Of it"]]])
                 :content [:div.ui-stack {:id "second"} [:h2 "Second page"] [:p "A page to swap to."] (ui/link-button "/" "Back to the gallery") [:p {:id "more"} "More of it."]]})))

(defn- third-page
  "A page reached from the navbar's dropdown alone, with no aside, as `/second`: so a link
  between the two swaps <main> where one from `/` loads the page whole."
  [request]
  (response/ok
    (shell/page {:request request :title "uikit-base gallery: third page"
                 :header (header request :md nil)
                 :content [:div.ui-stack {:id "third"} [:h2 "Third page"] [:p "Another page to swap to."]]})))

(defn- no-items-page
  "A bar with no items, as a host's sign-in page draws one: its brand and its end, a link and
  a small kit button, sticky. On `/no-items` the brand is long enough to be cut short at a
  phone's width; on `/no-items/short` it is short, so the row has room left between the two."
  [request]
  (response/ok
    (shell/page {:request request :title "uikit-base gallery: a bar with no items"
                 :header (ui/navbar request {:brand ["/" (if (= "/no-items/short" (:uri request)) "Shop" "uikit-base, a gallery of every component the kit draws")] :sticky? true
                                             :end (list [:a {:href "/"} "Sign in"] (ui/button {:type "button" :size :sm} "Help"))})
                 :content [:div.ui-stack {:id "no-items"} [:h2 "A bar with no items"] [:p "Its brand and its end alone."]]})))

(def ^:private width-css
  "What the header-width pages add: `tall` styles the root's scrollbar 15px wide, which a
  Chromium launched without --hide-scrollbars then lays out, so the body's width and 100vw
  differ; `themed` is a host's own gap and measure."
  {"tall"   "::-webkit-scrollbar { width: 15px; background: #888; }\n"
   "themed" ":root { --wb-gap: 24px; --wb-measure: 40rem; }\n"
   "crumbs" ".g-crumbs-arrow.ui-crumbs { --ui-crumbs-divider: \"\\203A\"; }\n"})

(defn- width-sheet [variant]
  {:status 200 :headers {"Content-Type" "text/css; charset=utf-8"} :body (width-css variant)})

(defn- width-page
  "A page whose header stands at `width`, so the browser checks see the bar follow the
  shell's `:header-width`: across the window, and under `:aligned` with its content over
  `<main>`'s text. `variant`, a key of `width-css`, links that sheet; `tall` overflows."
  ([width] (width-page width nil))
  ([width variant]
   (fn [request]
     (response/ok
       (shell/page {:request request :title (str "uikit-base gallery: header " (name width))
                    :head (when variant [:link {:rel "stylesheet" :href (str "/width-" variant ".css")}])
                    :header (header request :md nil) :header-width width
                    :content (into [:div.ui-stack [:p {:id "width-text"} "Text under the bar."]]
                                   (when (= variant "tall") (repeat 200 [:p "More text."])))})))))

(defn- toasts-page
  "Toasts at each of the nine placements, one region each, every kind filled and every kind
  plain, so the browser checks see where each region stands on the screen and what each
  toast paints. None is timed: each stays to be measured."
  [request]
  (let [kinds [[:ok true] [:info true] [:warning true] [:error true] [:ok false] [:info false] [:warning false] [:error false] [:ok true]]]
    (response/ok
      (shell/page {:request request :title "uikit-base gallery: toasts"
                   :content (into [:div.ui-stack [:p "Toasts at every placement."]]
                                  (map (fn [placement [kind filled?]]
                                         (ui/toasts {:id (str "g-toasts-" (name placement)) :placement placement}
                                                    (ui/toast request {:kind kind :filled? filled? :attrs {:id (str "g-toast-" (name placement))}}
                                                              (str (name placement) ", " (name kind) (when filled? ", filled")))))
                                       [:top-start :top-center :top-end :middle-start :middle-center :middle-end :bottom-start :bottom-center :bottom-end]
                                       kinds))}))))

(defn- lists-page
  "List groups numbered, in a row from each width, with a disabled link and with actions
  that fill their rows, and a flush accordion, so the browser checks see each at the widths
  where it changes."
  [request]
  (let [links [["/" "Home"] ["/open" "Open items"] ["/closed" "Closed items"]]
        act   (fn [label opts] [nil (ui/action request "/do" (merge {:label label :subject "the list"} opts))])]
    (response/ok
      (shell/page {:request request :title "uikit-base gallery: lists"
                   :content [:div.ui-stack
                             (ui/list-group {:numbered? true :current "/open" :attrs {:id "g-lg-numbered"}
                                             :items (conj links [nil "A line of text"] [nil (list "A " [:strong "bold"] " word")]
                                                          ["/gone" "Gone" {:disabled? true}] (act "Archive" {}))})
                             (ui/list-group {:horizontal true :items links :attrs {:id "g-lg-row"}})
                             (ui/list-group {:horizontal :sm :items links :attrs {:id "g-lg-row-sm"}})
                             (ui/list-group {:horizontal :md :items links :attrs {:id "g-lg-row-md"}})
                             (ui/list-group {:horizontal :lg :items links :attrs {:id "g-lg-row-lg"}})
                             (ui/list-group {:horizontal true :items [["/" "Alone"]] :attrs {:id "g-lg-row-one"}})
                             (ui/list-group {:flush? true :items links :attrs {:id "g-lg-flush"}})
                             (ui/list-group {:flush? true :horizontal true :items links :attrs {:id "g-lg-flush-row"}})
                             (ui/list-group {:flush? true :horizontal true :items [["/" "Alone"]] :attrs {:id "g-lg-flush-one"}})
                             (ui/list-group {:items [["/" "Home"] ["/gone" "Gone" {:disabled? true :id "g-lg-gone"}] ["/open" "Open items"]] :attrs {:id "g-lg-disabled"}})
                             (ui/list-group {:attrs {:id "g-lg-actions"}
                                             :items [(act "Archive" {:attrs {:id "g-lg-act-plain"}})
                                                     ["/" "Home" {:id "g-lg-act-link"}]
                                                     (act "Delete" {:variant :danger :attrs {:id "g-lg-act-danger"}})
                                                     (act "Locked" {:attrs {:id "g-lg-act-off"} :button {:disabled true}})]})
                             (ui/list-group {:attrs {:id "g-lg-mixed"}
                                             :items [[nil (list "Report 7 " (ui/action request "/do" {:label "Remove" :subject "report 7" :attrs {:id "g-lg-mixed-text"}}))]
                                                     [nil (ui/action request "/do" {:label "Remove" :subject "report 8" :before "Report 8" :attrs {:id "g-lg-mixed-before"}})]]})
                             (ui/accordion {:flush? true :items [["First" "One."] ["Second" "Two."]] :attrs {:id "g-acc-flush"}})]}))))

(defn- cards-page
  "Cards with a subtitle, in a row always and from each width, overlaid, and holding a flush
  list group, so the browser checks see each where it changes."
  [request]
  (let [img {:src image :alt "A grey field" :attrs {:width 320 :height 160}}
        list (fn [id] (ui/list-group {:flush? true :items [["/" "Home"] ["/open" "Open items"]] :attrs {:id id}}))]
    (response/ok
      (shell/page {:request request :title "uikit-base gallery: cards"
                   :content [:div.ui-stack
                             (ui/card {:id "g-card-sub" :title "Title" :subtitle "A subtitle"} [:p "First."] [:p {:id "g-card-sub-last"} "Last."])
                             (ui/card {:id "g-card-row" :image img :horizontal true :title "In a row" :subtitle "Always"} [:p "Beside its image."])
                             (ui/card {:id "g-card-row-sm" :image img :horizontal :sm :title "From sm"} [:p "Beside its image from 40em."])
                             (ui/card {:id "g-card-row-md" :image img :horizontal :md :title "From md"} [:p "Beside its image from 48em."])
                             (ui/card {:id "g-card-row-lg" :image img :horizontal :lg :title "From lg" :footer "A footer"} [:p "Beside its image from 64em."])
                             (ui/card {:id "g-card-over" :image img :overlay? true :title "Over its image" :subtitle "In a band"}
                                      [:p "A line with " [:a {:href "/" :id "g-card-over-link"} "a link"] "."])
                             (ui/card {:id "g-card-plain-img" :image img :title "On top"} [:p "Under its image."])
                             (ui/card {:id "g-card-row-list" :image img :horizontal :md :title "A list beside"} [:p "Before."] (list "g-card-list-3") [:p "After."])
                             (ui/card {:id "g-card-over-long" :image img :overlay? true :title "A long band"}
                                      [:p "A body long enough to be taller than its image on a narrow screen: one line, then another, then another, then another, then another, then yet another, then one more, and the last."])
                             (ui/card {:id "g-card-over-btn" :image img :overlay? true :title "A button in the band"} (ui/link-button "/" {:variant :primary :id "g-card-over-button"} "Go"))
                             [:div.ui-prose (ui/card {:id "g-card-over-prose" :image img :overlay? true :title "In prose"} [:p [:a {:href "/" :id "g-card-over-prose-link"} "a link"]])]
                             (ui/card {:id "g-card-list-first"} (list "g-card-list-0") [:p "After."])
                             (ui/card {:id "g-card-over-word" :image img :overlay? true :title "Supercalifragilisticexpialidociousandmoreandmorebeyond"} [:p "x"])
                             (ui/card-group {:id "g-card-group"} (ui/card {:image img :horizontal true :title "One"} "a") (ui/card {:image img :horizontal true :title "Two"} "b"))
                             (ui/card {:id "g-card-list-mid" :title "A list between"} [:p "Before."] (list "g-card-list-1") [:p "After."])
                             (ui/card {:id "g-card-list-end" :title "A list last"} (list "g-card-list-2"))]}))))

(defn- nav-page
  "A pager with a run left out on each side, and two crumbs, one whose divider a host's own
  sheet changes, so the browser checks see each."
  [request]
  (response/ok
    (shell/page {:request request :title "uikit-base gallery: navigation"
                 :head [:link {:rel "stylesheet" :href "/width-crumbs.css"}]
                 :content [:div.ui-stack
                           (ui/pager request {:previous "/nav?p=4" :next "/nav?p=6" :current 5 :attrs {:id "g-pager-gaps"}
                                              :pages [["/nav?p=1" 1] :ellipsis ["/nav?p=4" 4] ["/nav?p=5" 5] ["/nav?p=6" 6] :ellipsis ["/nav?p=10" 10]]})
                           (ui/pager request {:size :lg :current 5 :attrs {:id "g-pager-gaps-lg"}
                                              :pages [["/nav?p=1" 1] :ellipsis ["/nav?p=4" 4] ["/nav?p=5" 5] ["/nav?p=6" 6] :ellipsis ["/nav?p=10" 10]]})
                           (ui/crumbs request {:items [["/" "Home"] ["/nav" "Navigation"] [nil "Here"]] :attrs {:id "g-crumbs"}})
                           (ui/crumbs request {:items [["/" "Home"] ["/nav" "Navigation"] [nil "Here"]] :attrs {:id "g-crumbs-arrow" :class "g-crumbs-arrow"}})]})))

(defn- aside-group
  "Which aside a page of the gallery stands beside: `/`'s sections, the `/aside` pages'
  sidenav, or none."
  [path]
  (cond (= "/" path) :contents
        (or (= "/aside" path) (str/starts-with? path "/aside/")) :site))

(defn- path-of
  "The path of `url`, or nil when it is no URL: the header is the client's to send."
  [url]
  (try (.getPath (URI. url)) (catch URISyntaxException _ nil)))

(defn- crossing?
  "A `wb/link` swap — an htmx GET of the whole page into `<main>` — from a page of one aside
  to a page of another. htmx 4 sends `HX-Current-URL`, the page the link was on, with every
  request."
  [request]
  (let [h (:headers request) from (some-> (get h "hx-current-url") path-of)]
    (and (= :get (:request-method request)) (= "true" (get h "hx-request")) (= "full" (get h "hx-request-type"))
         (= "main" (some->> (get h "hx-target") (re-find #"^[^#]*")))
         (some? from) (not= (aside-group from) (aside-group (:uri request))))))

(defn- loading-whole-across-asides
  "A swap keeps the aside of the page it leaves (web-base's `:aside`), so a link that crosses
  between pages of different asides is answered with `HX-Redirect`, and the page loads whole.
  The answer depends on `HX-Current-URL`, which no `Vary` names: it is uncached, as the
  gallery's pages are never cached by anything."
  [handler]
  (fn [request]
    (if (crossing? request)
      (assoc-in (htmx/redirect (cond-> (:uri request) (:query-string request) (str "?" (:query-string request))))
                [:headers "Cache-Control"] "no-store")
      (handler request))))

(def ^:private section-paths
  "The pages under `/sections`, each linked from every other's <main>."
  ["/sections" "/sections/items" "/sections/items/3" "/sections/docs" "/sections/docs/a/b" "/sections/docsx/1"])

(defn- items-link-item
  "The bar's item for the items page, its count `n` in its text: what the bump answers out of
  band, drawn by the same `navbar-link` as the bar."
  [n]
  ["/sections/items" (str "Items (" n ")") {:id "items-link"}])

(defn- sections-page
  "A bar whose nav marks the section a page belongs to (`:sections? true`), on pages at three
  depths, and a button that bumps the items count out of band through `navbar-link`."
  [request]
  (let [here (:uri request)]
    (response/ok
      (shell/page {:request request :title (str "uikit-base gallery: " here)
                   :header (ui/navbar request {:id "g-sec-nav" :brand ["/" "uikit-base"] :label "Sections" :current here :sections? true
                                               :items [["/sections" "Overview"] (items-link-item 0) ["/sections/docs" "Docs"]]})
                   :content [:div.ui-stack {:id "sections"} [:h1 {:id "sec-label"} here]
                             (for [to section-paths] (wb/link to {:class "sec-to" :data-to to} to))
                             [:p [:button {:type "button" :class "ui-btn" :id "sec-bump" :hx-get "/sections-bump?n=2" :hx-target "#sec-bumped"} "Bump"]
                              " " [:span {:id "sec-bumped"}]]]}))))

(defn- sections-bump
  "The bump's answer: what it says in place, and the bar's items link with the new count, out
  of band, marked for the page the request came from (htmx's HX-Current-URL)."
  [request]
  (let [n (or (some-> (wb/param request "n") parse-long) 1)]
    (response/ok (list [:span "bumped"]
                       (ui/navbar-link (items-link-item n)
                                       {:current (path-of (get-in request [:headers "hx-current-url"])) :oob? true})))))

(defn handler
  "The gallery's handler: the kit as a plugin, Spanish and English, the template's CSP; with
  `manifest`, served as a release serves it — two bundles in place of the files."
  ([] (handler nil))
  ([manifest]
  (loading-whole-across-asides
  (wb/handler {:routes  [["/" {:get page}]
                         ["/second" {:get second-page}]
                         ["/third" {:get third-page}]
                         ["/no-items" {:get no-items-page}]
                         ["/sections" {:get sections-page}]
                         ["/sections/items" {:get sections-page}]
                         ["/sections/items/3" {:get sections-page}]
                         ["/sections/docs" {:get sections-page}]
                         ["/sections/docs/a/b" {:get sections-page}]
                         ["/sections/docsx/1" {:get sections-page}]
                         ["/sections-bump" {:get sections-bump}]
                         ["/no-items/short" {:get no-items-page}]
                         ["/toasts" {:get toasts-page}]
                         ["/lists" {:get lists-page}]
                         ["/cards" {:get cards-page}]
                         ["/nav" {:get nav-page}]
                         ["/aside" {:get aside-page}]
                         ["/aside/two" {:get aside-page}]
                         ["/aside/three" {:get aside-page}]
                         ["/aside/four" {:get aside-page}]
                         ["/aside/bare" {:get aside-page}]
                         ["/aside/plain" {:get aside-page}]
                         ["/aside/themed" {:get aside-page}]
                         ["/width-crumbs.css" {:get (fn [_] (width-sheet "crumbs"))}]
                         ["/aligned" {:get (width-page :aligned)}]
                         ["/aligned/tall" {:get (width-page :aligned "tall")}]
                         ["/aligned/themed" {:get (width-page :aligned "themed")}]
                         ["/measure" {:get (width-page :measure)}]
                         ["/measure/tall" {:get (width-page :measure "tall")}]
                         ["/measure/themed" {:get (width-page :measure "themed")}]
                         ["/width-tall.css" {:get (fn [_] (width-sheet "tall"))}]
                         ["/width-themed.css" {:get (fn [_] (width-sheet "themed"))}]
                         ["/do" {:post (fn [_] (response/see-other "/"))}]]
               :session {:key (byte-array 16 (byte 7))}
               :plugins [(web/plugin)]
               ;; Its own SVGs, under test/resources/public/svg/, as a host's under its :static.
               :static  {:root "public"}
               :i18n    {:dict dict :default-locale :en :locales [:en :es]}
               :security {:csp csp}
               :asset-manifest manifest}))))

(defn -main [& [port]]
  (let [{:keys [port]} (server/start (handler) {:port (if port (Long/parseLong port) 3010)})]
    (println (str "uikit-base gallery on http://localhost:" port "/"))))
