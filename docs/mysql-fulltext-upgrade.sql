-- Optional MySQL 8.x FULLTEXT upgrade (run manually once keyword search grows past ~100k rows).
-- Intentionally kept OUTSIDE src/main/resources/db/migration so H2 MODE=MySQL automated tests
-- remain portable. Before deploying in production, move this into a MySQL-specific Flyway path
-- (e.g., classpath:db/migration-mysql) and switch keyword search to MATCH(...) AGAINST(...).

ALTER TABLE candidates
    ADD FULLTEXT INDEX ft_candidates_search (
        first_name,
        last_name,
        current_title,
        current_company,
        location
    );

-- Example query using the FULLTEXT index (natural/boolean prefix search):
-- SELECT id, first_name, last_name, current_title
-- FROM candidates
-- WHERE is_archived = FALSE
--   AND MATCH(first_name, last_name, current_title, current_company, location)
--       AGAINST('+java* +senior*' IN BOOLEAN MODE)
-- ORDER BY updated_at DESC, id DESC
-- LIMIT 20;
