package com.printcreations.printcreations.quote;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "PRINT_CREATIONS_ADMIN_PASSWORD=" + AdminOrderStatusTests.TEST_PASSWORD)
@ActiveProfiles("local-admin")
@AutoConfigureMockMvc
class AdminOrderStatusTests {

    static final String TEST_PASSWORD = "pc011-integration-test-only";
    private static final String QUOTE = "/api/admin/quotes/{referenceNumber}";
    private static final String EMAIL = "pc011-status@example.com";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcClient jdbc;
    @Autowired private OrderStatusService service;

    @Test
    void confirmsTheLifecycleAndQueuesEachCustomerUpdateOnce() throws Exception {
        UUID ref = seed("MAILING", EMAIL);
        update(ref, "IN_PROGRESS", 0).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.referenceNumber").value(ref.toString()))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.version").value(1));
        update(ref, "IN_PROGRESS", 0).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        update(ref, "READY", 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.customerFacingStatus").value("Ready for Mailing"));
        update(ref, "COMPLETED", 2).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
        lookup(ref).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.marketingOptIn").value(false));

        var entries = history(ref);
        assertThat(entries).extracting(History::oldStatus).containsExactly("NEW", "IN_PROGRESS", "READY");
        assertThat(entries).extracting(History::newStatus).containsExactly("IN_PROGRESS", "READY", "COMPLETED");
        assertThat(entries).extracting(History::version).containsExactly(1L, 2L, 3L);
        assertThat(entries).allSatisfy(entry -> {
            assertThat(entry.oldVersion()).isEqualTo(entry.version() - 1);
            assertThat(entry.actor()).isEqualTo("admin");
            assertThat(entry.changedAt()).isNotNull();
        });
        var pending = notices(ref);
        assertThat(pending).extracting(Notice::version).containsExactly(1L, 2L, 3L);
        assertThat(pending).extracting(Notice::label).containsExactly("In Progress", "Ready for Mailing", "Completed");
        assertThat(pending).allSatisfy(row -> {
            assertThat(row.email()).isEqualTo(EMAIL);
            assertThat(row.fulfillment()).isEqualTo("MAILING");
            assertThat(row.delivery()).isEqualTo("PENDING");
        });
    }

    @Test
    void requiresAdminCredentialsAndCsrf() throws Exception {
        UUID ref = seed("PICKUP", EMAIL);
        String body = change("IN_PROGRESS", 0);
        mvc.perform(request(ref, body).with(csrf().asHeader())).andExpect(status().isUnauthorized());
        mvc.perform(request(ref, body).with(csrf().asHeader()).with(user("staff").roles("STAFF")))
                .andExpect(status().isForbidden());
        mvc.perform(request(ref, body).with(httpBasic("admin", TEST_PASSWORD))).andExpect(status().isForbidden());
        assertUntouched(ref);
    }

    @Test
    void rejectsInvalidInputAndRecognizesMissingQuotes() throws Exception {
        UUID ref = seed("PICKUP", EMAIL);
        for (String body : List.of(
                change("UNKNOWN", 0), change("ready", 0), change("IN_PROGRESS", -1),
                "{\"targetStatus\":2,\"expectedVersion\":0}",
                "{\"targetStatus\":null,\"expectedVersion\":0}",
                "{\"targetStatus\":\"IN_PROGRESS\"}",
                "{\"expectedVersion\":0}",
                "{\"targetStatus\":\"IN_PROGRESS\",\"expectedVersion\":0,\"actor\":\"someone-else\"}"
        )) {
            admin(request(ref, body)).andExpect(status().isBadRequest());
        }
        update(UUID.randomUUID(), "IN_PROGRESS", 0).andExpect(status().isNotFound());
        assertUntouched(ref);
    }

    @Test
    void skipsNoOpsAndRejectsSkippedBackwardOrFutureVersionWrites() throws Exception {
        UUID ref = seed("PICKUP", EMAIL);
        update(ref, "NEW", 0).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));
        update(ref, "NEW", 1).andExpect(status().isConflict());
        update(ref, "READY", 0).andExpect(status().isConflict());
        assertUntouched(ref);

        update(ref, "IN_PROGRESS", 0).andExpect(status().isOk());
        update(ref, "NEW", 1).andExpect(status().isConflict());
        update(ref, "READY", 0).andExpect(status().isConflict());
        lookup(ref).andExpect(jsonPath("$.status").value("IN_PROGRESS")).andExpect(jsonPath("$.version").value(1));
        assertThat(history(ref)).hasSize(1);
        assertThat(notices(ref)).hasSize(1);
    }

    @Test
    void sharesTheVersionWithRushApprovalAndPreservesTheFeeAndConsent() throws Exception {
        UUID ref = seed("DELIVERY", EMAIL);
        admin(patch(QUOTE + "/rush-approval", ref).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rushApproved\":true,\"rushFeeAmount\":25.50,\"expectedVersion\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        update(ref, "IN_PROGRESS", 0).andExpect(status().isConflict());
        assertThat(history(ref)).isEmpty();
        assertThat(notices(ref)).isEmpty();
        update(ref, "IN_PROGRESS", 1).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        lookup(ref).andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.rushRequested").value(true))
                .andExpect(jsonPath("$.rushApproved").value(true))
                .andExpect(jsonPath("$.rushFeeAmount").value(25.5))
                .andExpect(jsonPath("$.rushNotes").value("Test rush note."))
                .andExpect(jsonPath("$.marketingOptIn").value(false));
        assertThat(history(ref)).extracting(History::oldVersion).containsExactly(1L);
        assertThat(notices(ref)).extracting(Notice::version).containsExactly(2L);
    }

    @Test
    void concurrentRetriesCreateOneHistoryRowAndOnePendingNotification() throws Exception {
        UUID ref = seed("PICKUP", EMAIL);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<Integer> confirm = () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out waiting to start.");
            return update(ref, "IN_PROGRESS", 0).andReturn().getResponse().getStatus();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(confirm);
            var second = pool.submit(confirm);
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(200);
        }
        lookup(ref).andExpect(jsonPath("$.version").value(1));
        assertThat(history(ref)).hasSize(1);
        assertThat(notices(ref)).hasSize(1);
    }

    @Test
    void rollsBackStatusAndHistoryIfTheNotificationInsertFails() throws Exception {
        // This constraint exists only inside this test's disposable PostgreSQL container.
        UUID ref = seed("PICKUP", "pc011-blocked@example.com");
        jdbc.sql("""
                ALTER TABLE quote_status_notification_outbox
                ADD CONSTRAINT pc011_test_reject_notification
                CHECK (recipient_email <> 'pc011-blocked@example.com') NOT VALID
                """).update();
        try {
            var failure = assertThrows(DataIntegrityViolationException.class,
                    () -> service.confirm(ref, OrderStatus.IN_PROGRESS, 0, "admin"));
            assertThat(failure.getMostSpecificCause().getMessage()).contains("pc011_test_reject_notification");
        } finally {
            jdbc.sql("ALTER TABLE quote_status_notification_outbox DROP CONSTRAINT pc011_test_reject_notification")
                    .update();
        }
        assertUntouched(ref);
    }

    private UUID seed(String fulfillment, String email) {
        return jdbc.sql("""
                        INSERT INTO quote_requests
                            (first_name, last_name, phone, email, product_id, quantity, fulfillment_method,
                             rush_requested, rush_notes, marketing_opt_in)
                        VALUES ('Casey', 'Example', '415-555-0100', :email, 12, 250, :method,
                                TRUE, 'Test rush note.', FALSE)
                        RETURNING reference_number
                        """)
                .param("method", fulfillment).param("email", email)
                .query((row, n) -> row.getObject("reference_number", UUID.class)).single();
    }

    private ResultActions lookup(UUID ref) throws Exception {
        return mvc.perform(get(QUOTE, ref).with(httpBasic("admin", TEST_PASSWORD))).andExpect(status().isOk());
    }

    private void assertUntouched(UUID ref) throws Exception {
        lookup(ref).andExpect(jsonPath("$.status").value("NEW")).andExpect(jsonPath("$.version").value(0));
        assertThat(history(ref)).isEmpty();
        assertThat(notices(ref)).isEmpty();
    }

    private static String change(String target, long version) {
        return "{\"targetStatus\":\"%s\",\"expectedVersion\":%d}".formatted(target, version);
    }

    private static MockHttpServletRequestBuilder request(UUID ref, String body) {
        return patch(QUOTE + "/status", ref).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(csrf().asHeader()).with(httpBasic("admin", TEST_PASSWORD)));
    }

    private ResultActions update(UUID ref, String target, long version) throws Exception {
        return admin(request(ref, change(target, version)));
    }

    private List<History> history(UUID ref) {
        return jdbc.sql("""
                        SELECT old_version, new_version, old_status, new_status, actor, changed_at
                        FROM quote_status_history WHERE reference_number = :ref ORDER BY new_version
                        """)
                .param("ref", ref).query((r, n) -> new History(
                        r.getLong("old_version"), r.getLong("new_version"), r.getString("old_status"),
                        r.getString("new_status"), r.getString("actor"), r.getObject("changed_at", OffsetDateTime.class)))
                .list();
    }

    private List<Notice> notices(UUID ref) {
        return jdbc.sql("""
                        SELECT new_version, recipient_email, fulfillment_method, customer_status_label, delivery_status
                        FROM quote_status_notification_outbox WHERE reference_number = :ref ORDER BY new_version
                        """)
                .param("ref", ref).query((r, n) -> new Notice(
                        r.getLong("new_version"), r.getString("recipient_email"), r.getString("fulfillment_method"),
                        r.getString("customer_status_label"), r.getString("delivery_status"))).list();
    }

    private record History(long oldVersion, long version, String oldStatus, String newStatus,
                           String actor, OffsetDateTime changedAt) {
    }

    private record Notice(long version, String email, String fulfillment, String label, String delivery) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class DatabaseConfig {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:18.6").withDatabaseName("print_creations_status_test");
        }
    }
}
