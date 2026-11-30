package com.ycy.core.controller;

import com.ycy.common.annotation.Log;
import com.ycy.common.core.controller.BaseController;
import com.ycy.common.core.domain.AjaxResult;
import com.ycy.common.enums.BusinessType;
import com.ycy.core.service.KnowledgeQuestionClusterCheckTaskService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * <p>
 * 问题簇检测任务表 前端控制器
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
@RestController
@RequestMapping("/kmp/questionCluster/checkTasks")
public class KnowledgeQuestionClusterCheckTaskController extends BaseController {
    @Autowired
    private KnowledgeQuestionClusterCheckTaskService taskService;

    /**
     * 创建截止当前时刻的异步手工检测任务。
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:check')")
    @Log(title = "问题簇检测", businessType = BusinessType.OTHER)
    @PostMapping
    public AjaxResult createManualTask() {
        Long taskId = taskService.createManualTask(getUserId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("taskId", taskId);
        return AjaxResult.success("问题簇检测任务已创建", result);
    }

}
