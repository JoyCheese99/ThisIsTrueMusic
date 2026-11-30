package com.truemusic.aicover;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/**
 * 独立的 RestTemplate，只给 AI 翻唱用，避免和项目里其它 RestTemplate 互相影响。
 */
@Configuration
@EnableConfigurationProperties(AiCoverProperties.class)
public class AiCoverConfig {

    public static final String REST_TEMPLATE_BEAN = "aiCoverRestTemplate";

    @Bean(REST_TEMPLATE_BEAN)
    public RestTemplate aiCoverRestTemplate(AiCoverProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeout());
        factory.setReadTimeout(props.getReadTimeout());
        return new RestTemplate(factory);
    }
}
