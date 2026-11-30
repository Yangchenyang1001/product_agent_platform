package com.ycy.core.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 知识查询 FAQ 请求与响应对象集合。
 */
public final class KnowledgeFaqModels {
    private KnowledgeFaqModels() {
    }

    /**
     * FAQ 推荐和联想项，不携带答案及权限字段。
     */
    @Data
    public static class KnowledgeFaqItem {
        private Long id;
        private String standardQuestion;
    }

    /**
     * FAQ 点选请求；页面重试时必须复用同一请求 ID。
     */
    @Data
    public static class KnowledgeFaqAnswerRequest {
        @NotBlank(message = "请求 ID 不能为空")
        @Size(max = 128, message = "请求 ID 不能超过128个字符")
        private String requestId;

        /** 对话会话 ID，由前端在外部会话就绪后透传，用于写入对话记录。 */
        @NotBlank(message = "会话 ID 不能为空")
        @Size(max = 128, message = "会话 ID 不能超过128个字符")
        private String sessionId;
    }

    /**
     * 权限校验通过后返回的 FAQ 答案。
     */
    @Data
    public static class KnowledgeFaqAnswer {
        private Long id;
        private String standardQuestion;
        private String standardAnswer;

        /** 对话记录中助手消息的文档标识，供前端提交反馈；对话记录写入失败时为空。 */
        private String messageId;

        /** 当前反馈状态：0-未反馈，1-有帮助，2-无帮助。 */
        private Integer feedbackStatus;
    }

    /**
     * FAQ 反馈请求：feedbackStatus 是用户本次点击的按钮，不是目标状态。
     *
     * <p>服务端读取消息当前状态后决定动作：未反馈则加一，再次点击同一按钮则取消（减一）。
     * 已经点过有帮助时不允许直接切到无帮助，需先取消，因此前端会禁用另一个按钮。</p>
     */
    @Data
    public static class KnowledgeFaqFeedbackRequest {
        /** 用户点击的按钮：1-有帮助，2-无帮助；再次点击同一项即取消。 */
        @NotNull(message = "反馈类型不能为空")
        @Min(value = 1, message = "反馈类型不正确")
        @Max(value = 2, message = "反馈类型不正确")
        private Integer feedbackStatus;

        /** 回答对应的助手消息文档 ID，用于读取与更新持久化状态。 */
        @NotBlank(message = "消息标识不能为空")
        @Size(max = 64, message = "消息标识过长")
        private String messageId;
    }

    /**
     * FAQ 反馈结果，返回迁移后的权威状态与最新计数，供前端直接回显。
     */
    @Data
    public static class KnowledgeFaqFeedbackResult {
        private Long id;

        /** 迁移后的权威状态：0-未反馈，1-有帮助，2-无帮助。 */
        private Integer feedbackStatus;

        private Long helpfulCount;

        private Long unhelpfulCount;
    }
}