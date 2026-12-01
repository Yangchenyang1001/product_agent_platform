package com.ycy.core.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验 params 的合并与解析逻辑。
 *
 * <p>FAQ 答案写入时要初始化 {@code faq_id} / {@code feedback_status}，
 * 反馈读取与更新都从这段 JSON 里取值，两者都走这里。</p>
 */
class ChatMessageRecordServiceParamsTest {

    @Test
    void rebuildWhenMissing() {
        String params = ChatMessageRecordService.mergeFaqParams(null, 42L, 0);
        assertTrue(params.contains("\"faq_id\":42"));
        assertTrue(params.contains("\"feedback_status\":0"));
    }

    @Test
    void rebuildWhenBlankOrEmptyObject() {
        assertTrue(ChatMessageRecordService.mergeFaqParams("   ", 7L, 1).contains("\"faq_id\":7"));
        assertTrue(ChatMessageRecordService.mergeFaqParams("{}", 7L, 0).contains("\"faq_id\":7"));
    }

    @Test
    void rebuildWhenInvalidJson() {
        String params = ChatMessageRecordService.mergeFaqParams("not-json", 9L, 2);
        assertTrue(params.contains("\"faq_id\":9"));
        assertTrue(params.contains("\"feedback_status\":2"));
    }

    @Test
    void keepOtherKeysAndOverwriteStatus() {
        String params = ChatMessageRecordService.mergeFaqParams(
                "{\"faq_id\":5,\"feedback_status\":1,\"trace\":\"abc\"}", 5L, 0);
        assertTrue(params.contains("\"trace\":\"abc\""));
        assertTrue(params.contains("\"feedback_status\":0"));
        assertFalse(params.contains("\"feedback_status\":1"));
    }

    @Test
    void keepFaqIdWhenAbsent() {
        String params = ChatMessageRecordService.mergeFaqParams("{\"faq_id\":11,\"feedback_status\":0}", null, 2);
        assertTrue(params.contains("\"faq_id\":11"));
        assertTrue(params.contains("\"feedback_status\":2"));
    }

    @Test
    void rebuildWhenOldValueIsArray() {
        String params = ChatMessageRecordService.mergeFaqParams("[1,2]", 3L, 1);
        assertTrue(params.startsWith("{"));
        assertTrue(params.contains("\"faq_id\":3"));
    }

    @Test
    void parseMissingOrInvalidAsNone() {
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus(null));
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus("  "));
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus("not-json"));
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus("[1]"));
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus("{}"));
    }

    @Test
    void parseFaqIdOnlyIntegral() {
        assertEquals(42L, ChatMessageRecordService.parseFaqId("{\"faq_id\":42}"));
        assertNull(ChatMessageRecordService.parseFaqId(null));
        assertNull(ChatMessageRecordService.parseFaqId("  "));
        assertNull(ChatMessageRecordService.parseFaqId("{}"));
        assertNull(ChatMessageRecordService.parseFaqId("{\"faq_id\":\"42\"}"));
        assertNull(ChatMessageRecordService.parseFaqId("{\"faq_id\":1.5}"));
        assertNull(ChatMessageRecordService.parseFaqId("not-json"));
    }

    @Test
    void parseValidStatusOnly() {
        assertEquals(1, ChatMessageRecordService.parseFeedbackStatus("{\"feedback_status\":1}"));
        assertEquals(2, ChatMessageRecordService.parseFeedbackStatus("{\"feedback_status\":\"2\"}"));
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus("{\"feedback_status\":5}"));
        assertEquals(0, ChatMessageRecordService.parseFeedbackStatus("{\"feedback_status\":0}"));
    }
}