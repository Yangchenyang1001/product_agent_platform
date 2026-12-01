import request from '@/utils/request'
import {
  isKnowledgeQueryApiConfigured,
  openKnowledgeQueryStream,
  submitExternalStandardQuery
} from './external-knowledge-query'

/** 分页查询问题簇。 */
export function listQuestionCluster(query) {
  return request({
    url: '/kmp/questionCluster/list',
    method: 'get',
    params: query
  })
}

/** 分页查询存在无帮助或资料缺失拒答的问题簇。 */
export function listKnowledgeMissing(queryParams) {
  return request({
    url: '/kmp/questionCluster/missing/list',
    method: 'get',
    params: queryParams
  })
}

/** 查询问题簇详情。 */
export function getQuestionCluster(id) {
  return request({
    url: `/kmp/questionCluster/${id}`,
    method: 'get'
  })
}

/** 手工新增问题簇。 */
export function addQuestionCluster(submitForm) {
  return request({
    url: '/kmp/questionCluster',
    method: 'post',
    data: submitForm
  })
}

/** 修改问题簇可编辑字段。 */
export function updateQuestionCluster(submitForm) {
  return request({
    url: '/kmp/questionCluster',
    method: 'put',
    data: submitForm
  })
}

/** 逻辑删除未发布问题簇。 */
export function deleteQuestionCluster(id) {
  return request({
    url: `/kmp/questionCluster/${id}`,
    method: 'delete'
  })
}

/** 重试同步问题簇向量。 */
export function retryQuestionClusterVector(id) {
  return request({
    url: `/kmp/questionCluster/${id}/vector/retry`,
    method: 'post'
  })
}

/** 生成仅回填页面的参考答案。 */
export function generateReferenceAnswer(id) {
  return request({
    url: `/kmp/questionCluster/${id}/reference-answer`,
    method: 'post'
  })
}

/** 将沉淀中或待发布问题簇发布为 FAQ。 */
export function publishQuestionCluster(id) {
  return request({
    url: `/kmp/questionCluster/${id}/publish`,
    method: 'post'
  })
}

/** 取消已发布 FAQ。 */
export function unpublishQuestionCluster(id) {
  return request({
    url: `/kmp/questionCluster/${id}/unpublish`,
    method: 'post'
  })
}

/**
 * 生成标准答案（流式），浏览器直连外部知识库，契约与知识查询同源：
 *
 * <pre>
 * POST {QUERY_BASE}/standard_query  body: { query, is_stream: true }
 *   → { task_id, session_id }（该接口不写会话历史）
 * GET {QUERY_BASE}/stream/{task_id}
 *   event: progress  data: { status, done_list: string[], running_list: string[] }
 *   event: tokens    data: { node, input_tokens, output_tokens }
 *   event: delta     data: { delta: string }
 *   event: final     data: { answer, status, error, result_type, tokens?, total_tokens }（兼容 final_answer）
 * </pre>
 *
 * @param {number|string} id 问题簇 ID（外部接口不依赖，保留以兼容调用方）
 * @param {{ standardQuestion: string, knowledgeGroupId?: number, knowledgeUnitId?: number }} payload
 * @param {{ onStage: Function, onTokens?: Function, onDelta: Function, onDone: Function, onError: Function }} handlers
 * @returns {{ stop: Function }} 关闭句柄，弹窗关闭时调用
 */
export function openGenerateAnswerStream(id, payload, handlers) {
  let stopped = false
  let finalReceived = false
  let eventSource = null

  const handle = {
    stop() {
      stopped = true
      if (eventSource) {
        eventSource.close()
        eventSource = null
      }
    }
  }

  const fail = message => {
    if (!stopped && !finalReceived) handlers.onError(new Error(message))
  }

  if (!isKnowledgeQueryApiConfigured()) {
    setTimeout(() => fail('未配置外部知识查询服务地址，请检查 VITE_APP_KNOWLEDGE_QUERY_API_BASE'), 0)
    return handle
  }

  submitExternalStandardQuery({ query: payload.standardQuestion, is_stream: true })
    .then(response => {
      if (stopped) return
      if (!response?.task_id) throw new Error('外部服务未返回任务 ID')
      eventSource = openKnowledgeQueryStream(response.task_id, {
        onReady: () => {},
        onProgress: event => {
          const data = parseStreamData(event)
          if (data) handlers.onStage({ doneList: data.done_list, runningList: data.running_list })
        },
        onTokens: event => {
          const data = parseStreamData(event)
          if (data) handlers.onTokens?.(data)
        },
        onDelta: event => {
          const data = parseStreamData(event)
          if (typeof data?.delta === 'string' && data.delta) handlers.onDelta({ text: data.delta })
        },
        onFinal: event => {
          if (stopped || finalReceived) return
          finalReceived = true
          const data = parseStreamData(event) || {}
          const answer = typeof data.answer === 'string' ? data.answer.trim() : ''
          if (data.result_type === 'restricted') {
            handlers.onError(new Error('相关知识无访问权限'))
          } else if (data.status === 'failed' || data.error || !answer) {
            const reason = typeof data.error === 'string' && data.error ? data.error : '外部知识库未返回有效答案'
            handlers.onError(new Error(reason))
          } else {
            handlers.onDone({ answer, nodeTokens: data.tokens || data.node_tokens || null, totalTokens: data.total_tokens || null })
          }
          // 终态后主动关闭，避免服务端断连触发 onerror 覆盖结果。
          handle.stop()
        },
        onError: () => fail('外部知识库连接中断，请重试')
      })
    })
    .catch(error => {
      fail(error?.response?.data?.detail || error?.message || '提交答案生成任务失败')
    })

  return handle
}

/** SSE data 统一为 JSON；单条脏事件解析失败时跳过，不中断整个流。 */
function parseStreamData(event) {
  try {
    return JSON.parse(event.data)
  } catch {
    return null
  }
}
