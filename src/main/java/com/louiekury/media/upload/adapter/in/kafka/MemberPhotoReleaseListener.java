package com.louiekury.media.upload.adapter.in.kafka;

import com.louiekury.media.upload.application.port.in.command.ReleaseMemberPhotoUseCase;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@Lazy(false)
@ConditionalOnProperty(name = "media.member-profile.consumer-enabled", havingValue = "true")
public class MemberPhotoReleaseListener {
    private static final String TOPIC = "member.photo.v1";
    private final ObjectMapper json;
    private final ReleaseMemberPhotoUseCase photos;

    public MemberPhotoReleaseListener(ObjectMapper json, ReleaseMemberPhotoUseCase photos) {
        this.json = json;
        this.photos = photos;
    }

    @KafkaListener(id = "media-member-photo-v1", topics = TOPIC, containerFactory = "profileKafka", properties = {
            "auto.offset.reset=earliest", "enable.auto.commit=false", "allow.auto.create.topics=false"})
    public void consume(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return;
        }
        JsonNode event = json.readTree(record.value());
        if (!"member.photo.released".equals(event.path("eventType").asText())) {
            return;
        }
        UUID accountId = MemberEvent.requireAccount(event, record.key());
        MemberEvent.requireUuid(event.path("eventId").asText());
        JsonNode payload = event.path("payload");
        UUID attachmentId = MemberEvent.requireUuid(payload.path("attachmentId").asText());
        Instant releasedAt = Instant.parse(payload.path("releasedAt").asText());
        photos.release(accountId, attachmentId, releasedAt);
    }
}
