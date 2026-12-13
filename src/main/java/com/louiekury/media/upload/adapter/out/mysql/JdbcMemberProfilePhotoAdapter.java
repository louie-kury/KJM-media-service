package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort;
import java.sql.Types;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class JdbcMemberProfilePhotoAdapter implements MemberProfilePhotoStorePort {
    private static final String CURRENT = new UUID(0, 0).toString();
    private final JdbcClient database;

    public JdbcMemberProfilePhotoAdapter(DataSource source) {
        database = JdbcClient.create(source);
    }

    @Override
    public boolean isCurrent(UUID accountId, UUID mediaId) {
        return database
            .sql("""
            SELECT EXISTS (
                SELECT 1 FROM member_profile_photo
                WHERE account_uuid = :account AND last_event_uuid = :current
                    AND media_uuid = :media AND withdrawn = FALSE
            )
            """)
            .param("account", accountId.toString())
            .param("current", CURRENT)
            .param("media", mediaId.toString())
            .query(Boolean.class)
            .single();
    }

    @Override
    public EventState lockEvent(UUID accountId, UUID eventId, int partition, long offset) {
        String account = accountId.toString();
        if (CURRENT.equals(eventId.toString())) {
            throw new IllegalArgumentException("The zero UUID is reserved for current member photo state");
        }
        ensureState(account, partition);
        var before = database
            .sql("""
            SELECT withdrawn, kafka_partition, kafka_offset
            FROM member_profile_photo WHERE account_uuid = :account AND last_event_uuid = :current
            FOR UPDATE
            """)
            .param("account", account)
            .param("current", CURRENT)
            .query(
                (row, index) -> new ProfileState(
                    row.getBoolean("withdrawn"),
                    row.getInt("kafka_partition"),
                    row.getLong("kafka_offset")
                )
            )
            .single();
        if (before.withdrawn) {
            return EventState.WITHDRAWN;
        }
        if (before.partition != partition) {
            throw new IllegalStateException("Member profile event key moved to a different partition");
        }
        if (before.offset >= offset || alreadyApplied(account, eventId)) {
            return EventState.ALREADY_APPLIED;
        }
        return EventState.READY;
    }

    @Override
    public void saveEvent(UUID accountId, UUID mediaId, boolean withdrawn, UUID eventId, int partition, long offset) {
        String account = accountId.toString();
        String nextMedia = mediaId == null ? null : mediaId.toString();
        database
            .sql("""
            UPDATE member_profile_photo
            SET media_uuid = :media, withdrawn = :withdrawn, kafka_offset = :offset
            WHERE account_uuid = :account AND last_event_uuid = :current
            """)
            .param("media", nextMedia, Types.VARCHAR)
            .param("withdrawn", withdrawn)
            .param("offset", offset)
            .param("account", account)
            .param("current", CURRENT)
            .update();
        database
            .sql("""
            INSERT INTO member_profile_photo (account_uuid, last_event_uuid, kafka_partition, kafka_offset)
            VALUES (:account, :event, :partition, :offset)
            """)
            .param("account", account)
            .param("event", eventId.toString())
            .param("partition", partition)
            .param("offset", offset)
            .update();
    }

    private void ensureState(String account, int partition) {
        database.sql("""
            INSERT INTO member_profile_photo (account_uuid, last_event_uuid, kafka_partition, kafka_offset)
            VALUES (:account, :current, :partition, -1)
            ON DUPLICATE KEY UPDATE last_event_uuid = last_event_uuid
            """).param("account", account).param("current", CURRENT).param("partition", partition).update();
    }

    private boolean alreadyApplied(String account, UUID eventId) {
        return database.sql("""
            SELECT EXISTS (
                SELECT 1 FROM member_profile_photo WHERE account_uuid = :account AND last_event_uuid = :event
            )
            """).param("account", account).param("event", eventId.toString()).query(Boolean.class).single();
    }

    private static final class ProfileState {
        private final boolean withdrawn;
        private final int partition;
        private final long offset;

        private ProfileState(boolean withdrawn, int partition, long offset) {
            this.withdrawn = withdrawn;
            this.partition = partition;
            this.offset = offset;
        }
    }
}
