(ns dev.arkaitz.uikit-base.brand
  "A whole accessible palette, light and dark, from one brand colour: a port of basaku's
  `brandTheme` (`src/css/brand.zig`, with `state_colors.zig` and `boundary.zig`) at
  basaku 97024284, kept line for line — floating-point order included — so it answers
  the same hex for every token (CLAUDE.md, rule 2).

  Its options are basaku's colour ones: `:presence` (`:calm`, the default, `:balanced`,
  `:vivid`, brand.zig:56-75), a `:secondary` and a `:tertiary` seed (derived from the
  primary when absent, brand.zig:667-685), and `:elevation`'s dark tonal tiers (`:flat`,
  `:normal`, the default, `:raised`, personality.zig:332-352). Every contrast-critical role
  is solved against the surfaces it is audited on, as in basaku.

  `cvd-ok?` is basaku's status-separability gate, which there fires at compile time; it
  is a check on the derivation, never part of it."
  (:require [dev.arkaitz.uikit-base.color :as c]))

(def ^:private white [255 255 255])

;; ── Canvas calibration (brand.zig:42-54) ─────────────────────────────────
(def ^:private cap-light 0.052)
(def ^:private cap-dark 0.060)
(def ^:private bg-l-light 0.952)
(def ^:private su-l-light 0.935)
(def ^:private sa-l-light 0.925)
(def ^:private sh-l-light 0.905)
(def ^:private bg-l-dark 0.300)
(def ^:private sa-l-dark 0.327)
(def ^:private su-l-dark 0.350)
(def ^:private sh-l-dark 0.390)

;; Presence: the canvas chroma multiplier and the lightness dips (brand.zig:62-75).
(def ^:private presences
  {:calm     {:cmult 1.0 :dip-l 0.0 :dip-d 0.0}
   :balanced {:cmult 1.8 :dip-l 0.050 :dip-d 0.012}
   :vivid    {:cmult 2.8 :dip-l 0.100 :dip-d 0.028}})

;; Elevation's dark tonal deltas (personality.zig:337-352).
(def ^:private tonals
  {:flat   {:low 0.0 :mid 0.0 :high 0.0}
   :normal {:low 0.04 :mid 0.08 :high 0.12}
   :raised {:low 0.06 :mid 0.10 :high 0.12}})

(defn- cap-mult
  "Green/cyan tint a near-white field far more than blue/violet at equal chroma, so the
  canvas cap is equalised for perceived presence."
  ^double [^double hue-deg]
  (cond (and (>= hue-deg 140.0) (<= hue-deg 205.0)) 0.62
        (and (> hue-deg 205.0) (<= hue-deg 255.0)) 0.95
        (and (> hue-deg 255.0) (<= hue-deg 335.0)) 1.25
        :else 1.0))

(defn- lab-hue-chroma [rgb]
  (let [lab (c/srgb->oklab rgb)] [lab (c/hue-of lab) (c/chroma-of lab)]))

;; ── state_colors.zig ─────────────────────────────────────────────────────
(def ^:private step-l 0.07)
(def ^:private aa-normal 4.5)
(def ^:private aaa 7.0)

(defn- clamp ^double [^double x ^double lo ^double hi] (cond (< x lo) lo (> x hi) hi :else x))

(defn- distance
  "ΔE_OK, the Euclidean distance of two colours in OKLab."
  ^double [a b]
  (let [[la aa ba] (c/srgb->oklab a)
        [lb ab bb] (c/srgb->oklab b)
        dl (- la lb) da (- aa ab) db (- ba bb)]
    (Math/sqrt (+ (+ (* dl dl) (* da da)) (* db db)))))

;; Improved from basaku (user decision 2026-11-26): a state is a step the eye sees, not a
;; fixed lightness offset. Each step clears basaku's own ramp step in OKLab (the status
;; separability floor), on the colours as they will be written; basaku's 0.07 alone left a dark fill's hover at 0.073
;; and unseen (danger, measured).
(def ^:private state-delta-e 0.10)
(def ^:private max-step 0.30)

(defn- perceptible?
  "ΔE_OK alone: the solver moves lightness only, from a step of `step-l` up, so a step
  that clears the ΔE also clears basaku's lightness step (palette_test measures both)."
  [a b]
  (>= (distance a b) state-delta-e))

(defn- state-solve*
  "`state-solve`'s answer, or nil when no step does."
  [base on preferred-sign floor]
  (let [[lab h ch] (lab-hue-chroma base)
        L      (double (first lab))
        ways   [[preferred-sign preferred-sign] [(- preferred-sign) (- preferred-sign)]
                [(- preferred-sign) preferred-sign] [preferred-sign (- preferred-sign)]]
        at     (fn [l] (when (<= 0.05 l 0.95) (c/rgb-at l ch h)))
        ok     (fn [tone] (and tone (>= (c/contrast tone on) floor)))]
    (first (for [[hover-sign active-sign] ways
                    d (range 0 (inc (Math/round (/ (- max-step step-l) 0.005))))
                    :let [step  (+ step-l (* 0.005 (double d)))
                          hl    (+ L (* hover-sign step))
                          al    (if (= hover-sign active-sign) (+ L (* 2.0 hover-sign step)) (+ L (* active-sign step)))
                          hover (at hl) active (at al)]
                    :when (and (ok hover) (ok active) (perceptible? base hover) (perceptible? hover active) (perceptible? base active))]
                {:hover hover :active active}))))

(defn- state-solve
  "Hover and active of `base` under its ink `on`: the smallest step, from basaku's, at which
  each step — rest to hover, hover to active, and rest to active, which an outline button
  paints — is perceptible and both keep `floor`. Light deepens and dark brightens (`preferred-sign`),
  else the other way, else the hover goes one way and the active through the rest to the
  other, for a fill with room for one step on each side and two on neither. Throws when no
  step does, rather than answering a state nobody sees."
  [base on preferred-sign floor]
  (or (state-solve* base on preferred-sign floor)
      (throw (ex-info "uikit-base: no hover and active of this fill are both perceptible and legible"
                      {:base (c/hex base) :on (c/hex on) :floor floor}))))

(defn- state-pair
  "Hover and active, light and dark: light deepens, dark brightens, unless the ladder lacks
  room that way."
  [{bl :light bd :dark} {ol :light od :dark} floor]
  (let [l (state-solve bl ol -1.0 floor) d (state-solve bd od 1.0 floor)]
    {:hover {:light (:hover l) :dark (:hover d)} :active {:light (:active l) :dark (:active d)}}))

;; ── boundary.zig ─────────────────────────────────────────────────────────
(def ^:private boundary-target 3.3)
(def ^:private ring-pair-target (+ 9.0 0.3))
(def ^:private halo-light [255 255 255])
(def ^:private halo-dark [0 0 0])

(defn- ring-for [h chroma seed-l halo]
  (c/tone-for-contrast h chroma halo ring-pair-target :nearest seed-l))

(defn- worst-against ^double [tone surfaces]
  (reduce (fn [^double w s] (min w (c/contrast tone s))) Double/MAX_VALUE surfaces))

(defn- boundary-solve-to
  "The nearest tone of the hue clearing `floor` against every surface; a fill that
  already does is its own boundary, since re-deriving it would desaturate it."
  [h chroma fill surfaces floor]
  (if (>= (worst-against fill surfaces) floor)
    fill
    (let [ch     (min (double chroma) 0.16)
          fill-l (double (first (c/srgb->oklab fill)))
          found  (first (for [d (range 100)
                              :let [off (/ (double d) 100.0)]
                              [k l] [[0 (- fill-l off)] [1 (+ fill-l off)]]
                              :when (not (and (zero? d) (= k 1)))
                              :when (not (or (< l 0.02) (> l 0.98)))
                              :let [tone (c/rgb-at l ch h)]
                              :when (>= (worst-against tone surfaces) floor)]
                          tone))]
      (or found
          (let [lo (c/rgb-at 0.02 ch h) hi (c/rgb-at 0.98 ch h)]
            (if (> (worst-against hi surfaces) (worst-against lo surfaces)) hi lo))))))

(defn- boundary-solve [h chroma fill surfaces]
  (boundary-solve-to h chroma fill surfaces boundary-target))

;; ── Status families (brand.zig:180-436) ──────────────────────────────────
(def ^:private status-target 7.3)
(def ^:private status-fallback 4.8)
(def ^:private ladder-lo 0.40)
(def ^:private ladder-hi 0.80)

(def ^:private status-seeds
  "success, danger, warning, info: hue and chroma come from these, lightness from the ladder.
  basaku's, seed-independent; the anchors a brand's own status colours are solved from."
  [{:light [0x15 0x80 0x3d] :dark [0x4a 0xde 0x80]}
   {:light [0xdc 0x26 0x26] :dark [0xf8 0x71 0x71]}
   {:light [0xf5 0x9e 0x0b] :dark [0xfb 0xbf 0x24]}
   {:light [0x0e 0x74 0x90] :dark [0x22 0xd3 0xee]}])

(def ^:private status-names [:success :danger :warning :info])

(defn- status-ink [h base side]
  (let [ink (c/tone-for-contrast h 0.06 base status-target side 0.22)]
    (if (>= (c/contrast ink base) status-target)
      ink
      (c/tone-for-contrast h 0.025 base status-fallback side 0.22))))

(defn- natural-peak
  "The lightness where the hue carries most chroma: the chroma asked for is beyond any
  gamut, so `rgb-at` clamps it to what the hue can hold there."
  [h]
  (reduce (fn [[^double best-l ^double best-c :as best] i]
            (let [l  (/ (double i) 100.0)
                  ch (c/chroma-of (c/srgb->oklab (c/rgb-at l 0.4 h)))]
              (if (> ch best-c) [l ch] best)))
          [0.5 0.0]
          (range 6 97)))

(defn- ladder-slots
  "Each family's rung, ranked by natural peak; the index breaks a total tie so the
  ranking is a permutation."
  [seeds scheme]
  (let [peaks (mapv #(natural-peak (c/hue-of (c/srgb->oklab (scheme %)))) seeds)
        n     (count peaks)
        span  (double (dec n))]
    (vec (for [i (range n)
               :let [[li ci] (peaks i)
                     rank (count (for [j (range n)
                                       :when (not= j i)
                                       :let [[lj cj] (peaks j)]
                                       :when (or (< lj li)
                                                 (and (== lj li) (or (< cj ci) (and (== cj ci) (< j i)))))]
                                   j))]]
           (+ ladder-lo (/ (* (- ladder-hi ladder-lo) (double rank)) span))))))

(defn- place-at-slot
  "The lightness nearest the rung that still clears the target with some ink."
  [h chroma ^double slot]
  (let [ch (min (double chroma) 0.16)]
    (or (first (for [d (range 40)
                     :let [off (/ (double d) 100.0)]
                     [k l] [[0 (- slot off)] [1 (+ slot off)]]
                     :when (not (and (zero? d) (= k 1)))
                     :when (not (or (< l 0.06) (> l 0.96)))
                     :let [fill (c/rgb-at l ch h)]
                     side [:lightest :darkest]
                     :let [ink (c/tone-for-contrast h 0.06 fill status-target side 0.5)]
                     :when (>= (c/contrast fill ink) status-target)]
                 {:fill fill :ink ink :side side}))
        (let [fill (c/rgb-at slot ch h)]
          {:fill fill :ink (status-ink h fill :lightest) :side :lightest}))))

(def ^:private status-hover-step
  "How far a status fill's hover stands from it (user decision 2026-11-26, from a live look
  in the browser): a desaturation of 0.12 reads as clearly as the brand's lightness steps;
  warning's amber reads a desaturation as a smaller change, so its hover is also moved away
  from its ink, to 0.17."
  {:success 0.12 :danger 0.12 :warning 0.17 :info 0.12})

(defn- desaturated
  "`fill` at its own lightness and hue with less chroma, the least that stands `step` from
  it; nil when even its grey does not."
  [fill step]
  (let [[L a b] (c/srgb->oklab fill) ch (Math/sqrt (+ (* a a) (* b b)))]
    (when (> ch 1e-6)
      (let [hu [(/ a ch) (/ b ch)]]
        (first (for [i (range 1 (inc (long (Math/ceil (/ ch 0.001)))))
                     :let [x (c/rgb-at L (max 0.0 (- ch (* 0.001 i))) hu)]
                     :when (>= (distance fill x) step)]
                 x))))))

(defn- stepped
  "`from` moved in lightness toward `away` (1 lighter, -1 darker), its chroma and hue kept,
  the least that stands `step` from every colour of `others`; nil when the range ends first."
  [from away step others]
  (let [[L a b] (c/srgb->oklab from) ch (Math/sqrt (+ (* a a) (* b b)))
        hu (if (< ch 1e-6) [1.0 0.0] [(/ a ch) (/ b ch)])]
    (first (for [i (range 1 501) :let [l (+ L (* away 0.002 i))] :while (<= 0.0 l 1.0)
                 :let [x (c/rgb-at l ch hu)]
                 :when (every? #(>= (distance % x) step) others)]
             x))))

(defn- desaturated-states
  "A status fill's hover and active by our rule (user decision 2026-11-26): the hover is the
  fill desaturated at its own lightness, `status-hover-step` from it (or a perceptible step,
  where it has no more chroma), and warning's is then moved away from its ink to its step;
  the active is a lightness step further from the ink, perceptible from both. Each reads
  `extreme` at the status target. Nil when the fill has too little chroma, its active no
  room before the end of the range, or a state would lose the ink: the lightness ladder
  serves those instead. `away` is 1 when the ink is darker than the fill, -1 when lighter."
  [fill family away extreme]
  (let [step (status-hover-step family)]
    (when-let [d (or (desaturated fill (min step 0.12)) (desaturated fill state-delta-e))]
      (let [hover  (if (> step 0.12) (stepped d away step [fill]) d)
            active (when hover (stepped hover away state-delta-e [hover fill]))]
        (when (and hover active (every? #(>= (c/contrast % extreme) status-target) [hover active]))
          {:hover hover :active active})))))

(defn- with-states
  "A status fill's hover and active, and the ink all three are read in. Improved from
  basaku (user decisions 2026-11-26): the states are `desaturated-states`, or for a fill
  with too little chroma the lightness ladder's, solved under the strongest ink of the
  polarity; the ink is then basaku's own choice made against the state it reads worst on."
  [h fill ink side sign family]
  (let [dark?   (< (double (first (c/srgb->oklab ink))) (double (first (c/srgb->oklab fill))))
        extreme (c/tone-for-contrast h 0.06 fill status-target (if dark? :darkest :lightest) 0.5)
        {:keys [hover active]} (or (desaturated-states fill family (if dark? 1.0 -1.0) extreme)
                                   (state-solve fill extreme sign status-target))
        worst   (apply min-key #(c/contrast % extreme) [fill hover active])]
    {:fill fill :hover hover :active active :ink (c/tone-for-contrast h 0.06 worst status-target side 0.5)}))

(defn- status-pair [seeds index slots-l slots-d]
  (let [seed  (seeds index)
        place (fn [scheme slots sign]
                (let [[_ h ch] (lab-hue-chroma (seed scheme))
                      {:keys [fill ink side]} (place-at-slot h ch (slots index))]
                  (with-states h fill ink side sign (status-names index))))
        light (place :light slots-l -1.0)
        dark  (place :dark slots-d 1.0)
        both  (fn [k] {:light (k light) :dark (k dark)})]
    {:base (both :fill) :on (both :ink) :hover (both :hover) :active (both :active)}))

(def ^:private status-of
  "The four status families solved from their `seeds`, once per set of seeds: the same set
  answers the same families, so each is solved on first use and kept."
  (memoize (fn [seeds]
             (let [sl (ladder-slots seeds :light) sd (ladder-slots seeds :dark)]
               (mapv #(status-pair seeds % sl sd) (range (count seeds)))))))

(defn- status-against
  "Borders or inks of the four families: a relationship with the seed's canvas."
  [seeds status surfaces-l surfaces-d floor]
  (mapv (fn [seed {:keys [base]}]
          (let [solve (fn [scheme surfaces]
                        (let [[_ h ch] (lab-hue-chroma (seed scheme))]
                          (boundary-solve-to h ch (base scheme) surfaces floor)))]
            {:light (solve :light surfaces-l) :dark (solve :dark surfaces-d)}))
        seeds status))

;; ── CVD gate (cvd.zig, brand.zig:438-513) ────────────────────────────────
(def ^:private rgb->lms [[17.8824 43.5161 4.11935] [3.45565 27.1554 3.86714] [0.0299566 0.184309 1.46709]])
(def ^:private lms->rgb [[0.080944 -0.130504 0.116721] [-0.0102485 0.0540194 -0.113615] [-0.000365294 -0.00412163 0.693513]])
(def ^:private projections
  {:deuteranopia [[1.0 0.0 0.0] [0.494207 0.0 1.24827] [0.0 0.0 1.0]]
   :protanopia   [[0.0 2.02344 -2.52581] [0.0 1.0 0.0] [0.0 0.0 1.0]]
   :tritanopia   [[1.0 0.0 0.0] [0.0 1.0 0.0] [-0.395913 0.801109 0.0]]})
(def ^:private visions [:normal :deuteranopia :protanopia :tritanopia])
(def ^:private status-separability-floor 0.10)

(defn- apply-m [m [v0 v1 v2]]
  (mapv (fn [[m0 m1 m2]] (+ (+ (* (double m0) v0) (* (double m1) v1)) (* (double m2) v2))) m))

(defn- to-byte ^long [^double x]
  (let [g (* (c/linear->gamma (/ (clamp x 0.0 255.0) 255.0)) 255.0)]
    (long (Math/floor (+ (clamp g 0.0 255.0) 0.5)))))

(defn- simulate [rgb vision]
  (if (= vision :normal)
    rgb
    (let [lin (mapv #(* (c/gamma->linear (/ (double %) 255.0)) 255.0) rgb)]
      (mapv to-byte (apply-m lms->rgb (apply-m (projections vision) (apply-m rgb->lms lin)))))))

(defn cvd-ok?
  "Whether a theme's four status fills stay at least a full ramp step (0.10 in OKLab) apart,
  pairwise, under normal vision and the three dichromacies, in both schemes — the promise
  contrast cannot make, since it is blind to hue. `tokens` is what `theme` answers;
  `false` means the solver regressed."
  [tokens]
  (let [fills (mapv (fn [n] (mapv c/parse-hex (get tokens n))) status-names)]
    (every? (fn [i]
              (let [ds (for [a (range (count fills)) b (range (inc a) (count fills)) v visions]
                         (distance (simulate (get-in fills [a i]) v) (simulate (get-in fills [b i]) v)))]
                (and (= 24 (count ds)) (>= (reduce min ds) status-separability-floor))))
            [0 1])))

;; ── Status harmonized with the brand (user decision 2026-11-26) ──────────
;; Our own rule, not a look to match: deterministic from the primary, at AAA. Each family is
;; turned toward the primary's hue, each of its states kept clear of the primary at rest
;; (user decision 2026-11-26: a status button must never look like the primary one beside it,
;; whatever state it is in; two passing states of different buttons never meet), apart from
;; the other families under every vision; where that cannot hold, the family keeps basaku's
;; colour and the build says so.

(def ^:private pull-max
  "The most a status hue turns toward the brand: Material Color Utilities' `Blend.harmonize`
  cap, with its half-the-difference rule."
  (Math/toRadians 15.0))

(def ^:private pull-opposite
  "Beyond this the brand sits nearly opposite the family, where the short way round flips
  between schemes: no turn."
  (Math/toRadians 150.0))

(def ^:private seen-chroma
  "A hue whose chroma is under CSS Color 4's ΔE_OK just-noticeable difference is not seen,
  so a grey brand turns nothing."
  0.02)

(def ^:private status-window
  "How much of its half-gap to the nearest other family a status hue may use: half, so the
  family keeps its name (user decision 2026-11-26, from the sample pages)."
  0.5)

(def ^:private status-rounds
  "The joint search's bound: each round moves one family, and four families never need more
  than a few; past this the brand is reported instead."
  12)

(defn- angle ^double [rgb] (let [[_ a b] (c/srgb->oklab rgb)] (Math/atan2 b a)))

(defn- wrap-angle ^double [^double x]
  (- (mod (+ x Math/PI) (* 2.0 Math/PI)) Math/PI))

(def ^:private anchor-angles
  "Each family's anchor hue, by scheme: basaku's light and dark seeds differ in hue."
  {:light (mapv #(angle (:light %)) status-seeds) :dark (mapv #(angle (:dark %)) status-seeds)})

(def ^:private half-gaps
  "Half the gap from each family's anchor to its nearest other family's, by scheme: its
  window is a share of this, centred on its own anchor."
  (update-vals anchor-angles
               (fn [as] (vec (for [k (range (count as))]
                               (/ (apply min (for [j (range (count as)) :when (not= j k)]
                                               (Math/abs (wrap-angle (- (as j) (as k))))))
                                  2.0))))))

(defn- pull
  "How far family `k` turns toward a brand whose hue is `brand-angle` and chroma
  `brand-chroma`: half the difference, within the cap and the family's window; none for a
  grey brand or one nearly opposite. The same in both schemes: measured from the light
  anchor, within the narrower of the two windows."
  ^double [^double brand-angle ^double brand-chroma k]
  (let [d (wrap-angle (- brand-angle ((:light anchor-angles) k)))]
    (if (or (< brand-chroma seen-chroma) (> (Math/abs d) pull-opposite))
      0.0
      (* (Math/signum d) (min (* 0.5 (Math/abs d)) pull-max
                              (* status-window (min ((:light half-gaps) k) ((:dark half-gaps) k))))))))

(defn- as-shipped [rgb] (c/parse-hex (c/hex rgb)))

(defn- turned [rgb ^double by]
  (let [[L a b] (c/srgb->oklab rgb) ch (Math/sqrt (+ (* a a) (* b b))) h (+ (Math/atan2 b a) by)]
    (c/rgb-at L ch [(Math/cos h) (Math/sin h)])))

(defn- status-family-at
  "A status family on `fill`: an ink at the status target on either side, as `place-at-slot`
  takes it, and the states `with-states` solves; nil when the fill has neither."
  [fill sign family]
  (let [[_ h _] (lab-hue-chroma fill)]
    (first (for [side [:lightest :darkest]
                 :let [ink (c/tone-for-contrast h 0.06 fill status-target side 0.5)]
                 :when (>= (c/contrast fill ink) status-target)
                 :let [w (try (with-states h fill ink side sign family)
                              (catch clojure.lang.ExceptionInfo _ nil))]
                 :when w]
             w))))

(defn- clear-of?
  "Whether a family's fill, hover and active, as shipped, each stand a perceptible step from
  every colour of `avoid`."
  [w avoid]
  (every? (fn [t] (every? #(>= (distance (as-shipped t) %) state-delta-e) avoid))
          [(:fill w) (:hover w) (:active w)]))

(defn- apart?
  "Whether family `k` stands a ramp step from every other under every vision (`cvd-ok?`'s
  floor), as shipped."
  [fams k]
  (every? (fn [j] (every? (fn [v] (>= (distance (simulate (as-shipped (:fill (fams k))) v)
                                                (simulate (as-shipped (:fill (fams j))) v))
                                      status-separability-floor))
                          visions))
          (remove #{k} (range (count fams)))))

(defn- in-window?
  "Whether family `k`'s fill, as shipped, keeps its name in `scheme`: its hue no further from
  that scheme's anchor than its window, plus however far basaku's own fill `today` already
  stood from it (the ladder and the gamut move a hue a little)."
  [w k scheme today]
  (let [a ((scheme anchor-angles) k)
        off #(Math/abs (wrap-angle (- (angle (as-shipped %)) a)))]
    (<= (off (:fill w)) (+ (* status-window ((scheme half-gaps) k)) (off today)))))

(defn- candidates
  "The fills family `k` may take near `target` in `scheme`, nearest first: its hue within
  its window around that scheme's anchor, lightness within 0.15 in steps of 0.01, chroma
  down to 70 %."
  [target k scheme]
  (let [[L0 a0 b0] (c/srgb->oklab target)
        C0 (Math/sqrt (+ (* a0 a0) (* b0 b0))) h0 (Math/atan2 b0 a0)]
    (map second
         (sort-by first
                  (for [dh (range -30.0 30.01 2.5)
                        :let [h (+ h0 (Math/toRadians dh))]
                        :when (<= (Math/abs (wrap-angle (- h ((scheme anchor-angles) k)))) (* status-window ((scheme half-gaps) k)))
                        dl (range -0.15 0.1501 0.01) dc [0.0 -0.02 -0.04 -0.06]
                        :let [L (+ L0 dl) ch (+ C0 dc)]
                        :when (and (< 0.05 L 0.95) (>= ch (* 0.7 C0)))
                        :let [rgb (c/rgb-at L ch [(Math/cos h) (Math/sin h)])]]
                    [(distance rgb target) rgb])))))

(defn- status-solve
  "The four families nearest `targets` that hold every constraint — each in its window
  around basaku's fill `today`, clear of the primary, apart from the others — and the names
  of those the search had to move off their target, by a joint search that
  moves the first family breaking one to its nearest candidate that holds them, the others
  fixed, for at most `status-rounds` rounds; nil when none does."
  [targets today avoid scheme sign]
  (let [init (vec (map-indexed #(status-family-at %2 sign (status-names %1)) targets))]
    (when (every? some? init)
      (let [bad? (fn [fams k] (not (and (in-window? (fams k) k scheme (today k))
                                        (clear-of? (fams k) avoid) (apart? fams k))))]
        (loop [fams init round 0]
          (let [k (first (filter #(bad? fams %) (range (count fams))))]
            (cond (nil? k) {:fams fams
                            :moved (set (for [j (range (count fams))
                                              :when (not= (c/hex (:fill (fams j))) (c/hex (:fill (init j))))]
                                          (status-names j)))}
                  (>= round status-rounds) nil
                  :else (when-let [w (first (for [rgb (candidates (targets k) k scheme)
                                                  ;; the fill's own checks first, the states' last: they cost
                                                  :let [bare {:fill rgb :hover rgb :active rgb}]
                                                  :when (and (in-window? bare k scheme (today k))
                                                             (clear-of? bare avoid) (apart? (assoc fams k bare) k))
                                                  :let [w (status-family-at rgb sign (status-names k))] :when w
                                                  :when (not (bad? (assoc fams k w) k))]
                                              w))]
                          (recur (assoc fams k w) (inc round))))))))))

(def ^:private status-for
  "The four status families for a primary, as `status-of` shapes them, and a report of each
  scheme: `:harmonized` (turned toward the brand), `:moved` (kept near basaku's colours,
  moved the least to clear the primary), or `:kept` (basaku's, with the primary tokens a
  family stands too near and how far), and in `:moved` the families the search moved off
  their target. `primary` is the primary's fill at rest
  by scheme. Solved once per primary."
  (memoize
   (fn [brand-rgb primary]
     (let [[_ ba bb] (c/srgb->oklab brand-rgb)
           b-angle (Math/atan2 bb ba) b-chroma (Math/sqrt (+ (* ba ba) (* bb bb)))
           today (status-of status-seeds)
           turns (mapv #(pull b-angle b-chroma %) (range (count status-seeds)))
           solve (fn [scheme sign]
                   (let [avoid [(as-shipped (primary scheme))]
                         now   (mapv (fn [f] {:fill (get-in f [:base scheme]) :hover (get-in f [:hover scheme])
                                              :active (get-in f [:active scheme]) :ink (get-in f [:on scheme])})
                                     today)
                         harm  (when (some #(not (zero? %)) turns)
                                 (status-solve (mapv #(turned (:fill %1) %2) now turns) (mapv :fill now) avoid scheme sign))
                         moved (when-not harm (status-solve (mapv :fill now) (mapv :fill now) avoid scheme sign))]
                     (cond harm  {:fams (:fams harm) :how :harmonized :moved (:moved harm)}
                           moved {:fams (:fams moved) :how (if (empty? (:moved moved)) :kept :moved) :moved (:moved moved)}
                           :else {:fams now :how :kept
                                  :clashes (vec (for [k (range (count now)) :when (not (clear-of? (now k) avoid))
                                                      [token t] (map vector [:primary] avoid)
                                                      :let [d (apply min (map #(distance (as-shipped (% (now k))) t) [:fill :hover :active]))]
                                                      :when (< d state-delta-e)]
                                                  [(status-names k) token d]))})))
           light (solve :light -1.0)
           dark  (solve :dark 1.0)
           fam   (fn [k] (let [l ((:fams light) k) d ((:fams dark) k)]
                           {:base {:light (:fill l) :dark (:fill d)} :on {:light (:ink l) :dark (:ink d)}
                            :hover {:light (:hover l) :dark (:hover d)} :active {:light (:active l) :dark (:active d)}}))]
       {:families (mapv fam (range (count status-seeds)))
        :report {:light (dissoc light :fams) :dark (dissoc dark :fams)}}))))

;; ── Accent tracks (brand.zig:515-564) ────────────────────────────────────
(defn- track-states
  "A brand fill's hover and active at AAA under basaku's ink (user decision 2026-11-26). A
  fill too near an end of the range for two perceptible steps that keep the ink is moved,
  the least from its tone, in steps of 0.005, to the first that has them; the fill is
  answered too, moved or not."
  [h base ink sign]
  (let [L         #(double (first (c/srgb->oklab %)))
        [_ _ bch] (lab-hue-chroma base)]
    (or (first (for [i (range 0 121) d (if (zero? i) [0] [i (- i)])
                     :let [l (+ (L base) (* 0.005 d))] :when (or (zero? d) (<= 0.05 l 0.95))
                     :let [b (if (zero? d) base (c/rgb-at l bch h))]
                     :when (>= (c/contrast b ink) aaa)
                     :let [st (state-solve* b ink sign aaa)] :when st]
                 (assoc st :base b)))
        (assoc (state-solve base ink sign aaa) :base base))))

(defn- track
  "A brand family's fill, its light and dark variants and their inks, and, with `states?`,
  the fill's hover and active. Tertiary's states are painted by nothing (measured), so its
  fill is never moved to make room for them."
  [h chroma ref-l states?]
  (let [ref-l (double ref-l)
        ch          (min (double chroma) 0.16)
        eval-l      (if (> ref-l 0.7) ref-l (min ref-l 0.5))
        rep         (c/rgb-at eval-l ch h)
        pol-l       (c/best-polarity rep h)
        base-l      (c/tone-for-contrast h ch pol-l aaa :nearest ref-l)
        lightc      (min ch 0.11)
        plight-l    (c/rgb-at 0.86 lightc h)
        on-plight-l (c/tone-for-contrast h (min ch 0.06) plight-l aaa :darkest 0.22)
        pdark-l     (c/tone-for-contrast h ch white aaa :nearest (min ref-l 0.42))
        ink-d       (c/rgb-at 0.22 (min ch 0.10) h)
        base-d      (c/tone-for-contrast h ch ink-d aaa :nearest 0.72)
        plight-d    (c/rgb-at 0.80 lightc h)
        on-plight-d (c/tone-for-contrast h (min ch 0.06) plight-d aaa :darkest 0.22)
        pdark-d     (c/tone-for-contrast h ch white aaa :lightest 0.5)
        st-l        (if states? (track-states h base-l pol-l -1.0) {:base base-l})
        st-d        (if states? (track-states h base-d ink-d 1.0) {:base base-d})
        base        {:light (:base st-l) :dark (:base st-d)}
        on          {:light pol-l :dark ink-d}]
    (merge {:base base :on on
            :light {:light plight-l :dark plight-d}
            :on-light {:light on-plight-l :dark on-plight-d}
            :dark {:light pdark-l :dark pdark-d}
            :on-dark {:light white :dark white}}
           (when states?
             {:hover {:light (:hover st-l) :dark (:hover st-d)} :active {:light (:active st-l) :dark (:active st-d)}}))))

(defn- brand-border [{bl :light bd :dark} surfaces-l surfaces-d]
  (let [[_ hl cl] (lab-hue-chroma bl)
        [_ hd cd] (lab-hue-chroma bd)]
    {:light (boundary-solve hl cl bl surfaces-l)
     :dark  (boundary-solve hd cd bd surfaces-d)}))

(defn- v [l d] {:light l :dark d})

(defn- verified
  "The house target when it is reached, else the fallback: the solver answers its start
  tone unchecked when the target is out of reach."
  [try-tone against target fallback]
  (if (>= (c/contrast try-tone against) target) try-tone (fallback)))

(defn- tiers-for-aaa
  "Elevation's dark tiers, improved from basaku (user decision 2026-11-26, AAA text with its
  hierarchy kept, the dark tiers compressed for it): the kit paints body text on the
  highest tier (a pressed button), and dark body text stands a perceptible step below the
  emphasis at the top of the range, so the highest is lowered, from basaku's delta in steps
  of 0.005, until that body text `ref` reads it at 7:1. The lower two shrink by the same
  ratio, so the tiers keep their order and their proportions."
  [{:keys [low mid high]} base-l cc h ref]
  (let [reads? (fn [d] (>= (c/contrast ref (c/rgb-at (+ (double base-l) (double d)) cc h)) aaa))
        high'  (or (first (filter reads? (map #(- (double high) (* 0.005 %)) (range (inc (Math/round (/ (double high) 0.005)))))))
                   0.0)
        k      (if (pos? (double high)) (/ high' (double high)) 1.0)]
    {:low (* k (double low)) :mid (* k (double mid)) :high high'}))

(defn- ground-for-aaa
  "The dark hover ground, lowered from basaku's lightness in steps of 0.005 until the dark
  body text `ref` reads it at 7:1, never below the surface it is the hover of; nil when no
  such ground exists."
  [l floor-l cc h ref]
  (first (for [i (range 0 200) :let [x (- (double l) (* 0.005 i))] :while (>= x (double floor-l))
               :let [t (c/rgb-at x cc h)] :when (>= (c/contrast ref t) aaa)] t)))

(def ^:private muted-step-dark
  "The least distance dark muted text stands from dark body text: CSS Color 4's ΔE_OK
  just-noticeable difference (user decision 2026-11-26: a smaller muted→body step in dark)."
  0.02)

(def ^:private canvas-step
  "How far a canvas control's hover stands from its rest, and its active from its hover
  (user decision 2026-11-26, from a sample page): half a fill's state step, as a ground the
  size of a page region reads a smaller change."
  0.05)

(defn- dark-canvas-at
  "The dark canvases and muted text with every canvas lowered by `k` from basaku's lightness,
  when they hold the ladder — muted text reads 7:1 on the lightest of background, surface,
  surface-alt and the hover ground, and stands `muted-step-dark` below body text
  `body-ref`, and the hover ground stands `canvas-step` from surface-alt — else nil. The
  hover ground keeps its place above the surface, lowered only where body text needs it."
  [k cc h body-ref]
  (let [k  (double k)
        bg (c/rgb-at (- bg-l-dark k) cc h)
        su (c/rgb-at (- su-l-dark k) cc h)
        sa (c/rgb-at (- sa-l-dark k) (* cc 1.05) h)
        sh (ground-for-aaa (- sh-l-dark k) (- su-l-dark k) (* cc 1.05) h body-ref)]
    (when (and sh (>= (distance sa sh) canvas-step))
      (let [worst (max-key c/luminance bg su sa sh)
            tm    (c/tone-for-contrast h 0.035 worst aaa :darkest 0.74)]
        (when (and (>= (c/contrast tm worst) aaa)
                   (< (c/luminance tm) (c/luminance body-ref))
                   (>= (distance tm body-ref) muted-step-dark))
          {:k k :su-l (- su-l-dark k) :bg bg :su su :sa sa :sh sh :tm tm})))))

(defn- dark-canvas
  "The dark canvas, improved from basaku (user decision 2026-11-26: AAA for muted text on
  every ground the kit paints it on or under, the dark canvas darkened for it): the least
  lowering, from the presence's dip `dd` in steps of 0.005, at which `dark-canvas-at` holds
  the ladder."
  [dd cc h body-ref]
  (or (some #(dark-canvas-at (+ (double dd) (* 0.005 %)) cc h body-ref) (range 0 61))
      (throw (ex-info "uikit-base: no dark canvas holds muted text at 7:1 a step below body text" {:hue h}))))

(defn- stronger
  "A tone of `h` and `chroma` a perceptible step (`state-delta-e`) from `tone` in lightness
  direction `sign`, or the end of the tone range when there is no such step."
  [tone h chroma sign]
  (let [L (double (first (c/srgb->oklab tone)))]
    (or (first (for [i (range 1 201) :let [l (+ L (* sign 0.005 i))] :while (<= 0.0 l 1.0)
                     :let [t (c/rgb-at l chroma h)] :when (>= (distance tone t) state-delta-e)] t))
        (c/rgb-at (if (pos? sign) 1.0 0.0) chroma h))))

(defn- darker [a b] (min-key c/luminance a b))

(defn- seed-of [k hex]
  (or (c/parse-hex hex) (throw (ex-info (str "the " (name k) " must be a #rrggbb colour") {k hex}))))

(defn theme
  "The 72 tokens of basaku's `brandTheme` and `:surface-active` for `{:primary \"#rrggbb\"}` and its colour
  options — `:secondary`, `:tertiary`, `:presence`, `:elevation` — as keyword →
  `[\"#light\" \"#dark\"]`."
  [{:keys [primary secondary tertiary presence elevation] :or {presence :calm elevation :normal}}]
  (let [seed (seed-of :primary primary)
        pres  (or (presences presence) (throw (ex-info "the presence is :calm, :balanced or :vivid" {:presence presence})))
        tonal (or (tonals elevation) (throw (ex-info "the elevation is :flat, :normal or :raised" {:elevation elevation})))
        [lab hp cp] (lab-hue-chroma seed)
        lab-l    (double (first lab))
        mult     (cap-mult (c/hue-degrees hp))
        cc-l     (min cp (* (* cap-light mult) (:cmult pres)))
        cc-d     (min cp (* (* cap-dark mult) (:cmult pres)))
        dl (:dip-l pres) dd (:dip-d pres)
        ;; Dark text from the top of the range down (user decision 2026-11-26): emphasis at
        ;; the top, body text a perceptible step below it, muted text below that; the dark
        ;; canvases are fitted to them.
        emph-d   (c/rgb-at 1.0 0.03 hp)
        body-ref (stronger emph-d hp 0.015 -1.0)
        dark     (dark-canvas dd cc-d hp body-ref)
        su-l-d   (:su-l dark)
        bg       (v (c/rgb-at (- bg-l-light dl) cc-l hp) (:bg dark))
        surface  (v (c/rgb-at (- su-l-light dl) (* cc-l 1.05) hp) (:su dark))
        surf-alt (v (c/rgb-at (- sa-l-light dl) (* cc-l 1.10) hp) (:sa dark))
        ;; the light hover ground, darkened where basaku's stands under `canvas-step` from
        ;; surface-alt; the active ground sinks: a further step darker than the hover in
        ;; light, a step darker than the rest in dark (user decision 2026-11-26, as Fluent
        ;; does: pressed is the deepest state in both schemes, and the dark canvas, where
        ;; body text is light, needs no darkening for it)
        hov-l    (let [base (c/rgb-at (- sh-l-light dl) (* cc-l 1.15) hp) sa (:light surf-alt)]
                   (if (>= (distance sa base) canvas-step) base (stepped base -1.0 canvas-step [sa])))
        surf-hov (v hov-l (:sh dark))
        surf-act (v (stepped hov-l -1.0 canvas-step [hov-l])
                    (stepped (:sa dark) -1.0 canvas-step [(:sa dark) (:sh dark)]))
        bg-l (:light bg) bg-d (:dark bg) su-d (:dark surface)
        sa-l (:light surf-alt) sh-l (:light surf-hov) su-light (:light surface) act-l (:light surf-act)
        {:keys [low mid high]} (tiers-for-aaa tonal su-l-d cc-d hp body-ref)
        tier-low-d  (c/rgb-at (+ su-l-d low) cc-d hp)
        tier-mid-d  (c/rgb-at (+ su-l-d mid) cc-d hp)
        tier-high-d (c/rgb-at (+ su-l-d high) cc-d hp)
        surfaces-l [bg-l su-light sa-l sh-l]
        surfaces-d [bg-d su-d (:dark surf-alt) (:dark surf-hov) tier-low-d tier-mid-d tier-high-d]

        ;; The muted ladder, improved from basaku (user decision 2026-11-26: AAA for every
        ;; text the kit paints, muted included). Muted text reads 7:1 on the grounds the kit
        ;; paints it on or under it — background, surface, surface-alt and a hovered table
        ;; row's surface-hover — at its weakest; body text is
        ;; a perceptible step stronger, and never below its own AAA; emphasis
        ;; (text-muted-strong) a step stronger still: basaku's 4.8 < 5.5 < 7.2, kept in
        ;; order. In the dark scheme the ladder is built from the top (emph-d, body-ref).
        tm    (v (c/tone-for-contrast hp 0.045 (min-key c/luminance sa-l sh-l) aaa :lightest 0.40) (:tm dark))
        on-canvas (v (darker (stronger (:light tm) hp 0.03 -1.0) (c/tone-for-contrast hp 0.03 act-l aaa :lightest 0.22))
                     body-ref)
        tms   (v (stronger (:light on-canvas) hp 0.04 -1.0) emph-d)
        si    (v (c/rgb-at 0.20 (+ cc-l 0.01) hp) (c/rgb-at 0.95 cc-l hp))
        si-l  (:light si) si-d (:dark si)
        on-si (v (c/tone-for-contrast hp 0.02 si-l aaa :darkest 0.92)
                 (c/tone-for-contrast hp 0.03 si-d aaa :lightest 0.20))

        tert-h (c/rotate hp -0.8660254037844387 0.5)
        p   (track hp cp lab-l true)
        harmony    (status-for seed (:base p))
        st         (:families harmony)
        ;; a family's borders and inks turn as its fill did (by nothing, for an unturned one)
        st-seeds   (mapv (fn [seed now fam]
                           (into {} (for [scheme [:light :dark]
                                          :let [was (get-in now [:base scheme]) is (get-in fam [:base scheme])]]
                                      [scheme (turned (seed scheme) (wrap-angle (- (angle is) (angle was))))])))
                         status-seeds (status-of status-seeds) st)
        st-borders (status-against st-seeds st surfaces-l surfaces-d boundary-target)
        ;; Improved from basaku's 4.8 (user decision 2026-11-26: AAA for every text the kit
        ;; paints): a family's ink reads 7:1 on every ground a notice, an error or an icon sits on.
        st-inks    (status-against st-seeds st surfaces-l surfaces-d status-target)
        s   (if secondary
              (let [[sl sh sc] (lab-hue-chroma (seed-of :secondary secondary))] (track sh sc (double (first sl)) true))
              (track hp (* cp 0.25) lab-l true))
        ter (if tertiary
              (let [[tl th tc] (lab-hue-chroma (seed-of :tertiary tertiary))] (track th tc (double (first tl)) false))
              (track tert-h (* cp 0.9) lab-l false))
        pri-border (brand-border (:base p) surfaces-l surfaces-d)
        sec-border (brand-border (:base s) surfaces-l surfaces-d)

        ;; The neutral and selection fills read their ink at AAA (user decision 2026-11-26).
        neutral-l    (c/rgb-at 0.76 (min cp 0.035) hp)
        on-neutral-l (c/tone-for-contrast hp 0.03 neutral-l aaa :lightest 0.25)
        on-neutral-d (c/rgb-at 0.92 0.015 hp)
        neutral-d    (c/tone-for-contrast hp (min cp 0.05) on-neutral-d aaa :darkest 0.40)

        ;; The link reads 7:1 on every ground the kit paints it on or under it: the three
        ;; canvases and the hovered table row (user decision 2026-11-26), at its weakest. The
        ;; dark tiers keep basaku's AA, which a link this light clears with room.
        link-l   (apply min-key c/luminance [bg-l su-light sa-l sh-l])
        link-d   (apply max-key c/luminance [bg-d su-d (:dark surf-alt) (:dark surf-hov)])
        link     (v (verified (c/tone-for-contrast hp cp link-l aaa :lightest lab-l) link-l aaa
                              #(c/tone-for-contrast hp 0.02 link-l aaa :lightest 0.05))
                    (verified (c/tone-for-contrast hp cp link-d aaa :darkest 0.72) link-d aaa
                              #(c/tone-for-contrast hp 0.02 link-d aaa :darkest 0.95)))
        link-inv (v (c/tone-for-contrast hp cp si-l 4.7 :darkest 0.72)
                    (c/tone-for-contrast hp cp si-d 4.7 :lightest 0.40))
        tmsub (v (c/tone-in-band hp 0.04 bg-l sa-l 2.6 4.4)
                 (c/tone-in-band hp 0.035 bg-d su-d 2.6 4.4))

        border        (v (c/rgb-at 0.90 cc-l hp) (c/rgb-at 0.33 cc-d hp))
        border-strong (v (c/tone-for-contrast hp 0.05 sa-l 3.3 :lightest 0.55)
                         (c/tone-for-contrast hp 0.05 su-d 3.3 :darkest 0.62))
        focus     (v (ring-for hp cp lab-l halo-light) (ring-for hp cp lab-l halo-dark))
        sel-l     (c/rgb-at 0.88 (min cp 0.10) hp)
        on-sel-l  (c/tone-for-contrast hp 0.03 sel-l aaa :lightest 0.25)
        on-sel-d  (c/rgb-at 0.92 0.015 hp)
        sel-d     (c/tone-for-contrast hp (min cp 0.10) on-sel-d aaa :darkest 0.34)
        overlay   (c/rgb-at 0.12 cc-d hp)

        tokens (merge
                {:background bg :on-background on-canvas
                 :surface surface :on-surface on-canvas
                 :surface-hover surf-hov :surface-active surf-act :surface-alt surf-alt :on-surface-alt on-canvas
                 :surface-low (v su-light tier-low-d) :surface-mid (v su-light tier-mid-d)
                 :surface-high (v su-light tier-high-d)
                 :surface-inverse si :on-surface-inverse on-si
                 :overlay (v overlay overlay)
                 :tertiary (:base ter) :on-tertiary (:on ter)
                 :neutral (v neutral-l neutral-d) :on-neutral (v on-neutral-l on-neutral-d)
                 :primary-border pri-border :secondary-border sec-border
                 :border border :border-strong border-strong
                 :link link :link-inverse link-inv
                 :text-muted-strong tms :text-muted tm :text-muted-subtle tmsub
                 :selection (v sel-l sel-d) :on-selection (v on-sel-l on-sel-d)
                 :disabled-bg (v (c/rgb-at 0.90 cc-l hp) (c/rgb-at 0.33 cc-d hp))
                 :disabled-fg (v (c/rgb-at 0.74 (min cp 0.03) hp) (c/rgb-at 0.48 (min cp 0.04) hp))
                 :focus-ring focus :focus-ring-halo (v halo-light halo-dark)}
                (into {} (for [[prefix t] [["primary" p] ["secondary" s]]
                               [suffix k] [["" :base] ["hover" :hover] ["active" :active] ["light" :light]
                                           ["dark" :dark]]]
                           [(keyword (if (= "" suffix) prefix (str prefix "-" suffix))) (t k)]))
                (into {} (for [[prefix t] [["primary" p] ["secondary" s]]
                               [suffix k] [["" :on] ["light" :on-light] ["dark" :on-dark]]]
                           [(keyword (str "on-" prefix (when (seq suffix) (str "-" suffix)))) (t k)]))
                (into {} (for [[n pair border ink] (map vector status-names st st-borders st-inks)
                               :let [n (name n)]
                               kv [[(keyword n) (:base pair)] [(keyword (str "on-" n)) (:on pair)]
                                   [(keyword (str n "-hover")) (:hover pair)]
                                   [(keyword (str n "-active")) (:active pair)]
                                   [(keyword (str n "-border")) border]
                                   [(keyword (str n "-ink")) ink]]]
                           kv)))]
    (with-meta (update-vals tokens (fn [{:keys [light dark]}] [(c/hex light) (c/hex dark)]))
      {:status (:report harmony)})))
