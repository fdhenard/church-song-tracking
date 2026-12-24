ALTER TABLE song_variation ADD COLUMN example_description VARCHAR;
--;;
ALTER TABLE song_variation ADD COLUMN additional_examples VARCHAR;
--;;
UPDATE song_variation SET example_description = 'Default'
WHERE TRIM(example_link) <> '';
