-- V10__add_candidate_photo_thumbnails.sql
-- Adds optimistic version tracking on candidate_photos (for idempotent, stale-event-safe
-- async Kafka thumbnailing) and a vertically segregated candidate_photo_thumbnails table.
-- Deleting a row from candidate_photos cascades cleanly to candidate_photo_thumbnails.
-- Compatible with both MySQL 8.x and H2 MODE=MySQL.

ALTER TABLE candidate_photos
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE TABLE candidate_photo_thumbnails (
    candidate_id   BIGINT       NOT NULL,
    content_type   VARCHAR(50)  NOT NULL,
    file_size      BIGINT       NOT NULL,
    source_version BIGINT       NOT NULL,
    thumbnail_data MEDIUMBLOB   NOT NULL,
    updated_at     TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_candidate_photo_thumbnails PRIMARY KEY (candidate_id),
    CONSTRAINT fk_candidate_photo_thumbnails_photo FOREIGN KEY (candidate_id)
        REFERENCES candidate_photos (candidate_id) ON DELETE CASCADE,
    CONSTRAINT chk_candidate_photo_thumbnails_content_type CHECK (
        content_type IN ('image/jpeg', 'image/png', 'image/webp')
    ),
    CONSTRAINT chk_candidate_photo_thumbnails_file_size CHECK (file_size > 0)
);
