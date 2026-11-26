(ns dev.arkaitz.uikit-base.oracle
  "What the palette's tests measure with, written apart from the engine: the published WCAG
  2 contrast ratio and Björn Ottosson's OKLab, from their formulas, with `Math` where the
  engine uses `StrictMath` and a table. It requires neither `color` nor `brand`, so a defect
  in either cannot hide in the measurement of its own output. A colour is `\"#rrggbb\"` or
  `[r g b]`, 0–255.")

(defn rgb [x]
  (if (string? x) (mapv #(Long/parseLong (subs x % (+ % 2)) 16) [1 3 5]) x))

(defn- wcag-linear [ch]
  (let [x (/ (double ch) 255.0)] (if (<= x 0.03928) (/ x 12.92) (Math/pow (/ (+ x 0.055) 1.055) 2.4))))

(defn luminance
  "WCAG 2 relative luminance."
  [x]
  (let [[r g b] (rgb x)] (+ (* 0.2126 (wcag-linear r)) (* 0.7152 (wcag-linear g)) (* 0.0722 (wcag-linear b)))))

(defn contrast
  "The WCAG 2 contrast ratio, 1 to 21."
  [a b]
  (let [la (luminance a) lb (luminance b)]
    (/ (+ (max la lb) 0.05) (+ (min la lb) 0.05))))

(defn- oklab-linear [ch]
  (let [x (/ (double ch) 255.0)] (if (<= x 0.04045) (/ x 12.92) (Math/pow (/ (+ x 0.055) 1.055) 2.4))))

(defn oklab
  "`[L a b]`, by Ottosson's two matrices and a cube root between them."
  [x]
  (let [[r g b] (map oklab-linear (rgb x))
        l (Math/cbrt (+ (* 0.4122214708 r) (* 0.5363325363 g) (* 0.0514459929 b)))
        m (Math/cbrt (+ (* 0.2119034982 r) (* 0.6806995451 g) (* 0.1073969566 b)))
        s (Math/cbrt (+ (* 0.0883024619 r) (* 0.2817188376 g) (* 0.6299787005 b)))]
    [(+ (* 0.2104542553 l) (* 0.7936177850 m) (* -0.0040720468 s))
     (+ (* 1.9779984951 l) (* -2.4285922050 m) (* 0.4505937099 s))
     (+ (* 0.0259040371 l) (* 0.7827717662 m) (* -0.8086757660 s))]))

(defn delta-e
  "The Euclidean distance in OKLab, ΔE_OK."
  [a b]
  (Math/sqrt (reduce + (map (fn [p q] (let [d (- p q)] (* d d))) (oklab a) (oklab b)))))
