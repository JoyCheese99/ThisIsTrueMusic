package com.truemusic.aicover;

import java.time.LocalDateTime;

/** 返回给前端的视图对象。 */
public class AiCoverVos {

    public record TaskVO(
            String taskId,
            String voice,
            String status,
            String stage,
            Integer progress,
            String error,
            /** 原曲可访问地址（预签名，6 小时有效） */
            String originalUrl,
            /** 成品可访问地址（预签名，6 小时有效） */
            String resultUrl,
            Double elapsed,
            LocalDateTime createdAt,
            LocalDateTime finishedAt
    ) {}
}
