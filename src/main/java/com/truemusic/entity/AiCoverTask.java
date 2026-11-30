package com.truemusic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI 翻唱任务。 */
@Data
@TableName("ai_cover_task")
public class AiCoverTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** GPU 服务返回的任务 ID */
    private String taskId;

    /** 提交用户，游客为 null */
    private Long userId;

    private String voice;

    /** 原曲在 RustFS 的 key */
    private String originalKey;

    /** 成品在 RustFS 的 key */
    private String resultKey;

    /** PENDING / RUNNING / DONE / FAILED */
    private String status;

    /** queued / separating / converting / mixing / done */
    private String stage;

    private Integer progress;

    private String error;

    private Integer transpose;
    private Double indexRate;
    private Double protect;
    private String f0Method;
    private Boolean fp32;

    /** GPU 侧总耗时（秒） */
    private Double elapsed;

    private LocalDateTime createdAt;
    private LocalDateTime finishedAt;
}
