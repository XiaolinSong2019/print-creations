ALTER TABLE quote_requests
    ADD CONSTRAINT quote_requests_status_check
        CHECK (status IN ('NEW', 'IN_PROGRESS', 'READY', 'COMPLETED'));

CREATE TABLE quote_status_history (
    reference_number UUID NOT NULL REFERENCES quote_requests (reference_number),
    old_version BIGINT NOT NULL,
    new_version BIGINT NOT NULL,
    old_status VARCHAR(24) NOT NULL,
    new_status VARCHAR(24) NOT NULL,
    actor TEXT NOT NULL CHECK (btrim(actor) <> ''),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (reference_number, new_version),
    CHECK (old_version >= 0 AND new_version = old_version + 1),
    CHECK (
        (old_status = 'NEW' AND new_status = 'IN_PROGRESS')
        OR (old_status = 'IN_PROGRESS' AND new_status = 'READY')
        OR (old_status = 'READY' AND new_status = 'COMPLETED')
    )
);

CREATE TABLE quote_status_notification_outbox (
    reference_number UUID NOT NULL,
    new_version BIGINT NOT NULL,
    recipient_email VARCHAR(254) NOT NULL CHECK (btrim(recipient_email) <> ''),
    fulfillment_method VARCHAR(12) NOT NULL
        CHECK (fulfillment_method IN ('PICKUP', 'MAILING', 'DELIVERY')),
    customer_status_label VARCHAR(48) NOT NULL CHECK (btrim(customer_status_label) <> ''),
    delivery_status VARCHAR(12) NOT NULL DEFAULT 'PENDING'
        CHECK (delivery_status IN ('PENDING', 'SENT', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (reference_number, new_version),
    FOREIGN KEY (reference_number, new_version)
        REFERENCES quote_status_history (reference_number, new_version)
);
