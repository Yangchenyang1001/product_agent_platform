package com.ycy.core.service;

import com.baomidou.mybatisplus.spring.service.IService;
import com.ycy.core.dto.KnowledgeExternalQueryLogModels;
import com.ycy.core.entity.KnowledgeQueryLog;

import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 直接知识查询日志表 服务类
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
public interface KnowledgeQueryLogService extends IService<KnowledgeQueryLog> {
    /** 读取截止时间前仍待检测且具有改写问题和知识单元的日志。 */
    List<KnowledgeQueryLog> findPendingQuestions(LocalDateTime rangeEndTime);

    KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult saveQueryLog(KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectRequest request);
}
