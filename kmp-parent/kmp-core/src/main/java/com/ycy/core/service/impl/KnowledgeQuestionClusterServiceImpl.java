package com.ycy.core.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ycy.common.exception.ServiceException;
import com.ycy.common.utils.SecurityUtils;
import com.ycy.core.client.FaqSearchClient;
import com.ycy.core.constant.KnowledgeQueryConstants;
import com.ycy.core.constant.QuestionClusterConstants;
import com.ycy.core.domain.mongo.ChatMessageDocument;
import com.ycy.core.dto.KnowledgeFaqModels;
import com.ycy.core.entity.KnowledgeGroup;
import com.ycy.core.entity.KnowledgeQuerySession;
import com.ycy.core.entity.KnowledgeQuestionCluster;
import com.ycy.core.entity.KnowledgeUnit;
import com.ycy.core.mapper.KnowledgeQuestionClusterMapper;
import com.ycy.core.service.ChatMessageRecordService;
import com.ycy.core.service.KnowledgeGroupService;
import com.ycy.core.service.KnowledgeQuestionClusterService;
import com.ycy.core.service.KnowledgeQuestionClusterVectorService;
import com.ycy.core.service.KnowledgeQuerySessionService;
import com.ycy.core.service.KnowledgeUnitService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * <p>
 * 问题簇表 服务实现类
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
@Service
public class KnowledgeQuestionClusterServiceImpl extends ServiceImpl<KnowledgeQuestionClusterMapper, KnowledgeQuestionCluster> implements KnowledgeQuestionClusterService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeQuestionClusterServiceImpl.class);

    @Autowired
    private KnowledgeQuestionClusterVectorService knowledgeQuestionClusterVectorService;

    @Autowired
    private ChatMessageRecordService chatMessageRecordService;

    @Autowired
    private KnowledgeQuerySessionService knowledgeQuerySessionService;


    /**
     * {@inheritDoc}
     */
    @Override
    public IPage<KnowledgeQuestionCluster> pageQuestionClusters(Page<KnowledgeQuestionCluster> page,
                                                                KnowledgeQuestionCluster query) {
        IPage<KnowledgeQuestionCluster> result = baseMapper.selectQuestionClusterPage(page, query);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createQuestionCluster(KnowledgeQuestionCluster cluster, Long userId) {
        LocalDateTime now = LocalDateTime.now();
        // 所有状态、统计和审计字段均由服务端初始化，忽略客户端伪造值。
        cluster.setId(null);
        cluster.setStatus(QuestionClusterConstants.STATUS_ACCUMULATING);
        cluster.setAssociationCount(0L);
        cluster.setFaqClickCount(0L);
        cluster.setExposureCount(0L);
        cluster.setHelpfulCount(0L);
        cluster.setUnhelpfulCount(0L);
        cluster.setRefusalCount(0L);
        cluster.setRecentQuestions(Collections.emptyList());
        cluster.setCreateUserId(userId);
        cluster.setCreateTime(now);
        cluster.setUpdateUserId(null);
        cluster.setUpdateTime(null);
        cluster.setIsDeleted(0);
        save(cluster);

        boolean vectorSynced = true;
        try {
            knowledgeQuestionClusterVectorService.saveQuestionClusterVector(cluster);
        } catch (RuntimeException exception) {
            vectorSynced = false;
            log.warn("问题簇已保存但向量同步失败");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", cluster.getId());
        result.put("vectorSynced", vectorSynced);
        return result;
    }

    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Autowired
    private KnowledgeGroupService knowledgeGroupService;


    /**
     * {@inheritDoc}
     */
    @Override
    public KnowledgeQuestionCluster getQuestionClusterDetail(Long id) {
        KnowledgeQuestionCluster cluster = this.getById(id);
        KnowledgeUnit knowledgeUnit = knowledgeUnitService.getById(cluster.getKnowledgeUnitId());
        KnowledgeGroup knowledgeGroup = knowledgeGroupService.getById(cluster.getKnowledgeGroupId());
        cluster.setKnowledgeUnitName(knowledgeUnit == null ? null : knowledgeUnit.getKnowledgeUnitName());
        cluster.setKnowledgeGroupName(knowledgeGroup == null ? null : knowledgeGroup.getKnowledgeGroupName());
        if (cluster.getRecentQuestions() == null) {
            cluster.setRecentQuestions(Collections.emptyList());
        }
        return cluster;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateQuestionCluster(KnowledgeQuestionCluster input, Long userId) {

        // 设置可信字段，防止客户端伪造
        KnowledgeQuestionCluster cluster = new KnowledgeQuestionCluster();
        cluster.setId(input.getId());
        cluster.setStandardQuestion(input.getStandardQuestion());
        cluster.setStandardAnswer(input.getStandardAnswer());
        cluster.setKnowledgeUnitId(input.getKnowledgeUnitId());
        cluster.setKnowledgeGroupId(input.getKnowledgeGroupId());
        // 更新向量
        knowledgeQuestionClusterVectorService.saveQuestionClusterVector(cluster);

        // 已发布问题变化时，更新ES。
        KnowledgeQuestionCluster current = this.getById(input.getId());
        if (Integer.valueOf(QuestionClusterConstants.STATUS_PUBLISHED).equals(current.getStatus())) {
            // 更新ES
            faqSearchClient.saveFaq(current);
        }

        // 更新数据库
        lambdaUpdate()
                .eq(KnowledgeQuestionCluster::getId, current.getId())
                .eq(KnowledgeQuestionCluster::getStatus, current.getStatus())
                .set(KnowledgeQuestionCluster::getStandardQuestion, input.getStandardQuestion())
                .set(KnowledgeQuestionCluster::getStandardAnswer, input.getStandardAnswer())
                .set(KnowledgeQuestionCluster::getKnowledgeUnitId, input.getKnowledgeUnitId())
                .set(KnowledgeQuestionCluster::getKnowledgeGroupId, input.getKnowledgeGroupId())
                .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                .update();

    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeQuestionCluster(Long id, Long userId) {
        knowledgeQuestionClusterVectorService.deleteQuestionClusterVector(id);
        this.lambdaUpdate()
                .eq(KnowledgeQuestionCluster::getId, id)
                .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                .set(KnowledgeQuestionCluster::getIsDeleted, 1)
                .update();
    }

    @Autowired
    private FaqSearchClient faqSearchClient;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publishQuestionCluster(Long id, Long userId) {
        //获取当前问题簇数据记录
        KnowledgeQuestionCluster cluster = this.getById(id);
        Integer oldStatus = cluster.getStatus();

        if (!Integer.valueOf(QuestionClusterConstants.STATUS_PUBLISHED).equals(oldStatus)) {
            this.lambdaUpdate()
                    .eq(KnowledgeQuestionCluster::getId, id)
                    .eq(KnowledgeQuestionCluster::getStatus, oldStatus)
                    .set(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PUBLISHED)
                    .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                    .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                    .update();

            //再保存es，如果出错，MySQL可以回滚
            faqSearchClient.saveFaq(cluster);
        }


    }

    @Override
    public void unpublishQuestionCluster(Long id, Long userId) {

        KnowledgeQuestionCluster knowledgeQuestionCluster = this.getById(id);
        Integer oldStatus = knowledgeQuestionCluster.getStatus();
        if (Integer.valueOf(QuestionClusterConstants.STATUS_PUBLISHED).equals(oldStatus)) {
            this.lambdaUpdate()
                    .eq(KnowledgeQuestionCluster::getId, id)
                    .eq(KnowledgeQuestionCluster::getStatus, oldStatus)
                    .set(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PENDING)
                    .set(KnowledgeQuestionCluster::getUpdateUserId, userId)
                    .set(KnowledgeQuestionCluster::getUpdateTime, LocalDateTime.now())
                    .update();

            //再保存es，如果出错，MySQL可以回滚
            faqSearchClient.deleteFaq(id);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<KnowledgeFaqModels.KnowledgeFaqItem> listRecommendedFaqs(String itemName) {
        List<KnowledgeQuestionCluster> clusters = baseMapper.selectRecommendedFaqs(itemName, QuestionClusterConstants.FAQ_RECOMMENDATION_LIMIT);
        if (clusters == null || clusters.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> clusterIds = clusters.stream().map(KnowledgeQuestionCluster::getId).collect(Collectors.toList());
        //累加曝光数
        updateExposureCount(clusterIds);

        List<KnowledgeFaqModels.KnowledgeFaqItem> list = clusters.stream().map(cluster -> toFaqItem(cluster)).toList();
        return list;
    }

    @Override
    public List<KnowledgeFaqModels.KnowledgeFaqItem> listSuggestedFaqs(String keyword) {

        //小于5的字符不触发联想
        if (QuestionClusterConstants.FAQ_SUGGESTION_MIN_LENGTH > keyword.length()) {
            return Collections.emptyList();
        }
        // ES 全文匹配，返回按相关度排序的候选 ID。
        List<Long> candidateIds = faqSearchClient.searchFaqIds(
                keyword,
                QuestionClusterConstants.FAQ_SUGGESTION_LIMIT,
                QuestionClusterConstants.FAQ_SUGGESTION_MIN_SCORE
        );
        // 空候选直接返回。
        if (candidateIds.isEmpty()) {
            return Collections.emptyList();
        }

        List<KnowledgeQuestionCluster> validClusters = this.lambdaQuery()
                .select(KnowledgeQuestionCluster::getId, KnowledgeQuestionCluster::getStandardQuestion)
                .in(KnowledgeQuestionCluster::getId, candidateIds)
                .eq(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PUBLISHED)
                .list();

        return validClusters.stream().map(cluster -> toFaqItem(cluster)).collect(Collectors.toList());
    }


    private static KnowledgeFaqModels.KnowledgeFaqItem toFaqItem(KnowledgeQuestionCluster cluster) {
        KnowledgeFaqModels.KnowledgeFaqItem item = new KnowledgeFaqModels.KnowledgeFaqItem();
        item.setId(cluster.getId());
        item.setStandardQuestion(cluster.getStandardQuestion());
        return item;
    }


    @Override
    public KnowledgeFaqModels.KnowledgeFaqAnswer answerQuestionCluster(Long id, KnowledgeFaqModels.KnowledgeFaqAnswerRequest request, Long userId) {

        KnowledgeQuestionCluster cluster = this.lambdaQuery()
                .eq(KnowledgeQuestionCluster::getId, id)
                .eq(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PUBLISHED)
                .one();
        if (cluster == null) {
            return null;
        }
        KnowledgeFaqModels.KnowledgeFaqAnswer answer = new KnowledgeFaqModels.KnowledgeFaqAnswer();
        answer.setId(cluster.getId());
        answer.setStandardQuestion(cluster.getStandardQuestion());
        answer.setStandardAnswer(cluster.getStandardAnswer());

        // FAQ 直答不经过外部知识库检索，这里按外部库同一结构补写对话记录，避免历史会话缺档。
        String messageId = chatMessageRecordService.recordFaqAnswer(
                request.getSessionId(),
                request.getRequestId(),
                cluster.getId(),
                cluster.getStandardQuestion(),
                cluster.getStandardAnswer()
        );
        // 反馈状态挂在助手消息上，前端据此提交反馈；写入失败时不提供反馈入口。
        answer.setMessageId(messageId);
        answer.setFeedbackStatus(KnowledgeQueryConstants.FEEDBACK_NONE);

        //控制点击数增加
        updateFaqClickCount(List.of(id));

        return answer;
    }

    @Override
    public KnowledgeFaqModels.KnowledgeFaqFeedbackResult submitFaqFeedback(
            Long id, KnowledgeFaqModels.KnowledgeFaqFeedbackRequest request) {
        int target = request.getFeedbackStatus();
        if (target != KnowledgeQueryConstants.FEEDBACK_HELPFUL
                && target != KnowledgeQueryConstants.FEEDBACK_UNHELPFUL) {
            throw new ServiceException("反馈类型不正确");
        }
        KnowledgeQuestionCluster cluster = this.lambdaQuery()
                .select(KnowledgeQuestionCluster::getId)
                .eq(KnowledgeQuestionCluster::getId, id)
                .eq(KnowledgeQuestionCluster::getStatus, QuestionClusterConstants.STATUS_PUBLISHED)
                .one();
        if (cluster == null) {
            throw new ServiceException("该 FAQ 已失效");
        }

        ChatMessageRecordService.FeedbackSnapshot snapshot = chatMessageRecordService.findFeedback(request.getMessageId());
        if (snapshot == null) {
            throw new ServiceException("反馈记录不存在，请刷新后重试");
        }
        // 归属校验：会话必须是当前用户创建的，文案与“不存在”一致，防探测。
        if (!ownsMessageSession(snapshot.sessionId())) {
            throw new ServiceException("反馈记录不存在，请刷新后重试");
        }
        // 绑定校验：params 里的 faq_id 必须等于本次提交的 FAQ，堵“给 A 点反馈记到 B 上”。
        if (snapshot.faqId() == null || !snapshot.faqId().equals(id)) {
            throw new ServiceException("反馈记录不存在，请刷新后重试");
        }
        // 类型白名单：只评中台补写的 FAQ 直答助手消息，拒答/澄清等一律不可。
        if (!ChatMessageDocument.SOURCE_PRODUCT_AGENT_PLATFORM.equals(snapshot.sourceType())
                || !ChatMessageDocument.ROLE_ASSISTANT.equals(snapshot.role())) {
            throw new ServiceException("该回答不支持反馈");
        }
        int previous = snapshot.status();
        // 互斥：已选一种时不允许直接切到另一种，前端会禁用按钮，这里兜底。
        if (previous != KnowledgeQueryConstants.FEEDBACK_NONE && previous != target) {
            throw new ServiceException("请先取消已有反馈");
        }
        // 再次点击同一按钮表示取消。
        int newStatus = previous == target ? KnowledgeQueryConstants.FEEDBACK_NONE : target;

        // faq_id 与状态一起写回 params，外部历史接口读到的就是最新值。
        if (!chatMessageRecordService.compareAndSetFeedback(
                request.getMessageId(), snapshot.params(), id, newStatus)) {
            // 并发下已被其他请求改写，返回持久化后的权威状态，避免重复计数。
            log.info("FAQ 反馈状态已被并发修改，直接返回当前状态，id={}, messageId={}", id, request.getMessageId());
            return buildFeedbackResult(id, request.getMessageId());
        }

        int[] deltas = feedbackDeltas(previous, newStatus);
        updateFeedbackCount(id, deltas[0], deltas[1]);
        return buildFeedbackResult(id, request.getMessageId());
    }

    /** 判断消息所属会话是否由当前用户创建；会话 ID 非法或缺失一律按不归属处理。 */
    private boolean ownsMessageSession(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return false;
        }
        final long sessionKey;
        try {
            sessionKey = Long.parseLong(sessionId.trim());
        } catch (NumberFormatException exception) {
            return false;
        }
        KnowledgeQuerySession session = knowledgeQuerySessionService.lambdaQuery()
                .select(KnowledgeQuerySession::getId, KnowledgeQuerySession::getCreateUserId)
                .eq(KnowledgeQuerySession::getId, sessionKey)
                .one();
        return session != null && SecurityUtils.getUserId().equals(session.getCreateUserId());
    }

    /**
     * 计算一次反馈迁移对两个计数器的增量。
     *
     * <p>由于反馈互斥，正常迁移只会有一个方向非零；取消时对应计数器减一。</p>
     */
    static int[] feedbackDeltas(int oldStatus, int newStatus) {
        int helpfulDelta = 0;
        int unhelpfulDelta = 0;
        if (newStatus == KnowledgeQueryConstants.FEEDBACK_HELPFUL) {
            helpfulDelta++;
        } else if (newStatus == KnowledgeQueryConstants.FEEDBACK_UNHELPFUL) {
            unhelpfulDelta++;
        }
        if (oldStatus == KnowledgeQueryConstants.FEEDBACK_HELPFUL) {
            helpfulDelta--;
        } else if (oldStatus == KnowledgeQueryConstants.FEEDBACK_UNHELPFUL) {
            unhelpfulDelta--;
        }
        return new int[]{helpfulDelta, unhelpfulDelta};
    }

    /**
     * 读取最新的计数与持久化状态，作为接口返回值。
     */
    private KnowledgeFaqModels.KnowledgeFaqFeedbackResult buildFeedbackResult(Long id, String messageId) {
        KnowledgeQuestionCluster current = this.lambdaQuery()
                .select(KnowledgeQuestionCluster::getId,
                        KnowledgeQuestionCluster::getHelpfulCount,
                        KnowledgeQuestionCluster::getUnhelpfulCount)
                .eq(KnowledgeQuestionCluster::getId, id)
                .one();
        KnowledgeFaqModels.KnowledgeFaqFeedbackResult result = new KnowledgeFaqModels.KnowledgeFaqFeedbackResult();
        result.setId(id);
        ChatMessageRecordService.FeedbackSnapshot latest = chatMessageRecordService.findFeedback(messageId);
        result.setFeedbackStatus(latest == null ? KnowledgeQueryConstants.FEEDBACK_NONE : latest.status());
        result.setHelpfulCount(current == null || current.getHelpfulCount() == null ? 0L : current.getHelpfulCount());
        result.setUnhelpfulCount(current == null || current.getUnhelpfulCount() == null ? 0L : current.getUnhelpfulCount());
        return result;
    }

    /**
     * 按增量更新反馈计数；减一用 GREATEST 兜底，避免历史脏数据出现负数。
     *
     * <p>单条 UPDATE 完成，不写 update_time/update_user_id，防止点击把列表顺序打乱。</p>
     */
    private void updateFeedbackCount(Long id, int helpfulDelta, int unhelpfulDelta) {
        try {
            if (helpfulDelta > 0) {
                this.lambdaUpdate()
                        .eq(KnowledgeQuestionCluster::getId, id)
                        .setSql(" helpful_count = COALESCE(helpful_count, 0) + 1 ")
                        .update();
            } else if (helpfulDelta < 0) {
                this.lambdaUpdate()
                        .eq(KnowledgeQuestionCluster::getId, id)
                        .setSql(" helpful_count = GREATEST(COALESCE(helpful_count, 0) - 1, 0) ")
                        .update();
            } else if (unhelpfulDelta > 0) {
                this.lambdaUpdate()
                        .eq(KnowledgeQuestionCluster::getId, id)
                        .setSql(" unhelpful_count = COALESCE(unhelpful_count, 0) + 1 ")
                        .update();
            } else if (unhelpfulDelta < 0) {
                this.lambdaUpdate()
                        .eq(KnowledgeQuestionCluster::getId, id)
                        .setSql(" unhelpful_count = GREATEST(COALESCE(unhelpful_count, 0) - 1, 0) ")
                        .update();
            }
        } catch (RuntimeException exception) {
            log.error("FAQ反馈计数更新失败，id={}, helpfulDelta={}, unhelpfulDelta={}",
                    id, helpfulDelta, unhelpfulDelta, exception);
        }
    }

    private boolean updateExposureCount(List<Long> ids) {
        try {
            return this.lambdaUpdate()
                    .in(KnowledgeQuestionCluster::getId, ids)
                    .setSql(" exposure_count = COALESCE(exposure_count, 0) + 1 ")
                    .update();
        } catch (RuntimeException exception) {
            log.error("FAQ曝光数计数失败，ids={}, error={}", ids, exception);
            return false;
        }
    }

    private boolean updateFaqClickCount(List<Long> ids) {
        try {
            return this.lambdaUpdate()
                    .in(KnowledgeQuestionCluster::getId, ids)
                    .setSql(" faq_click_count = COALESCE(faq_click_count, 0) + 1 ")
                    .update();
        } catch (Exception e) {
            log.error("FAQ点击数计数失败，ids={}, error={}", ids, e);
            return false;
        }
    }


    @Override
    public IPage<KnowledgeQuestionCluster> pageKnowledgeMissing(Page<Object> objectPage, KnowledgeQuestionCluster query) {
        query.setKnowledgeUnitName(query.getKnowledgeUnitName());
        query.setStandardQuestion(query.getStandardQuestion());

        IPage<KnowledgeQuestionCluster> result = baseMapper.selectKnowledgeMissingPage(objectPage, query);
        return result;
    }


}