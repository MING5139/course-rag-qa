import api from './api'
import type { Course, CourseDocument, CoursePayload, PageResponse } from '../types/course'

export const COURSE_PAGE_SIZE = 100
export const MAX_COURSE_PAGES = 10

export interface CourseCatalog {
  items: Course[]
  truncated: boolean
}

export async function listCourses(page = 0, size = 10): Promise<PageResponse<Course>> {
  const { data } = await api.get<PageResponse<Course>>('/courses', { params: { page, size } })
  return data
}

/**
 * Loads every course page by page so that dropdowns are not limited to the first page.
 * Stops after MAX_COURSE_PAGES and reports the truncation instead of failing silently.
 */
export async function listAllCourses(): Promise<CourseCatalog> {
  const items: Course[] = []
  for (let page = 0; page < MAX_COURSE_PAGES; page += 1) {
    const response = await listCourses(page, COURSE_PAGE_SIZE)
    items.push(...response.items)
    if (items.length >= response.totalElements || response.items.length < COURSE_PAGE_SIZE) {
      return { items, truncated: false }
    }
  }
  return { items, truncated: true }
}

export async function createCourse(payload: CoursePayload): Promise<Course> {
  const { data } = await api.post<Course>('/courses', payload)
  return data
}

export async function updateCourse(courseId: string, payload: CoursePayload): Promise<Course> {
  const { data } = await api.put<Course>(`/courses/${courseId}`, payload)
  return data
}

export async function deleteCourse(courseId: string): Promise<void> {
  await api.delete(`/courses/${courseId}`)
}

export async function listDocuments(courseId: string): Promise<CourseDocument[]> {
  const { data } = await api.get<CourseDocument[]>(`/courses/${courseId}/documents`)
  return data
}

export async function uploadDocument(courseId: string, file: File): Promise<CourseDocument> {
  const body = new FormData()
  body.append('file', file)
  const { data } = await api.post<CourseDocument>(`/courses/${courseId}/documents`, body, { timeout: 0 })
  return data
}

export async function reparseDocument(documentId: string): Promise<CourseDocument> {
  const { data } = await api.post<CourseDocument>(`/documents/${documentId}/reparse`)
  return data
}

export async function deleteDocument(documentId: string): Promise<void> {
  await api.delete(`/documents/${documentId}`)
}
