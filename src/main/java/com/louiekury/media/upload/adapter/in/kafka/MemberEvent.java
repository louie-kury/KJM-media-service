package com.louiekury.media.upload.adapter.in.kafka;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

final class MemberEvent {
    private MemberEvent() {
    }

    static UUID requireAccount(JsonNode event, String key) {
        UUID accountId = requireUuid(event.path("aggregateUuid").asText());
        if (!accountId.equals(requireUuid(key))) {
            throw new IllegalArgumentException("Member profile event key differs from the account ID");
        }
        return accountId;
    }

    static UUID requireUuid(String value) {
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
