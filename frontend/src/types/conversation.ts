export interface Citation {
  number: number
  chunkId: string
  documentId: string
  documentName: string
  location: string
  excerpt: string
}

export interface Conversation {
  id: string
  courseId: string
  title: string
  lastQuestionAt: string | null
  createdAt: string
  updatedAt: string
}

export type MessageRole = 'USER' | 'ASSISTANT'

export interface ConversationMessage {
  id: string
  conversationId: string
  role: MessageRole
  content: string
  citations: Citation[]
  model: string | null
  refusal: boolean
  createdAt: string
}

export interface QuestionResult {
  userMessage: ConversationMessage
  assistantMessage: ConversationMessage
}
