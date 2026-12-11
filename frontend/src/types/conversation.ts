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

export type FeedbackRating = 'UP' | 'DOWN'
export type FeedbackReason = 'INACCURATE' | 'NOT_ANSWERED' | 'CITATION_MISMATCH' | 'OTHER'

export interface AnswerFeedback {
  messageId: string
  rating: FeedbackRating
  reason: FeedbackReason | null
  comment: string | null
  createdAt: string
  updatedAt: string
}

export interface FeedbackPayload {
  rating: FeedbackRating
  reason: FeedbackReason | null
  comment: string | null
}

export interface FeedbackRecord extends AnswerFeedback {
  id: string
  conversationId: string
  conversationTitle: string
  question: string
  answer: string
  courseId: string
  courseName: string
  studentName: string
}

export interface ConversationMessage {
  id: string
  conversationId: string
  role: MessageRole
  content: string
  citations: Citation[]
  model: string | null
  refusal: boolean
  createdAt: string
  feedback: AnswerFeedback | null
}

export interface QuestionResult {
  userMessage: ConversationMessage
  assistantMessage: ConversationMessage
}
