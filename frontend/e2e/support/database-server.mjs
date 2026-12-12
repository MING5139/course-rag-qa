import { execFileSync } from 'node:child_process'
import { createServer } from 'node:http'
import { database, databaseScript, ports, pythonExecutable } from './config.ts'

execFileSync(pythonExecutable, [databaseScript, 'prepare'], {
  stdio: 'inherit',
  env: {
    ...process.env,
    E2E_DB_HOST: database.host,
    E2E_DB_PORT: database.port,
    E2E_DB_USER: database.user,
    E2E_DB_PASSWORD: database.password,
    E2E_DB_NAME: database.name,
  },
})

createServer((request, response) => {
  response.writeHead(200, { 'Content-Type': 'application/json' })
  response.end(JSON.stringify({ status: 'ready', database: database.name }))
}).listen(ports.databaseReady, '127.0.0.1', () => {
  process.stdout.write(`e2e database ready on http://127.0.0.1:${ports.databaseReady}\n`)
})
