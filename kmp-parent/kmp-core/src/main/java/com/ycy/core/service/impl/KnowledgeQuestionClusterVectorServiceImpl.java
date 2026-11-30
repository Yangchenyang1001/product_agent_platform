package com.ycy.core.service.impl;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.ycy.common.exception.ServiceException;
import com.ycy.core.client.KnowledgeQwenEmbeddingClient;
import com.ycy.core.entity.KnowledgeQuestionCluster;
import com.ycy.core.entity.KnowledgeUnit;
import com.ycy.core.service.KnowledgeQuestionClusterService;
import com.ycy.core.service.KnowledgeQuestionClusterVectorService;
import com.ycy.core.service.KnowledgeUnitService;
import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.SearchResults;
import io.milvus.param.MetricType;
import io.milvus.param.R;
import io.milvus.param.dml.DeleteParam;
import io.milvus.param.dml.SearchParam;
import io.milvus.param.dml.UpsertParam;
import io.milvus.response.SearchResultsWrapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class KnowledgeQuestionClusterVectorServiceImpl implements KnowledgeQuestionClusterVectorService {
    @Autowired
    private KnowledgeQwenEmbeddingClient embeddingClient;

    @Autowired
    private MilvusServiceClient milvusServiceClient;

    @Autowired
    private KnowledgeUnitService knowledgeUnitService;

    @Value("${kmp.milvus.collection-name:kmp_question_cluster}")
    private String collectionName;

    /**
     * {@inheritDoc}
     */
    @Override
    public void saveQuestionClusterVector(KnowledgeQuestionCluster cluster) {
        KnowledgeUnit unit = knowledgeUnitService.getById(cluster.getKnowledgeUnitId());
        String itemName = unit.getKnowledgeUnitName();
        float[] embedding = embeddingClient.embed(cluster.getStandardQuestion());

        // 构建向量数据
        JSONObject row = new JSONObject();
        // 设置问题簇id
        row.put("question_cluster_id", cluster.getId());
        // 设置知识单元id
        row.put("knowledge_unit_id", cluster.getKnowledgeUnitId());
        // 设置知识单元名称
        row.put("item_name", itemName);
        // 设置向量
        JSONArray vector = new JSONArray();
        for (float value : embedding) {
            vector.add(value);
        }
        row.put("embedding", vector);

        // 插入或更新向量数据
        milvusServiceClient.upsert(
                UpsertParam
                        .newBuilder()
                        .withCollectionName(collectionName)
                        .withRows(Collections.singletonList(row))
                        .build()
        );
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void deleteQuestionClusterVector(Long questionClusterId) {
        milvusServiceClient.delete(
                DeleteParam.newBuilder()
                        .withCollectionName(collectionName)
                        .withExpr("question_cluster_id == " + questionClusterId)
                        .build()
        );
    }

    @Autowired
    @Lazy // 解决循环引用的问题
    private KnowledgeQuestionClusterService knowledgeQuestionClusterService;

    @Value("${kmp.milvus.embedding-dimension}")
    private int embeddingDimension;

    @Override
    public List<KnowledgeQuestionCluster> searchCandidates(String rewrittenQuestion, String itemName, Long knowledgeUnitId, int candidateTopK) {
        KnowledgeUnit unit = knowledgeUnitService.getById(knowledgeUnitId);
        if (unit == null || unit.getKnowledgeUnitName() == null
                || !unit.getKnowledgeUnitName().trim().equals(itemName == null ? null : itemName.trim())) {
            throw new ServiceException("知识单元名称与归属不一致");
        }
        float[] embedding = embeddingClient.embed(rewrittenQuestion);
        List<Float> vector = new ArrayList<>(embeddingDimension);

        // Milvus SDK 的搜索向量使用装箱 List，维度必须保持固定。
        for (float value : embedding) {
            // 自动装箱
            vector.add(value);
        }

        // 构建搜索表达式 要求向量库中的匹配项和当前知识单元 ID 一致
        String expression = "knowledge_unit_id == " + knowledgeUnitId;
        R<SearchResults> response;
        try {
            response = milvusServiceClient.search(
                    SearchParam
                            .newBuilder()
                            .withCollectionName(collectionName)
                            .withVectorFieldName("embedding")
                            .withMetricType(MetricType.COSINE)
                            .withTopK(candidateTopK)
                            .withExpr(expression)
                            // 只需要返回问题簇 ID
                            .withOutFields(Collections.singletonList("question_cluster_id"))
                            // 将 vector 交给milvus，做相似度比对
                            // "Milvus,拿这个向量(这个问题),去库里找出和它最像的前 topK 个问题簇。
                            .withVectors(Collections.singletonList(vector))
                            .build()
            );
        } catch (RuntimeException exception) {
            throw new ServiceException("问题簇向量召回失败");
        }
        // 从 Milvus 响应里取出查询向量的比对结果（ID+分数的榜单）
        List<SearchResultsWrapper.IDScore> idScores =
                new SearchResultsWrapper(response.getData().getResults()).getIDScore(0);
        // 一个候选都没召回，返回空列表
        if (idScores == null || idScores.isEmpty()) {
            return Collections.emptyList();
        }

        //取出id
        List<Long> candidateIds = idScores.stream().map(SearchResultsWrapper.IDScore::getLongID).toList();


        // 拿这批 ID 去 MySQL 查回完整的问题簇记录
        List<KnowledgeQuestionCluster> clusters = knowledgeQuestionClusterService.listByIds(candidateIds);


        Map<Long, KnowledgeQuestionCluster> questionClusterMap = clusters.stream()
                //Milvus 脏数据在此被忽略
                .filter(cluster -> Objects.equals(knowledgeUnitId, cluster.getKnowledgeUnitId()))
                .collect(Collectors.toMap(KnowledgeQuestionCluster::getId, cluster -> cluster));
        //保证candidateIds 顺序不发生变化
        List<KnowledgeQuestionCluster> ordered = candidateIds.stream()
                .map(questionClusterMap::get).filter(Objects::nonNull).toList();
        return ordered;
    }


}
