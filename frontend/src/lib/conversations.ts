import api from './api'
import type {
  AnswerFeedback,
  Conversation,
  ConversationMessage,
  FeedbackPayload,
  FeedbackRating,
  FeedbackRecord,
  QuestionResult,
} from '../types/conversation'
import type { PageResponse } from '../types/course'

export async function listConversations(courseId: string): Promise<Conversation[]> {
  const { data } = await api.get<Conversation[]>('/conversations', { params: { courseId } })
  return data
}

export async function createConversation(courseId: string, title?: string): Promise<Conversation> {
  const { data } = await api.post<Conversation>('/conversations', { courseId, title })
  return data
}

export async function listMessages(conversationId: string): Promise<ConversationMessage[]> {
  const { data } = await api.get<ConversationMessage[]>(`/conversations/${conversationId}/messages`)
  return data
}

export async function deleteConversation(conversationId: string): Promise<void> {
  await api.delete(`/conversations/${conversationId}`)
}

export async function askQuestion(conversationId: string, content: string): Promise<QuestionResult> {
  const { data } = await api.post<QuestionResult>(
    `/conversations/${conversationId}/questions`,
    { content },
    { timeout: 0 },
  )
  return data
}

export async function submitFeedback(messageId: string, payload: FeedbackPayload): Promise<AnswerFeedback> {
  const { data } = await api.post<AnswerFeedback>(`/messages/${messageId}/feedback`, payload)
  return data
}

export async function listTeacherFeedback(params: {
  courseId?: string
  rating?: FeedbackRating
  page: number
  size: number
}): Promise<PageResponse<FeedbackRecord>> {
  const { data } = await api.get<PageResponse<FeedbackRecord>>('/feedback', { params })
  return data
}
