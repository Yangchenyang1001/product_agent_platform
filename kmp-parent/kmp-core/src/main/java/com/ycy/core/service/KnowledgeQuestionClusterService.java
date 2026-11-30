package com.ycy.core.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;
import com.ycy.core.dto.KnowledgeFaqModels;
import com.ycy.core.entity.KnowledgeQuestionCluster;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * <p>
 * 问题簇表 服务类
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
public interface KnowledgeQuestionClusterService extends IService<KnowledgeQuestionCluster> {

    IPage<KnowledgeQuestionCluster> pageQuestionClusters(Page<KnowledgeQuestionCluster> page, @Param("query")KnowledgeQuestionCluster query);

    Map<String, Object> createQuestionCluster(KnowledgeQuestionCluster cluster, Long userId);

    KnowledgeQuestionCluster getQuestionClusterDetail(Long id);

    void updateQuestionCluster(KnowledgeQuestionCluster cluster, Long userId);

    void removeQuestionCluster(Long id, Long userId);

    void publishQuestionCluster(Long id, Long userId);

    void unpublishQuestionCluster(Long id, Long userId);

    List<KnowledgeFaqModels.KnowledgeFaqItem> listRecommendedFaqs(String itemName);

    List<KnowledgeFaqModels.KnowledgeFaqItem> listSuggestedFaqs(String keyword);

    KnowledgeFaqModels.KnowledgeFaqAnswer answerQuestionCluster(Long id, KnowledgeFaqModels.KnowledgeFaqAnswerRequest request, Long userId);

    /**
     * 提交 FAQ 回答的有帮助/无帮助反馈。
     *
     * <p>同一按钮再次点击表示取消；已选中一种反馈时不允许直接切换，
     * 计数随之 +1 或 -1，状态持久化在对话记录上。</p>
     *
     * @param id      问题簇 ID
     * @param request 点击的按钮与助手消息标识
     * @return 迁移后的权威状态与最新计数
     */
    KnowledgeFaqModels.KnowledgeFaqFeedbackResult submitFaqFeedback(Long id, KnowledgeFaqModels.KnowledgeFaqFeedbackRequest request);

    IPage<KnowledgeQuestionCluster> pageKnowledgeMissing(Page<Object> objectPage, KnowledgeQuestionCluster query);
}