package com.truemusic.aicover;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/** 与 GPU 服务（server.py）返回结构对齐的 DTO。 */
public class AiCoverDtos {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateResp(
            String taskId,
            String status
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VoiceInfo(
            String voice,
            String pth,
            String index,
            Integer step,
            Double pthMB,
            Double indexMB
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VoicesResp(List<VoiceInfo> voices) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TaskInfo(
            String id,
            String status,
            String stage,
            Integer progress,
            String voice,
            String error,
            String result,
            String downloadUrl,
            Double elapsed,
            @JsonProperty("stage_times") Map<String, Double> stageTimes,
            Map<String, Object> params
    ) {
        public boolean done() { return "DONE".equals(status); }
        public boolean failed() { return "FAILED".equals(status); }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HealthEnv(
            @JsonProperty("py_sep_ok") Boolean pySepOk,
            @JsonProperty("py_rvc_ok") Boolean pyRvcOk,
            String ffmpeg
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HealthResp(
            Boolean ok,
            Integer busy,
            HealthEnv env
    ) {}
}
