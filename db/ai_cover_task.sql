-- AI 翻唱任务表
-- 执行：mysql -uroot -p123456 hajimi_music < ai_cover_task.sql

CREATE TABLE IF NOT EXISTS `ai_cover_task` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `task_id`       VARCHAR(32)  NOT NULL COMMENT 'GPU 服务返回的任务ID',
  `user_id`       BIGINT       NULL COMMENT '提交用户，游客为 NULL',
  `voice`         VARCHAR(64)  NOT NULL COMMENT '音色名',
  `original_key`  VARCHAR(255) NULL COMMENT '原曲在 RustFS 的 key',
  `result_key`    VARCHAR(255) NULL COMMENT '成品在 RustFS 的 key',
  `status`        VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/FAILED',
  `stage`         VARCHAR(32)  NULL COMMENT 'queued/separating/converting/mixing/done',
  `progress`      INT          NOT NULL DEFAULT 0 COMMENT '0-100',
  `error`         VARCHAR(1000) NULL COMMENT '失败原因',
  `transpose`     INT          NOT NULL DEFAULT 0 COMMENT '升降调半音',
  `index_rate`    DOUBLE       NOT NULL DEFAULT 0.75 COMMENT '检索强度',
  `protect`       DOUBLE       NOT NULL DEFAULT 0.33 COMMENT '气声保护',
  `f0_method`     VARCHAR(16)  NOT NULL DEFAULT 'rmvpe' COMMENT '音高算法',
  `fp32`          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否关闭半精度',
  `elapsed`       DOUBLE       NULL COMMENT 'GPU 侧总耗时(秒)',
  `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `finished_at`   DATETIME     NULL COMMENT '完成时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_task_id` (`task_id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 翻唱任务';
