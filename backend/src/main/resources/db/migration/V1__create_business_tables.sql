-- Business schema is created and managed by Flyway through spring.flyway.schemas=business.

CREATE TABLE business.users (
    id UUID PRIMARY KEY,
    username VARCHAR(50) NOT NULL,
    display_name VARCHAR(80) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(20) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ux_users_username UNIQUE (username),
    CONSTRAINT ck_users_role CHECK (role IN ('TEACHER', 'STUDENT'))
);

CREATE TABLE business.courses (
    id UUID PRIMARY KEY,
    teacher_id UUID NOT NULL REFERENCES business.users (id),
    name VARCHAR(100) NOT NULL,
    description VARCHAR(500) NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_courses_teacher ON business.courses (teacher_id, created_at DESC);

CREATE TABLE business.documents (
    id UUID PRIMARY KEY,
    course_id UUID NOT NULL REFERENCES business.courses (id),
    original_name VARCHAR(255) NOT NULL,
    storage_path VARCHAR(500) NOT NULL,
    mime_type VARCHAR(150) NOT NULL,
    size_bytes BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    failure_reason VARCHAR(1000),
    content_hash CHAR(64),
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ux_documents_storage_path UNIQUE (storage_path),
    CONSTRAINT ck_documents_size CHECK (size_bytes > 0),
    CONSTRAINT ck_documents_status CHECK (status IN ('PENDING', 'PARSING', 'READY', 'FAILED')),
    CONSTRAINT ck_documents_retry_count CHECK (retry_count >= 0)
);

CREATE INDEX ix_documents_course_status ON business.documents (course_id, status, created_at DESC);

CREATE TABLE business.conversations (
    id UUID PRIMARY KEY,
    student_id UUID NOT NULL REFERENCES business.users (id),
    course_id UUID NOT NULL REFERENCES business.courses (id),
    title VARCHAR(200) NOT NULL,
    last_question_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_conversations_student_course ON business.conversations (student_id, course_id, last_question_at DESC);
CREATE INDEX ix_conversations_course ON business.conversations (course_id);

CREATE TABLE business.messages (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES business.conversations (id) ON DELETE CASCADE,
    role VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    citations JSONB,
    model VARCHAR(100),
    refusal BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_messages_role CHECK (role IN ('USER', 'ASSISTANT'))
);

CREATE INDEX ix_messages_conversation_created ON business.messages (conversation_id, created_at, id);

CREATE TABLE business.answer_feedback (
    id UUID PRIMARY KEY,
    message_id UUID NOT NULL REFERENCES business.messages (id) ON DELETE CASCADE,
    student_id UUID NOT NULL REFERENCES business.users (id),
    rating VARCHAR(10) NOT NULL,
    reason VARCHAR(30),
    comment VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ux_answer_feedback_message UNIQUE (message_id),
    CONSTRAINT ck_answer_feedback_rating CHECK (rating IN ('UP', 'DOWN')),
    CONSTRAINT ck_answer_feedback_reason CHECK (
        reason IS NULL OR reason IN ('INACCURATE', 'NOT_ANSWERED', 'CITATION_MISMATCH', 'OTHER')
    )
);

CREATE INDEX ix_answer_feedback_student ON business.answer_feedback (student_id, created_at DESC);
