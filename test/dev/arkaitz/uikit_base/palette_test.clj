(ns dev.arkaitz.uikit-base.palette-test
  "The palette's properties over the corpus of brands, measured by the oracle, never by the
  engine's own arithmetic. Each `covers` entry names the tokens a property holds, so a token
  registered as improved (improved-tokens.edn) can be shown to be held by the property it
  names."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base.audit :as audit]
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

(deftest in-the-dark-scheme-white-reads-the-highest-tier-at-aaa-and-the-tiers-keep-their-order
  ;; The kit paints body text on the highest tier (a pressed button), so white, the
  ;; lightest text there can be, must read it at 7:1; and elevation stays a ladder.
  (let [L #(first (o/oklab %))
        cases (for [[opts t] @corpus/option-themes :when (not= :flat (:elevation opts))] [opts t])
        losers (for [[opts t] cases
                     :let [[su lo mi hi] (map #(get-in t [% 1]) [:surface :surface-low :surface-mid :surface-high])
                           r (o/contrast "#ffffff" hi)]
                     :when (or (< r 7.0) (not (< (L su) (L lo) (L mi) (L hi)))) ]
                 [opts (format "%.2f" r) [su lo mi hi]])]
    (is (= 144 (count cases)) "witness: the option cases with a tonal elevation, :normal named or by default (measured)")
    (is (= [] (take 5 losers)) "white reads the highest tier at 7:1, and surface < low < mid < high")))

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
