package com.ycy.core.service;

import com.ycy.core.entity.KnowledgeQueryLog;

public interface KnowledgeQuestionClusterMatchService {
    /**
     * 串行处理单题并返回关联、新建或跳过动作。
     */
    int matchQuestion(Long taskId, KnowledgeQueryLog question, Long operatorUserId);
}
