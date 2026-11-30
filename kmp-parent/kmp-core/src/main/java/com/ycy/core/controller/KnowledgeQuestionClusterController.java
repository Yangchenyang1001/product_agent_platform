package com.ycy.core.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ycy.common.annotation.Log;
import com.ycy.common.constant.HttpStatus;
import com.ycy.common.core.controller.BaseController;
import com.ycy.common.core.domain.AjaxResult;
import com.ycy.common.core.page.PageDomain;
import com.ycy.common.core.page.TableDataInfo;
import com.ycy.common.core.page.TableSupport;
import com.ycy.common.enums.BusinessType;
import com.ycy.core.dto.KnowledgeFaqModels;
import com.ycy.core.entity.KnowledgeQuestionCluster;
import com.ycy.core.service.KnowledgeQuestionClusterService;
import jakarta.validation.constraints.Positive;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * <p>
 * 问题簇表 前端控制器
 * </p>
 *
 * @author ycy
 * @since 2026-11-19
 */
@Slf4j
@RestController
@RequestMapping("/kmp/questionCluster")
public class KnowledgeQuestionClusterController extends BaseController {

    @Autowired
    private KnowledgeQuestionClusterService knowledgeQuestionClusterService;

    /**
     * GET /kmp/questionCluster/list：分页查询问题簇。
     *
     * @param query    查询条件
     * @param pageNum  页码
     * @param pageSize 页大小
     * @return 若依分页响应
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:list')")
    @GetMapping("/list")
    public TableDataInfo list(
            KnowledgeQuestionCluster query,
            @RequestParam Integer pageNum,
            @RequestParam Integer pageSize
    ) {
        Page<KnowledgeQuestionCluster> page = new Page<>(pageNum, pageSize);
        IPage<KnowledgeQuestionCluster> result = knowledgeQuestionClusterService.pageQuestionClusters(page, query);
        TableDataInfo response = new TableDataInfo(result.getRecords(), result.getTotal());
        response.setCode(HttpStatus.SUCCESS);
        response.setMsg("查询成功");
        return response;
    }


    /**
     * POST /kmp/questionCluster：手工新增问题簇。
     *
     * @param cluster 可编辑字段
     * @return 问题簇 ID 和向量同步结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:add')")
    @Log(title = "问题簇", businessType = BusinessType.INSERT)
    @PostMapping
    public AjaxResult add(@Validated @RequestBody KnowledgeQuestionCluster cluster) {
        Map<String, Object> result = knowledgeQuestionClusterService.createQuestionCluster(cluster, getUserId());
        return AjaxResult.success(result);
    }

    /**
     * GET /kmp/questionCluster/{id}：查询问题簇详情。
     *
     * @param id 问题簇 ID
     * @return 问题簇详情
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:query')")
    @GetMapping("/{id}")
    public AjaxResult getInfo(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id) {
        return AjaxResult.success(knowledgeQuestionClusterService.getQuestionClusterDetail(id));
    }

    /**
     * PUT /kmp/questionCluster：编辑问题簇字段。
     *
     * @param cluster 可编辑字段及 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:edit')")
    @Log(title = "问题簇", businessType = BusinessType.UPDATE)
    @PutMapping
    public AjaxResult edit(@Validated @RequestBody KnowledgeQuestionCluster cluster) {
        knowledgeQuestionClusterService.updateQuestionCluster(cluster, getUserId());
        return AjaxResult.success();
    }

    /**
     * DELETE /kmp/questionCluster/{id}：删除未发布问题簇。
     *
     * @param id 问题簇 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:remove')")
    @Log(title = "问题簇", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public AjaxResult remove(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id) {
        knowledgeQuestionClusterService.removeQuestionCluster(id, getUserId());
        return AjaxResult.success();
    }


    /**
     * POST /kmp/questionCluster/{id}/publish：发布沉淀中或待发布问题簇。
     *
     * @param id 问题簇 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:publish')")
    @Log(title = "问题簇发布", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/publish")
    public AjaxResult publish(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id) {
        knowledgeQuestionClusterService.publishQuestionCluster(id, this.getUserId());
        return AjaxResult.success();
    }


    /**
     * POST /kmp/questionCluster/{id}/unpublish：取消发布问题簇。
     *
     * @param id 问题簇 ID
     * @return 操作结果
     */
    @PreAuthorize("@ss.hasPermi('kmp:questionCluster:unpublish')")
    @Log(title = "问题簇取消发布", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/unpublish")
    public AjaxResult unpublish(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id) {
        knowledgeQuestionClusterService.unpublishQuestionCluster(id, getUserId());
        return AjaxResult.success();
    }

    /**
     * GET /kmp/questionCluster/faq/recommendations：查询当前知识单元的热门 FAQ。
     *
     * @param itemName 外部知识库识别的知识单元名称
     * @return FAQ 列表（不包含答案）
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @GetMapping("/faq/recommendations")
    public AjaxResult recommendFaqs(@RequestParam(required = false) String itemName) {
        List<KnowledgeFaqModels.KnowledgeFaqItem> faqItems = knowledgeQuestionClusterService.listRecommendedFaqs(itemName);
        return AjaxResult.success(faqItems);
    }

    /**
     * GET /kmp/questionCluster/faq/suggestions：查询 FAQ 输入联想。
     *
     * @param keyword 用户当前输入内容
     * @return 不包含答案的 FAQ 列表
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @GetMapping("/faq/suggestions")
    public AjaxResult suggestFaqs(@RequestParam(required = false) String keyword) {
        List<KnowledgeFaqModels.KnowledgeFaqItem> faqItems = knowledgeQuestionClusterService.listSuggestedFaqs(keyword);
        return AjaxResult.success(faqItems);
    }


    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @Log(title = "问题簇响应结果", businessType = BusinessType.UPDATE)
    @PostMapping("/faq/{id}/answer")
    public AjaxResult answer(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id,
                             @RequestBody KnowledgeFaqModels.KnowledgeFaqAnswerRequest request) {
        KnowledgeFaqModels.KnowledgeFaqAnswer answer = knowledgeQuestionClusterService.answerQuestionCluster(id, request, this.getUserId());
        return AjaxResult.success(answer);
    }

    /**
     * POST /kmp/questionCluster/{id}/feedback：对 FAQ 回答提交有帮助/无帮助反馈。
     *
     * <p>再次点击同一按钮表示取消；已经选中一种反馈时不允许直接切换，需先取消。</p>
     *
     * @param id      问题簇 ID
     * @param request 点击的按钮与助手消息标识
     * @return 迁移后的权威状态与最新计数
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeQuery:query')")
    @Log(title = "FAQ反馈", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/feedback")
    public AjaxResult feedback(@PathVariable @Positive(message = "问题簇 ID 不正确") Long id,
                               @Validated @RequestBody KnowledgeFaqModels.KnowledgeFaqFeedbackRequest request) {
        return AjaxResult.success(knowledgeQuestionClusterService.submitFaqFeedback(id, request));
    }


    /**
     * GET /kmp/questionCluster/missing/list：分页查询知识缺失问题簇。
     *
     * @param query 查询条件
     * @return 按缺失合计降序的若依分页响应
     */
    @PreAuthorize("@ss.hasPermi('kmp:knowledgeMissing:list')")
    @GetMapping("/missing/list")
    public TableDataInfo missingList(KnowledgeQuestionCluster query) {
        PageDomain pageDomain = TableSupport.buildPageRequest();
        IPage<KnowledgeQuestionCluster> result = knowledgeQuestionClusterService.pageKnowledgeMissing(
                new Page<>(pageDomain.getPageNum(), pageDomain.getPageSize()), query);
        TableDataInfo response = new TableDataInfo(result.getRecords(), result.getTotal());
        response.setCode(HttpStatus.SUCCESS);
        response.setMsg("查询成功");
        return response;
    }




}
