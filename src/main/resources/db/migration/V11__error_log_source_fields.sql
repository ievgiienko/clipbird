ALTER TABLE error_logs
    ADD COLUMN source_class VARCHAR(500),
    ADD COLUMN source_method VARCHAR(255),
    ADD COLUMN source_file VARCHAR(255);