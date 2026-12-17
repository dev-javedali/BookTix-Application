package com.booktix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Savepoint;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DatabaseFoundationIntegrationTests {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Autowired
    private Environment environment;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void postgresConnectionAndFlywayMigrationAreAvailable() {
        assertEquals(1, jdbcTemplate.queryForObject("SELECT 1", Integer.class));
        assertTrue(jdbcTemplate.queryForObject("SELECT version()", String.class)
            .startsWith("PostgreSQL 17."));

        assertEquals(1, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM flyway_schema_history
            WHERE version = '1'
              AND success
            """, Integer.class));
        flyway.validate();
    }

    @Test
    void schemaAndJpaValidationConfigurationAreCorrect() {
        assertEquals(40, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM information_schema.tables
            WHERE table_schema = 'public'
              AND table_type = 'BASE TABLE'
              AND table_name <> 'flyway_schema_history'
            """, Integer.class));
        assertEquals("validate", environment.getProperty("spring.jpa.hibernate.ddl-auto"));
        assertFalse(Boolean.parseBoolean(environment.getProperty("spring.jpa.open-in-view")));
        assertNotNull(entityManagerFactory);
    }

    @Test
    void databaseHasExpectedConstraintIdentityAndTriggerCounts() {
        assertEquals(68, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM pg_constraint
            WHERE connamespace = 'public'::regnamespace
              AND contype = 'f'
              AND conrelid <> 'public.flyway_schema_history'::regclass
            """, Integer.class));
        assertEquals(166, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM pg_constraint
            WHERE connamespace = 'public'::regnamespace
              AND conrelid <> 'public.flyway_schema_history'::regclass
            """, Integer.class));
        assertEquals(35, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND is_identity = 'YES'
            """, Integer.class));
        assertEquals(35, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM pg_class
            WHERE relnamespace = 'public'::regnamespace
              AND relkind = 'S'
            """, Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM pg_trigger
            WHERE tgrelid IN (
                SELECT oid FROM pg_class WHERE relnamespace = 'public'::regnamespace
            )
              AND NOT tgisinternal
            """, Integer.class));
    }

    @Test
    void requiredPostgresExtensionAndScreeningExclusionAreInstalled() {
        assertEquals(1, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM pg_extension
            WHERE extname = 'btree_gist'
            """, Integer.class));

        String definition = jdbcTemplate.queryForObject("""
            SELECT pg_get_constraintdef(oid)
            FROM pg_constraint
            WHERE conname = 'ex_screening_no_overlap'
              AND conrelid = 'public.screening'::regclass
            """, String.class);
        assertTrue(definition.contains("EXCLUDE USING gist"));
        assertTrue(definition.contains("screen_id WITH ="));
        assertTrue(definition.contains("tstzrange(starts_at, ends_at, '[)'"));
    }

    @Test
    void criticalPartialUniqueIndexDefinitionsAreInstalled() {
        Map<String, String> indexes = jdbcTemplate.query("""
            SELECT indexname, indexdef
            FROM pg_indexes
            WHERE schemaname = 'public'
              AND indexname IN (
                'uq_active_hold_seat',
                'uq_active_booking_seat',
                'uq_successful_ticket_admission',
                'uq_successful_transfer_root'
              )
            """, rs -> {
            Map<String, String> definitions = new java.util.HashMap<>();
            while (rs.next()) {
                definitions.put(rs.getString("indexname"), rs.getString("indexdef"));
            }
            return definitions;
        });

        assertEquals(4, indexes.size());
        assertTrue(indexes.get("uq_active_hold_seat").contains("WHERE"));
        assertTrue(indexes.get("uq_active_hold_seat").contains("'ACTIVE'"));
        assertTrue(indexes.get("uq_active_booking_seat").contains("'ACTIVE'"));
        assertTrue(indexes.get("uq_successful_ticket_admission").contains("'ACCEPTED'"));
        assertTrue(indexes.get("uq_successful_transfer_root").contains("'COMPLETED'"));
    }

    @Test
    void invalidForeignKeysAndCompositeScreenSeatReferencesAreRejected() {
        Fixture fixture = createFixture();

        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO cinema_branch(city_id, name, address)
            VALUES (-1, 'Invalid branch', 'Address')
            """));

        Long otherScreenId = insertScreen(fixture.branchId(), "Other screen");
        Long otherSeatId = insertSeat(otherScreenId, "B99");
        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO screening_seat(screening_id, screen_id, seat_id)
            VALUES (?, ?, ?)
            """, fixture.screeningId(), fixture.screenId(), otherSeatId));
    }

    @Test
    void uniqueEmailKeyAndCheckConstraintsAreEnforced() {
        insertAccount("first-" + UUID.randomUUID() + "@booktix.test", "same-key-" + UUID.randomUUID());
        String sharedKey = "shared-" + UUID.randomUUID();
        insertAccount("one-" + UUID.randomUUID() + "@booktix.test", sharedKey);

        assertRejectedByConstraint(() -> insertAccount(
            "two-" + UUID.randomUUID() + "@booktix.test", sharedKey));
        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO movie(title, duration_min)
            VALUES ('Invalid duration', 0)
            """));
        Fixture fixture = createFixture();
        assertRejectedByConstraint(() -> insertScreening(
            fixture.movieId(), fixture.screenId(),
            fixture.endsAt(), fixture.startsAt()));
    }

    @Test
    void commandIdempotencyKeyIsUniquePerActorAndOperation() {
        Fixture fixture = createFixture();
        String key = "request-" + UUID.randomUUID();

        jdbcTemplate.update("""
            INSERT INTO command(actor_id, operation, idempotency_key, payload_hash)
            VALUES (?, 'BOOKING', ?, decode('aabbcc01', 'hex'))
            """, fixture.customerId(), key);
        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO command(actor_id, operation, idempotency_key, payload_hash)
            VALUES (?, 'BOOKING', ?, decode('aabbcc02', 'hex'))
            """, fixture.customerId(), key));
    }

    @Test
    void overlappingScreeningsFailButAdjacentAndOtherScreenSchedulesSucceed() {
        Fixture fixture = createFixture();
        assertRejectedByConstraint(() -> insertScreening(
            fixture.movieId(), fixture.screenId(),
            fixture.startsAt().plusMinutes(30), fixture.endsAt().plusMinutes(30)));

        Long adjacentId = insertScreening(fixture.movieId(), fixture.screenId(),
            fixture.endsAt(), fixture.endsAt().plusHours(2));
        assertTrue(adjacentId > 0);

        Long otherScreen = insertScreen(fixture.branchId(), "Concurrent screen");
        Long overlappingId = insertScreening(fixture.movieId(), otherScreen,
            fixture.startsAt(), fixture.endsAt());
        assertTrue(overlappingId > 0);
    }

    @Test
    void physicalSeatCanBeOfferedByAnotherScreening() {
        Fixture fixture = createFixture();
        Long laterScreening = insertScreening(fixture.movieId(), fixture.screenId(),
            fixture.endsAt(), fixture.endsAt().plusHours(2));

        jdbcTemplate.update("""
            INSERT INTO screening_seat(screening_id, screen_id, seat_id)
            VALUES (?, ?, ?)
            """, laterScreening, fixture.screenId(), fixture.seatId());
        assertEquals(2, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM screening_seat
            WHERE seat_id = ?
            """, Integer.class, fixture.seatId()));
    }

    @Test
    void duplicateActiveHoldsAndBookingSeatAllocationsAreRejected() {
        Fixture fixture = createFixture();
        Long firstHold = createHold(fixture);
        Long secondHold = createHold(fixture);
        insertHoldLine(firstHold, fixture);
        assertRejectedByConstraint(() -> insertHoldLine(secondHold, fixture));

        Long firstBooking = createBooking(fixture);
        Long secondBooking = createBooking(fixture);
        insertBookingSeat(firstBooking, fixture);
        assertRejectedByConstraint(() -> insertBookingSeat(secondBooking, fixture));
    }

    @Test
    void releasedExpiredHoldDoesNotPermanentlyBlockItsSeat() {
        Fixture fixture = createFixture();
        Long expiredHold = createHold(fixture);
        insertHoldLine(expiredHold, fixture);

        jdbcTemplate.update("UPDATE seat_hold SET status = 'EXPIRED' WHERE hold_id = ?", expiredHold);
        jdbcTemplate.update("UPDATE hold_line SET status = 'RELEASED' WHERE hold_id = ?", expiredHold);

        Long replacementHold = createHold(fixture);
        insertHoldLine(replacementHold, fixture);
        assertEquals(1, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM hold_line
            WHERE screening_id = ?
              AND seat_id = ?
              AND status = 'ACTIVE'
            """, Integer.class, fixture.screeningId(), fixture.seatId()));
    }

    @Test
    void ticketQrDigestIsUniqueAndSuccessfulAdmissionIsRecordedOnce() {
        Fixture fixture = createFixture();
        Long firstSeat = fixture.seatId();
        Long secondSeat = insertSeat(fixture.screenId(), "A2");
        jdbcTemplate.update("""
            INSERT INTO screening_seat(screening_id, screen_id, seat_id)
            VALUES (?, ?, ?)
            """, fixture.screeningId(), fixture.screenId(), secondSeat);

        Long firstBooking = createBooking(fixture);
        Long firstBookingSeat = insertBookingSeat(firstBooking, fixture);
        Long firstTicket = insertTicket(firstBooking, firstBookingSeat, fixture.customerId(), "aabbcc01");
        insertAdmission(firstTicket, firstBookingSeat, firstBooking, fixture, UUID.randomUUID());

        Long secondBooking = createBooking(fixture);
        Long secondBookingSeat = insertBookingSeat(secondBooking, fixture, secondSeat);
        assertRejectedByConstraint(() -> insertTicket(
            secondBooking, secondBookingSeat, fixture.customerId(), "aabbcc01"));

        assertEquals(1, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM admission_scan
            WHERE ticket_id = ?
              AND result = 'ACCEPTED'
            """, Integer.class, firstTicket));
        assertEquals(1, jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM screening_seat WHERE seat_id = ?", Integer.class, firstSeat));
        assertRejectedByConstraint(() -> insertAdmission(
            firstTicket, firstBookingSeat, firstBooking, fixture, UUID.randomUUID()));
    }

    @Test
    void paymentAndRefundAmountAndOperationIdConstraintsAreEnforced() {
        Fixture fixture = createFixture();
        Long bookingId = createBooking(fixture);
        UUID paymentOperation = UUID.randomUUID();
        Long paymentId = jdbcTemplate.queryForObject("""
            INSERT INTO payment(booking_id, amount, status, operation_id)
            VALUES (?, 500.00, 'SUCCESS', ?)
            RETURNING payment_id
            """, Long.class, bookingId, paymentOperation);

        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO payment(booking_id, amount, status, operation_id)
            VALUES (?, 0, 'SUCCESS', ?)
            """, bookingId, UUID.randomUUID()));
        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO payment(booking_id, amount, status, operation_id)
            VALUES (?, 10.00, 'SUCCESS', ?)
            """, bookingId, paymentOperation));

        UUID refundOperation = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO refund(payment_id, amount, status, operation_id)
            VALUES (?, 100.00, 'SUCCESS', ?)
            """, paymentId, refundOperation);
        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO refund(payment_id, amount, status, operation_id)
            VALUES (?, 0, 'SUCCESS', ?)
            """, paymentId, UUID.randomUUID()));
        assertRejectedByConstraint(() -> jdbcTemplate.update("""
            INSERT INTO refund(payment_id, amount, status, operation_id)
            VALUES (?, 1.00, 'SUCCESS', ?)
            """, paymentId, refundOperation));
    }

    @Test
    void failedTransactionRollsBackItsChanges() {
        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        String marker = "rollback-" + UUID.randomUUID();

        assertThrows(IllegalStateException.class, () -> requiresNew.execute(status -> {
            jdbcTemplate.update("""
                INSERT INTO audit_event(action, outcome)
                VALUES (?, 'SUCCESS')
                """, marker);
            throw new IllegalStateException("rollback test");
        }));

        assertEquals(0, jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM audit_event WHERE action = ?
            """, Integer.class, marker));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentCustomersCannotCreateTwoActiveHoldsForOneSeat() throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Fixture fixture = transaction.execute(status -> createFixture());
        assertNotNull(fixture);
        Long firstHold = transaction.execute(status -> createHold(fixture));
        Long secondHold = transaction.execute(status -> createHold(fixture));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<Boolean> firstClaim = concurrentHoldClaim(
                transaction, ready, start, firstHold, fixture);
            Callable<Boolean> secondClaim = concurrentHoldClaim(
                transaction, ready, start, secondHold, fixture);
            Future<Boolean> first = executor.submit(firstClaim);
            Future<Boolean> second = executor.submit(secondClaim);

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            int successfulClaims = (first.get(20, TimeUnit.SECONDS) ? 1 : 0)
                + (second.get(20, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, successfulClaims);
            assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM hold_line
                WHERE screening_id = ?
                  AND seat_id = ?
                  AND status = 'ACTIVE'
                """, Integer.class, fixture.screeningId(), fixture.seatId()));
        } finally {
            start.countDown();
            executor.shutdownNow();
            transaction.executeWithoutResult(status -> deleteFixture(fixture));
        }
    }

    private Callable<Boolean> concurrentHoldClaim(
        TransactionTemplate transaction,
        CountDownLatch ready,
        CountDownLatch start,
        Long holdId,
        Fixture fixture
    ) {
        return () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to start concurrent claim.");
            }
            try {
                transaction.executeWithoutResult(status -> insertHoldLine(holdId, fixture));
                return true;
            } catch (DataIntegrityViolationException expectedConflict) {
                return false;
            }
        };
    }

    private void assertRejectedByConstraint(Runnable action) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        Savepoint savepoint = null;
        try {
            savepoint = connection.setSavepoint();
            assertThrows(DataIntegrityViolationException.class, action::run);
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not isolate a constraint assertion.", exception);
        } finally {
            if (savepoint != null) {
                try {
                    connection.rollback(savepoint);
                    connection.releaseSavepoint(savepoint);
                } catch (SQLException exception) {
                    throw new IllegalStateException("Could not roll back a constraint assertion.", exception);
                }
            }
        }
    }

    private Fixture createFixture() {
        Long customerId = jdbcTemplate.queryForObject("""
            INSERT INTO account(email, email_key, password_hash, role)
            VALUES (?, ?, 'test-hash', 'CUSTOMER')
            RETURNING account_id
            """, Long.class, "test-" + UUID.randomUUID() + "@booktix.test",
            "test-" + UUID.randomUUID());
        jdbcTemplate.update("""
            INSERT INTO customer(account_id, full_name)
            VALUES (?, 'Integration Test Customer')
            """, customerId);

        Long cityId = jdbcTemplate.queryForObject("""
            INSERT INTO city(name) VALUES (?) RETURNING city_id
            """, Long.class, "Test City " + UUID.randomUUID());
        Long branchId = jdbcTemplate.queryForObject("""
            INSERT INTO cinema_branch(city_id, name, address)
            VALUES (?, ?, 'Test Address')
            RETURNING branch_id
            """, Long.class, cityId, "Test Branch " + UUID.randomUUID());
        Long screenId = insertScreen(branchId, "Test Screen " + UUID.randomUUID());
        Long seatId = insertSeat(screenId, "A1");
        Long movieId = jdbcTemplate.queryForObject("""
            INSERT INTO movie(title, duration_min)
            VALUES (?, 120)
            RETURNING movie_id
            """, Long.class, "Test Movie " + UUID.randomUUID());

        OffsetDateTime startsAt = OffsetDateTime.now(ZoneOffset.UTC)
            .plusDays(2).withNano(0);
        OffsetDateTime endsAt = startsAt.plusHours(2);
        Long screeningId = insertScreening(movieId, screenId, startsAt, endsAt);
        jdbcTemplate.update("""
            INSERT INTO screening_seat(screening_id, screen_id, seat_id)
            VALUES (?, ?, ?)
            """, screeningId, screenId, seatId);

        return new Fixture(customerId, cityId, branchId, screenId, seatId,
            movieId, screeningId, startsAt, endsAt);
    }

    private Long insertAccount(String email, String emailKey) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO account(email, email_key, password_hash, role)
            VALUES (?, ?, 'test-hash', 'CUSTOMER')
            RETURNING account_id
            """, Long.class, email, emailKey);
    }

    private Long insertScreen(Long branchId, String name) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO screen(branch_id, name)
            VALUES (?, ?)
            RETURNING screen_id
            """, Long.class, branchId, name);
    }

    private Long insertSeat(Long screenId, String label) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO seat(screen_id, label, seat_type)
            VALUES (?, ?, 'STANDARD')
            RETURNING seat_id
            """, Long.class, screenId, label);
    }

    private Long insertScreening(
        Long movieId, Long screenId, OffsetDateTime startsAt, OffsetDateTime endsAt
    ) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO screening(movie_id, screen_id, starts_at, ends_at, price)
            VALUES (?, ?, ?, ?, 500.00)
            RETURNING screening_id
            """, Long.class, movieId, screenId,
            Timestamp.from(startsAt.toInstant()), Timestamp.from(endsAt.toInstant()));
    }

    private Long createHold(Fixture fixture) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO seat_hold(owner_id, screening_id, expires_at)
            VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL '10 minutes')
            RETURNING hold_id
            """, Long.class, fixture.customerId(), fixture.screeningId());
    }

    private void insertHoldLine(Long holdId, Fixture fixture) {
        jdbcTemplate.update("""
            INSERT INTO hold_line(hold_id, screening_id, screen_id, seat_id, price)
            VALUES (?, ?, ?, ?, 500.00)
            """, holdId, fixture.screeningId(), fixture.screenId(), fixture.seatId());
    }

    private Long createBooking(Fixture fixture) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO booking(customer_id, screening_id, total, status)
            VALUES (?, ?, 500.00, 'CONFIRMED')
            RETURNING booking_id
            """, Long.class, fixture.customerId(), fixture.screeningId());
    }

    private Long insertBookingSeat(Long bookingId, Fixture fixture) {
        return insertBookingSeat(bookingId, fixture, fixture.seatId());
    }

    private Long insertBookingSeat(Long bookingId, Fixture fixture, Long seatId) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO booking_seat(
                booking_id, customer_id, screening_id, screen_id, seat_id, price
            )
            VALUES (?, ?, ?, ?, ?, ?)
            RETURNING booking_seat_id
            """, Long.class, bookingId, fixture.customerId(), fixture.screeningId(),
            fixture.screenId(), seatId, new BigDecimal("500.00"));
    }

    private Long insertTicket(Long bookingId, Long bookingSeatId, Long ownerId, String digest) {
        return jdbcTemplate.queryForObject("""
            INSERT INTO ticket(booking_id, booking_seat_id, owner_id, qr_digest, status)
            VALUES (?, ?, ?, decode(?, 'hex'), 'VALID')
            RETURNING ticket_id
            """, Long.class, bookingId, bookingSeatId, ownerId, digest);
    }

    private void insertAdmission(
        Long ticketId, Long bookingSeatId, Long bookingId, Fixture fixture, UUID requestId
    ) {
        jdbcTemplate.update("""
            INSERT INTO admission_scan(
                ticket_id, booking_seat_id, booking_id, screening_id, request_id, result
            )
            VALUES (?, ?, ?, ?, ?, 'ACCEPTED')
            """, ticketId, bookingSeatId, bookingId, fixture.screeningId(), requestId);
    }

    private void deleteFixture(Fixture fixture) {
        jdbcTemplate.update("DELETE FROM hold_line WHERE screening_id = ?", fixture.screeningId());
        jdbcTemplate.update("DELETE FROM seat_hold WHERE screening_id = ?", fixture.screeningId());
        jdbcTemplate.update("DELETE FROM screening_seat WHERE screening_id = ?", fixture.screeningId());
        jdbcTemplate.update("DELETE FROM screening WHERE screening_id = ?", fixture.screeningId());
        jdbcTemplate.update("DELETE FROM seat WHERE seat_id = ?", fixture.seatId());
        jdbcTemplate.update("DELETE FROM screen WHERE screen_id = ?", fixture.screenId());
        jdbcTemplate.update("DELETE FROM cinema_branch WHERE branch_id = ?", fixture.branchId());
        jdbcTemplate.update("DELETE FROM city WHERE city_id = ?", fixture.cityId());
        jdbcTemplate.update("DELETE FROM movie WHERE movie_id = ?", fixture.movieId());
        jdbcTemplate.update("DELETE FROM customer WHERE account_id = ?", fixture.customerId());
        jdbcTemplate.update("DELETE FROM account WHERE account_id = ?", fixture.customerId());
    }

    private record Fixture(
        Long customerId,
        Long cityId,
        Long branchId,
        Long screenId,
        Long seatId,
        Long movieId,
        Long screeningId,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt
    ) {}
}
