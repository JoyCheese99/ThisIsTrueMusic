package com.truemusic.aicover;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.truemusic.aicover.AiCoverDtos.CreateResp;
import com.truemusic.aicover.AiCoverDtos.TaskInfo;
import com.truemusic.aicover.AiCoverVos.TaskVO;
import com.truemusic.entity.AiCoverTask;
import com.truemusic.mapper.AiCoverTaskMapper;
import com.truemusic.service.FileService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;



/**
 * AI 翻唱任务编排：
 *   1. 原曲先传 RustFS，避免依赖 GPU 机器的磁盘
 *   2. 提交给 GPU 服务，落库
 *   3. 后台线程每 10 秒轮询 GPU，完成后把成品拉回来传到 RustFS
 *   4. GPU 只做计算节点，不持有任何需要长期保存的文件
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiCoverService {

    private static final String ORIGINAL_DIR = "ai-cover/original";
    private static final String RESULT_DIR = "ai-cover/result";
    /** 超过这个时长还处于 RUNNING 视为卡死 */
    private static final long TIMEOUT_MINUTES = 15;

    private final AiCoverClient client;
    private final AiCoverTaskMapper taskMapper;
    private final FileService fileService;
    private final ObjectMapper objectMapper;

    private ScheduledExecutorService poller;

    @PostConstruct
    void startPoller() {
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ai-cover-poller");
            t.setDaemon(true);
            return t;
        });
        poller.scheduleWithFixedDelay(this::pollRunningTasks, 10, 10, TimeUnit.SECONDS);
        log.info("AI 翻唱任务轮询已启动（间隔 10s）");
    }

    @PreDestroy
    void stopPoller() {
        if (poller != null) {
            poller.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ 提交
    public TaskVO submit(MultipartFile file, Long userId, String voice,
                         int transpose, double indexRate, double protect,
                         String f0Method, boolean fp32) throws IOException {

        // 1. 原曲入 RustFS
        String originalKey = fileService.uploadFile(file, ORIGINAL_DIR);

        // 2. 提交 GPU 任务
        CreateResp resp = client.create(file, voice, transpose, indexRate, protect, f0Method, fp32);

        // 3. 落库
        AiCoverTask task = new AiCoverTask();
        task.setTaskId(resp.taskId());
        task.setUserId(userId);
        task.setVoice(voice);
        task.setOriginalKey(originalKey);
        task.setStatus("RUNNING");
        task.setStage("queued");
        task.setProgress(0);
        task.setTranspose(transpose);
        task.setIndexRate(indexRate);
        task.setProtect(protect);
        task.setF0Method(f0Method);
        task.setFp32(fp32);
        task.setCreatedAt(LocalDateTime.now());
        taskMapper.insert(task);

        log.info("AI 翻唱任务已提交 taskId={} userId={} voice={}", task.getTaskId(), userId, voice);
        return toVO(task);
    }

    // ------------------------------------------------------------------ 查询
    public TaskVO detail(String taskId, Long userId) {
        AiCoverTask task = findByTaskId(taskId);
        if (task == null) {
            return null;
        }
        if (userId != null && task.getUserId() != null && !userId.equals(task.getUserId())) {
            return null;   // 别人的任务不返回
        }
        // 顺手同步一次，前端不必等轮询
        if ("RUNNING".equals(task.getStatus()) || "PENDING".equals(task.getStatus())) {
            syncOnce(task);
        }
        return toVO(task);
    }

    public List<TaskVO> history(Long userId, int page, int size) {
        int offset = Math.max(0, (page - 1) * size);
        var wrapper = new LambdaQueryWrapper<AiCoverTask>()
                .eq(AiCoverTask::getUserId, userId)
                .orderByDesc(AiCoverTask::getId)
                .last("LIMIT " + offset + "," + Math.min(size, 50));
        return taskMapper.selectList(wrapper).stream().map(this::toVO).toList();
    }

    // ------------------------------------------------------------------ 轮询同步
    private void pollRunningTasks() {
        try {
            var wrapper = new LambdaQueryWrapper<AiCoverTask>()
                    .in(AiCoverTask::getStatus, "PENDING", "RUNNING")
                    .orderByAsc(AiCoverTask::getId)
                    .last("LIMIT 20");
            List<AiCoverTask> tasks = taskMapper.selectList(wrapper);
            if (tasks.isEmpty()) {
                return;
            }
            // 同一音色模型在 GPU 侧是常驻的，逐个同步即可
            for (AiCoverTask task : tasks) {
                try {
                    syncOnce(task);
                } catch (Exception e) {
                    log.warn("同步任务 {} 失败: {}", task.getTaskId(), e.getMessage());
                }
            }
        } catch (Exception e) {
            // 数据库或线程异常时不要让调度器停止
            log.error("轮询 AI 翻唱任务异常", e);
        }
    }

    /** 从 GPU 拉一次状态并更新到库；DONE 时把成品转存 RustFS。 */
    private void syncOnce(AiCoverTask task) {
        TaskInfo info;
        try {
            info = client.get(task.getTaskId());
        } catch (Exception e) {
            log.warn("查询 GPU 任务 {} 失败: {}", task.getTaskId(), e.getMessage());
            return;
        }
        if (info == null) {
            return;
        }

        task.setStage(info.stage());
        task.setProgress(info.progress() == null ? 0 : info.progress());

        if (info.failed()) {
            task.setStatus("FAILED");
            task.setError(truncate(info.error(), 900));
            task.setFinishedAt(LocalDateTime.now());
            taskMapper.updateById(task);
            log.warn("AI 翻唱任务失败 taskId={} error={}", task.getTaskId(), task.getError());
            return;
        }

        if (info.done()) {
            try {
                byte[] audio = client.download(task.getTaskId());
                String key = fileService.uploadFile(
                        new ByteArrayMultipartFile("file", task.getTaskId() + ".mp3", "audio/mpeg", audio),
                        RESULT_DIR);
                task.setResultKey(key);
                task.setStatus("DONE");
                task.setProgress(100);
                task.setStage("done");
                task.setElapsed(info.elapsed());
                task.setFinishedAt(LocalDateTime.now());
                taskMapper.updateById(task);
                log.info("AI 翻唱完成 taskId={} 成品={}B 耗时={}s",
                        task.getTaskId(), audio.length, info.elapsed());
            } catch (Exception e) {
                task.setError(truncate("成品转存失败: " + e.getMessage(), 900));
                taskMapper.updateById(task);
                log.error("成品转存 RustFS 失败 taskId={}", task.getTaskId(), e);
            }
            return;
        }

        // 超时保护
        if (task.getCreatedAt() != null
                && task.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(TIMEOUT_MINUTES))) {
            task.setStatus("FAILED");
            task.setError("任务超时（超过 " + TIMEOUT_MINUTES + " 分钟）");
            task.setFinishedAt(LocalDateTime.now());
        }
        taskMapper.updateById(task);
    }

    // ------------------------------------------------------------------ 工具
    private AiCoverTask findByTaskId(String taskId) {
        return taskMapper.selectOne(new LambdaQueryWrapper<AiCoverTask>()
                .eq(AiCoverTask::getTaskId, taskId)
                .last("LIMIT 1"));
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private TaskVO toVO(AiCoverTask t) {
        return new TaskVO(
                t.getTaskId(),
                t.getVoice(),
                t.getStatus(),
                t.getStage(),
                t.getProgress(),
                t.getError(),
                safePresign(t.getOriginalKey()),
                safePresign(t.getResultKey()),
                t.getElapsed(),
                t.getCreatedAt(),
                t.getFinishedAt()
        );
    }

    private String safePresign(String key) {
        if (key == null || key.isBlank()) return null;
        try {
            return fileService.getPresignedUrl(key);
        } catch (Exception e) {
            log.warn("生成预签名 URL 失败 key={}: {}", key, e.getMessage());
            return null;
        }
    }

    /** 调试用：把 GPU 返回的原始结构打出来，便于排查字段不匹配。 */
    public Map<String, Object> raw(String taskId) {
        TaskInfo info = client.get(taskId);
        return objectMapper.convertValue(info, Map.class);
    }
}
