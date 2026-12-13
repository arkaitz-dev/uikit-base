(ns dev.arkaitz.uikit-base.palette-test
  "The palette's properties over the corpus of brands, measured by the oracle, never by the
  engine's own arithmetic. Each `covers` entry names the tokens a property holds, so a token
  registered as improved (improved-tokens.edn) can be shown to be held by the property it
  names."
  (:require [clojure.edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base.audit :as audit]
            [dev.arkaitz.uikit-base.brand :as brand]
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
   :canvas-states #{[:surface-hover :light] [:surface-hover :dark] [:surface-active :light] [:surface-active :dark]}
   :status-family (set (for [f [:success :danger :warning :info] sch [:light :dark]] [f sch]))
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
    ;; A status fill's hover desaturates at its own lightness (user decision 2026-11-26, from a
    ;; live look), so of a status family only the hover-to-active step owes the lightness step;
    ;; the brand's fills owe it on every step, as before.
    (is (= [] (take 8 (for [[who sch f step de dl] measured
                            :let [owes-l? (or (brand-families f) (= step (str (name f) "-hover→" (name f) "-active")))]
                            :when (or (< de state-delta-e) (and owes-l? (< dl state-delta-l)))]
                        [who sch step (format "ΔE %.3f ΔL %.3f" de dl)])))
        "each step clears ΔE_OK 0.10, and the lightness step 0.07 where it is a lightness step")))

(deftest a-status-hover-is-its-fill-desaturated-and-its-active-a-step-from-the-ink
  ;; The rule (user decision 2026-11-26): the hover keeps the fill's lightness and loses
  ;; chroma, 0.12 from it (0.10 where it has no more); warning's then moves away from its ink
  ;; to 0.17; the active is a lightness step further from the ink. A fill with too little
  ;; chroma, or no room, keeps the lightness ladder. "Same lightness" is held at 0.002: hex
  ;; quantisation was measured to move it at most 0.0015.
  (let [lc (fn [h] (let [[L a b] (o/oklab h)] [L (Math/sqrt (+ (* a a) (* b b)))]))
        ;; the most chroma the hover's hue holds at its lightness: the ladder keeps all it can
        ;; (its fill's, or the gamut's), a desaturated hover clearly less
        room (fn [h] (let [[L a b] (o/oklab h) ch (Math/sqrt (+ (* a a) (* b b)))]
                       (second (lc (c/hex (c/rgb-at L 0.4 (if (< ch 1e-6) [1.0 0.0] [(/ a ch) (/ b ch)]))))))) 
        rows (for [[who t] (all-themes) [sch i] schemes f [:success :danger :warning :info]
                   :let [g #(get-in t [(tok f %) i]) rest (g "") hover (g "-hover") active (g "-active")
                         ink (get-in t [(keyword (str "on-" (name f))) i])
                         [L0 C0] (lc rest) [L1 C1] (lc hover) [L2 _] (lc active)
                         away (if (< (first (lc ink)) L0) 1.0 -1.0)]]
               {:who who :sch sch :f f :C0 C0 :C1 C1 :dL (- L1 L0) :away away :de (o/delta-e rest hover)
                :further (* away (- L2 L1)) :desaturated (< C1 (- (min C0 (room hover)) 0.01))})
        desat (filter #(and (not= :warning (:f %)) (:desaturated %)) rows)
        warm  (filter #(and (= :warning (:f %)) (:desaturated %)) rows)
        ladder (remove :desaturated rows)]
    (is (< 1000 (count desat)) (str "witness: desaturated hovers, " (count desat)))
    (is (< 100 (count warm)) (str "witness: desaturated warning hovers, " (count warm)))
    (is (< 100 (count ladder)) (str "witness: the ladder still serves some, " (count ladder)))
    ;; Every fill with the chroma for a perceptible desaturation takes it, but one: the white
    ;; brand's light warning, whose hover lifted to 0.17 leaves its active no step below white
    ;; (traced 2026-11-26).
    (is (= #{["#ffffff" :light :warning]} (set (for [r ladder :when (>= (:C0 r) state-delta-e)] [(:who r) (:sch r) (:f r)])))
        "a status fill with the chroma for it is desaturated, but the one named")
    (is (= [] (take 6 (for [r ladder :when (< (Math/abs (:dL r)) state-delta-l)] [(:who r) (:sch r) (:f r) (format "ΔL %.3f" (:dL r))])))
        "a hover the ladder serves is a lightness step")
    ;; At one lightness and one hue, a desaturation's ΔE is the chroma it loses: held to 0.001
    ;; (hex quantisation measured 0.0001), so a hover that turns its hue cannot pass.
    (is (= [] (take 6 (for [r desat :when (> (Math/abs (- (:de r) (- (:C0 r) (:C1 r)))) 0.001)]
                        [(:who r) (:sch r) (:f r) (format "ΔE %.4f, chroma lost %.4f" (:de r) (- (:C0 r) (:C1 r)))])))
        "a desaturated hover keeps its fill's hue")
    (is (= [] (take 6 (for [r desat :when (not (and (<= (Math/abs (:dL r)) 0.002) (>= (:de r) (if (>= (:C0 r) 0.12) 0.12 state-delta-e))))]
                        [(:who r) (:sch r) (:f r) (format "C %.3f→%.3f ΔE %.4f" (:C0 r) (:C1 r) (:de r))])))
        "a desaturated hover keeps its fill's lightness, 0.12 from it where the fill has that chroma")
    (is (= [] (take 6 (for [r warm :when (not (and (>= (:de r) 0.17) (pos? (* (:away r) (:dL r)))))]
                        [(:who r) (:sch r) (format "ΔE %.3f ΔL %.3f" (:de r) (:dL r))])))
        "warning's hover moves away from its ink as well, 0.17 from its fill")
    (is (= [] (take 6 (for [r (concat desat warm) :when (not (pos? (:further r)))] [(:who r) (:sch r) (:f r) (:further r)])))
        "the active is further from the ink than the hover")))

(deftest every-fill-state-keeps-its-ink
  ;; AAA for every fill, brand and status alike (user decision 2026-11-26: AAA for every
  ;; text the kit paints, a button's label included).
  (let [losers (for [[who t] (all-themes) [sch i] schemes f families s ["" "-hover" "-active"]
                     :let [r (o/contrast (get-in t [(tok f s) i]) (get-in t [(keyword (str "on-" (name f))) i]))]
                     :when (< r 7.0)]
                 [who sch (tok f s) (format "%.2f" r)])]
    (is (= [] (take 8 losers)) "every state of every fill reads its ink at 7:1")))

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

(deftest a-brand-fill-is-moved-the-least-that-gives-its-states-room
  ;; As the dark canvas's: whether a fill's two states are perceptible and keep the ink at
  ;; 7:1 is held by the oracle over the corpus (the state steps and the fill inks above);
  ;; here, that the fill answered is the nearest tone that has them on the search's grid.
  ;; Swept over the hue circle, the lightness range, three chromas, the inks a theme uses
  ;; and the pure ends, each searched either way.
  (let [states  #'dev.arkaitz.uikit-base.brand/track-states
        solve   #'dev.arkaitz.uikit-base.brand/state-solve*
        L       #(double (first (o/oklab %)))
        cases   (for [deg (range 0 360 15) l (range 0.30 0.951 0.05) ch [0.02 0.08 0.14]
                      :let [r (Math/toRadians deg) h [(Math/cos r) (Math/sin r)] base (c/rgb-at l ch h)]
                      ;; the inks a theme hands it — the light scheme's polarity of the fill, the
                      ;; dark scheme's tinted ink at 0.22 — and the pure ends, each either way
                      ink [(c/best-polarity base h) (c/rgb-at 0.22 (min ch 0.10) h) [255 255 255] [0 0 0]]
                      sign [-1.0 1.0]
                      :when (>= (o/contrast base ink) 7.0)
                      :let [{b :base} (try (states h base ink sign) (catch clojure.lang.ExceptionInfo _ {:base :refused}))]]
                  [deg l ch ink sign base b])
        moved   (filter (fn [[_ _ _ _ _ base b]] (and (not= :refused b) (not= (c/hex base) (c/hex b)))) cases)
        ;; Nearest on the search's own grid, the asked-for tone's lightness in steps of 0.005:
        ;; near the gamut's edge a perceptible step is not monotonic in lightness, so a tone
        ;; off that grid is no witness. A step the same size on the other side is a tie.
        nearer  (for [[deg _ _ ink sign base b] moved
                      :let [h (let [r (Math/toRadians deg)] [(Math/cos r) (Math/sin r)])
                            [L0 a bb] (o/oklab base) cb (Math/sqrt (+ (* a a) (* bb bb)))
                            k (Math/round (/ (- (L b) L0) 0.005))]
                      j (range (- (dec (Math/abs k))) (Math/abs k))
                      :let [x (+ L0 (* 0.005 j))] :when (or (zero? j) (<= 0.05 x 0.95))
                      :let [t (if (zero? j) base (c/rgb-at x cb h))]
                      :when (>= (o/contrast t ink) 7.0) :when (solve t ink sign 7.0)]
                  [deg (c/hex base) (c/hex b) (c/hex t) (format "chose step %d, %d holds" k j)])]
    (is (< 100 (count cases)) "witness: the sweep's fills that read their ink at 7:1")
    (is (< 5 (count moved)) (str "witness: fills that had to move, " (count moved)))
    (is (= [] (take 6 nearer)) "no tone nearer the one asked for gives the fill its two states")))

(deftest a-tertiary-fill-is-never-moved-for-states-nothing-paints
  ;; The kit paints no tertiary hover or active (measured), so its fill stays where the AAA
  ;; solve puts it. Over every seed of the corpus, as the tertiary derived from a primary and
  ;; as a tertiary of its own, in both schemes: the theme's tertiary is the track's fill with
  ;; no states solved; and the witnesses are the seeds whose fill a solve for states would
  ;; have moved. No input moves a dark fill (measured over the hue circle and the lightness
  ;; range), so the witnesses are light ones.
  (let [track (fn [h ch l states?] (#'dev.arkaitz.uikit-base.brand/track h ch l states?))
        lhc   #'dev.arkaitz.uikit-base.brand/lab-hue-chroma
        input (fn [kind seed] (let [[lab h ch] (lhc (c/parse-hex seed)) l (double (first lab))]
                                (if (= kind :derived) [(c/rotate h -0.8660254037844387 0.5) (* ch 0.9) l] [h ch l])))
        rows  (for [kind [:derived :seeded] seed corpus/seeds
                    :let [[h ch l] (input kind seed)
                          t (if (= kind :derived) (@corpus/themes seed) (brand/theme {:primary "#2563eb" :tertiary seed}))
                          still (:base (track h ch l false)) moved (:base (track h ch l true))]
                    [sch i] schemes]
                [kind seed sch (get-in t [:tertiary i]) (c/hex (sch still)) (c/hex (sch moved))])
        witnesses (filter (fn [[_ _ _ _ still moved]] (not= still moved)) rows)]
    (is (= (* 2 (count corpus/seeds) 2) (count rows)) "witness: every seed, derived and seeded, in both schemes")
    (is (= #{:derived :seeded} (set (map first witnesses))) (str "witness: seeds a solve for states would move, of either kind: " (count witnesses)))
    (is (= [] (take 6 (for [[kind seed sch got still] rows :when (not= got still)] [kind seed sch got still])))
        "the tertiary is the fill with no states solved, never one moved for them")))

;; The status colours by our own rule (user decision 2026-11-26): turned toward the brand,
;; kept clear of the primary, apart under every vision, each keeping its name; where no
;; colour holds all of it, basaku's colour and a warning. Measured here apart from the
;; engine: basaku's anchors and its status fills are written down, the hues are the oracle's.
(def ^:private status-families [:success :danger :warning :info])
(def ^:private status-anchors
  "basaku's four status seeds, light and dark (brand.clj `status-seeds`)."
  {:light ["#15803d" "#dc2626" "#f59e0b" "#0e7490"] :dark ["#4ade80" "#f87171" "#fbbf24" "#22d3ee"]})
(def ^:private basaku-status
  "basaku's status fills, the same for every brand (basaku-goldens.edn, any seed)."
  (let [t (second (first (:seeds (clojure.edn/read-string (slurp "test/resources/basaku-goldens.edn")))))]
    (into {} (for [[sch i] schemes] [sch (mapv #(get-in t [% i]) status-families)]))))
(defn- hue [x] (let [[_ a b] (o/oklab x)] (Math/atan2 b a)))
(defn- wrap [x] (- (mod (+ x Math/PI) (* 2 Math/PI)) Math/PI))

(deftest every-status-colour-keeps-its-family
  ;; A family's window is half the half-gap to its nearest other family, around its own
  ;; anchor in each scheme, plus however far basaku's own fill already stood from it.
  (let [window (fn [sch k] (let [as (mapv hue (status-anchors sch))]
                             (* 0.5 0.5 (apply min (for [j (range 4) :when (not= j k)] (Math/abs (wrap (- (as j) (as k)))))))))
        off    (fn [x sch k] (Math/abs (wrap (- (hue x) (hue ((status-anchors sch) k))))))
        rows   (for [[who t] (all-themes) [sch i] schemes k (range 4)
                     :let [f (get-in t [(status-families k) i])
                           room (+ (window sch k) (off ((basaku-status sch) k) sch k))]]
                 [who sch (status-families k) f (off f sch k) room])]
    (is (= (* 291 2 4) (count rows)) "witness: every status colour of the corpus")
    (is (some (fn [[_ _ _ _ o _]] (> o (Math/toRadians 5))) rows) "witness: some colour turned beyond 5 degrees")
    (is (= [] (take 6 (for [[who sch f hex o room] rows :when (> o room)]
                        [who sch f hex (format "%.2f° from its anchor, room %.2f°" (Math/toDegrees o) (Math/toDegrees room))])))
        "every status colour stays within its family's window")))

(deftest every-status-colour-clears-the-primary-or-the-build-says-so
  ;; each status state against the primary at rest (user decision 2026-11-26)
  (let [tokens [:primary]
        rows (for [[who t] (all-themes) [sch i] schemes]
               (let [measured (set (for [k (range 4) token tokens
                                         :let [f (status-families k)
                                               d (apply min (for [st ["" "-hover" "-active"]]
                                                              (o/delta-e (get-in t [(keyword (str (name f) st)) i]) (get-in t [token i]))))]
                                         :when (< d 0.10)]
                                     [f token]))
                     reported (set (map (fn [[f token _]] [f token]) (get-in (meta t) [:status sch :clashes])))]
                 [who sch measured reported (get-in (meta t) [:status sch :how])]))]
    (is (some (fn [[_ _ m]] (seq m)) rows) "witness: some brand's status stays near its primary")
    (is (< 50 (count (filter #(= :harmonized (peek %)) rows))) "witness: many brand-schemes harmonized")
    (is (= [] (take 6 (for [[who sch m r] rows :when (not= m r)] [who sch :measured m :reported r])))
        "the status colours near the primary are exactly the ones the build is told of")))

(def ^:private basaku-status-parts
  "basaku's status fill, border and ink, by scheme and family (basaku-goldens.edn, any seed)."
  (let [t (second (first (:seeds (clojure.edn/read-string (slurp "test/resources/basaku-goldens.edn")))))]
    (into {} (for [[sch i] schemes]
               [sch (mapv (fn [f] (into {} (for [part ["" "-border" "-ink"]] [part (get-in t [(keyword (str (name f) part)) i])])))
                          status-families)]))))

(defn- rule-turn
  "The rule's turn of family `k` toward a `brand` hex, written from its statement: half the
  hue difference from the light anchor, at most 15 degrees and half the narrower window;
  none for a brand under the just-noticeable chroma or more than 150 degrees away."
  [brand k]
  (let [[_ a b] (o/oklab brand) chroma (Math/sqrt (+ (* a a) (* b b)))
        half (fn [sch] (let [as (mapv hue (status-anchors sch))]
                         (/ (apply min (for [j (range 4) :when (not= j k)] (Math/abs (wrap (- (as j) (as k)))))) 2)))
        d (wrap (- (hue brand) (hue ((status-anchors :light) k))))]
    (if (or (< chroma 0.02) (> (Math/abs d) (Math/toRadians 150)))
      0.0
      (* (Math/signum d) (min (* 0.5 (Math/abs d)) (Math/toRadians 15) (* 0.5 (min (half :light) (half :dark))))))))

(defn- turned-hex [hex by]
  (let [[L a b] (o/oklab hex) ch (Math/sqrt (+ (* a a) (* b b))) h (+ (Math/atan2 b a) by)]
    (c/hex (c/rgb-at L ch [(Math/cos h) (Math/sin h)]))))

(deftest a-harmonized-status-colour-is-basakus-turned-by-the-rule
  ;; Where the engine says a family held its harmonized target, the fill must be basaku's
  ;; turned by the rule as written here — toward the brand, by half the difference, the same
  ;; in both schemes — and its border and ink turn with it: the border within the 1.66
  ;; degrees the boundary solve was measured to move it, held at 2; the ink, solved at 7.3
  ;; since 2026-12-12, within 3.50 in light (darker, where sRGB's steps move a hue further),
  ;; held at 4, and 1.54 in dark, held at 2 (measured then, declared with a margin). A family the search moved stays
  ;; near its target: measured at most ΔE 0.129 since the desaturated status states (0.101
  ;; before them: a greyer hover needs more room from the primary's), held at 0.14 (declared,
  ;; with a margin).
  (let [brand-of (fn [who] (if (map? who) (:primary who) who))
        rows (for [[who t] (all-themes) [sch i] schemes :let [rep (get-in (meta t) [:status sch])]
                   :when (#{:harmonized :moved} (:how rep)) k (range 4) :let [f (status-families k)]]
               (let [turn (if (= :harmonized (:how rep)) (rule-turn (brand-of who) k) 0.0)
                     base (get-in basaku-status-parts [sch k])]
                 {:who who :sch sch :f f :moved (contains? (:moved rep) f) :how (:how rep)
                  :target (turned-hex (base "") turn) :got (get-in t [f i])
                  :parts (for [part ["-border" "-ink"]]
                           [part (Math/toDegrees (Math/abs (wrap (- (hue (get-in t [(keyword (str (name f) part)) i])) (hue (base part)) turn))))])}))
        held  (filter #(and (= :harmonized (:how %)) (not (:moved %))) rows)
        moved (filter :moved rows)]
    (is (< 350 (count held)) (str "witness: harmonized families that held their target, " (count held)))
    (is (some #(> (Math/abs (rule-turn (brand-of (:who %)) (.indexOf status-families (:f %)))) (Math/toRadians 8)) held)
        "witness: some turned beyond 8 degrees")
    (is (= [] (take 6 (for [r held :when (not= (:target r) (:got r))] (select-keys r [:who :sch :f :target :got]))))
        "a family that held its target is basaku's turned by the rule")
    (is (= [] (take 6 (for [r held [part d] (:parts r) :when (> d (if (and (= "-ink" part) (= :light (:sch r))) 4.0 2.0))] [(:who r) (:sch r) (:f r) part (format "%.2f°" d)])))
        "its border and ink turn with it")
    (is (= [] (take 6 (for [r rows :when (not= (:moved r) (not= (:target r) (:got r)))] (select-keys r [:who :sch :f :moved :target :got]))))
        "the engine calls a family moved exactly when it is not its target")
    (is (< 50 (count moved)) "witness: families the search moved")
    (is (= [] (take 6 (for [r moved :let [d (o/delta-e (:target r) (:got r))] :when (> d 0.14)] [(:who r) (:sch r) (:f r) (format "%.3f" d)])))
        "a moved family stays near its target")))

(deftest every-corpus-palette-keeps-its-status-colours-apart-under-every-vision
  ;; basaku's gate measured here, not asked of it: every pair of the four fills, under each
  ;; vision (the simulation is anchored on Python-measured rows in brand_test), by the oracle.
  (let [simulate #'dev.arkaitz.uikit-base.brand/simulate
        sim (fn [hex v] (c/hex (simulate (c/parse-hex hex) v)))
        rows (for [[who t] (all-themes) [sch i] schemes]
               [who sch (apply min (for [a (range 4) b (range (inc a) 4) v [:normal :deuteranopia :protanopia :tritanopia]]
                                     (o/delta-e (sim (get-in t [(status-families a) i]) v) (sim (get-in t [(status-families b) i]) v))))])]
    (is (= (* 291 2) (count rows)) "witness: every corpus palette, both schemes")
    (is (= [] (take 6 (for [[who sch d] rows :when (< d 0.10)] [who sch (format "%.3f" d)])))
        "four status fills a ramp step apart under the four visions")))

(deftest a-grey-or-an-opposite-brand-turns-no-status-colour
  ;; A hue under the just-noticeable chroma is not seen; a brand nearly opposite a family
  ;; turns it neither way.
  ;; A grey brand's status may still move clear of its primary, never turn toward it.
  (doseq [grey ["#000000" "#808080" "#ffffff"] :let [t (@corpus/themes grey)] [sch _] schemes]
    (is (not= :harmonized (get-in (meta t) [:status sch :how])) (str grey " " sch " turns no status colour")))
  (is (some #(= :harmonized (get-in (meta (@corpus/themes %)) [:status :light :how])) ["#2563eb" "#0a7d3c"])
      "control: a coloured brand does")
  ;; The edge, CSS Color 4's just-noticeable chroma 0.02: a slate (0.041) and a cool grey
  ;; (0.023) are seen and turn; a zinc (0.014) is not, and does not.
  (doseq [[hex turns?] [["#64748b" true] ["#6b7280" true] ["#71717a" false]]]
    (is (= turns? (= :harmonized (get-in (meta (brand/theme {:primary hex})) [:status :dark :how])))
        (str hex (if turns? " is seen, and turns its dark status" " is not seen, and turns nothing"))))
  (let [t (@corpus/themes "#2563eb")]
    (is (= [(get-in basaku-status [:light 2]) (get-in basaku-status [:dark 2])] (:warning t))
        "#2563eb, opposite amber, leaves warning as it is")
    (is (not= (get-in basaku-status [:light 1]) (get-in t [:danger 0])) "witness: and turns danger")))

(deftest the-canvas-states-are-perceptible-and-the-pressed-one-sinks
  ;; User decisions 2026-11-26, from sample pages: a plain control's hover stands ΔE 0.05 from
  ;; its rest (surface-alt), away from the ink — darker in light, lighter in dark — and its
  ;; active a further 0.05, sinking: the darkest of the three in both schemes.
  (let [L #(first (o/oklab %))
        rows (for [[who t] (all-themes) [sch i] schemes
                   :let [[r h a] (map #(get-in t [% i]) [:surface-alt :surface-hover :surface-active])]]
               [who sch [r h a] (o/delta-e r h) (o/delta-e h a) (o/delta-e r a)
                (if (= sch :light) (< (L h) (L r)) (> (L h) (L r))) (< (L a) (min (L r) (L h)))])]
    (is (= (* 291 2) (count rows)) "witness: every theme, both schemes")
    (is (= [] (take 6 (for [[who sch hexes d1 d2 d3 away? sinks?] rows
                            :when (not (and (>= d1 0.05) (>= d2 0.05) (>= d3 0.05) away? sinks?))]
                        [who sch hexes (format "%.3f %.3f %.3f" d1 d2 d3) away? sinks?])))
        "rest, hover and active a step apart, the hover away from the ink, the active the deepest")
    ;; The active is its source — the hover in light, the rest in dark — moved in lightness
    ;; only, its hue and chroma kept: then its ΔE from the source is the lightness it moved.
    ;; Measured 0.0011 light and 0.0063 dark (the gamut trims a little chroma low down),
    ;; held at 0.002 and 0.0075.
    (is (= [] (take 6 (for [[who t] (all-themes) [sch i] schemes
                            :let [src (get-in t [(if (= sch :light) :surface-hover :surface-alt) i]) a (get-in t [:surface-active i])
                                  off (Math/abs (- (o/delta-e src a) (Math/abs (- (L a) (L src)))))]
                            :when (> off (if (= sch :light) 0.002 0.0075))]
                        [who sch src a (format "%.4f" off)])))
        "the active keeps its source's hue and chroma")))

(deftest no-stylesheet-paints-text-muted-subtle
  ;; Kept as basaku's, outside the AAA set, because nothing paints it (measured): the day
  ;; something does, it must be decided.
  (doseq [f ["resources/dev/arkaitz/uikit_base/public/kit.css" "resources/dev/arkaitz/uikit_base/public/ui-utilities.css"]]
    (is (not (re-find #"--ui-text-muted-subtle" (slurp f))) f)))
