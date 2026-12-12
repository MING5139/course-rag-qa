import path from 'node:path'
import { fileURLToPath } from 'node:url'

const supportDirectory = path.dirname(fileURLToPath(import.meta.url))

export const frontendRoot = path.resolve(supportDirectory, '..', '..')
export const repoRoot = path.resolve(frontendRoot, '..')
export const fixturesDirectory = path.join(frontendRoot, 'e2e', 'fixtures')

export const ports = {
  databaseReady: 18001,
  stubLlm: 18099,
  rag: 18000,
  backend: 18080,
  frontend: 15173,
}

export const database = {
  host: process.env.E2E_DB_HOST ?? '127.0.0.1',
  port: process.env.E2E_DB_PORT ?? '5432',
  user: process.env.E2E_DB_USER ?? 'course_rag',
  password: process.env.E2E_DB_PASSWORD ?? 'course_rag_local',
  name: process.env.E2E_DB_NAME ?? 'course_rag_qa_e2e',
}

export const accounts = {
  teacher: { username: 'e2e-teacher', password: 'E2eTeacherPassword1!', displayName: 'E2E 教师' },
  student: { username: 'e2e-student', password: 'E2eStudentPassword1!', displayName: 'E2E 学生' },
}

export const internalServiceToken = 'e2e-internal-service-token'
export const embeddingModel = 'hashing-local-v1'
export const embeddingDimension = 64
export const stubLlmModel = 'e2e-stub-llm'

export const baseURL = `http://127.0.0.1:${ports.frontend}`
export const backendBaseUrl = `http://127.0.0.1:${ports.backend}`
export const ragBaseUrl = `http://127.0.0.1:${ports.rag}`
export const stubLlmBaseUrl = `http://127.0.0.1:${ports.stubLlm}/v1`

const isWindows = process.platform === 'win32'
export const pythonExecutable = path.join(
  repoRoot,
  'rag-service',
  '.venv',
  isWindows ? 'Scripts' : 'bin',
  isWindows ? 'python.exe' : 'python',
)
export const databaseScript = path.join(repoRoot, 'scripts', 'e2e_database.py')
export const storageRoot = path.join(repoRoot, 'storage', 'e2e-uploads')
export const stubLogFile = path.join(frontendRoot, 'e2e', '.tmp', 'stub-llm.jsonl')
