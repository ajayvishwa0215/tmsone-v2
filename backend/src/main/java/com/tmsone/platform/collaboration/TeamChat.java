package com.tmsone.platform.collaboration;

import static com.tmsone.platform.settings.TenantFeatureFlags.Feature.CHAT_NOTIFICATIONS;
import static com.tmsone.platform.settings.TenantFeatureFlags.Feature.TEAM_CHAT;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.settings.TenantFeatureFlags;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class TeamChat {
    private static final int PAGE_SIZE = 40;
    private static final Preferences DEFAULTS = new Preferences(true, true);
    private static final String ELIGIBLE_MEMBER = """
        m.tenant_id = :tenant AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
        AND NOT EXISTS (SELECT 1 FROM tmsone_partner_membership(m.tenant_id, m.id))
        """;
    private static final String CONVERSATION = """
        tenant_id = :tenant
        AND participant_low = least(CAST(:actor AS uuid), CAST(:peer AS uuid))
        AND participant_high = greatest(CAST(:actor AS uuid), CAST(:peer AS uuid))
        """;

    private final NamedParameterJdbcTemplate db;
    private final TenantFeatureFlags features;

    TeamChat(JdbcTemplate jdbc, TenantFeatureFlags features) {
        this.db = new NamedParameterJdbcTemplate(jdbc);
        this.features = features;
    }

    @Transactional(readOnly = true)
    Inbox inbox(UUID tenant, CurrentUser user) {
        if (!features.enabled(tenant, TEAM_CHAT)) {
            return unavailable(false);
        }
        if (!isEligibleActor(tenant, user)) {
            return unavailable(user.platformAdmin());
        }
        var params = parameters(tenant, user);
        Preferences preferences = db.query("""
            SELECT chat_popups, show_previews FROM team_chat_preferences
            WHERE tenant_id = :tenant AND user_id = :actor
            """, params, rs -> rs.next() ? new Preferences(rs.getBoolean(1), rs.getBoolean(2)) : DEFAULTS);
        List<Conversation> conversations = db.query("""
            WITH conversations AS (
                SELECT c.*,
                    CASE WHEN c.participant_low = :actor THEN c.participant_high ELSE c.participant_low END AS peer_id,
                    CASE WHEN c.participant_low = :actor THEN c.read_through_low ELSE c.read_through_high END AS read_through,
                    CASE WHEN c.participant_low = :actor THEN c.muted_low ELSE c.muted_high END AS muted
                FROM team_chat_conversations c
                WHERE c.tenant_id = :tenant AND :actor IN (c.participant_low, c.participant_high)
            )
            SELECT c.peer_id, u.display_name, u.display_name_ar, c.muted,
                latest.id, latest.sender_id, left(latest.content, 240) AS content, latest.created_at,
                incoming.id AS incoming_id, incoming.sender_id AS incoming_sender_id,
                left(incoming.content, 240) AS incoming_content, incoming.created_at AS incoming_created_at,
                (SELECT count(*) FROM team_chat_messages unread
                    WHERE (unread.tenant_id, unread.participant_low, unread.participant_high)
                        = (c.tenant_id, c.participant_low, c.participant_high)
                    AND unread.sender_id = c.peer_id AND unread.id > c.read_through) AS unread_count
            FROM conversations c
            JOIN tenant_memberships m ON (m.tenant_id, m.user_id) = (c.tenant_id, c.peer_id)
            JOIN app_users u ON u.id = m.user_id
            JOIN LATERAL (
                SELECT id, sender_id, content, created_at FROM team_chat_messages
                WHERE (tenant_id, participant_low, participant_high)
                    = (c.tenant_id, c.participant_low, c.participant_high)
                ORDER BY id DESC LIMIT 1
            ) latest ON true
            LEFT JOIN LATERAL (
                SELECT id, sender_id, content, created_at FROM team_chat_messages
                WHERE (tenant_id, participant_low, participant_high)
                    = (c.tenant_id, c.participant_low, c.participant_high) AND sender_id = c.peer_id
                ORDER BY id DESC LIMIT 1
            ) incoming ON true
            WHERE %s
            ORDER BY latest.id DESC
            """.formatted(ELIGIBLE_MEMBER), params, (rs, row) -> new Conversation(
                rs.getObject("peer_id", UUID.class), rs.getString("display_name"), rs.getString("display_name_ar"),
                rs.getLong("unread_count"), message(rs, ""), message(rs, "incoming_"), rs.getBoolean("muted")));
        long unreadCount = conversations.stream().mapToLong(Conversation::unreadCount).sum();
        return new Inbox(true, features.enabled(tenant, CHAT_NOTIFICATIONS), preferences, unreadCount, conversations, false);
    }

    private static Inbox unavailable(boolean membershipRequired) {
        return new Inbox(false, false, DEFAULTS, 0, List.of(), membershipRequired);
    }

    @Transactional(readOnly = true)
    List<Person> people(UUID tenant, CurrentUser user, String query) {
        requireChat(tenant, user);
        return db.query("""
            SELECT u.id, u.display_name, u.display_name_ar
            FROM tenant_memberships m JOIN app_users u ON u.id = m.user_id
            WHERE %s AND u.id <> :actor
              AND (:query = '' OR strpos(lower(concat_ws(' ', u.display_name, u.display_name_ar)), lower(:query)) > 0)
            ORDER BY lower(u.display_name), u.id LIMIT 50
            """.formatted(ELIGIBLE_MEMBER), parameters(tenant, user).addValue("query", query),
            (rs, row) -> new Person(rs.getObject("id", UUID.class), rs.getString("display_name"), rs.getString("display_name_ar")));
    }

    @Transactional(readOnly = true)
    History history(UUID tenant, CurrentUser user, UUID peer, Long before) {
        var params = conversation(tenant, user, peer).addValue("before", before).addValue("limit", PAGE_SIZE + 1);
        List<Message> messages = db.query("""
            SELECT id, sender_id, content, created_at
            FROM team_chat_messages
            WHERE %s AND (CAST(:before AS bigint) IS NULL OR id < CAST(:before AS bigint))
            ORDER BY id DESC LIMIT :limit
            """.formatted(CONVERSATION), params, (rs, row) -> message(rs, ""));
        boolean hasMore = messages.size() > PAGE_SIZE;
        if (hasMore) messages = messages.subList(0, PAGE_SIZE);
        return new History(messages.reversed(), hasMore);
    }

    @Transactional
    Message send(UUID tenant, CurrentUser user, UUID peer, String content, UUID clientMessageId) {
        var params = conversation(tenant, user, peer).addValue("content", content).addValue("clientId", clientMessageId);
        if (content.isBlank() || content.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid message");
        }
        createConversation(params);
        // Assign message IDs under the thread lock so read-through IDs remain monotonic even during concurrent sends.
        db.queryForObject("SELECT 1 FROM team_chat_conversations WHERE " + CONVERSATION + " FOR NO KEY UPDATE",
            params, Integer.class);
        if (clientMessageId != null) {
            Message prior = db.query("""
                SELECT id, sender_id, content, created_at FROM team_chat_messages
                WHERE %s AND sender_id = :actor AND client_message_id = :clientId
                """.formatted(CONVERSATION), params, rs -> rs.next() ? message(rs, "") : null);
            if (prior != null) {
                if (!content.equals(prior.content())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "This message reference was already used");
                }
                return prior;
            }
        }
        return db.queryForObject("""
            INSERT INTO team_chat_messages (tenant_id, participant_low, participant_high, sender_id, content, client_message_id)
            VALUES (:tenant, least(CAST(:actor AS uuid), CAST(:peer AS uuid)),
                     greatest(CAST(:actor AS uuid), CAST(:peer AS uuid)), :actor, :content, :clientId)
            RETURNING id, sender_id, content, created_at
            """, params, (rs, row) -> message(rs, ""));
    }

    @Transactional
    void markRead(UUID tenant, CurrentUser user, UUID peer, long messageId) {
        var params = conversation(tenant, user, peer).addValue("message", messageId);
        int changed = db.update("""
            UPDATE team_chat_conversations
            SET read_through_low = CASE WHEN participant_low = :actor THEN greatest(read_through_low, :message) ELSE read_through_low END,
                read_through_high = CASE WHEN participant_high = :actor THEN greatest(read_through_high, :message) ELSE read_through_high END
            WHERE %1$s AND EXISTS (SELECT 1 FROM team_chat_messages WHERE %1$s AND id = :message)
            """.formatted(CONVERSATION), params);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found in this conversation");
    }

    @Transactional
    void mute(UUID tenant, CurrentUser user, UUID peer, boolean muted) {
        var params = conversation(tenant, user, peer).addValue("muted", muted);
        createConversation(params);
        db.update("""
            UPDATE team_chat_conversations
            SET muted_low = CASE WHEN participant_low = :actor THEN :muted ELSE muted_low END,
                muted_high = CASE WHEN participant_high = :actor THEN :muted ELSE muted_high END
            WHERE %s
            """.formatted(CONVERSATION), params);
    }

    @Transactional
    Preferences savePreferences(UUID tenant, CurrentUser user, Preferences preferences) {
        requireChat(tenant, user);
        db.update("""
            INSERT INTO team_chat_preferences (tenant_id, user_id, chat_popups, show_previews)
            VALUES (:tenant, :actor, :popups, :previews)
            ON CONFLICT (tenant_id, user_id) DO UPDATE
            SET chat_popups = excluded.chat_popups, show_previews = excluded.show_previews
            """, parameters(tenant, user).addValue("popups", preferences.chatPopups()).addValue("previews", preferences.showPreviews()));
        return preferences;
    }

    private void requireChat(UUID tenant, CurrentUser user) {
        features.requireEnabled(tenant, TEAM_CHAT);
        if (!isEligibleActor(tenant, user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Team Chat requires an active internal membership");
        }
    }

    private boolean isEligibleActor(UUID tenant, CurrentUser user) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM tenant_memberships m JOIN app_users u ON u.id = m.user_id
                WHERE %s AND u.id = :actor AND u.auth_revision = :revision)
            """.formatted(ELIGIBLE_MEMBER), parameters(tenant, user).addValue("revision", user.authRevision()), Boolean.class));
    }

    private MapSqlParameterSource conversation(UUID tenant, CurrentUser user, UUID peer) {
        requireChat(tenant, user);
        if (user.id().equals(peer)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose another member");
        var params = parameters(tenant, user).addValue("peer", peer);
        boolean eligible = Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM tenant_memberships m JOIN app_users u ON u.id = m.user_id
                WHERE %s AND u.id = :peer)
            """.formatted(ELIGIBLE_MEMBER), params, Boolean.class));
        if (!eligible) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Team member not found");
        return params;
    }

    private void createConversation(MapSqlParameterSource params) {
        db.update("""
            INSERT INTO team_chat_conversations (tenant_id, participant_low, participant_high)
            VALUES (:tenant, least(CAST(:actor AS uuid), CAST(:peer AS uuid)), greatest(CAST(:actor AS uuid), CAST(:peer AS uuid)))
            ON CONFLICT (tenant_id, participant_low, participant_high) DO NOTHING
            """, params);
    }

    private static MapSqlParameterSource parameters(UUID tenant, CurrentUser user) {
        return new MapSqlParameterSource().addValue("tenant", tenant).addValue("actor", user.id());
    }

    private static Message message(ResultSet rs, String prefix) throws SQLException {
        String id = rs.getString(prefix + "id");
        return id == null ? null : new Message(id, rs.getObject(prefix + "sender_id", UUID.class),
            rs.getString(prefix + "content"), rs.getObject(prefix + "created_at", OffsetDateTime.class));
    }

    record Person(UUID id, String displayName, String displayNameAr) { }
    record Message(String id, UUID senderId, String content, OffsetDateTime createdAt) { }
    record History(List<Message> messages, boolean hasMore) { }
    record Preferences(boolean chatPopups, boolean showPreviews) { }
    record Conversation(UUID peerId, String displayName, String displayNameAr, long unreadCount,
                        Message latestMessage, Message latestIncoming, boolean muted) { }
    record Inbox(boolean enabled, boolean popupsEnabled, Preferences preferences,
                 long unreadCount, List<Conversation> conversations, boolean membershipRequired) { }
}
