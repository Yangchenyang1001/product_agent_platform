package com.ycy.core.service.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * 验证 FAQ 反馈状态迁移对应的计数增量。
 *
 * <p>反馈互斥且再次点击表示取消，因此正常迁移只改变一个计数器。</p>
 */
class FaqFeedbackDeltaTest {

    @Test
    void firstHelpfulClickIncreasesHelpfulOnly() {
        assertArrayEquals(new int[]{1, 0}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(0, 1));
    }

    @Test
    void firstUnhelpfulClickIncreasesUnhelpfulOnly() {
        assertArrayEquals(new int[]{0, 1}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(0, 2));
    }

    @Test
    void clickingHelpfulAgainCancelsIt() {
        assertArrayEquals(new int[]{-1, 0}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(1, 0));
    }

    @Test
    void clickingUnhelpfulAgainCancelsIt() {
        assertArrayEquals(new int[]{0, -1}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(2, 0));
    }

    @Test
    void repeatedSameStatusDoesNotChangeCounters() {
        assertArrayEquals(new int[]{0, 0}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(1, 1));
        assertArrayEquals(new int[]{0, 0}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(2, 2));
        assertArrayEquals(new int[]{0, 0}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(0, 0));
    }

    @Test
    void switchingBetweenFeedbackTypesMovesBothCounters() {
        // 正常链路会被互斥规则拦截，这里只保证增量计算本身自洽。
        assertArrayEquals(new int[]{-1, 1}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(1, 2));
        assertArrayEquals(new int[]{1, -1}, KnowledgeQuestionClusterServiceImpl.feedbackDeltas(2, 1));
    }
}