(ns dev.arkaitz.uikit-base.served-svg
  "The SVG groups a host of the kit serves in development, as web-base puts them on every
  request (`:wb/svg`): the kit's icons and the gallery's own, read from their files by
  web-base itself, so a test request draws what a served one would."
  (:require [dev.arkaitz.web-base.svg :as svg]))

(def roots
  "The kit's assets and the gallery's, as the gallery's handler serves them."
  [{:path "/ui/" :root "dev/arkaitz/uikit_base/public"} {:path "/" :root "public"}])

(def index
  "`{group {:path :names}}`, each group's sprite at web-base's development path."
  (into {} (for [[group {:keys [symbols]}] (svg/groups roots)]
             [group {:path (str "/wb/svg/" group ".svg") :names (set (keys symbols))}])))

(defn served
  "`request` as web-base hands it to a page: with the groups it serves."
  [request]
  (assoc request :wb/svg index))
