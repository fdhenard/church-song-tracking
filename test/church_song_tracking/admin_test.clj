(ns church-song-tracking.admin-test
  (:require [clojure.test :refer [deftest is run-tests]]
            [church-song-tracking.admin :as admin]
            [church-song-tracking.config :as config]
            [church-song-tracking.db :as db]
            [church-song-tracking.initial-ingest :as ingest]
            [next.jdbc.sql :as sql]
            [clojure.string :as str]))

(defn request [entity id params] {:path-params {:entity entity :id (str id)} :params params})
(deftest admin-crud
  (let [dir (java.nio.file.Files/createTempDirectory "admin-test" (make-array java.nio.file.attribute.FileAttribute 0))]
    (with-redefs [config/get-db-path #(str dir "/songs")]
      (ingest/initial-ingest {:path "resources/Church Songs Played - Sheet1.csv"})
      (let [ds (db/get-datasource)
            performances (admin/rows ds "performances")
            by-variation (group-by :song_variation_id performances)
            [variation-id history] (apply max-key (comp count val) by-variation)
            service-dates (into {} (map (juxt :id (comp str :date))) (admin/rows ds "services"))
            sorted (sort-by (juxt (comp service-dates :church_service_id) :church_service_id
                                  (comp - :order_in_service) (comp - :id))
                            #(compare %2 %1) history)
            _ (sql/update! ds :church_service {:electric_guitarist "Frank Henard (me)"} {:id (:church_service_id (first sorted))})
            body (:body (admin/app {:request-method :get :uri (str "/variations/" variation-id)}))
            performance-body (:body (admin/app {:request-method :get :uri (str "/performances/" (:id (first sorted)))}))
            song-id (:song_id (admin/record ds "variations" variation-id))
            song-body (:body (admin/app {:request-method :get :uri (str "/songs/" song-id)}))
            leaders-by-service (into {} (map (juxt :id :song_leader_id)) (admin/rows ds "services"))
            leader-id (get leaders-by-service (:church_service_id (first sorted)))
            leader-name (:name (admin/record ds "people" leader-id))]
        (is (= (mapv (comp str :id) sorted) (mapv second (re-seq #"href=\"/performances/(\d+)\"" body))))
        (is (.contains body (str "href=\"/services/" (:church_service_id (first sorted)) "\"")))
        (is (str/includes? performance-body (str "href=\"/variations/" variation-id "\"")))
        (doseq [history-page [body song-body]]
          (is (str/includes? history-page "<th>Worship leader</th><th>Electric guitarist</th>"))
          (is (str/includes? history-page (str "<td>" leader-name "</td><td>Frank Henard (me)</td>")))
          (is (str/includes? history-page (str "<td>" leader-name "</td>"))))
        (doseq [[link expected-href] [["https://example.org/watch?v=123&t=30" "https://example.org/watch?v=123&amp;t=30"]
                                      ["https:///watch" nil] ["javascript:alert(1)" nil] [nil nil]]]
          (sql/update! ds :song_variation {:example_link link} {:id variation-id})
          (let [body (:body (admin/app {:request-method :get :uri (str "/variations/" variation-id)}))
                anchor (re-find #"<a [^>]*>Open example</a>" body)]
            (if expected-href
              (is (str/includes? (or anchor "") (str "href=\"" expected-href "\"")))
              (is (nil? anchor))))))
      (doseq [entity (keys admin/entities)]
        (is (= 200 (:status (admin/app {:request-method :get :uri (str "/" entity) :headers {}}))))
        (is (= 200 (:status (admin/edit-page (request entity "new" {}))))))
      (is (= 403 (:status (admin/app {:request-method :post :uri "/people/new" :headers {}}))))
      (let [form (admin/app {:request-method :get :uri "/people/new" :headers {}})
            token (second (re-find #"name=\"__anti-forgery-token\"[^>]*value=\"([^\"]+)\"" (:body form)))
            cookies (get-in form [:headers "Set-Cookie"])
            cookie (first (str/split (if (string? cookies) cookies (first cookies)) #";"))
            response (admin/app {:request-method :post :uri "/people/new"
                                 :headers {"cookie" cookie "content-type" "application/x-www-form-urlencoded"}
                                 :body (java.io.ByteArrayInputStream.
                                         (.getBytes (str "name=Middleware+test&__anti-forgery-token="
                                                     (java.net.URLEncoder/encode token "UTF-8")) "UTF-8"))})]
        (is (= 303 (:status response))))
      (is (= 404 (:status (admin/app {:request-method :get :uri "/missing" :headers {}}))))
      (let [ds (db/get-datasource)
            song (:id (first (admin/rows ds "songs")))
            path "/variations/guitar-review"
            page #(admin/app {:request-method :get :uri path :headers {}})
            ids (mapv (fn [[name guitar]]
                        (:id (sql/insert! ds :song_variation
                               {:song_id song :variation_name name :prominent_electric_guitar guitar}
                               admin/opts)))
                      [["Guitar review A" nil] ["Guitar review B" nil] ["Guitar already decided" false]])
            form (page)
            token (second (re-find #"name=\"__anti-forgery-token\"[^>]*value=\"([^\"]+)\"" (:body form)))
            cookies (get-in form [:headers "Set-Cookie"])
            cookie (first (str/split (if (string? cookies) cookies (first cookies)) #";"))
            save (fn [id guitar link]
                   (admin/app {:request-method :post :uri path
                               :headers {"cookie" cookie "content-type" "application/x-www-form-urlencoded"}
                               :body (java.io.ByteArrayInputStream.
                                       (.getBytes (str "variation-id=" id "&guitar=" guitar "&example_link="
                                                       (java.net.URLEncoder/encode link "UTF-8") "&__anti-forgery-token="
                                                       (java.net.URLEncoder/encode token "UTF-8")) "UTF-8"))}))]
        (is (= 200 (:status form)))
        (is (str/includes? (:body form) "Guitar review A"))
        (is (str/includes? (:body form) "Guitar review B"))
        (is (not (str/includes? (:body form) "Guitar already decided")))
        (is (= 422 (:status (save (first ids) "true" "ftp://example.com"))))
        (is (nil? (:prominent_electric_guitar (admin/record ds "variations" (first ids)))))
        (is (= 303 (:status (save (first ids) "review" "https://example.com/demo"))))
        (is (str/includes? (:body (page)) "Guitar review A"))
        (is (= "https://example.com/demo" (:example_link (admin/record ds "variations" (first ids)))))
        (is (= 303 (:status (save (first ids) "true" "https://example.com/new-demo"))))
        (is (not (str/includes? (:body (page)) "Guitar review A")))
        (is (= 303 (:status (save (second ids) "review" "https://example.com/demo"))))
        (is (= 303 (:status (save (second ids) "false" ""))))
        (is (not (str/includes? (:body (page)) "Guitar review B")))
        (is (= 303 (:status (save (first ids) "false" ""))))
        (is (= ["https://example.com/new-demo" nil]
               (mapv #(:example_link (admin/record ds "variations" %)) (take 2 ids))))
        (is (= [true false false]
               (mapv #(:prominent_electric_guitar (admin/record ds "variations" %)) ids))))
      (is (= 422 (:status (admin/save! (request "people" "new" {"name" " "})))))
      (let [response (admin/save! (request "people" "new" {"name" "<script>alert(1)</script>" "id" "1"}))
            location (get-in response [:headers "Location"])
            id (last (str/split location #"/"))]
        (is (= 303 (:status response)))
        (is (str/includes? (:body (admin/edit-page (request "people" id {}))) "&lt;script&gt;"))
        (is (= 303 (:status (admin/save! (request "people" id {"name" "Updated person"})))))
        (is (= "Updated person" (:name (admin/record (db/get-datasource) "people" (parse-long id)))))
        (is (= 200 (:status (admin/delete-page (request "people" id {})))))
        (is (= 303 (:status (admin/delete! (request "people" id {})))))
        (is (nil? (admin/record (db/get-datasource) "people" (parse-long id)))))
      (let [service (first (admin/rows (db/get-datasource) "services"))]
        (is (= 409 (:status (admin/delete! (request "services" (:id service) {})))))
      (let [ds (db/get-datasource)
            service (first (admin/rows ds "services"))
            service-id (:id service)
            fields (into {} (map (fn [[key]] [(name key) (str (get service key))]))
                         (get-in admin/entities ["services" :fields]))
            save (fn [name params]
                   (admin/save! (request "services" service-id (assoc params "occasion" name))))
            occasion-id #(:holiday_id (admin/record ds "services" service-id))]
        (is (= "Review" (:electric_guitarist service)))
        (doseq [choice ["Andrew Thompson" "Frank Henard (me)" "Jacob Stanfield" "Paul Jones" "None" "Review"]]
          (is (= 303 (:status (save "" (assoc fields "electric_guitarist" choice)))))
          (is (= choice (:electric_guitarist (admin/record ds "services" service-id)))))
        (is (= 422 (:status (save "Church Picnic" (assoc fields "preacher_id" "999999")))))
        (is (empty? (sql/find-by-keys ds :holiday {:name "Church Picnic"} admin/opts)))
        (is (= 303 (:status (save " Church Picnic " fields))))
        (let [id (occasion-id)
              body (:body (admin/edit-page (request "services" service-id {})))]
          (is (= "Church Picnic" (:name (admin/record ds "holidays" id))))
          (is (str/includes? body "list=\"occasion-options\""))
          (is (str/includes? body "<option value=\"Church Picnic\">"))
          (is (= 303 (:status (save "church PICNIC" fields))))
          (is (= id (occasion-id))))
        (is (= 303 (:status (save "" fields))))
        (is (nil? (occasion-id))))
        (is (= 422 (:status (admin/save! (request "performances" "new"
                                          {"church_service_id" (str (:id service)) "song_variation_id" "1" "order_in_service" "1"}))))))
      (let [ds (db/get-datasource)
            perf (first (admin/rows ds "performances"))
            service (:church_service_id perf)
            target (str "/services/" service "#service-songs")
            replacement (first (remove #{(:song_variation_id perf)} (map :id (admin/rows ds "variations"))))
            edit (request "performances" (:id perf) {"from-service" "1"})
            fields (into {} (for [[k] (get-in admin/entities ["performances" :fields])]
                              [(name k) (str (get perf k))]))]
        (is (str/includes? (:body (admin/edit-page (request "services" service {})))
                           (str "/performances/" (:id perf) "?from-service=1")))
        (is (str/includes? (:body (admin/edit-page edit)) target))
        (is (= target (get-in (admin/save! (update edit :params merge fields {"song_variation_id" (str replacement)}))
                              [:headers "Location"])))
        (is (= (assoc perf :song_variation_id replacement) (admin/record ds "performances" (:id perf)))))
      (is (= 404 (:status (admin/edit-page (request "songs" "99999" {}))))))))

(let [result (run-tests)] (when (pos? (+ (:fail result) (:error result))) (System/exit 1)))
