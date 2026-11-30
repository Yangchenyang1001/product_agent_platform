import request from '@/utils/request'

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
 * 生成标准答案的流式接口是否仍为本地模拟实现。
 * 后端接口提供后改为 false 并补全下面的真实实现即可。
 */
export function isGenerateAnswerMock() {
  return GENERATE_ANSWER_MOCK
}

const GENERATE_ANSWER_MOCK = true

/**
 * 生成标准答案（流式）。
 *
 * <p>后端接口尚未定稿，这里先用本地模拟串联整个交互，约定的契约如下，
 * 接口就绪后只需替换本函数内部实现，调用方无需改动：</p>
 *
 * <pre>
 * POST /kmp/questionCluster/{id}/answer/stream   Content-Type: text/event-stream
 * body: { standardQuestion, knowledgeGroupId, knowledgeUnitId }
 * event: stage  data: { doneList: string[], runningList: string[] }
 * event: delta  data: { text: string }
 * event: done   data: { answer: string }
 * event: error  data: { message: string }
 * </pre>
 *
 * @param {number|string} id 问题簇 ID
 * @param {{ standardQuestion: string, knowledgeGroupId?: number, knowledgeUnitId?: number }} payload
 * @param {{ onStage: Function, onDelta: Function, onDone: Function, onError: Function }} handlers
 * @returns {{ stop: Function }} 关闭句柄，弹窗关闭时调用
 */
export function openGenerateAnswerStream(id, payload, handlers) {
  if (!GENERATE_ANSWER_MOCK) {
    // 真实实现示例（按后端最终契约调整事件名与鉴权方式）：
    // const query = new URLSearchParams({ standardQuestion: payload.standardQuestion, ... })
    // const source = new EventSource(`/kmp/questionCluster/${id}/answer/stream?${query}`)
    // source.addEventListener('stage', event => handlers.onStage(JSON.parse(event.data)))
    // ...
    // return { stop: () => source.close() }
    throw new Error('生成答案接口未接入')
  }

  const stages = ['解析标准问题', '定位知识单元', '召回相关切片', '重排候选切片', '生成标准答案']
  const mockAnswer = `【模拟答案】接口接入后，这里展示外部知识库为「${payload.standardQuestion || '当前标准问题'}」生成的答案。`
  const timers = []
  let stopped = false

  const later = (delay, callback) => {
    timers.push(setTimeout(() => {
      if (!stopped) callback()
    }, delay))
  }

  stages.forEach((name, index) => {
    later(320 * (index + 1), () => {
      const doneList = stages.slice(0, index)
      const runningList = index < stages.length - 1 ? [name] : []
      handlers.onStage({ doneList, runningList })
    })
  })

  const answerStart = 320 * stages.length + 200
  const chunks = [mockAnswer.slice(0, 18), mockAnswer.slice(18, 42), mockAnswer.slice(42)]
  chunks.forEach((text, index) => {
    later(answerStart + 260 * index, () => handlers.onDelta({ text }))
  })

  later(answerStart + 260 * chunks.length + 200, () => {
    handlers.onStage({ doneList: stages, runningList: [] })
    handlers.onDone({ answer: mockAnswer, clusterId: id })
  })

  return {
    stop() {
      stopped = true
      timers.forEach(clearTimeout)
      timers.length = 0
    }
  }
}
