import api from './api'
import type { Conversation, ConversationMessage, QuestionResult } from '../types/conversation'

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

export async function askQuestion(conversationId: string, content: string): Promise<QuestionResult> {
  const { data } = await api.post<QuestionResult>(
    `/conversations/${conversationId}/questions`,
    { content },
    { timeout: 0 },
  )
  return data
}
