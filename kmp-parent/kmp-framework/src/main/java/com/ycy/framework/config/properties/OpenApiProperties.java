package com.ycy.framework.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 外部系统开放接口（/openapi/**）的调用方配置。
 *
 * <p>每个外部系统一把独立的 api-key，只用于开放接口，不复用中台用户令牌，
 * 也不在权限体系里授予任何 kmp:* 权限。</p>
 *
 * <pre>
 * kmp:
 *   openapi:
 *     enabled: true
 *     timestamp-tolerance-seconds: 300
 *     clients:
 *       external-kb:
 *         name: 外部知识库
 *         api-key: 由中台侧生成并线下交付
 * </pre>
 */
@Component
@ConfigurationProperties(prefix = "kmp.openapi")
public class OpenApiProperties {

    /** 总开关，关闭后所有开放接口直接拒绝。 */
    private boolean enabled = true;

    /** 请求时间戳允许的最大偏移（秒），同时决定 nonce 的去重窗口。 */
    private long timestampToleranceSeconds = 300L;

    /** appId -> 调用方；未配置的 appId 一律拒绝。 */
    private Map<String, Client> clients = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getTimestampToleranceSeconds() {
        return timestampToleranceSeconds;
    }

    public void setTimestampToleranceSeconds(long timestampToleranceSeconds) {
        this.timestampToleranceSeconds = timestampToleranceSeconds;
    }

    public Map<String, Client> getClients() {
        return clients;
    }

    public void setClients(Map<String, Client> clients) {
        this.clients = clients;
    }

    /**
     * 单个调用方的凭证。
     */
    public static class Client {

        /** 便于日志与排查的展示名，可不填。 */
        private String name;

        /** 共享密钥，用于 HMAC-SHA256 签名校验。 */
        private String apiKey;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }
    }
}