package com.louiekury.media.upload.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "media_photo_cleanup")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PhotoCleanupJpaEntity {
    @Id
    @Column(name = "media_id")
    private Long mediaId;

    @Column(nullable = false, length = 24)
    private String source;

    @Column(name = "released_attachment_uuid", length = 36)
    private String releasedAttachmentUuid;

    @Column(name = "blocked_profile_offset")
    private Long blockedProfileOffset;

    @Column(name = "released_at", nullable = false)
    private LocalDateTime releasedAt;

    @Column(name = "claim_until")
    private LocalDateTime claimUntil;

    @Column(name = "claim_token", length = 36)
    private String claimToken;
}
