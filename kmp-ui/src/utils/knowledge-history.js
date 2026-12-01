/**
 * 历史会话记录的反馈状态解析。
 *
 * <p>外部知识库在历史接口里用 {@code params}（JSON 字符串）返回 FAQ 的
 * {@code faq_id} 与 {@code feedback_status}，部分字段也可能平铺在记录上，
 * 这里统一收敛成一个可直接绑到气泡上的结构。</p>
 */

const MESSAGE_ID_PATTERN = /^[0-9a-fA-F]{24}$/

/** 解析 params：兼容对象、JSON 字符串、二次编码的 JSON 字符串，失败一律返回空对象。 */
function parseParams(raw) {
  if (!raw) {
    return {}
  }
  if (typeof raw === 'object') {
    return Array.isArray(raw) ? {} : raw
  }
  if (typeof raw !== 'string') {
    return {}
  }
  let text = raw.trim()
  for (let round = 0; round < 2; round += 1) {
    if (!text) {
      return {}
    }
    let parsed
    try {
      parsed = JSON.parse(text)
    } catch (error) {
      return {}
    }
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed
    }
    if (typeof parsed !== 'string') {
      return {}
    }
    text = parsed.trim()
  }
  return {}
}

/** 反馈状态只认 1/2，其余（含缺失、字符串数字、越界值）按未反馈处理。 */
function toFeedbackStatus(value) {
  const status = Number(value)
  return status === 1 || status === 2 ? status : 0
}

/** faq_id 必须是正整数，0/负数/非数字一律视为缺失。 */
function toFaqId(value) {
  const faqId = Number(value)
  return Number.isSafeInteger(faqId) && faqId > 0 ? faqId : null
}

/** 消息 ID 必须是 24 位十六进制，后端按 ObjectId 处理。 */
function toMessageId(value) {
  const messageId = typeof value === 'string' ? value.trim() : ''
  return MESSAGE_ID_PATTERN.test(messageId) ? messageId : ''
}

/**
 * 从一条历史记录中提取 FAQ 反馈信息。
 *
 * @param {object} item 外部历史接口返回的单条记录
 * @returns {{faqId: (number|null), feedbackStatus: number, messageId: string}}
 */
export function extractHistoryFeedback(item) {
  const record = item && typeof item === 'object' ? item : {}
  const params = parseParams(record.params)
  const rawStatus = params.feedback_status !== undefined ? params.feedback_status : record.feedback_status
  const rawFaqId = params.faq_id !== undefined ? params.faq_id : record.faq_id
  const rawMessageId = record._id !== undefined ? record._id : record.message_id
  return {
    faqId: toFaqId(rawFaqId),
    feedbackStatus: toFeedbackStatus(rawStatus),
    messageId: toMessageId(rawMessageId)
  }
}

/** 单节点用量归一：只认非负数，缺失按 0；两项都缺返回 null。 */
function toTokenUsage(value) {
  if (!value || typeof value !== 'object') return null
  const input = Number(value.input_tokens)
  const output = Number(value.output_tokens)
  const hasInput = Number.isFinite(input) && input >= 0
  const hasOutput = Number.isFinite(output) && output >= 0
  if (!hasInput && !hasOutput) return null
  return { input: hasInput ? Math.round(input) : 0, output: hasOutput ? Math.round(output) : 0 }
}

/**
 * 从历史记录中提取各节点 token 用量，总量由节点手动累加。
 *
 * <p>外部知识库把节点明细存在 {@code tokenUsage}（JSON 字符串或对象），
 * 不存总量；这里兼容对象、JSON 字符串、二次编码，缺失或无有效节点返回 null。</p>
 *
 * @param {object} item 外部历史接口返回的单条记录
 * @returns {{nodeTokens: Object<string, {input: number, output: number}>, totalTokens: {input: number, output: number}}|null}
 */
export function extractHistoryTokens(item) {
  const record = item && typeof item === 'object' ? item : {}
  const raw = record.tokenUsage !== undefined ? record.tokenUsage : record.token_usage
  const parsed = parseParams(raw)
  const nodeTokens = {}
  let input = 0
  let output = 0
  for (const [name, value] of Object.entries(parsed)) {
    const usage = toTokenUsage(value)
    if (!usage || !name) continue
    nodeTokens[name] = usage
    input += usage.input
    output += usage.output
  }
  if (!Object.keys(nodeTokens).length) return null
  return { nodeTokens, totalTokens: { input, output } }
}
