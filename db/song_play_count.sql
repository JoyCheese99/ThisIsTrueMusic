-- 歌曲播放量字段
-- 执行：mysql -uroot -p123456 hajimi_music < song_play_count.sql
--
-- 说明：POST /api/songs/{id}/play 依赖该字段。
-- 用 information_schema 判断，重复执行不会报错。

SET @exists := (
  SELECT COUNT(*)
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'song'
    AND COLUMN_NAME = 'play_count'
);

SET @ddl := IF(
  @exists = 0,
  'ALTER TABLE `song` ADD COLUMN `play_count` INT NOT NULL DEFAULT 0 COMMENT ''播放量''',
  'SELECT ''play_count 已存在，跳过'' AS msg'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 可选：给播放量加索引，后续做「热门歌曲」排序时会用到
-- ALTER TABLE `song` ADD INDEX `idx_play_count` (`play_count`);
