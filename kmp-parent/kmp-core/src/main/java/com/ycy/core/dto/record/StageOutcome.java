package com.ycy.core.dto.record;

import com.ycy.core.entity.KnowledgeQuestionCluster;

/**
 * 问题簇匹配「第二层：向量召回 + 重排判断」的阶段判定结果。
 *
 * <h3>为什么需要它</h3>
 * <p>第二层（{@code KnowledgeQuestionClusterMatchServiceImpl#stage_2_recall}）不是单纯的"查一下"，
 * 它同时承担两种语义的出口：</p>
 * <ol>
 *   <li><b>已定论</b>——无问题簇、无召回候选、重排结果不可用、重排高分、重排低分，这五种情况在本层就能
 *       直接建簇或直接关联，算出 {@code action} 和 {@code clusterId}，调用方拿到就能 return。</li>
 *   <li><b>未定论</b>——重排得分落在 [mediumScore, highScore) 的中分区间，本层只能把候选缩到一个，
 *       必须交给第三层 LLM 做语义终审才能决定关联还是新建。</li>
 * </ol>
 * <p>这两种出口共用一个返回类型，是为了让第二层保持"只判断、不越权调用 LLM"的边界：
 * 若本层返回 {@code null} 表示"已定论"，调用方就得靠 null 猜语义，且无法把候选传下去；
 * 若本层直接在里面调第三层，三层就退化成两层，也没法单独测试。</p>
 *
 * <h3>什么时候使用</h3>
 * <ul>
 *   <li>只有第二层的方法需要构造它：定论用 {@link #decided(int, Long)}，待裁决用 {@link #pending(KnowledgeQuestionCluster)}。</li>
 *   <li>调用方（{@code matchQuestion}）只做一件事：{@link #isDecided()} 为 true 就取 {@link #action()} 返回，
 *       为 false 就把 {@link #candidate()} 交给第三层。</li>
 *   <li>不要把它当成通用的"接口返回包装"——它只描述"走到第几层、要不要继续往下走"，
 *       不含任何持久化语义，也不该出现在 Controller 层。</li>
 * </ul>
 *
 * @param action    已定论时的动作码，取值见 {@code KnowledgeQuestionClusterCheckConstants.ACTION_*}；
 *                  未定论时无意义，固定为 {@link #NO_ACTION}
 * @param clusterId 已定论时对应的问题簇 ID（新建或关联的目标簇）；未定论时为 {@code null}
 * @param candidate 未定论时第二层筛出的唯一候选，交由第三层裁决；已定论时为 {@code null}
 */
public record StageOutcome(int action, Long clusterId, KnowledgeQuestionCluster candidate) {

    /**
     * 未定论时的占位动作码：此时 {@link #action()} 不应被读取。
     */
    public static final int NO_ACTION = 0;

    /**
     * 构造一个「已定论」的结果：第二层已经完成了建簇或关联，调用方直接按 {@code action} 返回即可。
     *
     * @param action    动作码，取自 {@code KnowledgeQuestionClusterCheckConstants.ACTION_MATCHED} / {@code ACTION_CREATED}
     * @param clusterId 本次新建或关联到的问题簇 ID
     */
    public static StageOutcome decided(int action, Long clusterId) {
        return new StageOutcome(action, clusterId, null);
    }

    /**
     * 构造一个「未定论」的结果：第二层只把候选缩到一个，需要第三层 LLM 语义判断后才能决定关联还是新建。
     *
     * @param candidate 第二层筛出的第一候选（重排 top-1），不能为 {@code null}
     */
    public static StageOutcome pending(KnowledgeQuestionCluster candidate) {
        return new StageOutcome(NO_ACTION, null, candidate);
    }

    /**
     * 第二层是否已经给出结论。
     *
     * @return {@code true} 表示可以直接用 {@link #action()} 作为最终结果，无需进入第三层
     */
    public boolean isDecided() {
        return candidate == null;
    }
}
