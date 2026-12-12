import { describe, expect, it } from 'vitest'
import { pythonExecutable } from '../../e2e/support/config'

describe('e2e support configuration', () => {
  it('selects the virtualenv interpreter for the current platform', () => {
    const normalized = pythonExecutable.split('\\').join('/')

    expect(normalized.endsWith('/rag-service/.venv/Scripts/python.exe')).toBe(process.platform === 'win32')
    expect(normalized.endsWith('/rag-service/.venv/bin/python')).toBe(process.platform !== 'win32')
  })
})
