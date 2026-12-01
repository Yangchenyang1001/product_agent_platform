<template>
  <el-dialog
    v-model="visible"
    class="generate-answer-dialog"
    width="760px"
    top="8vh"
    append-to-body
    destroy-on-close
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    @closed="handleClosed"
  >
    <template #header>
      <div class="dialog-heading">
        <span class="dialog-title">生成标准答案</span>
      </div>
    </template>

    <div class="question-line">
      <span class="line-label">标准问题</span>
      <span class="line-text">{{ question || '未填写标准问题' }}</span>
    </div>

    <div class="stage-panel">
      <div v-for="(stage, index) in stages" :key="`${index}-${stage.name}`" class="stage-item" :class="stage.state">
        <el-icon class="stage-icon">
          <CircleCheck v-if="stage.state === 'completed'" />
          <Loading v-else-if="stage.state === 'running'" class="is-loading" />
          <MoreFilled v-else />
        </el-icon>
        <span class="stage-name">{{ stage.name }}</span>
        <span class="stage-meta">
          <span v-if="nodeTokens[stage.name]" class="stage-tokens">
            输入 {{ nodeTokens[stage.name].input }} token · 输出 {{ nodeTokens[stage.name].output }} token
          </span>
          <span v-if="stage.state === 'running'" class="stage-hint">进行中</span>
        </span>
      </div>
    </div>

    <div class="answer-panel">
      <div class="answer-panel-title">
        <span>生成结果</span>
        <span v-if="running && answerText" class="typing-hint">生成中…</span>
      </div>
      <div class="answer-body" :class="{ 'is-error': Boolean(errorMessage) }">
        <template v-if="answerText">{{ answerText }}</template>
        <template v-else-if="errorMessage">{{ errorMessage }}</template>
        <template v-else-if="running">正在等待外部知识库返回答案…</template>
        <template v-else>暂无生成结果</template>
      </div>
    </div>

    <template #footer>
      <div class="dialog-footer">
        <div class="footer-left">
          <el-button v-if="!running && errorMessage" link type="primary" @click="start">重新生成</el-button>
          <span v-else class="footer-hint">{{ running ? '正在生成，完成后可回填答案' : '' }}</span>
          <span v-if="tokenSummary" class="footer-tokens">输入 {{ tokenSummary.input }} token · 输出 {{ tokenSummary.output }} token</span>
        </div>
        <div class="footer-actions">
          <el-button @click="close">取消</el-button>
          <el-button type="primary" :disabled="!canConfirm" @click="handleConfirm">确定</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup name="GenerateAnswerDialog">
import { CircleCheck, Loading, MoreFilled } from '@element-plus/icons-vue'
import { openGenerateAnswerStream } from '@/api/kmp/question-cluster'
import { normalizeTokenUsage } from '@/api/kmp/external-knowledge-query'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  clusterId: { type: [Number, String], default: undefined },
  question: { type: String, default: '' },
  knowledgeGroupId: { type: [Number, String], default: undefined },
  knowledgeUnitId: { type: [Number, String], default: undefined }
})

const emit = defineEmits(['update:modelValue', 'confirm'])

const running = ref(false)
const answerText = ref('')
const errorMessage = ref('')
const stages = ref([])
const nodeTokens = ref({})
const totalTokens = ref(null)
let streamHandle = null

const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})

const canConfirm = computed(() => !running.value && !errorMessage.value && Boolean(answerText.value.trim()))

/** 终态总量优先；流式期间按节点累计实时汇总。 */
const tokenSummary = computed(() => {
  if (totalTokens.value) return totalTokens.value
  const entries = Object.values(nodeTokens.value)
  if (!entries.length) return null
  return entries.reduce(
    (sum, usage) => ({ input: sum.input + (Number(usage.input) || 0), output: sum.output + (Number(usage.output) || 0) }),
    { input: 0, output: 0 }
  )
})

watch(() => props.modelValue, value => {
  if (value) {
    start()
  } else {
    stopStream()
  }
})

onBeforeUnmount(stopStream)

/** 每次打开都重置上一次的结果，避免残留答案被误回填。 */
function start() {
  stopStream()
  answerText.value = ''
  errorMessage.value = ''
  nodeTokens.value = {}
  totalTokens.value = null
  stages.value = [{ name: '正在请求外部知识库…', state: 'running' }]
  running.value = true
  streamHandle = openGenerateAnswerStream(props.clusterId, {
    standardQuestion: props.question,
    knowledgeGroupId: props.knowledgeGroupId,
    knowledgeUnitId: props.knowledgeUnitId
  }, {
    onStage: payload => {
      stages.value = normalizeStages(payload)
    },
    onTokens: data => {
      const usage = normalizeTokenUsage(data)
      if (!usage || typeof data?.node !== 'string' || !data.node) return
      const previous = nodeTokens.value[data.node] || { input: 0, output: 0 }
      nodeTokens.value = {
        ...nodeTokens.value,
        [data.node]: { input: previous.input + usage.input, output: previous.output + usage.output }
      }
    },
    onDelta: payload => {
      answerText.value += payload?.text || ''
    },
    onDone: payload => {
      if (payload?.answer) answerText.value = payload.answer
      if (payload?.nodeTokens && typeof payload.nodeTokens === 'object') {
        const merged = {}
        for (const [name, value] of Object.entries(payload.nodeTokens)) {
          const usage = normalizeTokenUsage(value)
          if (usage) merged[name] = usage
        }
        if (Object.keys(merged).length) nodeTokens.value = merged
      }
      totalTokens.value = normalizeTokenUsage(payload?.totalTokens) || totalTokens.value
      stages.value = stages.value.map(item => ({ ...item, state: 'completed' }))
      running.value = false
    },
    onError: error => {
      errorMessage.value = error?.message || '答案生成失败，请稍后重试'
      running.value = false
    }
  })
}

/** 兼容后端直接给字符串数组或 { name } 对象两种阶段描述。 */
function normalizeStages(payload) {
  const toName = item => (typeof item === 'string' ? item : item?.name || '')
  const doneList = Array.isArray(payload?.doneList) ? payload.doneList.map(toName) : []
  const runningList = Array.isArray(payload?.runningList) ? payload.runningList.map(toName) : []
  const list = [
    ...doneList.filter(Boolean).map(name => ({ name, state: 'completed' })),
    ...runningList.filter(Boolean).map(name => ({ name, state: 'running' }))
  ]
  return list.length ? list : stages.value
}

function stopStream() {
  if (streamHandle?.stop) streamHandle.stop()
  streamHandle = null
  running.value = false
}

function close() {
  visible.value = false
}

/** 只有拿到终态答案才允许回填，避免把半截内容写进表单。 */
function handleConfirm() {
  if (!canConfirm.value) return
  emit('confirm', answerText.value.trim())
  visible.value = false
}

function handleClosed() {
  stopStream()
  answerText.value = ''
  errorMessage.value = ''
  nodeTokens.value = {}
  totalTokens.value = null
  stages.value = []
}
</script>

<style scoped lang="scss">
.dialog-heading,
.question-line,
.stage-item,
.answer-panel-title,
.dialog-footer {
  display: flex;
  align-items: center;
}

.dialog-heading {
  gap: 10px;
}

.dialog-title {
  color: var(--el-text-color-primary);
  font-size: 16px;
  font-weight: 600;
}

.question-line {
  gap: 10px;
  padding: 10px 12px;
  margin-bottom: 14px;
  background: var(--el-fill-color-lighter, #f5f7fa);
  border-radius: 6px;
  font-size: 13px;
}

.line-label {
  flex: none;
  color: var(--el-text-color-secondary);
}

.line-text {
  color: var(--el-text-color-primary);
  word-break: break-word;
}

.stage-panel {
  max-height: 210px;
  padding: 12px 14px;
  margin-bottom: 14px;
  overflow-y: auto;
  border: 1px solid var(--el-border-color-lighter, #ebeef5);
  border-radius: 6px;
}

.stage-item {
  gap: 8px;
  padding: 5px 0;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.stage-item.completed {
  color: var(--el-text-color-regular);
}

.stage-item.running {
  color: var(--el-color-primary);
}

.stage-icon {
  flex: none;
}

.stage-meta {
  display: flex;
  gap: 8px;
  margin-left: auto;
  font-size: 12px;
}

.stage-tokens {
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}

.stage-hint {
  font-size: 12px;
}

.answer-panel {
  border: 1px solid var(--el-border-color-lighter, #ebeef5);
  border-radius: 6px;
}

.answer-panel-title {
  justify-content: space-between;
  padding: 8px 12px;
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  background: var(--el-fill-color-lighter, #f5f7fa);
}

.typing-hint {
  font-weight: 400;
  color: var(--el-color-primary);
}

.answer-body {
  min-height: 160px;
  max-height: 42vh;
  padding: 12px;
  overflow-y: auto;
  font-size: 14px;
  line-height: 1.75;
  color: var(--el-text-color-primary);
  white-space: pre-wrap;
  word-break: break-word;
}

.answer-body.is-error {
  color: var(--el-color-danger);
}

.dialog-footer {
  justify-content: space-between;
  gap: 12px;
}

.footer-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.footer-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.footer-tokens {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}

.footer-actions {
  display: flex;
  gap: 8px;
  margin-left: auto;
}
</style>