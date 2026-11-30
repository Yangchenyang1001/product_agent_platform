package com.ycy.core.controller;

import com.ycy.common.core.controller.BaseController;
import com.ycy.common.core.domain.AjaxResult;
import com.ycy.core.dto.KnowledgeExternalQueryLogModels;
import com.ycy.core.service.KnowledgeQueryLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * <p>
 * 直接知识查询日志表 前端控制器
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
@RestController
@RequestMapping("/openapi/kmp/knowledgeQueryLog")
public class KnowledgeQueryLogController extends BaseController {
    @Autowired
    private KnowledgeQueryLogService knowledgeQueryLogService;

    /**
     * 接收外部知识库上报的查询终态日志。
     *
     * <p>匿名访问，但必须通过 {@code OpenApiSignatureFilter} 的 appId + HMAC 签名校验，
     * 不依赖中台用户令牌。路径前缀 {@code /openapi} 由 SecurityConfig 放行。</p>
     *
     * @param request 查询终态日志
     * @return 接收结果；重复上报的 requestId 同样返回已接收，便于外部安全重试
     */
    @PostMapping
    public AjaxResult collect(@Validated @RequestBody KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectRequest request) {
        KnowledgeExternalQueryLogModels.KnowledgeQueryLogCollectResult result = knowledgeQueryLogService.saveQueryLog(request);
        return AjaxResult.success("查询日志已接收", result);
    }

}
