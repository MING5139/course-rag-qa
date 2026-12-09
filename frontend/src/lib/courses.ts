import api from './api'
import type { Course, CourseDocument, CoursePayload, PageResponse } from '../types/course'

export async function listCourses(page = 0, size = 10): Promise<PageResponse<Course>> {
  const { data } = await api.get<PageResponse<Course>>('/courses', { params: { page, size } })
  return data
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
