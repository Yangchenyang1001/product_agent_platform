package com.ycy.core.service;

import com.ycy.core.domain.mongo.ChatMessageDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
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

    private final MongoTemplate mongoTemplate;

    public ChatMessageRecordService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /**
     * 写入一条 FAQ 直答的问答记录。
     *
     * <p>记录失败不影响 FAQ 答案返回，仅打印错误日志。</p>
     *
     * @param sessionId 对话会话 ID
     * @param requestId 幂等请求 ID，仅用于日志定位，不落库
     * @param faqId     命中的问题簇 ID，仅用于日志定位，不落库
     * @param question  标准问题
     * @param answer    标准答案
     */
    public void recordFaqAnswer(String sessionId, String requestId, Long faqId, String question, String answer) {
        if (!StringUtils.hasText(sessionId)) {
            log.warn("FAQ 对话记录缺少会话标识，跳过写入，sessionId={}, requestId={}, faqId={}",
                    sessionId, requestId, faqId);
            return;
        }
        double now = System.currentTimeMillis() / 1000.0D;
        // FAQ 的问题本身就是标准问题，没有代词指代，改写结果与原文一致；两条记录都带上。
        List<ChatMessageDocument> messages = List.of(
                buildMessage(sessionId, ChatMessageDocument.ROLE_USER, question, question, now),
                buildMessage(sessionId, ChatMessageDocument.ROLE_ASSISTANT, answer, question,
                        now + ASSISTANT_TS_OFFSET)
        );
        try {
            mongoTemplate.insert(messages, ChatMessageDocument.COLLECTION_NAME);
        } catch (RuntimeException exception) {
            log.error("FAQ 对话记录写入 MongoDB 失败，sessionId={}, requestId={}, faqId={}",
                    sessionId, requestId, faqId, exception);
        }
    }

    private ChatMessageDocument buildMessage(String sessionId, String role, String text, String rewrittenQuery,
                                             double ts) {
        ChatMessageDocument message = new ChatMessageDocument();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setText(text);
        message.setRewrittenQuery(rewrittenQuery);
        message.setItemNames(List.of());
        message.setImageUrls(List.of());
        message.setTs(ts);
        message.setSourceType(ChatMessageDocument.SOURCE_PRODUCT_AGENT_PLATFORM);
        return message;
    }
}
