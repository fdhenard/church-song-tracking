ALTER TABLE church_service ADD COLUMN i_played BOOLEAN DEFAULT NULL;
--;;
UPDATE church_service SET i_played = (electric_guitarist = 'Frank Henard (me)') WHERE electric_guitarist <> 'Review';
--;;
ALTER TABLE church_service DROP COLUMN electric_guitarist;
