CREATE TABLE team_chat_conversations (
    tenant_id uuid NOT NULL,
    participant_low uuid NOT NULL,
    participant_high uuid NOT NULL,
    read_through_low bigint NOT NULL DEFAULT 0 CHECK (read_through_low >= 0),
    read_through_high bigint NOT NULL DEFAULT 0 CHECK (read_through_high >= 0),
    muted_low boolean NOT NULL DEFAULT false,
    muted_high boolean NOT NULL DEFAULT false,
    PRIMARY KEY (tenant_id, participant_low, participant_high),
    FOREIGN KEY (tenant_id, participant_low) REFERENCES tenant_memberships (tenant_id, user_id),
    FOREIGN KEY (tenant_id, participant_high) REFERENCES tenant_memberships (tenant_id, user_id),
    CHECK (participant_low < participant_high)
);

CREATE INDEX team_chat_conversations_high_idx ON team_chat_conversations (tenant_id, participant_high);

CREATE TABLE team_chat_messages (
    tenant_id uuid NOT NULL,
    participant_low uuid NOT NULL,
    participant_high uuid NOT NULL,
    id bigint GENERATED ALWAYS AS IDENTITY,
    sender_id uuid NOT NULL,
    client_message_id uuid,
    content text NOT NULL CHECK (char_length(content) BETWEEN 1 AND 4000),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, participant_low, participant_high, sender_id, client_message_id),
    FOREIGN KEY (tenant_id, participant_low, participant_high)
        REFERENCES team_chat_conversations (tenant_id, participant_low, participant_high),
    CHECK (sender_id IN (participant_low, participant_high))
);

CREATE INDEX team_chat_message_history_idx
    ON team_chat_messages (tenant_id, participant_low, participant_high, id DESC);
CREATE INDEX team_chat_message_incoming_idx
    ON team_chat_messages (tenant_id, participant_low, participant_high, sender_id, id DESC);

CREATE TABLE team_chat_preferences (
    tenant_id uuid NOT NULL,
    user_id uuid NOT NULL,
    chat_popups boolean NOT NULL DEFAULT true,
    show_previews boolean NOT NULL DEFAULT true,
    PRIMARY KEY (tenant_id, user_id),
    FOREIGN KEY (tenant_id, user_id) REFERENCES tenant_memberships (tenant_id, user_id)
);

ALTER TABLE team_chat_conversations ENABLE ROW LEVEL SECURITY;
ALTER TABLE team_chat_messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE team_chat_preferences ENABLE ROW LEVEL SECURITY;

CREATE POLICY team_chat_conversation_participants ON team_chat_conversations
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND nullif(current_setting('tmsone.actor_id', true), '')::uuid IN (participant_low, participant_high));

CREATE POLICY team_chat_message_participants ON team_chat_messages FOR SELECT
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND nullif(current_setting('tmsone.actor_id', true), '')::uuid IN (participant_low, participant_high));

CREATE POLICY team_chat_message_sender ON team_chat_messages FOR INSERT
    WITH CHECK (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND sender_id = nullif(current_setting('tmsone.actor_id', true), '')::uuid);

CREATE POLICY team_chat_preferences_owner ON team_chat_preferences
    USING (tenant_id = nullif(current_setting('tmsone.tenant_id', true), '')::uuid
        AND user_id = nullif(current_setting('tmsone.actor_id', true), '')::uuid);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'tmsone_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON team_chat_messages FROM tmsone_app;
        REVOKE DELETE, TRUNCATE ON team_chat_conversations, team_chat_preferences FROM tmsone_app;
    END IF;
END
$$;
