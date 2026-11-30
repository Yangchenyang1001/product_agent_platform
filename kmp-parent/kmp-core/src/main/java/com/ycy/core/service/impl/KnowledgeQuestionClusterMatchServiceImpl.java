package com.ycy.core.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ycy.common.exception.ServiceException;
import com.ycy.core.client.KnowledgeQwenRerankerClient;
import com.ycy.core.constant.KnowledgeQuestionClusterCheckConstants;
import com.ycy.core.constant.QuestionClusterConstants;
import com.ycy.core.dto.KnowledgeQwenRerankerModels;
import com.ycy.core.dto.KnowledgeRecentQuestion;
import com.ycy.core.dto.record.QuestionMetricDeltas;
import com.ycy.core.dto.record.StageOutcome;
import com.ycy.core.entity.KnowledgeQueryLog;
import com.ycy.core.entity.KnowledgeQuestionCluster;
import com.ycy.core.entity.KnowledgeUnit;
import com.ycy.core.service.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class KnowledgeQuestionClusterMatchServiceImpl implements KnowledgeQuestionClusterMatchService {
    @Value("${kmp.question-cluster-check.candidate-top-k}")
    private int candidateTopK;

    @Value("${kmp.question-cluster-check.high-score}")
    private BigDecimal highScore;

    @Value("${kmp.question-cluster-check.medium-score}")
    private BigDecimal mediumScore;

    @Value("${kmp.question-cluster-check.pending-count}")
    private long pendingCount;

    @Autowired
    private KnowledgeQwenRerankerClient rerankerClient;

    @Autowired
    private KnowledgeQueryLogService queryLogService;

    @Autowired
    private KnowledgeQuestionClusterVectorService vectorService;
    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Autowired
    private KnowledgeQuestionClusterService questionClusterService;

    @Autowired
    private KnowledgeQuestionClusterSemanticService semanticService;

    private static final Logger log = LoggerFactory.getLogger(KnowledgeQuestionClusterMatchServiceImpl.class);

    /**
     * 单题匹配入口。
     *
     * <p>已生成问题簇的问题只补写向量、禁止重建；其余问题依次经过三个阶段：
     * {@link #stage_1_unit}（知识单元判断）、{@link #stage_2_recall}（向量召回 + 重排判断）、
     * {@link #stage_3_llm}（LLM 语义判断）。第二层能给出结论时不再进入第三层。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int matchQuestion(Long taskId, KnowledgeQueryLog question, Long operatorUserId) {
        String rewrittenQuestion = trimToEmpty(question.getRewirttenQuery());
        log.info("-------------------- [问题簇检测][单题开始] taskId={}，questionId={} --------------------", taskId, question.getId());

        // 0. 问题簇 ID 非空说明此前已建簇成功，此处只恢复向量，禁止重建
        if (question.getQuestionClusterId() != null) {
            KnowledgeQuestionCluster retryCluster = questionClusterService.getById(question.getQuestionClusterId());
            if (retryCluster == null) {
                throw new ServiceException("待补写向量的问题簇不存在");
            }
            log.info("[问题簇检测][恢复处理] 复用已创建问题簇并补写向量，questionId={}，questionClusterId={}", question.getId(), retryCluster.getId());
            vectorService.saveQuestionClusterVector(retryCluster);
            completeQuestion(question, retryCluster.getId());
            return KnowledgeQuestionClusterCheckConstants.ACTION_CREATED;
        }

        // 0.1 没有改写内容就无法比对和建簇，直接跳过（原实现会在 trim 处 NPE）
        if (!StringUtils.hasText(rewrittenQuestion)) {
            updateStatusQuestion(question, KnowledgeQuestionClusterCheckConstants.CHECK_SKIPPED);
            logSingleResult(taskId, question.getId(), "问题改写内容为空", null);
            return KnowledgeQuestionClusterCheckConstants.ACTION_SKIPPED;
        }

        // 1. 第一层：知识单元判断
        KnowledgeUnit unit = stage_1_unit(taskId, question);
        if (unit == null) {
            return KnowledgeQuestionClusterCheckConstants.ACTION_SKIPPED;
        }

        QuestionMetricDeltas questionMetricDeltas = QuestionMetricDeltas.resolveQuestionMetricDeltas(question);

        // 2. 第二层：向量召回 + 重排判断
        StageOutcome outcome = stage_2_recall(taskId, question, unit, operatorUserId, questionMetricDeltas, rewrittenQuestion);
        if (outcome.isDecided()) {
            return outcome.action();
        }

        // 3. 第三层：重排落在中分区间的才交给 LLM 终审
        return stage_3_llm(taskId, question, unit, operatorUserId, questionMetricDeltas, outcome.candidate(), rewrittenQuestion);
    }

    /**
     * 第一层：知识单元判断。
     *
     * <p>只有问题恰好命中唯一一个知识单元时才允许归簇；多知识单元、无知识单元、知识单元重名都按跳过处理。</p>
     *
     * @return 唯一命中的知识单元；无法唯一确定时返回 {@code null}，由调用方按跳过处理
     */
    private KnowledgeUnit stage_1_unit(Long taskId, KnowledgeQueryLog question) {
        List<String> itemNames = question.getItemNames();
        String submittedItemName = (itemNames != null && itemNames.size() == 1) ? itemNames.get(0) : null;
        // 原实现直接 itemNames.size() 会在 null 上 NPE，itemNames 为空列表时又会 get(0) 越界
        if (!StringUtils.hasText(submittedItemName)) {
            updateStatusQuestion(question, KnowledgeQuestionClusterCheckConstants.CHECK_SKIPPED);
            String reason = (itemNames != null && itemNames.size() > 1) ? "跳过多知识单元问题" : "缺少唯一知识单元";
            log.info("[问题簇检测][第一层：知识单元判断] 结果=跳过，questionId={}，itemNames={}", question.getId(), itemNames);
            logSingleResult(taskId, question.getId(), reason, null);
            return null;
        }

        List<KnowledgeUnit> units = knowledgeUnitService.list(
                new LambdaQueryWrapper<KnowledgeUnit>()
                        .eq(KnowledgeUnit::getKnowledgeUnitName, submittedItemName.trim())
                        // LIMIT 2 是一个"唯一性探针"——只取 2 条就够区分"有没有重名",而且能顺带把要用的数据拿到。
                        .last("LIMIT 2")
        );
        if (units.size() != 1) {
            throw new ServiceException("知识单元名称无法唯一匹配");
        }
        KnowledgeUnit unit = units.get(0);
        log.info("[问题簇检测][第一层：知识单元判断] 结果=通过，questionId={}，knowledgeUnitId={}，itemName={}",
                question.getId(), unit.getId(), unit.getKnowledgeUnitName());
        log.info("----------------------------------------第一层：知识单元判断结束-------------------------------------------");
        return unit;
    }

    /**
     * 第二层：向量召回 + 重排判断。
     *
     * <p>无簇、无候选、重排结果不可用、高分、低分五种情况在本层直接给出结论；
     * 只有得分落在 [mediumScore, highScore) 区间时返回"待裁决"，交由第三层 LLM 判断。</p>
     */
    private StageOutcome stage_2_recall(Long taskId, KnowledgeQueryLog question, KnowledgeUnit unit,
                                        Long operatorUserId, QuestionMetricDeltas questionMetricDeltas,
                                        String rewrittenQuestion) {
        // 只判"有没有问题簇"，用 count 取代原来把整张簇列表拉回来判空
        long existingClusterCount = questionClusterService.count(
                new LambdaQueryWrapper<KnowledgeQuestionCluster>()
                        .eq(KnowledgeQuestionCluster::getKnowledgeUnitId, unit.getId())
        );
        if (existingClusterCount == 0L) {
            log.info("[问题簇检测][第二层：候选判断] 当前知识单元没有问题簇，直接新建，questionId={}", question.getId());
            return createOutcome(taskId, question, unit, operatorUserId, questionMetricDeltas, "新建问题簇");
        }

        List<KnowledgeQuestionCluster> candidates = vectorService.searchCandidates(
                rewrittenQuestion, unit.getKnowledgeUnitName().trim(), unit.getId(), candidateTopK
        );
        log.info("[问题簇检测][第二层：向量召回] questionId={}，有效候选数量={}，TopK={}",
                question.getId(), candidates.size(), candidateTopK);

        if (candidates.isEmpty()) {
            log.info("[问题簇检测][第二层：候选判断] 结果=无候选，新建问题簇，questionId={}", question.getId());
            return createOutcome(taskId, question, unit, operatorUserId, questionMetricDeltas, "新建问题簇");
        }

        List<KnowledgeQwenRerankerModels.RankedCandidate> ranked = rerankerClient.rerank(rewrittenQuestion, candidates);
        // 重排可能返回空列表或空得分，原来直接 get(0) 会越界 / compareTo 会 NPE
        KnowledgeQwenRerankerModels.RankedCandidate first =
                (ranked == null || ranked.isEmpty()) ? null : ranked.get(0);
        if (first == null || first.getCandidate() == null || first.getScore() == null) {
            log.warn("[问题簇检测][第二层：重排判断] 重排结果不可用，按新建处理，questionId={}", question.getId());
            return createOutcome(taskId, question, unit, operatorUserId, questionMetricDeltas, "新建问题簇");
        }

        BigDecimal firstScore = first.getScore();
        log.info("[问题簇检测][第二层：重排判断] questionId={}，第一候选ID={}，得分={}，高分阈值={}，中分阈值={}",
                question.getId(), first.getCandidate().getId(), firstScore, highScore, mediumScore);
        log.info("----------------------------------------第二层：向量召回结束-------------------------------------------");

        if (firstScore.compareTo(highScore) >= 0) {
            StageOutcome outcome = associateOutcome(taskId, question, first.getCandidate(), operatorUserId, questionMetricDeltas, "关联已有问题簇");
            log.info("[问题簇检测][第二层：重排判断] 结果=高分直接关联，questionId={}，questionClusterId={}",
                    question.getId(), outcome.clusterId());
            return outcome;
        }
        if (firstScore.compareTo(mediumScore) < 0) {
            StageOutcome outcome = createOutcome(taskId, question, unit, operatorUserId, questionMetricDeltas, "新建问题簇");
            log.info("[问题簇检测][第二层：重排判断] 结果=低分新建，questionId={}，questionClusterId={}",
                    question.getId(), outcome.clusterId());
            return outcome;
        }
        return StageOutcome.pending(first.getCandidate());
    }

    /**
     * 第三层：LLM 语义判断，只处理重排得分落在中分区间的问题。
     */
    private int stage_3_llm(Long taskId, KnowledgeQueryLog question, KnowledgeUnit unit, Long operatorUserId,
                            QuestionMetricDeltas questionMetricDeltas, KnowledgeQuestionCluster candidate,
                            String rewrittenQuestion) {
        log.info("[问题簇检测][第三层：LLM 语义判断] 开始，候选问题簇ID={}", candidate.getId());
        boolean matched = semanticService.shouldMatch(rewrittenQuestion, candidate);
        log.info("----------------------------------------第三层：LLM 语义判断结束-------------------------------------------");
        StageOutcome outcome = matched
                ? associateOutcome(taskId, question, candidate, operatorUserId, questionMetricDeltas, "LLM 判断后关联")
                : createOutcome(taskId, question, unit, operatorUserId, questionMetricDeltas, "LLM 判断后新建");
        return outcome.action();
    }

    /**
     * 新建问题簇、记录单题结果，并返回"已定论"的判定结果。
     */
    private StageOutcome createOutcome(Long taskId, KnowledgeQueryLog question, KnowledgeUnit unit,
                                       Long operatorUserId, QuestionMetricDeltas questionMetricDeltas, String result) {
        Long clusterId = createCluster(question, unit, operatorUserId, questionMetricDeltas);
        logSingleResult(taskId, question.getId(), result, clusterId);
        return StageOutcome.decided(KnowledgeQuestionClusterCheckConstants.ACTION_CREATED, clusterId);
    }

    /**
     * 关联已有问题簇、记录单题结果，并返回"已定论"的判定结果。
     */
    private StageOutcome associateOutcome(Long taskId, KnowledgeQueryLog question, KnowledgeQuestionCluster candidate,
                                          Long operatorUserId, QuestionMetricDeltas questionMetricDeltas, String result) {
        Long clusterId = associateCluster(candidate, question, operatorUserId, questionMetricDeltas);
        logSingleResult(taskId, question.getId(), result, clusterId);
        return StageOutcome.decided(KnowledgeQuestionClusterCheckConstants.ACTION_MATCHED, clusterId);
    }

    private Long associateCluster(KnowledgeQuestionCluster candidate, KnowledgeQueryLog question, Long operatorUserId, QuestionMetricDeltas metricDeltas) {
        KnowledgeQuestionCluster current = questionClusterService.getById(candidate.getId());
        if (current == null) {
            throw new ServiceException("候选问题簇已失效");
        }

        List<KnowledgeRecentQuestion> recentQuestions = new ArrayList<>();
        if (current.getRecentQuestions() != null) {
            recentQuestions.addAll(current.getRecentQuestions());
        }
        //移出相同问题
        recentQuestions.removeIf(item -> question.getId().toString().equals(item.getQuestionId()));
        //插入当前问题
        recentQuestions.add(0, toRecentQuestion(question));
        //如果个数超过10个则截取前十
        if (recentQuestions.size() > 10) {
            recentQuestions = new ArrayList<>(recentQuestions.subList(0, 10));
        }

        long newCount = valueOrZero(current.getAssociationCount()) + 1;
        current.setAssociationCount(newCount);
        current.setHelpfulCount(valueOrZero(current.getHelpfulCount()) + metricDeltas.helpfulDelta());
        current.setUnhelpfulCount(valueOrZero(current.getUnhelpfulCount()) + metricDeltas.unhelpfulDelta());
        current.setRefusalCount(valueOrZero(current.getRefusalCount()) + metricDeltas.refusalDelta());
        current.setRecentQuestions(recentQuestions);
        //达到累计阈值时直接转为待发布
        if (newCount >= pendingCount
                && Integer.valueOf(QuestionClusterConstants.STATUS_ACCUMULATING).equals(current.getStatus())) {
            current.setStatus(QuestionClusterConstants.STATUS_PENDING);
        }
        current.setUpdateUserId(operatorUserId);
        current.setUpdateTime(LocalDateTime.now());
        questionClusterService.updateById(current);
        completeQuestion(question, current.getId());
        return current.getId();

    }

    /**
     * 将可能为空的累计值转换为零。
     */
    private long valueOrZero(Long value) {
        return value == null ? 0L : value;
    }

    private Long createCluster(KnowledgeQueryLog question, KnowledgeUnit unit, Long operatorUserId, QuestionMetricDeltas questionMetricDeltas) {
        String rewrittenQuestion = trimToEmpty(question.getRewirttenQuery());
        if (rewrittenQuestion.isEmpty()) {
            throw new ServiceException("新建问题簇的标准问题不能为空");
        }
        if (rewrittenQuestion.length() > QuestionClusterConstants.MAX_QUESTION_LENGTH) {
            throw new ServiceException("新建问题簇的标准问题不能超过200个字符");
        }
        KnowledgeQuestionCluster cluster = new KnowledgeQuestionCluster();
        cluster.setStandardQuestion(rewrittenQuestion);
        cluster.setStandardAnswer(null);
        cluster.setKnowledgeUnitId(unit.getId());
        cluster.setKnowledgeGroupId(unit.getKnowledgeGroupId());
        cluster.setStatus(QuestionClusterConstants.STATUS_ACCUMULATING);
        cluster.setAssociationCount(1L);
        cluster.setFaqClickCount(0L);
        cluster.setExposureCount(0L);
        cluster.setHelpfulCount((long) questionMetricDeltas.helpfulDelta());
        cluster.setUnhelpfulCount((long) questionMetricDeltas.unhelpfulDelta());
        cluster.setRefusalCount((long) questionMetricDeltas.refusalDelta());
        cluster.setRecentQuestions(List.of(this.toRecentQuestion(question)));
        cluster.setCreateUserId(operatorUserId);
        cluster.setCreateTime(LocalDateTime.now());
        cluster.setIsDeleted(0);
        questionClusterService.save(cluster);

        // 生成当前问题的向量
        vectorService.saveQuestionClusterVector(cluster);

        // 标记问题日志为"完成"并回写问题簇 ID（原实现在这里多写了一次 updateById，已合并到 completeQuestion）
        completeQuestion(question, cluster.getId());
        return cluster.getId();
    }

    /**
     * 将查询日志转换为最近问题。
     *
     * @param question
     * @return
     */
    private KnowledgeRecentQuestion toRecentQuestion(KnowledgeQueryLog question) {
        KnowledgeRecentQuestion recentQuestion = new KnowledgeRecentQuestion();
        recentQuestion.setQuestionId(question.getId().toString());
        recentQuestion.setRewrittenQuestion(trimToEmpty(question.getRewirttenQuery()));
        recentQuestion.setQuestionTime(question.getRequestStartTime());
        return recentQuestion;
    }


    /**
     * 将查询日志标记为已完成并保存问题簇 ID。
     *
     * @param question
     * @param clusterId
     */
    private void completeQuestion(KnowledgeQueryLog question, Long clusterId) {
        question.setClusterCheckStatus(KnowledgeQuestionClusterCheckConstants.CHECK_COMPLETED);
        question.setQuestionClusterId(clusterId);
        question.setUpdateTime(LocalDateTime.now());
        queryLogService.updateById(question);
    }

    /**
     * 将查询日志标记为指定状态并保存。
     *
     * @param question
     * @param status
     */
    private void updateStatusQuestion(KnowledgeQueryLog question, int status) {
        question.setClusterCheckStatus(status);
        question.setUpdateTime(LocalDateTime.now());
        queryLogService.updateById(question);
    }


    /**
     * 记录单题结果。 最终执行结果日志打印
     *
     * @param taskId
     * @param questionId
     * @param result
     * @param clusterId
     */
    private void logSingleResult(Long taskId, Long questionId, String result, Long clusterId) {
        log.info("-------------------- [问题簇检测][单题完成] taskId={}，questionId={}，结果={}，questionClusterId={} --------------------",
                taskId, questionId, result, clusterId);
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }


}
