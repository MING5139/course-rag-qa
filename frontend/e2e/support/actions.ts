import path from 'node:path'
import { expect, type Page } from '@playwright/test'
import { accounts, fixturesDirectory } from './config'

export async function loginAs(page: Page, role: 'teacher' | 'student'): Promise<void> {
  const account = accounts[role]
  await page.goto('/login')
  await page.fill('#username', account.username)
  await page.fill('#password', account.password)
  await page.locator('[data-test="login-form"] button[type="submit"]').click()
  await expect(page).toHaveURL(role === 'teacher' ? /\/teacher\/courses/ : /\/student\/courses/)
}

export async function logout(page: Page): Promise<void> {
  await page.getByRole('button', { name: '退出登录' }).click()
  await expect(page).toHaveURL(/\/login/)
}

export function courseCard(page: Page, name: string) {
  return page
    .locator('[data-test="course-list"] article')
    .filter({ has: page.getByRole('heading', { name, exact: true }) })
}

export async function createCourse(page: Page, name: string, description: string): Promise<void> {
  await page.locator('[data-test="create-course"]').click()
  await page.fill('#course-name', name)
  await page.fill('#course-description', description)
  await page.getByRole('button', { name: '保存课程' }).click()
  await expect(page.locator('.success-banner')).toContainText('课程已创建')
  await expect(courseCard(page, name)).toBeVisible()
}

export async function openCourseDocuments(page: Page, name: string): Promise<void> {
  await courseCard(page, name).getByRole('link', { name: '资料管理' }).click()
  await expect(page).toHaveURL(/\/teacher\/courses\/.+\/documents/)
}

export async function uploadFixture(page: Page, fileName: string): Promise<void> {
  await page.setInputFiles('[data-test="document-file"]', path.join(fixturesDirectory, fileName))
  await page.locator('[data-test="upload-document"]').click()
}

export function documentRow(page: Page, fileName: string) {
  return page.locator('.document-row').filter({ hasText: fileName })
}

export async function expectDocumentReady(page: Page, fileName: string): Promise<void> {
  const row = documentRow(page, fileName)
  await expect(row).toContainText('可用', { timeout: 90_000 })
  await expect(row).toContainText(/知识片段：[1-9]\d*/)
}

export async function openQaForCourse(page: Page, courseName: string): Promise<void> {
  await page.goto('/student/qa')
  const courseSelect = page.locator('#qa-course')
  await expect(courseSelect).toBeVisible()
  await courseSelect.selectOption({ label: courseName })
}

export async function askQuestion(page: Page, question: string): Promise<void> {
  await page.fill('#question-input', question)
  await page.locator('[data-test="send-question"]').click()
}

export function assistantMessages(page: Page) {
  return page.locator('.qa-message.message-assistant')
}
