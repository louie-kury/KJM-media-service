-- Apply with a client that stops at the first SQL error.
-- The atomic ALTER writes this marker so a retry can resume at view creation.
SET @v8_has_observation = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'upload_job'
      AND COLUMN_NAME = 'last_recheck_reason'
      AND COLUMN_COMMENT = 'V8 upload recovery observation'
);

SET @v8_sql = IF(@v8_has_observation, 'DO 0', 'ALTER TABLE upload_job
    ADD COLUMN last_rechecked_at DATETIME(6) NULL,
    ADD COLUMN last_recheck_reason VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT ''V8 upload recovery observation'',
    ADD INDEX idx_upload_job_long_pending (status, created_at, job_uuid),
    ADD CONSTRAINT chk_upload_job_recheck_pair
        CHECK ((last_rechecked_at IS NULL) = (last_recheck_reason IS NULL)),
    ADD CONSTRAINT chk_upload_job_recheck_reason
        CHECK (CAST(last_recheck_reason AS BINARY) IN (
            ''OBJECT_ABSENT'', ''MISSING_EXPECTED_METADATA'', ''MISSING_OBJECT_METADATA'',
            ''METADATA_MISMATCH'', ''OBSERVATION_FAILED'', ''COMPLETION_CONFLICT'', ''COMPLETION_FAILED''
        ))');
PREPARE v8_statement FROM @v8_sql;
EXECUTE v8_statement;
DEALLOCATE PREPARE v8_statement;

-- A session can advance UTC_TIMESTAMP with SET timestamp. The real UTC clock caps the cutoff.
-- Require a fixed offset so conversion from the session zone is unambiguous.
CREATE OR REPLACE SQL SECURITY DEFINER VIEW long_pending_upload_job AS
SELECT BIN_TO_UUID(job_uuid) AS job_uuid,
       created_at,
       last_rechecked_at,
       CASE
           WHEN storage_rejected = TRUE THEN 'STORAGE_REJECTED'
           ELSE COALESCE(last_recheck_reason, 'NOT_OBSERVED')
       END AS reason
FROM upload_job
CROSS JOIN (
    SELECT LEAST(UTC_TIMESTAMP(6), CONVERT_TZ(SYSDATE(6), VARIABLE_VALUE, '+00:00'))
           - INTERVAL 24 HOUR AS cutoff_at
    FROM performance_schema.session_variables
    WHERE VARIABLE_NAME = 'time_zone'
      AND VARIABLE_VALUE REGEXP '^[+-][0-9]{2}:[0-9]{2}$'
    LIMIT 1
) AS server_clock
WHERE status = 'PREPARED'
  AND created_at <= server_clock.cutoff_at;
