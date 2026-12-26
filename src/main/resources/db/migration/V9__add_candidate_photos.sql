-- V9__add_candidate_photos.sql
-- Stores optional candidate profile photos directly in MySQL (vertically segregated from candidates
-- so list/search queries never load binary BLOB payloads).
-- Compatible with both MySQL 8.x and H2 MODE=MySQL.

ALTER TABLE candidates
    ADD COLUMN has_photo BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE candidate_photos (
    candidate_id BIGINT       NOT NULL,
    content_type VARCHAR(50)  NOT NULL,
    file_size    BIGINT       NOT NULL,
    photo_data   MEDIUMBLOB   NOT NULL,
    updated_at   TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_candidate_photos PRIMARY KEY (candidate_id),
    CONSTRAINT fk_candidate_photos_candidate FOREIGN KEY (candidate_id)
        REFERENCES candidates (id) ON DELETE CASCADE,
    CONSTRAINT chk_candidate_photos_content_type CHECK (
        content_type IN ('image/jpeg', 'image/png', 'image/webp')
    ),
    CONSTRAINT chk_candidate_photos_file_size CHECK (file_size > 0)
);
