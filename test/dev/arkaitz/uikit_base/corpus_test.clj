(ns dev.arkaitz.uikit-base.corpus-test
  (:require [clojure.test :refer [deftest is]]
            [dev.arkaitz.uikit-base.corpus :as corpus]))

(deftest the-corpus-holds-the-seeds-it-names-each-once-and-a-theme-for-each
  (is (= 19 (count corpus/golden-seeds)) "witness: basaku's golden seeds were read")
  (is (= 48 (count corpus/sweep-seeds)) "witness: 24 hues at two tones")
  (is (= 48 (count (distinct corpus/sweep-seeds))) "the sweep lands on 48 distinct colours")
  (is (= 23 (count corpus/adversarial-seeds)) "witness: grey axis 5, sRGB corners 6, status seeds 4, band edges 8")
  (is (= (count corpus/seeds) (count (distinct corpus/seeds))) "each seed once")
  (is (every? (set corpus/seeds) (concat corpus/golden-seeds corpus/adversarial-seeds)) "none lost to the merge")
  (is (= 201 (count corpus/option-cases)) "witness: basaku's option cases were read")
  (is (= (set corpus/seeds) (set (keys @corpus/themes))) "a theme for every seed")
  (is (= #{73} (set (map count (vals @corpus/themes)))) "each of the 73 tokens: basaku's 72 and :surface-active")
  (is (= 201 (count @corpus/option-themes))))
