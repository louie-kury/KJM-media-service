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
@Table(name = "media")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PublishedMediaJpaEntity {
    @Id
    private Long id;
    @Column(name = "uuid", nullable = false, length = 36)
    private String uuid;
    @Column(name = "upload_job_uuid", nullable = false, columnDefinition = "BINARY(16)")
    private byte[] uploadJobId;
    @Column(name = "media_usage", nullable = false, length = 32)
    private String usage;
    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;
    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;
    @Column(name = "file_size", nullable = false)
    private long fileSizeBytes;
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
