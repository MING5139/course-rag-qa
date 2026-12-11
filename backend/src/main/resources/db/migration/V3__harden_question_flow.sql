ALTER TABLE business.messages ADD COLUMN sequence_no BIGINT;

WITH ordered AS (
    SELECT id, row_number() OVER (PARTITION BY conversation_id ORDER BY created_at, id) AS sequence_no
    FROM business.messages
)
UPDATE business.messages message
SET sequence_no = ordered.sequence_no
FROM ordered
WHERE message.id = ordered.id;

ALTER TABLE business.messages
    ALTER COLUMN sequence_no SET NOT NULL,
    ADD CONSTRAINT ck_messages_sequence_no CHECK (sequence_no >= 1);

CREATE UNIQUE INDEX ux_messages_conversation_sequence
    ON business.messages (conversation_id, sequence_no);

ALTER TABLE business.conversations ADD COLUMN question_started_at TIMESTAMPTZ;
