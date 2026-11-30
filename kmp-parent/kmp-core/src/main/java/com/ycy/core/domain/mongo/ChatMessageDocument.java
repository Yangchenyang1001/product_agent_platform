package com.ycy.core.domain.mongo;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.util.List;

/**
 * 对话消息记录，与外部知识库共用 kb001.chat_message 集合。
 *
 * <p>字段与外部服务写入的文档保持一致：{@code session_id} / {@code role} /
 * {@code text} / {@code rewritten_query} / {@code item_names} / {@code image_urls} /
 * {@code ts} / {@code params}，额外增加 {@code source_type} 标明来源。</p>
 *
 * <p>FAQ 直答不经过外部知识库检索，不会由外部服务写记录，
 * 因此由中台按同一结构补写「用户提问 + 助手回答」两条文档。</p>
 */
@Data
@Document(collection = ChatMessageDocument.COLLECTION_NAME)
public class ChatMessageDocument {

    /** 外部知识库与中台共用的对话消息集合名。 */
    public static final String COLLECTION_NAME = "chat_message";

    /** 中台 FAQ 直答来源标识。 */
    public static final String SOURCE_PRODUCT_AGENT_PLATFORM = "product_agent_platform";

    /** 用户提问角色。 */
    public static final String ROLE_USER = "user";

    /** 助手回答角色。 */
    public static final String ROLE_ASSISTANT = "assistant";

    @Id
    private String id;

    @Field("session_id")
    private String sessionId;

    @Field("role")
    private String role;

    /** 消息正文：用户侧为提问，助手侧为答案。 */
    @Field("text")
    private String text;

    /** 改写后的问题；FAQ 直答没有改写，用户与助手两条记录都填标准问题。 */
    @Field("rewritten_query")
    private String rewrittenQuery;

    /** 命中的知识单元名称，FAQ 直答没有知识单元，写空数组。 */
    @Field("item_names")
    private List<String> itemNames;

    /** 图片地址，FAQ 直答恒为空数组。 */
    @Field("image_urls")
    private List<String> imageUrls;

    /** 消息时间，与外部服务一致使用 epoch 秒的浮点值。 */
    @Field("ts")
    private double ts;

    /** 来源标识，用于区分外部知识库生成与中台 FAQ 直答。 */
    @Field("source_type")
    private String sourceType;

    /**
     * 外部知识库与中台共用的扩展参数，JSON 字符串。
     *
     * <p>FAQ 直答的助手消息用它记录 {@code faq_id} 与 {@code feedback_status}（0-未反馈、
     * 1-有帮助、2-无帮助），外部历史接口原样返回，前端解析后恢复反馈高亮。</p>
     */
    @Field("params")
    private String params;
}