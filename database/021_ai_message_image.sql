-- Store the compressed recognition/vision thumbnail that the user attached to a chat message.
-- The image is encrypted at rest by AiConversationService (same scheme as message content); the
-- original uploaded file is never sent or stored. Idempotent via schema_migrations tracking.
ALTER TABLE ai_message ADD COLUMN image MEDIUMTEXT NULL AFTER content;
