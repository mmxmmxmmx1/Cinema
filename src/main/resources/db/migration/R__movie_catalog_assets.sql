-- Canonical movie asset mapping.
-- Keep frequently changing poster/carousel URLs in this repeatable migration
-- instead of adding new versioned V*.sql migrations for content-only updates.

UPDATE movie_catalog
SET poster_url = '/images/貓砂-poster.webp'
WHERE movie_id = 'mv-01';

UPDATE movie_catalog
SET poster_url = '/images/貓本海默-poster.webp'
WHERE movie_id = 'mv-02';

UPDATE movie_catalog
SET poster_url = '/images/狗狗人-poster.webp'
WHERE movie_id = 'mv-03';

UPDATE movie_catalog
SET poster_url = '/images/星際貓攻隊3-poster.webp'
WHERE movie_id = 'mv-04';

UPDATE movie_catalog
SET poster_url = '/images/狗比-poster.webp'
WHERE movie_id = 'mv-05';

UPDATE movie_catalog
SET poster_url = '/images/不可能的任務-貓咪神算-poster.webp'
WHERE movie_id = 'mv-06';

UPDATE movie_catalog
SET poster_url = '/images/捍衛狗狗4-poster.webp'
WHERE movie_id = 'mv-07';

UPDATE movie_catalog
SET poster_url = '/images/貓貓俠-poster.webp'
WHERE movie_id = 'mv-08';

UPDATE movie_catalog
SET poster_url = '/images/阿凡狗_誰之道-poster.webp'
WHERE movie_id = 'mv-09';

UPDATE movie_catalog
SET poster_url = '/images/黑貓-烏干達萬歲-poster.webp'
WHERE movie_id = 'mv-10';

UPDATE movie_catalog
SET carousel_image_url = '/images/貓砂-carousel.webp'
WHERE movie_id = 'mv-01';

UPDATE movie_catalog
SET carousel_image_url = '/images/貓本海默-carousel.webp'
WHERE movie_id = 'mv-02';

UPDATE movie_catalog
SET carousel_image_url = '/images/狗狗人-carousel.webp'
WHERE movie_id = 'mv-03';

UPDATE movie_catalog
SET carousel_image_url = '/images/星際貓攻隊3-carousel.webp'
WHERE movie_id = 'mv-04';

UPDATE movie_catalog
SET carousel_image_url = '/images/狗比-carousel.webp'
WHERE movie_id = 'mv-05';

UPDATE movie_catalog
SET carousel_image_url = '/images/不可能的任務-貓咪神算-carousel.webp'
WHERE movie_id = 'mv-06';

UPDATE movie_catalog
SET carousel_image_url = '/images/捍衛狗狗4-carousel.webp'
WHERE movie_id = 'mv-07';

UPDATE movie_catalog
SET carousel_image_url = '/images/貓貓俠-carousel.webp'
WHERE movie_id = 'mv-08';

UPDATE movie_catalog
SET carousel_image_url = '/images/阿凡狗_誰之道-carousel.webp'
WHERE movie_id = 'mv-09';

UPDATE movie_catalog
SET carousel_image_url = '/images/黑貓-烏干達萬歲-carousel.webp'
WHERE movie_id = 'mv-10';

-- Ensure NULL carousel images never leak to UI.
UPDATE movie_catalog
SET carousel_image_url = poster_url
WHERE carousel_image_url IS NULL;
