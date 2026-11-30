package com.ycy.core.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ycy.core.constant.KnowledgeQueryConstants;
import com.ycy.core.constant.KnowledgeQuestionClusterCheckConstants;
import com.ycy.core.dto.KnowledgeExternalQueryLogModels;
import com.ycy.core.entity.KnowledgeQueryLog;
import com.ycy.core.mapper.KnowledgeQueryLogMapper;
import com.ycy.core.service.KnowledgeQueryLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * <p>
 * 直接知识查询日志表 服务实现类
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
@Service
public class KnowledgeQueryLogServiceImpl extends ServiceImpl<KnowledgeQueryLogMapper, KnowledgeQueryLog> implements KnowledgeQueryLogService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeQueryLogServiceImpl.class);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");


    /**
     * 根据时间范围和检测状态查询待检测的知识查询问题
     *
     * @param rangeEndTime 范围结束时间
     * @return 待检测的知识查询问题列表
     */
    @Override
    public List<KnowledgeQueryLog> findPendingQuestions(LocalDateTime rangeEndTime) {

        log.info("开始读取检测问题， rangeEndTime={}", rangeEndTime);

        List<KnowledgeQueryLog> questions = lambdaQuery()
                .lt(KnowledgeQueryLog::getRequestStartTime, rangeEndTime)
                .eq(KnowledgeQueryLog::getClusterCheckStatus, KnowledgeQuestionClusterCheckConstants.CHECK_PENDING)
                .apply("CHAR_LENGTH(TRIM(rewirtten_query)) > 0")
                .apply("JSON_LENGTH(item_names) > 0")
                .orderByAsc(KnowledgeQueryLog::getRequestStartTime, KnowledgeQueryLog::getId)
                .list();

        log.info("待检测问题读取完成，count={}", questions.size());
        return questions;
    }


    /**
     * {@inheritDoc}
     */
    @Override
    public KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult saveQueryLog(KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectRequest request) {
        String requestId = request.getRequestId().trim();
        // 外部超时重试很常见：同一 requestId 只落一条，重复上报直接返回已接收。
        if (lambdaQuery().eq(KnowledgeQueryLog::getRequestId, requestId).count() > 0) {
            log.info("查询日志已存在，忽略重复上报，requestId={}", requestId);
            return buildResult(requestId);
        }
        List<String> itemNameList = request.getItemNames();

        KnowledgeQueryLog queryLog = new KnowledgeQueryLog();
        queryLog.setRequestId(requestId);
        queryLog.setRewirttenQuery(request.getRewirttenQuery());
        queryLog.setUserId(request.getUserId());
        queryLog.setRequestStartTime(request.getRequestStartTime().atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime());
        queryLog.setFirstTokenTime(request.getFirstTokenTime() == null ? null
                : request.getFirstTokenTime().atZoneSameInstant(BUSINESS_ZONE).toLocalDateTime());
        queryLog.setInputTokenCount(request.getInputTokenCount());
        queryLog.setOutputTokenCount(request.getOutputTokenCount());
        queryLog.setItemNames(itemNameList);            // 实体有 JacksonTypeHandler，直接给 List 即可
        queryLog.setQueryStatus(request.getQueryStatus());
        queryLog.setAnswerType(request.getAnswerType());
        // 显式给检测状态，避免 MP 的 NOT_NULL 插入策略省略该列后永远查不到待检测记录。
        queryLog.setClusterCheckStatus(KnowledgeQuestionClusterCheckConstants.CHECK_PENDING);
        queryLog.setFeedbackStatus(KnowledgeQueryConstants.FEEDBACK_NONE);
        queryLog.setCreateTime(LocalDateTime.now());
        queryLog.setUpdateTime(LocalDateTime.now());
        queryLog.setIsDeleted(0);

        try {
            this.save(queryLog);
        } catch (DuplicateKeyException error) {
            // request_id 有唯一索引时兜住并发重复，回执与首次保持一致
            log.info("查询日志并发重复上报，requestId={}", requestId);
        }

        return buildResult(requestId);
    }

    /** 统一构造回执：重复上报与首次上报返回一致，外部可安全重试。 */
    private KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult buildResult(String requestId) {
        KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult result = new KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult();
        result.setRequestId(requestId);
        result.setAccepted(true);
        return result;
    }
}
