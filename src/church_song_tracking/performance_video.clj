(ns church-song-tracking.performance-video
  (:require [church-song-tracking.video-merge :as video-merge]
            [church-song-tracking.video-range :as video-range]
            [church-song-tracking.vimeo-import :as vimeo]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [next.jdbc.sql :as sql]))

(defn- parse-time [value]
  (try
    (video-range/parse-time value)
    (catch clojure.lang.ExceptionInfo _ nil)))

(defn- original-recording [events service performance field]
  ;; A reconciliation can copy each timestamp from a different performance.
  (if-let [[event & older] (seq events)]
    (let [{:keys [performance-ids performance-plan]} (edn/read-string (str (:after_data event)))
          key (some (fn [[key id]]
                      (when (and (= id (:id performance))
                                 (get-in performance-plan [:fields key]))
                        key))
                    performance-ids)
          source-id (get performance-ids (get-in performance-plan [:fields key field]))]
      (if source-id
        (let [{:keys [services performances]} (edn/read-string (str (:before_data event)))
              source (some #(when (= source-id (:id %)) %) performances)
              source-service (some #(when (= (:church_service_id source) (:id %)) %) services)]
          (original-recording older (or source-service service) (or source performance) field))
        (recur older service performance field)))
    service))

(defn- recording-position [sources service seconds]
  (let [url (:link_vimeo service)]
    (if (:is_merged service)
      (let [selection-id (some (fn [{:keys [vimeo_url source_selection_id import_selection_id]}]
                                 (when (and (= url vimeo_url) (= source_selection_id import_selection_id))
                                   import_selection_id))
                               sources)]
        (some (fn [{:keys [import_selection_id vimeo_url merged_start_seconds duration_seconds]}]
                (when (and selection-id (= selection-id import_selection_id)
                           merged_start_seconds duration_seconds
                           (<= merged_start_seconds seconds)
                           (< seconds (+ merged_start_seconds duration_seconds)))
                  [vimeo_url (long (- seconds merged_start_seconds))]))
              sources))
      [url seconds])))

(defn playback-link [conn performance]
  (when-let [[field seconds] (some (fn [field]
                                    (when-let [seconds (parse-time (field performance))]
                                      [field seconds]))
                                  [:song_start_time_vimeo :time_in_service_vimeo])]
    (let [id (:church_service_id performance)
          service (sql/get-by-id conn :church_service id vimeo/opts)
          events (sql/query conn ["select e.before_data, e.after_data from service_merge_event e
                                   where e.id in (select merge_event_id from service_merge_source where church_service_id = ?)
                                   order by e.id desc" id] vimeo/opts)
          recording (original-recording events service performance field)
          sources (when (:is_merged recording) (video-merge/service-sources conn id))
          [url position] (recording-position sources recording seconds)]
      (when (and url (re-matches #"(?i)https?://(?:(?:www|player)\.)?vimeo\.com/[^\s#]+(?:#[^\s]*)?" (str/trim url)))
        {:url (str (first (str/split (str/trim url) #"#" 2))
                   "#t=" (quot position 60) "m" (mod position 60) "s")
         :timestamp (video-range/timestamp position)}))))
