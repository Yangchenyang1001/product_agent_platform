package com.ycy.core.service;

import com.ycy.core.entity.KnowledgeQuestionCluster;

public interface KnowledgeQuestionClusterSemanticService {
    /** 判断改写问题是否应关联第一候选。 */
    boolean shouldMatch(String rewrittenQuestion, KnowledgeQuestionCluster candidate);
}
