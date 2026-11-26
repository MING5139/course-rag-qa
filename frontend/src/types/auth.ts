export type Role = 'TEACHER' | 'STUDENT'

export interface User {
  id: string
  username: string
  displayName: string
  role: Role
}

export interface AuthResponse {
  token: string
  tokenType: 'Bearer'
  expiresIn: number
  user: User
}

export interface LoginCredentials {
  username: string
  password: string
}

export interface ApiErrorBody {
  status: number
  code: string
  message: string
  fieldErrors?: Record<string, string>
}
