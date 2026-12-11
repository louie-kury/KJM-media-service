package com.louiekury.media.upload.adapter.out.board;

import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class BoardPostMediaAccessAdapter implements GetPostMediaAccessPort {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String boardBaseUrl;

    public BoardPostMediaAccessAdapter(
        @Value("${media.board-base-url:http://board-service:8080}") String boardBaseUrl
    ) {
        this.boardBaseUrl = boardBaseUrl == null ? "" : boardBaseUrl.replaceAll("/+$", "");
    }

    @Override
    public PostMediaAccess getPostMediaAccess(UUID postId, UUID mediaId, UUID viewerId) {
        if (boardBaseUrl.isBlank()) {
            return null;
        }
        HttpRequest request = HttpRequest
            .newBuilder(URI.create(boardBaseUrl + "/api/posts/" + postId))
            .timeout(Duration.ofSeconds(2))
            .GET()
            .build();
        try {
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status >= 200 && status < 300) {
                return PostMediaAccess.PUBLIC;
            }
            if (status == 404) {
                return PostMediaAccess.DENIED;
            }
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (IOException unavailable) {
            return null;
        }
    }
}
