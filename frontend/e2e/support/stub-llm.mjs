import { appendFileSync, mkdirSync } from 'node:fs'
import { createServer } from 'node:http'
import path from 'node:path'

const port = Number(process.env.E2E_STUB_LLM_PORT ?? 18099)
const logFile = process.env.E2E_STUB_LLM_LOG ?? ''
const insufficientKeywords = (process.env.E2E_STUB_LLM_INSUFFICIENT ?? '量子,区块链')
  .split(',')
  .map(keyword => keyword.trim())
  .filter(Boolean)

function readBody(request) {
  return new Promise((resolve, reject) => {
    const chunks = []
    request.on('data', chunk => chunks.push(chunk))
    request.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')))
    request.on('error', reject)
  })
}

function parseJson(raw, fallback) {
  try {
    return JSON.parse(raw)
  } catch {
    return fallback
  }
}

function collapse(value) {
  return String(value ?? '').replace(/\s+/g, ' ').trim()
}

function detectStage(systemContent) {
  if (systemContent.includes('改写器')) return 'REWRITING'
  if (systemContent.includes('课程答疑助手')) return 'GENERATING'
  return 'UNKNOWN'
}

function rewrite(payload) {
  const question = collapse(payload.question)
  const history = Array.isArray(payload.history) ? payload.history : []
  const previousQuestion = [...history]
    .reverse()
    .find(message => String(message?.role ?? '').toUpperCase() === 'USER')
  if (previousQuestion && /[它他她该这那]/.test(question)) {
    return `${collapse(previousQuestion.content)}；${question}`
  }
  return question
}

function generate(payload) {
  const question = collapse(payload.question)
  const evidence = Array.isArray(payload.evidence) ? payload.evidence : []
  if (!evidence.length) return 'INSUFFICIENT_EVIDENCE'
  if (insufficientKeywords.some(keyword => question.includes(keyword))) return 'INSUFFICIENT_EVIDENCE'
  const parts = [`根据当前课程资料：${collapse(evidence[0].text).slice(0, 60)} [1]。`]
  if (evidence.length > 1) {
    parts.push(`补充说明：${collapse(evidence[1].text).slice(0, 40)} [2]。`)
  }
  return parts.join('')
}

function record(entry) {
  if (!logFile) return
  mkdirSync(path.dirname(logFile), { recursive: true })
  appendFileSync(logFile, `${JSON.stringify(entry)}\n`, 'utf8')
}

const server = createServer(async (request, response) => {
  const url = new URL(request.url ?? '/', `http://127.0.0.1:${port}`)
  if (request.method === 'GET' && url.pathname === '/health') {
    response.writeHead(200, { 'Content-Type': 'application/json' })
    response.end(JSON.stringify({ status: 'ok' }))
    return
  }
  if (request.method !== 'POST' || !url.pathname.endsWith('/chat/completions')) {
    response.writeHead(404, { 'Content-Type': 'application/json' })
    response.end(JSON.stringify({ detail: 'not found' }))
    return
  }

  const body = parseJson(await readBody(request), {})
  const messages = Array.isArray(body.messages) ? body.messages : []
  const systemMessage = messages.find(message => message?.role === 'system') ?? {}
  const userMessage = [...messages].reverse().find(message => message?.role === 'user') ?? {}
  const stage = detectStage(String(systemMessage.content ?? ''))
  const payload = parseJson(String(userMessage.content ?? ''), {})
  const content = stage === 'REWRITING' ? rewrite(payload) : generate(payload)

  record({
    stage,
    question: collapse(payload.question),
    evidenceCount: Array.isArray(payload.evidence) ? payload.evidence.length : 0,
    content,
  })

  response.writeHead(200, { 'Content-Type': 'application/json' })
  response.end(JSON.stringify({
    id: 'e2e-stub-completion',
    object: 'chat.completion',
    model: body.model ?? 'e2e-stub-llm',
    choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
  }))
})

server.listen(port, '127.0.0.1', () => {
  process.stdout.write(`stub llm listening on http://127.0.0.1:${port}\n`)
})
