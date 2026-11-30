package com.ycy.core.client;

import com.ycy.common.exception.ServiceException;
import com.ycy.core.dto.KnowledgeQwenRerankerModels;
import com.ycy.core.entity.KnowledgeQuestionCluster;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;

@Slf4j
@Component
public class KnowledgeQwenRerankerClient {
    @Value("${kmp.qwen.base-url}")
    private String qwenBaseUrl;

    @Value("${kmp.qwen.api-key}")
    private String qwenApiKey;

    @Value("${kmp.qwen.reranker-path}")
    private String qwenRerankerPath;

    @Value("${kmp.qwen.reranker-model:qwen3-rerank}")
    private String qwenRerankerModel;

    @Autowired
    @Qualifier("qwenRestClient")
    private RestClient restClient;

    /**
     * 对不超过20个候选标准问题惊醒重排
     * 比较语义相似度排名
     *
     * @param rewrittenQuestion 改写后的问题
     * @param candidates        候选标准问题列表
     * @return 重排后的候选标准问题列表
     */
    public List<KnowledgeQwenRerankerModels.RankedCandidate> rerank(String rewrittenQuestion, List<KnowledgeQuestionCluster> candidates) {
        if (candidates == null || candidates.isEmpty() || candidates.size() > 20) {
            throw new ServiceException("重排候选数量不正确");
        }
        if (qwenApiKey == null || qwenApiKey.isBlank()) {
            throw new ServiceException("未配置百炼 API Key");
        }


        KnowledgeQwenRerankerModels.Request request = new KnowledgeQwenRerankerModels.Request();
        request.setModel(qwenRerankerModel);
        KnowledgeQwenRerankerModels.Input input = new KnowledgeQwenRerankerModels.Input();
        //设置查询问题
        input.setQuery(rewrittenQuestion);
        List<String> rrfQueries = candidates.stream().map(KnowledgeQuestionCluster::getStandardQuestion).toList();
        //设置比较问题集合
        input.setDocuments(rrfQueries);

        request.setInput(input);


        KnowledgeQwenRerankerModels.Parameters parameters = new KnowledgeQwenRerankerModels.Parameters();
        parameters.setTopN(candidates.size());
        //显示的指定默认的提示词要求   检索语义相似的文本
        parameters.setInstruct("Retrieve semantically similar text.");
        request.setParameters(parameters);


        log.debug("开始问题候选重排，candidateCount={}，queryLength={}", candidates.size(), rewrittenQuestion.length());

        KnowledgeQwenRerankerModels.Response response = null;
        try {
            response = restClient
                    .post()
                    .uri(qwenBaseUrl + qwenRerankerPath)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + qwenApiKey)
                    .body(request)
                    .retrieve()
                    .body(KnowledgeQwenRerankerModels.Response.class);
        } catch (RestClientResponseException exception) {
//            throw translateResponseException(exception);
        } catch (RuntimeException exception) {
            log.warn("问题候选重排调用失败，reason={}", exception.getClass().getSimpleName());
            throw new ServiceException("问题候选重排失败");
        }


        if (response == null || response.getCode() != null || response.getOutput() == null
                || response.getOutput().getResults() == null || response.getOutput().getResults().isEmpty())
        {
            throw new ServiceException("问题候选重排结果无效");
        }
        /*
        results[].index	这条结果对应请求里 documents 的下标（即 candidates.get(index)）
        {
          "request_id": "8f3d2c1e-9b7a-4f5e-8c3d-1a2b3c4d5e6f",
          "output": {
            "results": [
              {
                "index": 0,
                "relevance_score": 0.8734,
                "document": { "text": "数字万用表如何校准" }
              },
              {
                "index": 1,
                "relevance_score": 0.2107,
                "document": { "text": "RS-12 的量程是多少" }
              }
            ]
          },
          "usage": { "total_tokens": 56 }
        }
         */

        List<KnowledgeQwenRerankerModels.Result> results = response.getOutput().getResults();


        List<KnowledgeQwenRerankerModels.RankedCandidate> rankedCandidates = results.stream()
                .map(result -> {
                    KnowledgeQwenRerankerModels.RankedCandidate rankedCandidate = new KnowledgeQwenRerankerModels.RankedCandidate();
                    rankedCandidate.setScore(result.getRelevanceScore());
                    //通过下标获取数据
                    rankedCandidate.setCandidate(candidates.get(result.getIndex()));
                    return rankedCandidate;
                })
                .sorted((a, b) -> b.getScore().compareTo(a.getScore()))
                .toList();

        return rankedCandidates;
    }

    /** 将百炼 HTTP 错误转换为脱敏业务异常，并保留排障所需的请求标识。 */
    private ServiceException translateResponseException(RestClientResponseException exception)
    {
        String errorCode = null;
        String requestId = null;
        try
        {
            KnowledgeQwenRerankerModels.Response errorResponse =
                    exception.getResponseBodyAs(KnowledgeQwenRerankerModels.Response.class);
            // 百炼错误响应只提取稳定的错误码和请求 ID，避免把上游响应原文落入日志。
            if (errorResponse != null)
            {
                errorCode = errorResponse.getCode();
                requestId = errorResponse.getRequestId();
            }
        }
        catch (RuntimeException parseException)
        {
            log.debug("解析问题候选重排错误响应失败，reason={}",
                    parseException.getClass().getSimpleName());
        }
        log.warn("问题候选重排调用失败，httpStatus={}，errorCode={}，requestId={}",
                exception.getStatusCode().value(), errorCode, requestId);
        return new ServiceException("问题候选重排失败");
    }
}
