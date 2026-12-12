import { readFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { stubLogFile } from '../support/config'
import {
  askQuestion,
  assistantMessages,
  courseCard,
  createCourse,
  expectDocumentReady,
  loginAs,
  openCourseDocuments,
  openQaForCourse,
  uploadFixture,
} from '../support/actions'

const courseName = '操作系统 E2E'
const pdfName = '操作系统-进程与线程.pdf'
const docxName = '数据结构-排序算法.docx'
const pptxName = '计算机网络-传输层.pptx'
const firstQuestion = '进程和线程的区别是什么？'
const followUpQuestion = '它有什么优缺点？'
const feedbackComment = '引用原文与结论的对应关系可以更明确。'

test.describe.configure({ mode: 'serial' })

test.describe('端到端主流程：登录—建课—上传—建库—提问—引用—追问—历史—反馈', () => {
  test('教师登录后建课并完成三类资料的真实建库', async ({ page }) => {
    await loginAs(page, 'teacher')
    await createCourse(page, courseName, '覆盖进程、线程与死锁的章节资料。')
    await openCourseDocuments(page, courseName)

    for (const fileName of [pdfName, docxName, pptxName]) {
      await uploadFixture(page, fileName)
      await expectDocumentReady(page, fileName)
    }

    await page.goto('/teacher/courses')
    await expect(courseCard(page, courseName)).toContainText('资料 3')
    await expect(courseCard(page, courseName)).toContainText('可用 3')
  })

  test('学生提问后可以展开引用原文并继续追问', async ({ page }) => {
    await loginAs(page, 'student')
    await openQaForCourse(page, courseName)

    await askQuestion(page, firstQuestion)
    await expect(assistantMessages(page)).toHaveCount(1)
    const firstAnswer = assistantMessages(page).first()
    const firstAnswerChips = firstAnswer.locator('.citation-chip')
    await expect(firstAnswerChips.first()).toBeVisible()
    for (const chip of await firstAnswerChips.all()) {
      await expect(chip).toHaveText(/(操作系统-进程与线程\.pdf|数据结构-排序算法\.docx|计算机网络-传输层\.pptx)/)
    }

    const pdfChip = firstAnswerChips.filter({ hasText: pdfName }).first()
    await expect(pdfChip).toBeVisible()
    await pdfChip.click()
    const drawer = page.locator('.citation-drawer')
    await expect(drawer).toBeVisible()
    await expect(drawer.locator('h2')).toHaveText(pdfName)
    await expect(drawer.locator('.citation-location')).toContainText('第')
    await expect(drawer.locator('.citation-excerpt')).toContainText('进程')
    await drawer.getByRole('button', { name: '关闭引用' }).click()
    await expect(drawer).toHaveCount(0)

    await askQuestion(page, followUpQuestion)
    await expect(assistantMessages(page)).toHaveCount(2)
    await expect(assistantMessages(page).last().locator('.citation-chip').first()).toBeVisible()

    const rewrites = readFileSync(stubLogFile, 'utf8')
      .split('\n')
      .filter(Boolean)
      .map(line => JSON.parse(line) as { stage: string, question: string })
      .filter(entry => entry.stage === 'REWRITING')
    expect(rewrites.some(entry => entry.question === followUpQuestion)).toBe(true)
  })

  test('刷新后恢复历史会话并提交有用与改进反馈', async ({ page }) => {
    await loginAs(page, 'student')
    await openQaForCourse(page, courseName)

    await expect(page.locator('.conversation-item')).toHaveCount(1)
    await expect(page.locator('.qa-message')).toHaveCount(4)

    await assistantMessages(page).first().locator('[data-test^="feedback-up-"]').click()
    await expect(page.locator('.success-banner')).toContainText('已记录：这个回答对你有帮助。')

    await assistantMessages(page).last().locator('[data-test^="feedback-down-"]').click()
    const dialog = page.locator('[data-test="down-feedback-form"]')
    await expect(dialog).toBeVisible()
    await dialog.locator('#down-reason').selectOption('CITATION_MISMATCH')
    await dialog.locator('#down-comment').fill(feedbackComment)
    await dialog.locator('[data-test="save-down-feedback"]').click()
    await expect(page.locator('.success-banner')).toContainText('已保存改进建议，教师端可查看。')

    await page.reload()
    await expect(page.locator('.qa-message')).toHaveCount(4)
    await expect(assistantMessages(page).first().locator('[data-test^="feedback-up-"]'))
      .toHaveText('已评价有用')
    await expect(assistantMessages(page).last().locator('[data-test^="feedback-down-"]'))
      .toHaveText('已评价需改进')
  })

  test('教师在反馈记录中按课程查看学生评价', async ({ page }) => {
    await loginAs(page, 'teacher')
    await page.goto('/teacher/feedback')
    await page.locator('#feedback-course').selectOption({ label: courseName })

    const rows = page.locator('[data-test="feedback-list"] tbody tr')
    await expect(rows).toHaveCount(2)
    const helpful = rows.filter({ has: page.locator('td strong', { hasText: firstQuestion }) })
    await expect(helpful).toHaveCount(1)
    await expect(helpful).toContainText('有用')
    const improvement = rows.filter({ has: page.locator('td strong', { hasText: followUpQuestion }) })
    await expect(improvement).toHaveCount(1)
    await expect(improvement).toContainText('需改进')
    await expect(improvement).toContainText('引用不匹配')
    await expect(improvement).toContainText(feedbackComment)
  })
})
