CREATE TABLE song_variation_practice (
 song_variation_id BIGINT NOT NULL REFERENCES song_variation(id) ON DELETE CASCADE,
 practiced_on DATE NOT NULL,
 PRIMARY KEY (song_variation_id, practiced_on)
);
