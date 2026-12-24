(ns church-song-tracking.guitar-test
  (:require [clojure.test :refer [deftest is run-tests]]
            [clojure.string :as str]
            [next.jdbc :as jdbc]
            [church-song-tracking.song-variation :as variation]
            [church-song-tracking.admin :as admin]
            [church-song-tracking.import-review :as review]))
(deftest missing-values-default-to-review
  (is (nil? (:electric_guitar_importance (admin/parse-data "variations" {"song_id" "1" "variation_name" "Test"}))))
  (is (nil? (get-in (review/parse-form {"song-count" "1"}) [:songs 0 :variation-guitar])))
  (is (= ["review"] (for [[_ attrs] (variation/guitar-options nil) :when (:selected attrs)] (:value attrs)))))
(deftest ratings-survive-forms
  (doseq [[input expected label] [["10" 10 "10"] ["1" 1 "1"] ["6" 6 "6"] ["review" nil "Review"]]]
    (is (= expected (:electric_guitar_importance (admin/parse-data "variations"
                           {"song_id" "1" "variation_name" "Test" "electric_guitar_importance" input}))))
    (is (= expected (get-in (review/parse-form {"song-count" "1" "song-0-variation-guitar" input}) [:songs 0 :variation-guitar])))
    (is (= label (variation/guitar-label expected))))
  (doseq [input ["invalid" "0" "11" "1.5" "true"]]
    (is (thrown? clojure.lang.ExceptionInfo (variation/parse-guitar input)))))
(deftest migration-converts-old-false-and-defaults-to-review
  (with-open [conn (jdbc/get-connection {:dbtype "h2:mem" :dbname "guitar-migration"})]
    (jdbc/execute! conn ["create table song_variation (id int primary key, prominent_electric_guitar boolean not null default false)"])
    (jdbc/execute! conn ["insert into song_variation values (1, true), (2, false)"])
    (doseq [statement (str/split (slurp "resources/migrations/20261116000000-tristate-guitar.up.sql") #"--;;")]
      (jdbc/execute! conn [statement]))
    (jdbc/execute! conn ["insert into song_variation (id) values (3)"])
    (is (= [[1 true] [2 nil] [3 nil]]
           (rest (jdbc/execute! conn ["select * from song_variation order by id"] {:builder-fn next.jdbc.result-set/as-arrays}))))
    (jdbc/execute! conn ["update song_variation set prominent_electric_guitar=false where id=3"])
    (doseq [statement (str/split (slurp "resources/migrations/20261224000003-electric-guitar-importance.up.sql") #"--;;")]
      (jdbc/execute! conn [statement]))
    (is (= [[1 10] [2 nil] [3 1]]
           (rest (jdbc/execute! conn ["select id, electric_guitar_importance from song_variation order by id"]
                                {:builder-fn next.jdbc.result-set/as-arrays}))))
    (doseq [rating [0 11]]
      (is (thrown? java.sql.SQLException
                   (jdbc/execute! conn ["update song_variation set electric_guitar_importance=?" rating]))))))
(let [result (run-tests)] (when (pos? (+ (:fail result) (:error result))) (System/exit 1)))
