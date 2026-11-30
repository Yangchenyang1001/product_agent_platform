package com.ycy.core.constant;

/**
 * 问题簇检测任务、查询日志状态和匹配动作常量。
 */
public final class KnowledgeQuestionClusterCheckConstants
{
    public static final int TRIGGER_AUTO = 1;//检测任务 自动触发
    public static final int TRIGGER_MANUAL = 2;//检测任务 手动触发
    public static final int TASK_PENDING = 0;// 待处理
    public static final int TASK_RUNNING = 1;// 处理中
    public static final int TASK_COMPLETED = 2;// 处理完成
    public static final int TASK_FAILED = 4;// 处理失败
    public static final int CHECK_PENDING = 0;// 待检测
    public static final int CHECK_COMPLETED = 1;// 检测完成
    public static final int CHECK_SKIPPED = 2;// 跳过检测
    public static final int ACTION_MATCHED = 1;// 匹配动作
    public static final int ACTION_CREATED = 2;// 创建动作
    public static final int ACTION_SKIPPED = 3;// 跳过动作

}
