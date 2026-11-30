package com.ycy.core.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

@Configuration
public class KnowledgeQuestionClusterCheckConfig {
    /**
     * 手动检测任务单线程有界执行器。
     *  ”单线程“以此排队执行
     *  问题簇检测有先后依赖——两个批次并行跑，可能同时判断"这道题该归入哪个簇"，一边判新一边判旧就会产生重复建簇、计数错乱等并发问题；单线程天然免疫
     *
     * @return 检测任务执行器
     */
    @Bean("questionClusterCheckExecutor")
    public ThreadPoolTaskExecutor questionClusterCheckExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        // 一个线程异步跑,防止重复建立问题簇,计数错乱
        executor.setCorePoolSize(1); // 常驻 1 个线程
        executor.setMaxPoolSize(1); // 最多 1 个线程
        executor.setQueueCapacity(100); // 等待队列 100
        executor.setThreadNamePrefix("question-cluster-check-"); // 线程名前
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy()); // 拒绝策略 AbortPolicy：线程池满拒绝执行
        executor.initialize();
        return executor;
    }
}
