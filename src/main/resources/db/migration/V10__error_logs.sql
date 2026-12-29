CREATE TABLE error_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    occurred_at TIMESTAMP(6) NOT NULL,
    exception_type VARCHAR(500) NOT NULL,
    message VARCHAR(2000),
    stack_trace LONGTEXT,
    cause_chain LONGTEXT,
    http_method VARCHAR(16),
    request_uri VARCHAR(2048),
    request_parameters LONGTEXT,
    user_id BIGINT,
    user_email VARCHAR(255),
    environment VARCHAR(255),
    metadata LONGTEXT,
    PRIMARY KEY (id),
    INDEX idx_error_logs_occurred_at (occurred_at),
    INDEX idx_error_logs_user_id (user_id)
);
