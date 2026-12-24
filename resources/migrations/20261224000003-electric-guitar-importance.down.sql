ALTER TABLE song_variation ADD COLUMN prominent_electric_guitar BOOLEAN;
--;;
UPDATE song_variation SET prominent_electric_guitar = electric_guitar_importance >= 6;
--;;
ALTER TABLE song_variation DROP COLUMN electric_guitar_importance;
