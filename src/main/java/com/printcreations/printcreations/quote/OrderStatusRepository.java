package com.printcreations.printcreations.quote;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class OrderStatusRepository {

    private final JdbcClient jdbc;

    public OrderStatusRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record LockedQuote(UUID referenceNumber, OrderStatus status, long version,
                       String email, String fulfillmentMethod) {
    }

    Optional<LockedQuote> lock(UUID reference) {
        return jdbc.sql("""
                        SELECT reference_number, status, version, email, fulfillment_method
                        FROM quote_requests
                        WHERE reference_number = :reference
                        FOR UPDATE
                        """)
                .param("reference", reference)
                .query((row, number) -> new LockedQuote(
                        row.getObject("reference_number", UUID.class),
                        OrderStatus.valueOf(row.getString("status")), row.getLong("version"),
                        row.getString("email"), row.getString("fulfillment_method")))
                .optional();
    }

    long advance(LockedQuote before, OrderStatus target) {
        return jdbc.sql("""
                        UPDATE quote_requests
                        SET status = :target, version = version + 1
                        WHERE reference_number = :reference AND version = :expectedVersion
                        RETURNING version
                        """)
                .param("reference", before.referenceNumber())
                .param("target", target.name())
                .param("expectedVersion", before.version())
                .query(Long.class)
                .single();
    }

    void addHistory(LockedQuote before, OrderStatus target, long newVersion, String actor) {
        int count = jdbc.sql("""
                        INSERT INTO quote_status_history
                            (reference_number, old_version, new_version, old_status, new_status, actor)
                        VALUES (:reference, :oldVersion, :newVersion, :oldStatus, :newStatus, :actor)
                        """)
                .param("reference", before.referenceNumber())
                .param("oldVersion", before.version())
                .param("newVersion", newVersion)
                .param("oldStatus", before.status().name())
                .param("newStatus", target.name())
                .param("actor", actor)
                .update();
        if (count != 1) {
            throw new IllegalStateException("Expected one status history row.");
        }
    }

    void enqueueNotification(LockedQuote before, long newVersion, String label) {
        int count = jdbc.sql("""
                        INSERT INTO quote_status_notification_outbox
                            (reference_number, new_version, recipient_email, fulfillment_method, customer_status_label)
                        VALUES (:reference, :newVersion, :email, :fulfillment, :label)
                        """)
                .param("reference", before.referenceNumber())
                .param("newVersion", newVersion)
                .param("email", before.email())
                .param("fulfillment", before.fulfillmentMethod())
                .param("label", label)
                .update();
        if (count != 1) {
            throw new IllegalStateException("Expected one pending status notification.");
        }
    }
}
