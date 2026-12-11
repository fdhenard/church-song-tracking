(ns church-song-tracking.practice
  (:require [church-song-tracking.song-variation :as variation]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [next.jdbc.sql :as sql])
  (:import [java.time LocalDate]
           [java.time.format DateTimeParseException]
           [java.time.temporal ChronoUnit]))

(def cooldown-days 21)
(def service-lookback-months 18)

(defn queue [ds today]
  (let [rows (sql/query ds
               ["select v.id, v.variation_name, v.prominent_electric_guitar, s.name, s.artist,
                        practice.last_practiced, coalesce(usage.service_count, 0) as service_count,
                        song_usage.last_played
                 from song_variation v
                 join song s on s.id = v.song_id
                 left join (select song_variation_id, max(practiced_on) as last_practiced
                            from song_variation_practice group by song_variation_id) practice
                   on practice.song_variation_id = v.id
                 left join (select p.song_variation_id, count(distinct cs.id) as service_count
                            from song_performance p join church_service cs on cs.id = p.church_service_id
                            where cs.date between ? and ? group by p.song_variation_id) usage
                   on usage.song_variation_id = v.id
                 left join (select performed.song_id, max(cs.date) as last_played
                            from song_performance p
                            join song_variation performed on performed.id = p.song_variation_id
                            join church_service cs on cs.id = p.church_service_id
                            where cs.date <= ? group by performed.song_id) song_usage
                   on song_usage.song_id = s.id"
                (.minusMonths today service-lookback-months) today today]
               variation/opts)
        max-services (reduce max 1 (map :service_count rows))]
    (->> rows
         (map (fn [{:keys [last_practiced last_played prominent_electric_guitar service_count] :as row}]
                (let [days (when last_practiced
                             (.between ChronoUnit/DAYS (LocalDate/parse (str last_practiced)) today))
                      practice-points (* 45 (/ (min 90 (max 0 (or days 90))) 90.0))
                      guitar-points (if (true? prominent_electric_guitar) 30 0)
                      cooldown? (and last_played
                                     (<= (.between ChronoUnit/DAYS (LocalDate/parse (str last_played)) today)
                                         cooldown-days))
                      frequency-points (* 25 (/ service_count (double max-services))
                                          (if cooldown? 0.5 1.0))]
                  (assoc row :days-since-practice days
                             :practice-points practice-points
                             :guitar-points guitar-points
                             :cooldown? (boolean cooldown?)
                             :frequency-points frequency-points
                             :score (+ practice-points guitar-points frequency-points)))))
         (sort-by (juxt (comp - :score) (comp str/lower-case :name)
                        (comp str/lower-case :variation_name) :id)))))

(defn- parse-date [value]
  (when (string? value)
    (try (LocalDate/parse value)
         (catch DateTimeParseException _ nil))))

(defn log! [ds today variation-param date-param]
  (let [id (when (string? variation-param) (parse-long variation-param))
        date (parse-date date-param)]
    (when-not (and date (not (.isAfter date today)))
      (throw (ex-info "Enter a valid practice date on or before today." {})))
    (jdbc/with-transaction [tx ds]
      (variation/lock! tx)
      (when-not (and id (sql/get-by-id tx :song_variation id variation/opts))
        (throw (ex-info "That song variation is unavailable. Choose a variation from the queue." {})))
      (jdbc/execute! tx ["merge into song_variation_practice (song_variation_id, practiced_on)
                          key (song_variation_id, practiced_on) values (?, ?)" id date]))))

(defn history [ds id]
  (sql/query ds ["select practiced_on from song_variation_practice
                  where song_variation_id = ? order by practiced_on desc" id]
             variation/opts))

(defn all-history [ds]
  (sql/query ds ["select p.practiced_on, p.song_variation_id, s.name, s.artist, v.variation_name
                  from song_variation_practice p
                  join song_variation v on v.id = p.song_variation_id
                  join song s on s.id = v.song_id
                  order by p.practiced_on desc, lower(s.name), lower(v.variation_name), v.id"]
             variation/opts))

(defn delete-log! [ds id date-param]
  (let [date (parse-date date-param)]
    (when-not date
      (throw (ex-info "Choose a practice date from the history." {})))
    (jdbc/with-transaction [tx ds]
      (variation/lock! tx)
      (pos? (:next.jdbc/update-count
              (sql/delete! tx :song_variation_practice {:song_variation_id id :practiced_on date}))))))

(defn logged? [ds id]
  (boolean (seq (sql/query ds ["select 1 from song_variation_practice where song_variation_id=? fetch first 1 row only" id]))))

(defn carry-history! [tx old-id new-id]
  (jdbc/execute! tx
    ["merge into song_variation_practice (song_variation_id, practiced_on)
      key (song_variation_id, practiced_on)
      select cast(? as bigint), practiced_on from song_variation_practice where song_variation_id=?"
     new-id old-id]))
