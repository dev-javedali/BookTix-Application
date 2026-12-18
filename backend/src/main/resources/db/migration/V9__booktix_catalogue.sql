-- Preserve existing titles, including deactivated records. Branches schedule separately.
-- Hexed and Jumanji runtimes are provisional. Verify duration and language before scheduling.
INSERT INTO public.movie (title, duration_min, genre, description)
SELECT f.* FROM (VALUES
    ('Avatar: Fire and Ash', 197, 'Science fiction', 'On Pandora, the Sully family faces a new threat from the Ash People as grief tests the bonds between them.'),
    ('Hexed', 100, 'Animation', 'A teenager discovers magic in her family and finds a world where her unusual talents finally make sense.'),
    ('Jumanji: Open World', 120, 'Adventure', 'The game spills into the real world, bringing a jungle full of surprises with it.'),
    ('Rango', 107, 'Animation', 'A pet chameleon stumbles into a desert town where the wells are dry and the sheriff has gone missing.'),
    ('The Incredibles', 115, 'Animation', 'A retired superhero takes a secret assignment that soon calls for the talents of his entire family.'),
    ('Rise of the Guardians', 97, 'Fantasy', 'Jack Frost joins a band of childhood legends to protect children from the nightmares of Pitch Black.'),
    ('Zootopia', 108, 'Animation', 'A rookie rabbit officer and a streetwise fox follow a missing mammal case through a sprawling city.'),
    ('Kung Fu Panda 3', 95, 'Animation', 'Po meets his long-lost father and must teach a village of pandas to defend their home.'),
    ('Avengers: Infinity War', 149, 'Action', 'The Avengers and their allies race across the universe to keep the Infinity Stones out of the hands of Thanos.'),
    ('Captain America: Civil War', 147, 'Action', 'A dispute over who should control the Avengers puts Steve Rogers and Tony Stark on opposite sides.'),
    ('Captain America: Brave New World', 118, 'Action', 'Sam Wilson steps into an international crisis that threatens to upend a fragile peace.')
) AS f(title, duration_min, genre, description)
WHERE NOT EXISTS (SELECT 1 FROM public.movie m WHERE lower(trim(m.title)) = lower(f.title));
