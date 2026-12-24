(ns church-song-tracking.guitarist)

(def choices ["Review" "Andrew Thompson" "Frank Henard (me)" "Jacob Stanfield" "Paul Jones" "None"])

(defn parse [value]
  (cond
    (or (nil? value) (= "" value)) "Review"
    (some #{value} choices) value
    :else (throw (ex-info "Choose an electric guitarist, None, or Review." {}))))

(defn options [value]
  (for [choice choices]
    [:option {:value choice :selected (= choice (or (not-empty value) "Review"))} choice]))
