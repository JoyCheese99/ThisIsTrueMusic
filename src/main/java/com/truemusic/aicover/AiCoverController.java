package com.truemusic.aicover;

import com.truemusic.aicover.AiCoverDtos.VoiceInfo;
import com.truemusic.aicover.AiCoverVos.TaskVO;
import com.truemusic.common.Result;
import com.truemusic.common.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.List;

/**
 * AI 翻唱接口（供 Vue 前端调用）。
 *
 * 流程：
 *   1. GET  /api/ai-cover/voices          取音色列表
 *   2. POST /api/ai-cover                上传歌曲（含版权确认），拿 taskId
 *   3. GET  /api/ai-cover/{taskId}       轮询进度（stage / progress）
 *   4. GET  /api/ai-cover/{taskId}/file  下载成品（302 跳转到 RustFS 预签名地址）
 *   5. GET  /api/ai-cover/history        我的翻唱记录
 *
 * 原曲上传到 RustFS，成品也回传 RustFS；
 * GPU 机器只做计算，不保存需要长期留存的文件。
 */
@Slf4j
@RestController
@RequestMapping("/api/ai-cover")
@RequiredArgsConstructor
public class AiCoverController {

    private final AiCoverClient client;
    private final AiCoverService service;

    /** 服务健康检查，前端可用来判断 GPU 服务是否可用。 */
    @GetMapping("/health")
    public Result<?> health() {
        try {
            return Result.ok(client.health());
        } catch (Exception e) {
            log.warn("AI 翻唱服务不可达: {}", e.getMessage());
            return Result.fail(503, "AI 翻唱服务不可用，请检查隧道或 GPU 实例");
        }
    }

    /** 可用音色列表。 */
    @GetMapping("/voices")
    public Result<List<VoiceInfo>> voices() {
        try {
            return Result.ok(client.voices());
        } catch (Exception e) {
            log.warn("获取音色失败: {}", e.getMessage());
            return Result.fail(503, "获取音色失败：" + e.getMessage());
        }
    }

    /**
     * 提交翻唱任务。
     *
     * @param authorized 版权确认，必须为 true，否则拒绝（合规要求）
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<TaskVO> create(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "MB_KLM4.3X4") String voice,
            @RequestParam(defaultValue = "0") int transpose,
            @RequestParam(defaultValue = "0.75") double indexRate,
            @RequestParam(defaultValue = "0.33") double protect,
            @RequestParam(defaultValue = "rmvpe") String f0Method,
            @RequestParam(defaultValue = "false") boolean fp32,
            @RequestParam(defaultValue = "false") boolean authorized) {

        if (file == null || file.isEmpty()) {
            return Result.fail(400, "请上传音频文件");
        }
        if (file.getSize() > 50L * 1024 * 1024) {
            return Result.fail(400, "文件不能超过 50MB");
        }
        if (!authorized) {
            return Result.fail(400, "请先确认你拥有该音频的使用权或已获得授权");
        }

        try {
            TaskVO vo = service.submit(file, UserContext.get(), voice,
                    transpose, indexRate, protect, f0Method, fp32);
            return Result.ok(vo);
        } catch (Exception e) {
            log.error("提交翻唱任务失败", e);
            return Result.fail(500, "提交失败：" + e.getMessage());
        }
    }

    /** 查询任务进度（会顺带向 GPU 同步一次，前端不必等后台轮询）。 */
    @GetMapping("/{taskId}")
    public Result<TaskVO> status(@PathVariable String taskId) {
        try {
            TaskVO vo = service.detail(taskId, UserContext.get());
            return vo == null ? Result.fail(404, "任务不存在") : Result.ok(vo);
        } catch (Exception e) {
            log.warn("查询任务 {} 失败: {}", taskId, e.getMessage());
            return Result.fail(500, "查询失败：" + e.getMessage());
        }
    }

    /** 我的翻唱记录。 */
    @GetMapping("/history")
    public Result<List<TaskVO>> history(@RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        Long userId = UserContext.get();
        if (userId == null) {
            return Result.fail(401, "请先登录");
        }
        return Result.ok(service.history(userId, page, size));
    }

    /** 下载成品：302 跳转到 RustFS 预签名地址，避免 Java 中转大文件。 */
    @GetMapping("/{taskId}/file")
    public ResponseEntity<Void> download(@PathVariable String taskId) {
        TaskVO vo = service.detail(taskId, UserContext.get());
        if (vo == null) {
            return ResponseEntity.notFound().build();
        }
        if (!"DONE".equals(vo.status()) || vo.resultUrl() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, vo.resultUrl())
                .build();
    }

    /** 调试用：查看 GPU 返回的原始结构。 */
    @GetMapping("/{taskId}/raw")
    public Result<?> raw(@PathVariable String taskId) {
        try {
            return Result.ok(service.raw(taskId));
        } catch (Exception e) {
            return Result.fail(500, e.getMessage());
        }
    }
}
