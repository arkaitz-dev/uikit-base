(ns dev.arkaitz.uikit-base.brand-test
  "The palette against basaku's own answers: for every seed of the golden table, every
  token, light and dark, the same hex — exactly, no tolerance (CLAUDE.md, rule 2). The
  table is basaku's output, never this port's, so a mismatch is the port's to explain."
  (:require [clojure.edn :as edn]
            [dev.arkaitz.uikit-base.oracle :as o]
            [dev.arkaitz.uikit-base.palette-test :as properties]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [dev.arkaitz.uikit-base.audit :as audit]
            [dev.arkaitz.uikit-base.brand :as brand]
            [dev.arkaitz.uikit-base.color :as c]))

(def ^:private goldens (edn/read-string (slurp (io/file "test/resources/basaku-goldens.edn"))))
(def ^:private option-goldens (edn/read-string (slurp (io/file "test/resources/basaku-option-goldens.edn"))))

;; Faithful except registered improvements (user decision 2026-11-26): a token is held to
;; basaku's hex in each scheme unless `improved-tokens.edn` registers that token in that
;; scheme, with the decision behind it and the properties that hold it instead.
(def ^:private registry (:improved (edn/read-string (slurp (io/file "test/resources/improved-tokens.edn")))))
(def ^:private added-tokens (:added-tokens (edn/read-string (slurp (io/file "test/resources/improved-tokens.edn")))))
(def ^:private schemes [[:light 0] [:dark 1]])

(defn- unfaithful
  "Every token, in a scheme it is not registered in, whose hex is not basaku's: its token,
  scheme, basaku's hex and the port's."
  [expected actual]
  (into (sorted-map)
        (for [[token pair] expected [scheme i] schemes
              :when (not (contains? registry [token scheme]))
              :when (not= (get pair i) (get-in actual [token i]))]
          [[token scheme] {:basaku (get pair i) :port (get-in actual [token i])}])))

(def ^:private golden-cases
  (concat (for [[seed tokens] (:seeds goldens)] [{:primary seed} tokens])
          (for [{:keys [opts tokens]} (:cases option-goldens)] [opts tokens])))

(deftest every-unregistered-token-of-every-seed-is-basakus-own-hex--light-and-dark
  (is (= 19 (count (:seeds goldens))) "witness: basaku's eleven adversarial seeds and the eight chosen for coverage")
  (is (= 220 (count golden-cases)) "witness: the 19 seeds and basaku's 201 option cases")
  (is (= #{72} (set (map (comp count second) golden-cases))) "witness: basaku's 72 tokens each")
  (doseq [[opts expected] golden-cases]
    (testing (pr-str opts)
      (let [actual (brand/theme opts) wrong (unfaithful expected actual)]
        (is (= (into (set (keys expected)) (keys added-tokens)) (set (keys actual)))
            "basaku's 72 token names and the registered additions, no more, no fewer")
        (is (= {} wrong) (str (count wrong) " token-schemes differ from basaku and are not registered as improved"))))))

(deftest every-colour-option-passes-the-audit
  (doseq [{:keys [opts]} (:cases option-goldens)]
    (is (= [] (audit/failures (brand/theme opts))) (str "the palette passes every audited pair, as basaku's build requires: " (pr-str opts)))))

(deftest every-registered-improvement-names-a-real-token-a-decision-a-cover-and-changes-something
  (let [names (set (keys (brand/theme {:primary "#2563eb"})))]
    (is (= [] (remove (fn [[t s]] (and (names t) (#{:light :dark} s))) (keys registry))) "a key is [token scheme], a token of the palette")
    (is (= [] (remove (fn [[_ {:keys [decision reason covered-by]}]]
                        (and (#{:aaa :perceptible-states :harmonized-status :canvas-states :consequence} decision)
                             (string? reason) (seq reason) (seq covered-by)))
                      registry))
        "each says which decision, why, and which properties hold it instead")
    (is (every? (fn [[_ why]] (and (string? why) (seq why))) added-tokens) "each added token says why it exists")
    (is (= [] (for [[k {:keys [covered-by]}] registry p covered-by :when (not (contains? (get properties/covers p) k))] [k p]))
        "each property it names exists and holds that token in that scheme")
    (is (= [] (for [[k _] registry
                    :when (not-any? (fn [[opts expected]] (let [[t s] k i ({:light 0 :dark 1} s)]
                                                            (not= (get-in expected [t i]) (get-in (brand/theme opts) [t i]))))
                                    golden-cases)]
                k))
        "a registered token-scheme differs from basaku in at least one case: one that does not is fidelity hidden, unregister it")))

(deftest the-colour-vision-simulation-reproduces-basakus-measured-table
  ;; cvd.zig:144-146, measured there: OKLab distance of two sample pairs under each vision,
  ;; crossed so a projection wired to the wrong cone fails. Four decimals, as tabled.
  (let [simulate #'brand/simulate distance #'brand/distance
        d (fn [a b v] (distance (simulate a v) (simulate b v)))
        green [0x22 0xaa 0x22] orange [0xdd 0x88 0x00] cyan [0x00 0xc8 0xc8]
        row (fn [a b] (mapv #(/ (Math/round (* 10000.0 (d a b %))) 10000.0)
                            [:normal :deuteranopia :protanopia :tritanopia]))]
    (is (= [0.2302 0.0717 0.0387 0.3628] (row green orange)) "green | orange, as tabled")
    ;; The table's cyan | green row (0.1876 …) is not what its own formula gives: the
    ;; normal-vision distance is plain OKLab, 0.19434 computed independently. So that row
    ;; is held to basaku's tests instead, which are what cvd.zig actually asserts.
    (let [ratio #(/ (d cyan green %) (d cyan green :normal))]
      (is (< (Math/abs (- 0.19434 (d cyan green :normal))) 1e-5) "cyan | green, normal vision: plain OKLab distance")
      (is (and (< (ratio :tritanopia) 0.5) (> (ratio :deuteranopia) 0.8) (> (ratio :protanopia) 0.8))
          "tritanopia collapses it, the red-green deficiencies keep it"))
    (is (= [0.1716 0.0506 0.132 0.3328] (row [0x3d 0x7a 0xb8] [0x8a 0x3d 0xb8]))
        "a blue | violet pair, which the green and orange samples never reach through the blue cone (an independent implementation of the same published matrices, in Python)")))

(deftest a-status-colour-kept-is-basakus-own-hex
  ;; The registry frees the status colours for every case, as they turn with the brand;
  ;; where the rule keeps a scheme's families, each must still be the family basaku's
  ;; anchors give — fill, ink, hover and active. Their borders and inks are solved against
  ;; the canvases, which moved for AAA text (dark, C4) and perceptible states (light, C12),
  ;; so they are consequences, registered, and held by the audit.
  (let [anchors (#'brand/status-of @#'brand/status-seeds)
        fams    [:success :danger :warning :info]
        rows (for [[opts expected] golden-cases :let [t (brand/theme opts)] [sch i] [[:light 0] [:dark 1]]
                   :when (= :kept (get-in (meta t) [:status sch :how]))
                   k (range 4) :let [fam (fams k) n (name fam)]
                   [tok want] (for [[part key] [["" :base] ["on-" :on] ["-hover" :hover] ["-active" :active]]]
                                [(keyword (if (= part "on-") (str "on-" n) (str n part))) (c/hex (get-in anchors [k key sch]))])]
               [opts sch tok want (get-in t [tok i])])]
    (is (< 50 (count rows)) "witness: golden cases where a scheme's status is kept")
    (is (= [] (take 6 (for [[o sch tok want got] rows :when (not= want got)] [o sch tok want got])))
        "a kept status family is the one basaku's anchors give")))

(deftest the-status-fills-stay-a-ramp-step-apart-under-every-vision
  (let [t (brand/theme {:primary "#2563eb"})]
    (is (true? (brand/cvd-ok? t)) "basaku's gate: 24 pairs per scheme, every one at least 0.10 apart")
    (is (false? (brand/cvd-ok? (assoc-in t [:info 1] (get-in t [:success 1])))) "two fills alike in one scheme fail it")
    (is (false? (brand/cvd-ok? (assoc-in t [:danger 0] (get-in t [:warning 0])))) "in either")))

(deftest the-hover-and-active-ladder-moves-the-way-basakus-own-tests-say
  ;; state_colors.zig's four fixtures, ported: properties, not hex, so the direction is
  ;; what is held — one the goldens leave unseen, since no seed's chip flips there. The
  ;; step is no longer basaku's fixed 0.07 (improved: palette_test holds its size).
  (let [pair #'brand/state-pair solve #'brand/state-solve
        L    #(first (c/srgb->oklab %))
        slate {:light [0x64 0x74 0x8b] :dark [0x94 0xa3 0xb8]} on-slate {:light [255 255 255] :dark [0x0f 0x17 0x2a]}
        amber {:light [0xf5 0x9e 0x0b] :dark [0xfb 0xbf 0x24]} on-amber {:light [0x42 0x20 0x06] :dark [0x42 0x20 0x06]}
        pale  {:light [0xca 0x8a 0x04] :dark [0xfe 0xfc 0xe8]} on-pale {:light [255 255 255] :dark [0x1c 0x14 0x10]}
        states (fn [base on] (let [p (pair base on 4.5)] [(:hover p) (:active p)]))]
    (let [[hover active] (states slate on-slate)]
      (is (and (< (L (:light hover)) (L (:light slate))) (< (L (:light active)) (L (:light hover))))
          "light scheme, white text: each state one step deeper")
      (is (and (> (L (:dark hover)) (L (:dark slate))) (> (L (:dark active)) (L (:dark hover))))
          "dark scheme, ink text: each state one step lighter"))
    (let [[hover active] (states amber on-amber)]
      (is (and (> (L (:light hover)) (L (:light amber))) (> (L (:light active)) (L (:light hover))))
          "a dark-text chip in the light scheme brightens: deepening would lose its contrast")
      (is (every? #(>= (o/contrast (:light %) (:light on-amber)) 4.5) [hover active]) "and keeps 4.5"))
    (let [[hover active] (states pale on-pale)]
      (is (> (L (:dark pale)) 0.95) "witness: the dark chip is past the tone range's top, with no step up")
      (is (and (< (L (:dark hover)) (L (:dark pale))) (< (L (:dark active)) (L (:dark hover))))
          "so a near-white dark chip deepens instead"))
    ;; A grey with room for two steps either way under white text (basaku's fixture used
    ;; [176 176 176] on black, which has room for two of its 0.07 steps and for neither of
    ;; two perceptible ones, so it now splits).
    (let [grey [58 58 58] white [255 255 255]
          down (solve grey white -1.0 4.5) up (solve grey white 1.0 4.5)]
      (is (and (< (L (:hover down)) (L grey)) (< (L (:active down)) (L (:hover down)))
               (> (L (:hover up)) (L grey)) (> (L (:active up)) (L (:hover up))))
          "witness: under white text this grey has room for both steps either way, so the preference alone decides")
      (let [{:keys [hover]} (pair {:light grey :dark grey} {:light white :dark white} 4.5)]
        (is (and (< (L (:light hover)) (L grey)) (> (L (:dark hover)) (L grey)))
            "and the preference is: light deepens, dark brightens"))))
    ;; A mid-grey ink reads 4.5:1 only on a fill near white or near black; this grey is a
    ;; step from neither, so no hover or active it can take reads it.
    (let [grey [176 176 176] ink [118 118 118]]
      (is (< (o/contrast grey ink) 4.5) "witness: the fill does not read its ink even at rest")
      (is (= ["uikit-base: no hover and active of this fill are both perceptible and legible" {:base "#b0b0b0" :on "#767676" :floor 4.5}]
             (try (#'brand/state-solve grey ink -1.0 4.5) nil (catch clojure.lang.ExceptionInfo e [(ex-message e) (ex-data e)])))
          "a fill with no legible perceptible state is refused, never answered with an unseen one")))
