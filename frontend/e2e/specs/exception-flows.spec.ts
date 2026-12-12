import { expect, test } from '@playwright/test'
import { accounts } from '../support/config'
import {
  askQuestion,
  assistantMessages,
  createCourse,
  documentRow,
  expectDocumentReady,
  loginAs,
  openCourseDocuments,
  openQaForCourse,
  uploadFixture,
} from '../support/actions'

const readyCourse = '操作系统 E2E 异常'
const otherCourse = '数据结构 E2E 异常'
const emptyCourse = '空课程 E2E'
const pdfName = '操作系统-进程与线程.pdf'
const docxName = '数据结构-排序算法.docx'
const insufficientQuestion = '量子计算和本课程有什么关系？'

test.describe.configure({ mode: 'serial' })

test.describe('端到端关键异常流程', () => {
  test('密码错误时停留在登录页并显示错误', async ({ page }) => {
    await page.goto('/login')
    await page.fill('#username', accounts.teacher.username)
    await page.fill('#password', 'wrong-password')
    await page.locator('[data-test="login-form"] button[type="submit"]').click()

    await expect(page.getByRole('alert')).toContainText('用户名或密码错误')
    await expect(page).toHaveURL(/\/login/)
  })

  test('学生不能进入教师页面', async ({ page }) => {
    await loginAs(page, 'student')
    await page.goto('/teacher/courses')

    await expect(page).toHaveURL(/\/student\/courses/)
    await expect(page.locator('[data-test="create-course"]')).toHaveCount(0)
    await expect(page.getByRole('link', { name: '反馈记录' })).toHaveCount(0)
  })

  test('教师上传不支持的文件类型和伪造文件时被拒绝', async ({ page }) => {
    await loginAs(page, 'teacher')
    await createCourse(page, readyCourse, '用于验证上传校验与失败重试。')
    await openCourseDocuments(page, readyCourse)

    await uploadFixture(page, 'not-a-document.txt')
    await expect(page.getByRole('alert')).toContainText('仅支持 PDF、DOCX 和 PPTX 文件。')

    await uploadFixture(page, 'fake.pdf')
    await expect(page.getByRole('alert')).toContainText('文件内容与 PDF 格式不符')
    await expect(page.locator('.document-row')).toHaveCount(0)
  })

  test('损坏资料解析失败后可以重新解析且不会停留在处理中', async ({ page }) => {
    await loginAs(page, 'teacher')
    await openCourseDocuments(page, readyCourse)

    await uploadFixture(page, 'broken.pdf')
    const row = documentRow(page, 'broken.pdf')
    await expect(row).toContainText('处理失败', { timeout: 90_000 })
    await expect(row).toContainText('失败原因')

    const reparseResponse = page.waitForResponse(
      response => response.url().includes('/reparse') && response.request().method() === 'POST',
    )
    await row.getByRole('button', { name: '重新解析' }).click()
    expect((await reparseResponse).ok()).toBe(true)
    await expect(page.locator('.success-banner')).toContainText('已重新提交')
    await expect(row).toContainText('处理失败', { timeout: 90_000 })

    await uploadFixture(page, pdfName)
    await expectDocumentReady(page, pdfName)
  })

  test('教师准备跨课程资料与没有资料的课程', async ({ page }) => {
    await loginAs(page, 'teacher')
    await createCourse(page, otherCourse, '用于验证课程之间的检索隔离。')
    await openCourseDocuments(page, otherCourse)
    await uploadFixture(page, docxName)
    await expectDocumentReady(page, docxName)

    await page.goto('/teacher/courses')
    await createCourse(page, emptyCourse, '尚未上传任何资料。')
  })

  test('没有可用资料的课程直接拒答且不展示引用', async ({ page }) => {
    await loginAs(page, 'student')
    await openQaForCourse(page, emptyCourse)

    await expect(page.locator('.notice')).toContainText('当前课程尚无可用资料')
    await askQuestion(page, '这门课程讲了什么？')
    const refusal = assistantMessages(page).last()
    await expect(refusal.locator('.refusal-label')).toBeVisible()
    await expect(refusal).toContainText('未在当前课程资料中找到足够依据')
    await expect(refusal.locator('.citation-chip')).toHaveCount(0)
  })

  test('资料不足时拒答且跨课程提问只引用当前课程资料', async ({ page }) => {
    await loginAs(page, 'student')

    await openQaForCourse(page, readyCourse)
    await askQuestion(page, insufficientQuestion)
    const refusal = assistantMessages(page).last()
    await expect(refusal.locator('.refusal-label')).toBeVisible()
    await expect(refusal).toContainText('未在当前课程资料中找到足够依据')
    await expect(refusal.locator('.citation-chip')).toHaveCount(0)

    await openQaForCourse(page, otherCourse)
    await askQuestion(page, '进程和线程的区别是什么？')
    const answer = assistantMessages(page).last()
    const chips = answer.locator('.citation-chip')
    await expect(chips.first()).toBeVisible()
    for (const chip of await chips.all()) {
      await expect(chip).toContainText(docxName)
    }
  })
})
