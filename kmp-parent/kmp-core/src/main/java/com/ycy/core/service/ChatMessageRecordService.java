package com.ycy.core.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mongodb.client.result.UpdateResult;
import com.ycy.core.constant.KnowledgeQueryConstants;
import com.ycy.core.domain.mongo.ChatMessageDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 对话消息记录写入服务。
 *
 * <p>外部知识库在问答链路内部写 chat_message，FAQ 直答不走那条链路，
 * 这里按同一集合、同一字段结构补写，保证历史会话能读到完整的问答对。</p>
 */
@Service
public class ChatMessageRecordService {

    private static final Logger log = LoggerFactory.getLogger(ChatMessageRecordService.class);

    /** 用户消息与助手消息的时间戳最小间隔（秒），保证只按 ts 排序时顺序也稳定。 */
    private static final double ASSISTANT_TS_OFFSET = 0.001D;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final MongoTemplate mongoTemplate;

    public ChatMessageRecordService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /**
     * 助手消息的反馈快照，读取与写回都围绕它进行。
     *
     * @param status     归一后的反馈状态：0-未反馈、1-有帮助、2-无帮助
     * @param params     原始的 params JSON 字符串，可能为 {@code null}
     * @param faqId      params 解析出的 faq_id，缺失为 {@code null}，用于绑定校验
     * @param sessionId  消息所属会话 ID，用于归属校验
     * @param sourceType 消息来源，用于答案类型白名单
     * @param role       消息角色，仅助手消息可反馈
     */
    public record FeedbackSnapshot(int status, String params, Long faqId, String sessionId, String sourceType, String role) {
    }

    /**
     * 写入一条 FAQ 直答的问答记录。
     *
     * <p>记录失败不影响 FAQ 答案返回，仅打印错误日志。</p>
     *
     * @param sessionId 对话会话 ID
     * @param requestId 幂等请求 ID，仅用于日志定位，不落库
     * @param faqId     命中的问题簇 ID，写入助手消息的 params.faq_id
     * @param question  标准问题
     * @param answer    标准答案
     * @return 助手消息的文档 ID；未写入或写入失败时返回 {@code null}
     */
    public String recordFaqAnswer(String sessionId, String requestId, Long faqId, String question, String answer) {
        if (!StringUtils.hasText(sessionId)) {
            log.warn("FAQ 对话记录缺少会话标识，跳过写入，sessionId={}, requestId={}, faqId={}",
                    sessionId, requestId, faqId);
            return null;
        }
        double now = System.currentTimeMillis() / 1000.0D;
        // 助手消息带 params（faq_id + 初始反馈状态），外部历史接口据此识别 FAQ 并恢复高亮。
        String assistantParams = mergeFaqParams(null, faqId, KnowledgeQueryConstants.FEEDBACK_NONE);
        // FAQ 的问题本身就是标准问题，没有代词指代，改写结果与原文一致；两条记录都带上。
        List<ChatMessageDocument> messages = List.of(
                buildMessage(sessionId, ChatMessageDocument.ROLE_USER, question, question, now, null),
                buildMessage(sessionId, ChatMessageDocument.ROLE_ASSISTANT, answer, question,
                        now + ASSISTANT_TS_OFFSET, assistantParams)
        );
        try {
            mongoTemplate.insert(messages, ChatMessageDocument.COLLECTION_NAME);
            return messages.get(1).getId();
        } catch (RuntimeException exception) {
            log.error("FAQ 对话记录写入 MongoDB 失败，sessionId={}, requestId={}, faqId={}",
                    sessionId, requestId, faqId, exception);
            return null;
        }
    }

    /**
     * 读取助手消息当前的反馈快照。
     *
     * @param messageId 助手消息文档 ID
     * @return 快照；文档不存在或读取失败返回 {@code null}
     */
    public FeedbackSnapshot findFeedback(String messageId) {
        if (!StringUtils.hasText(messageId)) {
            return null;
        }
        try {
            Query query = new Query(Criteria.where("_id").is(messageId));
            query.fields().include("params", "session_id", "source_type", "role");
            ChatMessageDocument message = mongoTemplate.findOne(query, ChatMessageDocument.class,
                    ChatMessageDocument.COLLECTION_NAME);
            if (message == null) {
                return null;
            }
            // 反馈状态只存在 params 里，解析失败或缺失都按未反馈处理。
            return new FeedbackSnapshot(parseFeedbackStatus(message.getParams()), message.getParams(),
                    parseFaqId(message.getParams()), message.getSessionId(), message.getSourceType(), message.getRole());
        } catch (RuntimeException exception) {
            log.error("读取对话记录反馈状态失败，messageId={}", messageId, exception);
            return null;
        }
    }

    /**
     * 以「比较并设置」的方式更新助手消息的反馈状态。
     *
     * <p>状态只在 params 这一个 JSON 字符串里，因此 CAS 直接以 params 原文作为条件：
     * 读取之后被其他请求改写过，本次更新不会生效，避免重复计数。</p>
     *
     * @param messageId     助手消息文档 ID
     * @param currentParams 读取到的 params 原文，同时作为 CAS 条件
     * @param faqId         问题簇 ID，写入 params.faq_id
     * @param target        要写入的新状态
     * @return 是否由本次调用完成状态迁移
     */
    public boolean compareAndSetFeedback(String messageId, String currentParams, Long faqId, int target) {
        if (!StringUtils.hasText(messageId)) {
            return false;
        }
        try {
            // params 缺失或显式为 null 都视为未写入；与 null 比较同时覆盖这两种情况。
            Criteria paramsCriteria = StringUtils.hasText(currentParams)
                    ? Criteria.where("params").is(currentParams)
                    : Criteria.where("params").is(null);
            Query query = new Query(new Criteria().andOperator(Criteria.where("_id").is(messageId), paramsCriteria));
            Update update = Update.update("params", mergeFaqParams(currentParams, faqId, target));
            UpdateResult result = mongoTemplate.updateFirst(query, update, ChatMessageDocument.class,
                    ChatMessageDocument.COLLECTION_NAME);
            return result.getModifiedCount() == 1L;
        } catch (RuntimeException exception) {
            log.error("更新对话记录反馈状态失败，messageId={}, target={}", messageId, target, exception);
            return false;
        }
    }

    /**
     * 把 faq_id 与 feedback_status 写入 params JSON 字符串，保留已有其它键。
     *
     * <p>旧值缺失、为空或不是 JSON 对象时从空对象重新构建，保证外部历史接口能解析。</p>
     */
    static String mergeFaqParams(String existingParams, Long faqId, int feedbackStatus) {
        ObjectNode params = OBJECT_MAPPER.createObjectNode();
        if (StringUtils.hasText(existingParams)) {
            try {
                JsonNode parsed = OBJECT_MAPPER.readTree(existingParams);
                if (parsed != null && parsed.isObject()) {
                    params = (ObjectNode) parsed;
                }
            } catch (JsonProcessingException ignored) {
                // 旧值不是合法 JSON，直接按空对象重建。
            }
        }
        if (faqId != null) {
            params.put("faq_id", faqId);
        }
        params.put("feedback_status", feedbackStatus);
        return params.toString();
    }

    /** 从 params 里解析反馈状态；缺失、非法 JSON 或越界值都按未反馈处理。 */
    static int parseFeedbackStatus(String params) {
        if (!StringUtils.hasText(params)) {
            return KnowledgeQueryConstants.FEEDBACK_NONE;
        }
        try {
            JsonNode parsed = OBJECT_MAPPER.readTree(params);
            if (parsed == null || !parsed.isObject()) {
                return KnowledgeQueryConstants.FEEDBACK_NONE;
            }
            int status = parsed.path("feedback_status").asInt(KnowledgeQueryConstants.FEEDBACK_NONE);
            return status == KnowledgeQueryConstants.FEEDBACK_HELPFUL
                    || status == KnowledgeQueryConstants.FEEDBACK_UNHELPFUL
                    ? status : KnowledgeQueryConstants.FEEDBACK_NONE;
        } catch (JsonProcessingException exception) {
            return KnowledgeQueryConstants.FEEDBACK_NONE;
        }
    }

    /** 从 params 解析 faq_id；缺失、非法 JSON 或非整数都返回 {@code null}，由调用方拒绝。 */
    static Long parseFaqId(String params) {
        if (!StringUtils.hasText(params)) {
            return null;
        }
        try {
            JsonNode parsed = OBJECT_MAPPER.readTree(params);
            if (parsed == null || !parsed.isObject()) {
                return null;
            }
            JsonNode faqId = parsed.path("faq_id");
            return faqId.isIntegralNumber() ? faqId.asLong() : null;
        } catch (JsonProcessingException exception) {
            return null;
        }
    }

    private ChatMessageDocument buildMessage(String sessionId, String role, String text, String rewrittenQuery,
                                             double ts, String params) {
        ChatMessageDocument message = new ChatMessageDocument();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setText(text);
        message.setRewrittenQuery(rewrittenQuery);
        message.setItemNames(List.of());
        message.setImageUrls(List.of());
        message.setTs(ts);
        message.setSourceType(ChatMessageDocument.SOURCE_PRODUCT_AGENT_PLATFORM);
        // 用户消息没有扩展参数，不写该字段，避免落成 BSON null。
        if (params != null) {
            message.setParams(params);
        }
        return message;
    }
}