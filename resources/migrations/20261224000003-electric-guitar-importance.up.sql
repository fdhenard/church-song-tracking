ALTER TABLE song_variation ADD COLUMN electric_guitar_importance INTEGER
    CHECK (electric_guitar_importance BETWEEN 1 AND 10);
--;;
UPDATE song_variation SET electric_guitar_importance =
    CASE prominent_electric_guitar WHEN TRUE THEN 10 WHEN FALSE THEN 1 END;
--;;
ALTER TABLE song_variation DROP COLUMN prominent_electric_guitar;
