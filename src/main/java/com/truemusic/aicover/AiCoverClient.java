package com.truemusic.aicover;

import com.truemusic.aicover.AiCoverDtos.CreateResp;
import com.truemusic.aicover.AiCoverDtos.HealthResp;
import com.truemusic.aicover.AiCoverDtos.TaskInfo;
import com.truemusic.aicover.AiCoverDtos.VoiceInfo;
import com.truemusic.aicover.AiCoverDtos.VoicesResp;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * 调用 GPU 上的 AI 翻唱服务。
 *
 * 翻唱是长任务（GPU 上约 45~90 秒/首），这里只做「提交」和「查询」，
 * 不要同步等待结果。
 */
@Service
public class AiCoverClient {

    private final RestTemplate rest;
    private final String baseUrl;

    public AiCoverClient(@Qualifier(AiCoverConfig.REST_TEMPLATE_BEAN) RestTemplate rest,
                         AiCoverProperties props) {
        this.rest = rest;
        this.baseUrl = props.getBaseUrl().replaceAll("/+$", "");
    }

    public HealthResp health() {
        return rest.getForObject(baseUrl + "/api/health", HealthResp.class);
    }

    public List<VoiceInfo> voices() {
        VoicesResp resp = rest.getForObject(baseUrl + "/api/voices", VoicesResp.class);
        return resp == null || resp.voices() == null ? List.of() : resp.voices();
    }

    /** 提交翻唱任务，立即返回 taskId。 */
    public CreateResp create(MultipartFile file,
                             String voice,
                             int transpose,
                             double indexRate,
                             double protect,
                             String f0Method,
                             boolean fp32) throws IOException {

        ByteArrayResource resource = new ByteArrayResource(file.getBytes()) {
            @Override
            public String getFilename() {
                String name = file.getOriginalFilename();
                return (name == null || name.isBlank()) ? "song.mp3" : name;
            }
        };

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", resource);
        body.add("voice", voice);
        body.add("transpose", String.valueOf(transpose));
        body.add("index_rate", String.valueOf(indexRate));
        body.add("protect", String.valueOf(protect));
        body.add("f0method", f0Method);
        body.add("fp32", String.valueOf(fp32));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        return rest.postForObject(baseUrl + "/api/cover",
                new HttpEntity<>(body, headers), CreateResp.class);
    }

    public TaskInfo get(String taskId) {
        return rest.getForObject(baseUrl + "/api/cover/" + taskId, TaskInfo.class);
    }

    public byte[] download(String taskId) {
        return rest.getForObject(baseUrl + "/api/cover/" + taskId + "/download", byte[].class);
    }
}
