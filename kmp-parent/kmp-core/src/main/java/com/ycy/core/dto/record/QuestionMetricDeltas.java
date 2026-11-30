package com.ycy.core.dto.record;

import com.ycy.core.constant.KnowledgeQueryConstants;
import com.ycy.core.entity.KnowledgeQueryLog;

public record QuestionMetricDeltas(int helpfulDelta, int unhelpfulDelta, int refusalDelta) {
    public static QuestionMetricDeltas resolveQuestionMetricDeltas(KnowledgeQueryLog question) {
        // 有帮助
        int helpfulDelta = Integer.valueOf(KnowledgeQueryConstants.FEEDBACK_HELPFUL)
                .equals(question.getFeedbackStatus()) ? 1 : 0;

        // 没帮助
        int unhelpfulDelta = Integer.valueOf(KnowledgeQueryConstants.FEEDBACK_UNHELPFUL)
                .equals(question.getFeedbackStatus()) ? 1 : 0;

        // 拒绝回答（资料缺失）
        // 这个字段的真正用途,是帮运营回答一个问题:"哪些问题很多人在问,但我们的知识库答不上来?"——答案就是"该去补文档了"。
        int refusalDelta = Integer.valueOf(KnowledgeQueryConstants.ANSWER_TYPE_MISSING)
                .equals(question.getAnswerType()) ? 1 : 0;


        return new QuestionMetricDeltas(helpfulDelta, unhelpfulDelta, refusalDelta);
    }
}

