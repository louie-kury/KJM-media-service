package com.louiekury.media.upload.adapter.in.kafka;

import com.louiekury.media.upload.application.port.in.command.ApplyMemberProfilePhotoUseCase;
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
public class MemberProfilePhotoListener {
    private static final String TOPIC = "member.profile.v1";
    private final ObjectMapper json;
    private final ApplyMemberProfilePhotoUseCase photos;

    public MemberProfilePhotoListener(ObjectMapper json, ApplyMemberProfilePhotoUseCase photos) {
        this.json = json;
        this.photos = photos;
    }

    @KafkaListener(id = "media-member-profile-v1", topics = TOPIC, containerFactory = "profileKafka", properties = {
            "auto.offset.reset=earliest", "enable.auto.commit=false"})
    public void consume(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return;
        }
        JsonNode event = json.readTree(record.value());
        String type = event.path("eventType").asText();
        boolean withdrawn = "member.profile.withdrawn".equals(type);
        if (!withdrawn && !"member.profile.created".equals(type) && !"member.profile.updated".equals(type)) {
            return;
        }
        JsonNode media = event.path("payload").path("profileMediaId");
        if (!withdrawn && media.isMissingNode()) {
            if (event.path("payload").has("profileImageUrl")) {
                return;
            }
            throw new IllegalArgumentException("Member profile snapshot is missing profileMediaId");
        }
        UUID accountId = MemberEvent.requireAccount(event, record.key());
        UUID eventId = MemberEvent.requireUuid(event.path("eventId").asText());
        UUID mediaId = withdrawn || media.isNull() ? null : MemberEvent.requireUuid(media.asText());
        JsonNode timestamp = event.path("occurredAt");
        Instant occurredAt = mediaId == null || timestamp.isMissingNode() || timestamp.isNull()
            ? null
            : Instant.parse(timestamp.asText());
        photos.apply(accountId, mediaId, withdrawn, eventId, record.partition(), record.offset(), occurredAt);
    }
}
