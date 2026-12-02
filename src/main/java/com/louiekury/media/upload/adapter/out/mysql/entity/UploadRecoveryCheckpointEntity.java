package com.louiekury.media.upload.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;

@Getter
@Entity
@Table(name = "upload_recovery_checkpoint")
public class UploadRecoveryCheckpointEntity {
    @Id
    private int id;
    @Column(nullable = false)
    private long version;
    @Column(name = "cutoff_at", columnDefinition = "DATETIME(6)")
    private LocalDateTime cutoffAt;
    @Column(name = "cursor_updated_at", columnDefinition = "DATETIME(6)")
    private LocalDateTime cursorUpdatedAt;
    @Column(name = "cursor_job_uuid", columnDefinition = "BINARY(16)")
    private byte[] cursorJobId;

    protected UploadRecoveryCheckpointEntity() {
    }
}
