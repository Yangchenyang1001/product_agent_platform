package com.ycy.core.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.ycy.common.exception.ServiceException;
import com.ycy.core.constant.KnowledgeQuestionClusterCheckConstants;
import com.ycy.core.entity.KnowledgeQueryLog;
import com.ycy.core.entity.KnowledgeQuestionClusterCheckTask;
import com.ycy.core.mapper.KnowledgeQuestionClusterCheckTaskMapper;
import com.ycy.core.service.KnowledgeQueryLogService;
import com.ycy.core.service.KnowledgeQuestionClusterCheckTaskService;
import com.ycy.core.service.KnowledgeQuestionClusterMatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * <p>
 * 问题簇检测任务表 服务实现类
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
@Service
public class KnowledgeQuestionClusterCheckTaskServiceImpl extends ServiceImpl<KnowledgeQuestionClusterCheckTaskMapper, KnowledgeQuestionClusterCheckTask> implements KnowledgeQuestionClusterCheckTaskService {


    private static final Logger log = LoggerFactory.getLogger(KnowledgeQuestionClusterCheckTaskServiceImpl.class);

    // BUSINESS_ZONE: 避免 Docker 容器 / 海外云服务器 / 某些 CI 环境中时区错误
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");


    @Autowired
    @Qualifier("questionClusterCheckExecutor")
    private ThreadPoolTaskExecutor taskExecutor;

    @Override
    public Long createManualTask(Long userId) {
        LocalDateTime triggerTime = LocalDateTime.now(BUSINESS_ZONE);
        LocalDateTime currentHourStart = triggerTime.truncatedTo(ChronoUnit.HOURS);
        Long taskId = this.saveTask(
                KnowledgeQuestionClusterCheckConstants.TRIGGER_MANUAL, //手动任务
                currentHourStart.minusHours(1),  // 窗口起点：上一个整点
                triggerTime, // 窗口终点：当前时刻
                userId
        );
        this.submitTask(taskId, userId);
        return taskId;
    }

    private void submitTask(Long taskId, Long userId) {
        try {
            taskExecutor.execute(() -> this.executeTask(taskId));
        } catch (Exception e) {
            log.warn("[问题簇检测][提交失败] taskId={}，异常类型={}，原因={}",
                    taskId, e.getClass().getSimpleName(), safeMessage(e, "任务提交失败"));
            KnowledgeQuestionClusterCheckTask task = getById(taskId);
            task.setTaskStatus(KnowledgeQuestionClusterCheckConstants.TASK_FAILED);
            task.setFailureReason("检测任务提交失败");
            task.setFinishTime(LocalDateTime.now(BUSINESS_ZONE));
            task.setUpdateUserId(userId);
            task.setUpdateTime(LocalDateTime.now(BUSINESS_ZONE));
            updateById(task);
            throw new ServiceException("检测任务提交失败，请稍后重试");
        }
    }

    /**
     * 提取适合业务日志展示的简短异常原因。
     */
    private String safeMessage(Throwable throwable, String fallback) {
        Throwable cause = throwable.getCause() == null ? throwable : throwable.getCause();
        if (cause instanceof ServiceException && cause.getMessage() != null && !cause.getMessage().isBlank()) {
            return cause.getMessage();
        }
        return fallback;
    }

    private Long saveTask(int triggerManual, LocalDateTime startTime, LocalDateTime EndTime
            , Long userId) {
        KnowledgeQuestionClusterCheckTask task = new KnowledgeQuestionClusterCheckTask();
        task.setTriggerType(triggerManual); // 触发类型
        task.setRangeStartTime(startTime);
        task.setRangeEndTime(EndTime);
        task.setTaskStatus(KnowledgeQuestionClusterCheckConstants.TASK_PENDING); // 待执行
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCreatedClusterCount(0);
        task.setMatchedClusterCount(0);
        task.setCreateUserId(userId);
        task.setCreateTime(LocalDateTime.now(BUSINESS_ZONE));
        task.setIsDeleted(0);
        save(task);
        return task.getId();
    }

    @Override
    public Long createHourlyTask(LocalDateTime triggerTime) {
        LocalDateTime end = triggerTime.atZone(BUSINESS_ZONE).withMinute(0)
                .withSecond(0).withNano(0).toLocalDateTime();
        return saveTask(KnowledgeQuestionClusterCheckConstants.TRIGGER_AUTO,
                end.minusHours(1), end, null);
    }


    @Autowired
    private KnowledgeQueryLogService queryLogService;

    private static final long SYSTEM_OPERATOR_USER_ID = 1L;

    @Override
    public void executeTask(Long taskId) {

        //获取任务
        KnowledgeQuestionClusterCheckTask task = getById(taskId);
        //任务不存在终止
        if (task == null || !Integer.valueOf(KnowledgeQuestionClusterCheckConstants.TASK_PENDING).equals(task.getTaskStatus())) {
            // 日志信息
            log.warn("[问题簇检测][任务忽略] taskId={}，任务不存在或者任务状态不是待执行", taskId);
            return;
        }
        // 更新任务状态为在运行 以及时间
        LocalDateTime startTime = LocalDateTime.now(BUSINESS_ZONE);
        task.setTaskStatus(KnowledgeQuestionClusterCheckConstants.TASK_RUNNING); // 设置任务状态为运行中
        task.setStartTime(startTime); // 设置开始时间为当前时间
        task.setUpdateTime(startTime); // 设置更新时间为当前时间
        this.updateById(task);
        log.info("==================== [问题簇检测][批次开始] taskId={}，触发类型={}，截止时间={} ====================",
                taskId, triggerName(task.getTriggerType()), task.getRangeEndTime());


        try {
            //获取所有未处理的任务， 由于批量任务按照小时处理， 所以为当前小时未处理的数据
            List<KnowledgeQueryLog> pendingQuestions = queryLogService.findPendingQuestions(task.getRangeEndTime());
            log.info("[问题簇检测][批次扫描] taskId={}，待处理问题数={}，说明=包含历史失败后仍待检测的问题", taskId, pendingQuestions.size());

            TaskStatistics statistics = this.executeQuestions(task, pendingQuestions);
            this.finishTask(task, statistics, null);
        } catch (Exception e) {
            this.finishTask(task, new TaskStatistics(), safeMessage(e, "检测任务执行失败"));
            log.error("==================== [问题簇检测][批次异常] taskId={}，异常类型={}，原因={} ====================",
                    taskId, e.getClass().getSimpleName(), safeMessage(e, "检测任务执行失败"));
        }


    }


    private String triggerName(Integer triggerType) {
        return Integer.valueOf(KnowledgeQuestionClusterCheckConstants.TRIGGER_MANUAL).equals(triggerType)
                ? "管理员手工触发" : "Quartz自动触发";
    }

    /**
     * 当前批次的内存统计，不承担单题持久化职责。
     */
    private static class TaskStatistics {
        private int total;// 总数
        private int failed;// 失败数
        private int skipped;// 跳过数
        private int created;// 创建数
        private int matched;// 匹配数
    }

    @Autowired
    private KnowledgeQuestionClusterMatchService matchService;

    private TaskStatistics executeQuestions(KnowledgeQuestionClusterCheckTask task, List<KnowledgeQueryLog> pendingQuestions) {
        TaskStatistics statistics = new TaskStatistics();

        for (KnowledgeQueryLog question : pendingQuestions) {

            statistics.total++;


            try {
                //系统自动任务 默认管理员用户id
                Long operatorUserId = task.getCreateUserId() == null ? SYSTEM_OPERATOR_USER_ID : task.getCreateUserId();

                //匹配问题 比较问题与问题簇的是否是同一个问题
                int action = matchService.matchQuestion(task.getId(), question, operatorUserId);

//                int action = KnowledgeQuestionClusterCheckConstants.ACTION_MATCHED;
                // 按单题最终动作生成批次摘要，不再读取任务明细表二次汇总。
                if (action == KnowledgeQuestionClusterCheckConstants.ACTION_MATCHED) {
                    statistics.matched++;
                } else if (action == KnowledgeQuestionClusterCheckConstants.ACTION_CREATED) {
                    statistics.created++;
                } else if (action == KnowledgeQuestionClusterCheckConstants.ACTION_SKIPPED) {
                    statistics.skipped++;
                }
            } catch (RuntimeException exception) {
                statistics.failed++;
                log.warn("[问题簇检测][单题失败] taskId={}，questionId={}，异常类型={}，原因={}；状态保持待检测，下个批次自动重试",
                        task.getId(), question.getId(), exception.getClass().getSimpleName(),
                        safeMessage(exception, "单题处理失败"));
            }

        }
        return statistics;
    }

    private void finishTask(KnowledgeQuestionClusterCheckTask task, TaskStatistics statistics, String taskFailure) {
        LocalDateTime finishTime = LocalDateTime.now(BUSINESS_ZONE);
        task.setTotalCount(statistics.total);
        task.setSuccessCount(statistics.created + statistics.matched);
        task.setFailedCount(statistics.failed);
        task.setSkippedCount(statistics.skipped);
        task.setCreatedClusterCount(statistics.created);
        task.setMatchedClusterCount(statistics.matched);
        task.setFinishTime(finishTime);
        task.setDurationMs(task.getStartTime() == null ? 0L : Duration.between(task.getStartTime(), finishTime).toMillis());
        task.setFailureReason(taskFailure);
        task.setTaskStatus(taskFailure == null
                ? KnowledgeQuestionClusterCheckConstants.TASK_COMPLETED
                : KnowledgeQuestionClusterCheckConstants.TASK_FAILED
        );
        task.setUpdateTime(finishTime);
        this.updateById(task);
        log.info("==================== [问题簇检测][批次完成] taskId={}，总数={}，关联={}，新建={}，跳过={}，本轮失败={}，耗时={}ms ====================",
                task.getId(), statistics.total, statistics.matched, statistics.created,
                statistics.skipped, statistics.failed, task.getDurationMs());

    }

}
