package com.louiekury.media.upload.adapter.in.kafka;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemberProfilePhotoListenerTest {
    private final UUID account = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();
    private final UUID photo = UUID.randomUUID();
    private final List<AppliedEvent> applied = new ArrayList<>();
    private final MemberProfilePhotoListener listener = new MemberProfilePhotoListener(
        JsonMapper.builder().build(),
        (id, media, withdrawn, event, partition, offset, occurredAt) -> applied
            .add(new AppliedEvent(id, media, withdrawn, event, partition, offset, occurredAt))
    );

    @Test
    @DisplayName("현재 사진, 명시적 제거, 탈퇴 이벤트를 계정과 카프카 위치와 함께 전달한다")
    void forwardsPhotoRemovalAndWithdrawalWithPosition() {
        listener.consume(record(account, 9, "created", "{\"profileMediaId\":\"" + photo + "\"}"));
        listener.consume(record(account, 10, "updated", "{\"profileMediaId\":null}"));
        listener.consume(record(account, 11, "withdrawn", "{}"));

        assertEquals(
            List
                .of(
                    new AppliedEvent(account, photo, false, eventId, 2, 9, null),
                    new AppliedEvent(account, null, false, eventId, 2, 10, null),
                    new AppliedEvent(account, null, true, eventId, 2, 11, null)
                ),
            applied
        );
    }

    @Test
    @DisplayName("기존 URL만 담은 이벤트는 현재 미디어 사진을 비우지 않는다")
    void ignoresLegacySnapshotWithoutPhotoId() {
        listener.consume(record(account, 9, "updated", "{\"profileImageUrl\":null}"));

        assertTrue(applied.isEmpty());
    }

    @Test
    @DisplayName("회원 계정과 메시지 키가 다르면 상태를 변경하지 않는다")
    void rejectsMismatchedMemberKey() {
        assertThrows(
            IllegalArgumentException.class,
            () -> listener.consume(record(UUID.randomUUID(), 9, "updated", "{\"profileMediaId\":null}"))
        );
        assertTrue(applied.isEmpty());
    }

    private ConsumerRecord<String, String> record(UUID key, long offset, String type, String payload) {
        String value = """
            {"eventType":"member.profile.%s","aggregateUuid":"%s","eventId":"%s","payload":%s}
            """.formatted(type, account, eventId, payload);
        return new ConsumerRecord<>("member.profile.v1", 2, offset, key.toString(), value);
    }

    @Test
    @DisplayName("스냅샷의 발생 시각은 Kafka 수신 시각으로 바꾸지 않고 전달한다")
    void forwardsSnapshotOccurrenceTime() {
        String value = """
            {"eventType":"member.profile.updated","aggregateUuid":"%s","eventId":"%s",
             "occurredAt":"2026-12-16T01:00:02.123456Z","payload":{"profileMediaId":"%s"}}
            """.formatted(account, eventId, photo);
        listener.consume(new ConsumerRecord<>("member.profile.v1", 2, 15, account.toString(), value));
        assertEquals(Instant.parse("2026-12-16T01:00:02.123456Z"), applied.get(0).occurredAt());
    }

    private record AppliedEvent(UUID account, UUID media, boolean withdrawn, UUID event, int partition, long offset,
        Instant occurredAt) {
    }
}
