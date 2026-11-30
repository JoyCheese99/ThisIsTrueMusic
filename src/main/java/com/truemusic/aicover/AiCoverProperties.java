package com.truemusic.aicover;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 翻唱 GPU 服务配置。
 *
 * 不修改 application.yml 也能跑：默认指向本机 8100（SSH 隧道）。
 * 需要改地址时用环境变量覆盖即可：
 *   Windows:  $env:AICOVER_BASE_URL="http://10.0.0.5:8100"
 *   Linux  :  export AICOVER_BASE_URL=http://10.0.0.5:8100
 *
 * 若愿意改配置，也可以在 application.yml 里加：
 *   aicover:
 *     base-url: http://127.0.0.1:8100
 */
@ConfigurationProperties(prefix = "aicover")
public class AiCoverProperties {

    /** GPU 服务基地址 */
    private String baseUrl = "http://127.0.0.1:8100";

    /** 连接超时（毫秒） */
    private int connectTimeout = 5_000;

    /** 读超时（毫秒）。上传大文件时适当加大 */
    private int readTimeout = 120_000;

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

    public int getConnectTimeout() { return connectTimeout; }
    public void setConnectTimeout(int connectTimeout) { this.connectTimeout = connectTimeout; }

    public int getReadTimeout() { return readTimeout; }
    public void setReadTimeout(int readTimeout) { this.readTimeout = readTimeout; }
}
