export interface Course {
  id: string
  name: string
  description: string
  teacherId: string
  documentCount: number
  readyDocumentCount: number
  createdAt: string
  updatedAt: string
}

export interface CoursePayload {
  name: string
  description: string
}

export interface PageResponse<T> {
  items: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export type DocumentStatus = 'PENDING' | 'PARSING' | 'READY' | 'FAILED'

export interface CourseDocument {
  id: string
  courseId: string
  originalName: string
  sizeBytes: number
  status: DocumentStatus
  failureReason: string | null
  retryCount: number
  chunkCount: number | null
  createdAt: string
  updatedAt: string
}
