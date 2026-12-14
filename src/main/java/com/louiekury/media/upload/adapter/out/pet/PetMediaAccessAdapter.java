package com.louiekury.media.upload.adapter.out.pet;

import com.louiekury.media.upload.application.port.out.GetPetMediaAccessPort;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.MACSigner;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PetMediaAccessAdapter implements GetPetMediaAccessPort {
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final long TOKEN_LIFETIME_SECONDS = 60;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final String petBaseUrl;
    private final Clock clock;
    private final MACSigner signer;
    private final JWSHeader tokenHeader;

    public PetMediaAccessAdapter(
        @Value("${media.pet-base-url:http://pet-service:8080}") String petBaseUrl,
        @Value("${media.security.pet-profile-token-secret:}") String secret,
        Clock clock
    ) {
        this.petBaseUrl = petBaseUrl.replaceAll("/+$", "");
        this.clock = clock;
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (key.length == 0) {
            signer = null;
            tokenHeader = null;
            return;
        }
        try {
            signer = new MACSigner(key);
        } catch (JOSEException invalid) {
            throw new IllegalArgumentException("PET_MEDIA_JWT_SECRET must be at least 32 UTF-8 bytes", invalid);
        }
        JWSAlgorithm algorithm = JWSAlgorithm.HS256;
        if (key.length >= 64) {
            algorithm = JWSAlgorithm.HS512;
        } else if (key.length >= 48) {
            algorithm = JWSAlgorithm.HS384;
        }
        tokenHeader = new JWSHeader(algorithm);
    }

    @Override
    public PetMediaAccess getPetMediaAccess(UUID petId, UUID mediaId, UUID viewerId) {
        if (signer == null || petBaseUrl.isBlank()) {
            return PetMediaAccess.UNAVAILABLE;
        }
        try {
            HttpRequest request = HttpRequest
                .newBuilder(URI.create(petBaseUrl + "/api/internal/pets/" + petId + "/photos/" + mediaId + "/access"))
                .timeout(TIMEOUT)
                .header("X-Internal-Token", issueToken())
                .header("X-Account-Id", viewerId.toString())
                .GET()
                .build();
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            return switch (status) {
                case 204 -> PetMediaAccess.ALLOWED;
                case 404 -> PetMediaAccess.DENIED;
                default -> PetMediaAccess.UNAVAILABLE;
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return PetMediaAccess.UNAVAILABLE;
        } catch (IOException | JOSEException | IllegalArgumentException unavailable) {
            return PetMediaAccess.UNAVAILABLE;
        }
    }

    private String issueToken() throws JOSEException {
        long issuedAt = clock.instant().getEpochSecond();
        var claims = new Payload(
            Map
                .of(
                    "iss",
                    "media-service",
                    "sub",
                    "media-service",
                    "aud",
                    List.of("pet-service"),
                    "scope",
                    "pet-profile-photos:read",
                    "iat",
                    issuedAt,
                    "exp",
                    issuedAt + TOKEN_LIFETIME_SECONDS,
                    "jti",
                    UUID.randomUUID().toString()
                )
        );
        var token = new JWSObject(tokenHeader, claims);
        token.sign(signer);
        return token.serialize();
    }
}
