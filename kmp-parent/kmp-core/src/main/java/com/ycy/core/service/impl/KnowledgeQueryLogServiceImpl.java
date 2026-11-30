package com.ycy.core.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ycy.core.constant.KnowledgeQuestionClusterCheckConstants;
import com.ycy.core.entity.KnowledgeQueryLog;
import com.ycy.core.mapper.KnowledgeQueryLogMapper;
import com.ycy.core.service.KnowledgeQueryLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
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

    /**
     * 根据时间范围和检测状态查询待检测的知识查询问题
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
}
