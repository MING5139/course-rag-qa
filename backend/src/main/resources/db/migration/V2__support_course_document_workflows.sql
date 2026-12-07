ALTER TABLE business.documents
    ALTER COLUMN content_hash TYPE VARCHAR(64),
    ADD COLUMN processing_version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN chunk_count INTEGER;

ALTER TABLE business.documents
    ADD CONSTRAINT ck_documents_processing_version CHECK (processing_version >= 0),
    ADD CONSTRAINT ck_documents_chunk_count CHECK (chunk_count IS NULL OR chunk_count >= 0);

CREATE UNIQUE INDEX ux_documents_course_content
    ON business.documents (course_id, content_hash)
    WHERE content_hash IS NOT NULL;

CREATE UNIQUE INDEX ux_courses_teacher_name
    ON business.courses (teacher_id, lower(name));
