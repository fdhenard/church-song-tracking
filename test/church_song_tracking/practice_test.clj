(ns church-song-tracking.practice-test
  (:require [church-song-tracking.admin :as admin]
            [church-song-tracking.config :as config]
            [church-song-tracking.db :as db]
            [church-song-tracking.practice :as practice]
            [church-song-tracking.song-variation :as variation]
            [clojure.test :refer [deftest is run-tests]]
            [next.jdbc.sql :as sql])
  (:import [java.time LocalDate]))

(defn- submit-form [page path fields]
  (let [token (second (re-find #"name=\"__anti-forgery-token\"[^>]*value=\"([^\"]+)\"" (:body page)))
        cookies (get-in page [:headers "Set-Cookie"])
        cookie (re-find #"^[^;]+" (if (string? cookies) cookies (first cookies)))
        form (str fields "&__anti-forgery-token=" (java.net.URLEncoder/encode token "UTF-8"))]
    (admin/app {:request-method :post :uri path
                :headers {"cookie" cookie "content-type" "application/x-www-form-urlencoded"}
                :body (java.io.ByteArrayInputStream. (.getBytes form "UTF-8"))})))

(deftest ranks-and-logs-practice-per-variation
  (let [dir (java.nio.file.Files/createTempDirectory "practice-test" (make-array java.nio.file.attribute.FileAttribute 0))]
    (with-redefs [config/get-db-path #(str dir "/songs")]
      (db/migrate! nil)
      (let [ds (db/get-datasource)
            today (LocalDate/now)
            insert (fn [table row] (:id (sql/insert! ds table row variation/opts)))
            song (insert :song {:name "Example Song" :artist "Example Artist"})
            electric (insert :song_variation {:song_id song :variation_name "Electric" :electric_guitar_importance 10})
            acoustic (insert :song_variation {:song_id song :variation_name "Acoustic"})
            leader (insert :person {:name "Leader"})
            service (fn [date] (insert :church_service {:date date :title (str date) :sermon_title "Sermon"
                                                         :song_leader_id leader :preacher_id leader}))
            recent (service (.minusMonths today 18))
            older (service (.minusDays (.minusMonths today 18) 1))
            future (service (.plusDays today 30))
            ranked #(practice/queue ds today)
            log! #(practice/log! ds today (str %1) (str %2))]
        (doseq [[service-id order] [[recent 1] [recent 2] [older 1] [future 1]]]
          (insert :song_performance {:church_service_id service-id :song_variation_id acoustic :order_in_service order}))
        (is (= [electric acoustic] (mapv :id (ranked))))
        (is (= [75.0 70.0] (mapv :score (ranked))))
        (is (= [[45.0 30 0.0] [45.0 0 25.0]]
               (mapv (juxt :practice-points :guitar-points :frequency-points) (ranked))))
        (is (= [0 1] (mapv :service_count (ranked))))
        (sql/update! ds :song_variation {:electric_guitar_importance 5} {:id electric})
        (is (= [[acoustic 0] [electric 15]] (mapv (juxt :id :guitar-points) (ranked))))
        (sql/update! ds :song_variation {:electric_guitar_importance 10} {:id electric})
        (let [response (admin/app {:request-method :get :uri "/practice"})]
          (is (= 200 (:status response)))
          (is (.contains (:body response) "services in the past 18 months"))
          (is (.contains (:body response) "75.0 / 100"))
          (is (.contains (:body response) "Electric guitar importance 30 / 30"))
          (is (.contains (:body response) (str "href=\"/practice/" electric "\"")))
          (is (.contains (:body response) (str "href=\"/practice/" acoustic "\"")))
          (is (= 303 (:status (submit-form response "/practice" (str "variation_id=" electric "&practiced_on=" today))))))
        (log! electric (.minusDays today 30))
        (log! electric today)
        (is (= [acoustic electric] (mapv :id (ranked))))
        (is (= 0 (:days-since-practice (second (ranked)))))
        (is (thrown? clojure.lang.ExceptionInfo (log! electric (.plusDays today 1))))
        (is (thrown? clojure.lang.ExceptionInfo (log! 999 today)))
        (log! acoustic today)
        (practice/carry-history! ds electric acoustic)
        (is (= #{(str today) (str (.minusDays today 30))}
               (set (map (comp str :practiced_on)
                         (sql/find-by-keys ds :song_variation_practice {:song_variation_id acoustic} variation/opts)))))
        (sql/delete! ds :song_variation {:id electric})
        (is (practice/logged? ds acoustic))
        (let [path (str "/practice/" acoustic)
              get-history #(admin/app {:request-method :get :uri path})
              get-queue #(admin/app {:request-method :get :uri "/practice"})
              history (get-history)
              older-date (str (.minusDays today 30))
              deleted (submit-form history path (str "practiced_on=" today))]
          (is (= 200 (:status history)))
          (is (< (.indexOf (:body history) (str today)) (.indexOf (:body history) older-date)))
          (is (.contains (:body (get-queue)) "View history"))
          (is (= 303 (:status deleted)))
          (is (= (str path "?notice=deleted") (get-in deleted [:headers "Location"])))
          (is (= [older-date] (mapv (comp str :practiced_on) (practice/history ds acoustic))))
          (is (= 30 (:days-since-practice (first (ranked)))))
          (is (= 422 (:status (submit-form (get-history) path "practiced_on=invalid"))))
          (is (= 303 (:status (submit-form (get-history) path (str "practiced_on=" older-date)))))
          (is (.contains (:body (get-history)) "No practice logged."))
          (is (nil? (:last_practiced (first (ranked))))))
        (let [other (insert :song_variation {:song_id song :variation_name "Live"})
              path "/practice/history"
              older-date (.minusDays today 3)]
          (log! acoustic older-date)
          (log! acoustic today)
          (log! other today)
          (let [page (admin/app {:request-method :get :uri path})
                deleted (submit-form page path (str "variation_id=" acoustic "&practiced_on=" today))]
            (is (= 200 (:status page)))
            (is (.contains (:body page) "Example Song · Live"))
            (is (< (.indexOf (:body page) (str today)) (.indexOf (:body page) (str older-date))))
            (is (= (str path "?notice=deleted") (get-in deleted [:headers "Location"])))
            (is (= [[other (str today)] [acoustic (str older-date)]]
                   (mapv (juxt :song_variation_id (comp str :practiced_on)) (practice/all-history ds)))))
          (let [last-played (.minusDays today 21)
                acoustic-score (fn [as-of] (first (filter #(= acoustic (:id %)) (practice/queue ds as-of))))]
            (insert :song_performance {:church_service_id (service (.minusDays today 40))
                                       :song_variation_id acoustic :order_in_service 1})
            (insert :song_performance {:church_service_id (service last-played)
                                       :song_variation_id other :order_in_service 1})
            (let [active (acoustic-score today)
                  expired (acoustic-score (.plusDays today 1))
                  page (admin/app {:request-method :get :uri "/practice"})]
              (is (= (str last-played) (str (:last_played active))))
              (is (true? (:cooldown? active)))
              (is (= 12.5 (:frequency-points active)))
              (is (false? (:cooldown? expired)))
              (is (= 25.0 (:frequency-points expired)))
              (is (.contains (:body page) (str "Halved during cooldown. Song last played " last-played))))))))))

(let [result (run-tests)]
  (when (pos? (+ (:fail result) (:error result)))
    (System/exit 1)))
