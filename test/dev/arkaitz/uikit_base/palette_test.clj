(ns dev.arkaitz.uikit-base.palette-test
  "The palette's properties over the corpus of brands, measured by the oracle, never by the
  engine's own arithmetic. Each `covers` entry names the tokens a property holds, so a token
  registered as improved (improved-tokens.edn) can be shown to be held by the property it
  names."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base.audit :as audit]
            [dev.arkaitz.uikit-base.color :as c]
            [dev.arkaitz.uikit-base.corpus :as corpus]
            [dev.arkaitz.uikit-base.oracle :as o]))

(def ^:private schemes [[:light 0] [:dark 1]])
(def families [:primary :secondary :success :danger :warning :info])
(def ^:private brand-families #{:primary :secondary})

(defn- tok [family suffix] (keyword (str (name family) suffix)))

(defn- all-themes [] (concat (for [[s t] @corpus/themes] [s t]) @corpus/option-themes))

;; User decision 2026-11-26: a state the eye sees. basaku's own ramp step in OKLab (its
;; status separability floor) and its lightness step, declared there and restated here.
(def ^:private state-delta-e 0.10)
(def ^:private state-delta-l 0.07)

(def ^:private steps
  "The transitions the kit paints between a fill's states: a filled button rest → hover →
  active, and an outline button, filled on hover by the rest colour, straight to active."
  [["" "-hover"] ["-hover" "-active"] ["" "-active"]])

(def covers
  {:state-steps (set (for [f families s ["" "-hover" "-active"] [sch _] schemes] [(tok f s) sch]))
   :audited     (set (for [[bg fg _] audit/pairs t [bg fg] sch [:light :dark]] [t sch]))
   :text-ladder (set (concat (for [t [:text-muted :on-surface :on-background :on-surface-alt :text-muted-strong] sch [:light :dark]] [t sch])
                             (for [g [:background :surface :surface-alt :surface-hover] sch [:light :dark]] [g sch])))
   :dark-tiers  #{[:surface-low :dark] [:surface-mid :dark] [:surface-high :dark]}
   :state-inks  (set (for [f families s ["" "-hover" "-active" "on-"] [sch _] schemes]
                       [(if (= s "on-") (keyword (str "on-" (name f))) (tok f s)) sch]))})

(deftest every-painted-fill-state-step-is-perceptible
  (let [themes (all-themes)
        measured (for [[who t] themes [sch i] schemes f families [a b] steps
                       :let [x (get-in t [(tok f a) i]) y (get-in t [(tok f b) i])
                             de (o/delta-e x y) dl (Math/abs (- (first (o/oklab x)) (first (o/oklab y))))]]
                   [who sch f (str (name f) a "→" (name f) b) de dl])]
    (is (= 291 (count themes)) "witness: the corpus's 90 seeds and 201 option cases")
    (is (= (* 291 2 6 3) (count measured)) "witness: every theme, scheme, family and step measured")
    (is (= [] (take 8 (for [[who sch f step de dl] measured :when (or (< de state-delta-e) (< dl state-delta-l))]
                        [who sch step (format "ΔE %.3f ΔL %.3f" de dl)])))
        "each step clears ΔE_OK 0.10 and ΔL 0.07")))

(deftest every-fill-state-keeps-its-ink
  ;; WCAG's thresholds: AA for the brand fills today, AAA for the status ones.
  (let [floor (fn [f] (if (brand-families f) 4.5 7.0))
        losers (for [[who t] (all-themes) [sch i] schemes f families s ["" "-hover" "-active"]
                     :let [r (o/contrast (get-in t [(tok f s) i]) (get-in t [(keyword (str "on-" (name f))) i]))]
                     :when (< r (floor f))]
                 [who sch (tok f s) (format "%.2f" r)])]
    (is (= [] (take 8 losers)) "every state of a fill reads its ink at its family's floor")))

(deftest every-fill-state-the-kit-paints-is-one-the-property-measures
  ;; The canvas's own states (surface-hover, surface-high) are another mechanism, the
  ;; surfaces', held from C12 of the colour unit; named here so no other one slips past.
  (let [kit (slurp "resources/dev/arkaitz/uikit_base/public/kit.css")
        read (set (map (comp keyword second) (re-seq #"var\(--ui-([a-z]+)-(?:hover|active)\)" kit)))]
    (is (= (conj (set families) :surface) read)
        "the kit paints a hover or an active of these fills and the canvas, and of nothing else")))

(deftest in-the-dark-scheme-body-text-reads-the-highest-tier-at-aaa-and-the-tiers-keep-their-order
  ;; The kit paints body text on the highest tier (a pressed button); and elevation stays
  ;; a ladder once compressed for it.
  (let [L #(first (o/oklab %))
        cases (for [[opts t] @corpus/option-themes :when (not= :flat (:elevation opts))] [opts t])
        losers (for [[opts t] cases
                     :let [[su lo mi hi body] (map #(get-in t [% 1]) [:surface :surface-low :surface-mid :surface-high :on-surface])
                           r (o/contrast body hi)]
                     :when (or (< r 7.0) (not (< (L su) (L lo) (L mi) (L hi))))]
                 [opts (format "%.2f" r) [su lo mi hi]])]
    (is (= 144 (count cases)) "witness: the option cases with a tonal elevation, :normal named or by default (measured)")
    (is (= [] (take 5 losers)) "body text reads the highest tier at 7:1, and surface < low < mid < high")))

(deftest every-corpus-palette-holds-every-audited-pair-measured-by-the-oracle
  ;; basaku's audit, its pairs and rules as audit.clj states them, over every brand of the
  ;; corpus rather than the golden seeds alone, and measured apart from the engine.
  (let [holds? (fn [rule r] (case rule :aa (>= r 4.5) :aaa (>= r 7.0) :ui (>= r 3.0) :ring (>= r 9.0)
                              :below-aa (< r 4.5) :muted-band (<= 2.5 r 4.5)))
        themes (all-themes)
        losers (for [[who t] themes [bg fg rule] audit/pairs [sch i] schemes
                     :let [r (o/contrast (get-in t [bg i]) (get-in t [fg i]))]
                     :when (not (holds? rule r))]
                 [who sch [bg fg rule] (format "%.2f" r)])]
    (is (< 100 (count audit/pairs)) "witness: the audit's pairs were read")
    (is (= #{:aa :aaa :ui :ring :below-aa :muted-band} (set (map last audit/pairs))) "witness: every rule the oracle reads is one the audit states")
    (is (= [] (take 8 losers)) "every corpus palette clears every audited pair")))

;; The muted ladder (user decision 2026-11-26): muted < body < emphasis, each at AAA, on
;; every ground the kit paints muted text on or under (a hovered table row's included). A
;; perceptible step apart (the states' ΔE_OK 0.10) in light; in dark, where body text sits
;; a step under the top of the range, muted is held only to stand visibly apart from body
;; (the user's choice), at CSS Color 4's ΔE_OK just-noticeable difference, 0.02.
(deftest muted-body-and-emphasis-read-at-aaa-in-that-order-each-apart-from-the-next
  (let [floors {[:light :muted->body] 0.10 [:light :body->emphasis] 0.10 [:dark :muted->body] 0.02 [:dark :body->emphasis] 0.10}
        losers (for [[who t] (all-themes) [sch i] schemes
                     :let [g #(get-in t [% i]) m (g :text-muted) b (g :on-surface) e (g :text-muted-strong)]
                     ground [:background :surface :surface-alt :surface-hover]
                     :let [[cm cb ce] (map #(o/contrast % (g ground)) [m b e])
                           dm (o/delta-e m b) de (o/delta-e b e)]
                     :when (or (< cm 7.0) (not (< cm cb ce))
                               (< dm (floors [sch :muted->body])) (< de (floors [sch :body->emphasis])))]
                 [who sch ground (format "%.2f < %.2f < %.2f, ΔE %.3f %.3f" cm cb ce dm de)])]
    (is (= [] (take 6 losers)) "muted reads 7:1, below body, below emphasis, each step apart")))

(deftest the-dark-canvas-is-darkened-no-further-than-the-muted-ladder-was-measured-to-need
  ;; User decision 2026-11-26: darken the dark canvas so muted text reads 7:1 on it and in a
  ;; hovered row, a step below body text. How far is declared policy, not an invariant: the
  ;; corpus measured at most 0.0117 below basaku's lightness (two of the solver's 0.005
  ;; steps, and quantisation), so 0.015 holds it to within a step of that, and a canvas darkened past what
  ;; the ladder needs — the look of every dark page — reds here and names the brand.
  (let [dip {:calm 0.0 :balanced 0.012 :vivid 0.028}
        drops (for [[who t] (all-themes)
                    :let [presence (if (map? who) (:presence who :calm) :calm)]
                    [token basaku-l] [[:background 0.300] [:surface-alt 0.327] [:surface 0.350]]]
                [who token (- (- basaku-l (dip presence)) (first (o/oklab (get-in t [token 1]))))])]
    (is (= (* 291 3) (count drops)) "witness: three dark canvases of every theme measured")
    (is (some (fn [[_ _ d]] (> d 0.005)) drops) "witness: some brand's dark canvas was darkened")
    (is (= [] (take 6 (for [[who token d] drops :when (> d 0.015)] [who token (format "%.4f" d)])))
        "no dark canvas is lowered more than 0.015 below basaku's lightness")))

(deftest the-dark-canvas-is-lowered-the-least-that-holds-the-muted-ladder
  ;; The search, apart from what it searches for: whether a lowering holds the ladder is
  ;; held by the oracle over the corpus's palettes (the muted ladder above); here, that the
  ;; lowering chosen is the first that does — one step lighter does not. Swept over the
  ;; inputs a theme can hand it, apart from the corpus: every 5° of hue, each presence's dip,
  ;; and the dark chroma from none to the cap that presence and hue band allow (theme's
  ;; `cc-d`, the minimum of the seed's chroma and that cap).
  (let [at     #'dev.arkaitz.uikit-base.brand/dark-canvas-at
        canvas #'dev.arkaitz.uikit-base.brand/dark-canvas
        strong #'dev.arkaitz.uikit-base.brand/stronger
        cap    (* @#'dev.arkaitz.uikit-base.brand/cap-dark)
        mult   #'dev.arkaitz.uikit-base.brand/cap-mult
        cases  (for [deg (range 0 360 5) {:keys [cmult dip-d]} (vals @#'dev.arkaitz.uikit-base.brand/presences)
                     part [0.0 0.5 1.0]
                     :let [dd dip-d cc (* part cap (mult (double deg)) cmult)
                           r (Math/toRadians deg) h [(Math/cos r) (Math/sin r)]
                           body (strong (c/rgb-at 1.0 0.03 h) h 0.015 -1.0)
                           {:keys [k]} (canvas dd cc h body)]]
                 [deg cc dd k (when (> k (+ dd 1e-9)) (at (- k 0.005) cc h body))])]
    (is (= (* 72 3 3) (count cases)) "witness: every hue, presence and chroma searched")
    (is (< 0.2 (apply max (map second cases))) "witness: the sweep reaches the vivid cap's chroma")
    (is (< 10 (count (filter (fn [[_ _ dd k]] (> k (+ dd 1e-9))) cases))) "witness: many a case was lowered, so the property is read")
    (is (= [] (take 6 (for [[deg cc dd k lighter] cases :when lighter] [deg cc dd (format "lowered %.3f, held at %.3f" k (- k 0.005))])))
        "no canvas is lowered past the first lowering that holds the ladder")
    (is (= "uikit-base: no dark canvas holds muted text at 7:1 a step below body text"
           (try (canvas 0.0 0.0 [1.0 0.0] (c/rgb-at 0.5 0.0 [1.0 0.0])) nil (catch clojure.lang.ExceptionInfo e (ex-message e))))
        "a body text no muted text can stand below at 7:1 is refused, by name")))

(deftest no-stylesheet-paints-text-muted-subtle
  ;; Kept as basaku's, outside the AAA set, because nothing paints it (measured): the day
  ;; something does, it must be decided.
  (doseq [f ["resources/dev/arkaitz/uikit_base/public/kit.css" "resources/dev/arkaitz/uikit_base/public/ui-utilities.css"]]
    (is (not (re-find #"--ui-text-muted-subtle" (slurp f))) f)))
