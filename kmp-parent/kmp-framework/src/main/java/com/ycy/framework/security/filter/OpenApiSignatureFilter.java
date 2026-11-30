package com.ycy.framework.security.filter;

import com.ycy.framework.config.properties.OpenApiProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 开放接口（/openapi/**）的签名校验过滤器。
 *
 * <p>外部系统不用中台用户令牌，改用中台下发的 appId + api-key 自签请求：</p>
 *
 * <pre>
 * X-Kmp-App-Id    : 调用方标识
 * X-Kmp-Timestamp : 毫秒级时间戳
 * X-Kmp-Nonce     : 随机串，8~64 位 [A-Za-z0-9_-]
 * X-Kmp-Signature : hex(HMAC-SHA256(apiKey, 签名串))
 *
 * 签名串 = METHOD \n PATH \n appId \n timestamp \n nonce \n sha256Hex(body)
 * </pre>
 *
 * <p>校验顺序：调用方是否存在 → 时间戳是否在容忍窗口内 → 签名是否匹配 →
 * nonce 是否已用过（Redis 去重，防重放）。任一步失败直接返回 401/409，
 * 不进入业务逻辑。</p>
 *
 * <p>本过滤器通过 {@code FilterRegistrationBean} 只注册到 {@code /openapi/*}，
 * 不放进 Spring Security 过滤链，避免与 JWT 过滤器的顺序耦合，也避免重复执行。</p>
 */
public class OpenApiSignatureFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(OpenApiSignatureFilter.class);

    /** 开放接口统一前缀，与 SecurityConfig 的放行规则保持一致。 */
    public static final String PATH_PREFIX = "/openapi/";

    /** 业务侧可通过该属性拿到已校验的 appId，用于日志与审计。 */
    public static final String APP_ID_ATTRIBUTE = "kmp.openapi.appId";

    private static final String HEADER_APP_ID = "X-Kmp-App-Id";
    private static final String HEADER_TIMESTAMP = "X-Kmp-Timestamp";
    private static final String HEADER_NONCE = "X-Kmp-Nonce";
    private static final String HEADER_SIGNATURE = "X-Kmp-Signature";

    private static final Pattern NONCE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final String NONCE_KEY_PREFIX = "kmp:openapi:nonce:";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final OpenApiProperties properties;

    private final StringRedisTemplate redisTemplate;

    public OpenApiSignatureFilter(OpenApiProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path == null || !path.startsWith(PATH_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }
        // 预检请求交给 CorsFilter 处理，它在本过滤器之前执行。
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        if (!properties.isEnabled()) {
            reject(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "开放接口已关闭");
            return;
        }

        CachedBodyHttpServletRequest cachedRequest = new CachedBodyHttpServletRequest(request);

        String appId = request.getHeader(HEADER_APP_ID);
        if (!StringUtils.hasText(appId)) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "缺少 " + HEADER_APP_ID);
            return;
        }
        OpenApiProperties.Client client = properties.getClients().get(appId);
        if (client == null || !StringUtils.hasText(client.getApiKey())) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "调用方未授权");
            return;
        }

        String timestamp = request.getHeader(HEADER_TIMESTAMP);
        String nonce = request.getHeader(HEADER_NONCE);
        String signature = request.getHeader(HEADER_SIGNATURE);
        if (!StringUtils.hasText(timestamp) || !StringUtils.hasText(nonce) || !StringUtils.hasText(signature)) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "缺少签名相关请求头");
            return;
        }
        if (!NONCE_PATTERN.matcher(nonce).matches()) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "nonce 格式不合法");
            return;
        }

        long requestTime;
        try {
            requestTime = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException error) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "时间戳格式不合法");
            return;
        }
        long toleranceMillis = properties.getTimestampToleranceSeconds() * 1000L;
        if (Math.abs(System.currentTimeMillis() - requestTime) > toleranceMillis) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "请求已过期，请校准时间后重试");
            return;
        }

        String expected = sign(client.getApiKey(),
                canonical(request.getMethod(), path, appId, timestamp, nonce, cachedRequest.getBody()));
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            log.warn("开放接口签名校验失败，appId={}, path={}", appId, path);
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "签名校验失败");
            return;
        }

        Boolean absent = redisTemplate.opsForValue().setIfAbsent(
                NONCE_KEY_PREFIX + appId + ":" + nonce,
                "1",
                Duration.ofSeconds(Math.max(properties.getTimestampToleranceSeconds() * 2, 60L)));
        if (!Boolean.TRUE.equals(absent)) {
            log.warn("开放接口重复请求被拒绝，appId={}, nonce={}", appId, nonce);
            reject(response, HttpServletResponse.SC_CONFLICT, "重复请求，请更换 nonce 后重试");
            return;
        }

        cachedRequest.setAttribute(APP_ID_ATTRIBUTE, appId);
        filterChain.doFilter(cachedRequest, response);
    }

    /** 与被调用方约定的签名串，换行分隔，最后一段是 body 的 sha256。 */
    static String canonical(String method, String path, String appId, String timestamp, String nonce, byte[] body) {
        return String.join("\n", method, path, appId, timestamp, nonce, sha256Hex(body));
    }

    static String sign(String apiKey, String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(apiKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("HMAC-SHA256 初始化失败", error);
        }
    }

    static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("SHA-256 初始化失败", error);
        }
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().print("{\"code\":" + status + ",\"msg\":\"" + message + "\"}");
    }
}