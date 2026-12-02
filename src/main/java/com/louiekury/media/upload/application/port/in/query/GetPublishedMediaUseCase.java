package com.louiekury.media.upload.application.port.in.query;

import com.louiekury.media.upload.application.port.in.dto.GetPublishedMediaResultDto;

import java.util.UUID;

public interface GetPublishedMediaUseCase {
    GetPublishedMediaResultDto getPublishedMedia(UUID mediaId, UUID viewerId);
}
