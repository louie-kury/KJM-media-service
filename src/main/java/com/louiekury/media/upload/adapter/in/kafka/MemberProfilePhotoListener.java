package com.louiekury.media.upload.adapter.in.kafka;

import com.louiekury.media.upload.application.port.in.command.ApplyMemberProfilePhotoUseCase;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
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
        UUID accountId = requireUuid(event.path("aggregateUuid").asText());
        if (!accountId.equals(requireUuid(record.key()))) {
            throw new IllegalArgumentException("Member profile event key differs from the account ID");
        }
        UUID eventId = requireUuid(event.path("eventId").asText());
        UUID mediaId = withdrawn || media.isNull() ? null : requireUuid(media.asText());
        photos.apply(accountId, mediaId, withdrawn, eventId, record.partition(), record.offset());
    }

    private static UUID requireUuid(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Member profile event UUID is required");
        }
        UUID uuid = UUID.fromString(value);
        if (!uuid.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Invalid member profile event UUID");
        }
        return uuid;
    }
}
