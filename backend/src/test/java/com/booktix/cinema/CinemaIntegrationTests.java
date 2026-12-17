package com.booktix.cinema;

import static com.booktix.cinema.CinemaController.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.booktix.identity.SessionService;
import com.booktix.security.AccountPrincipal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CinemaIntegrationTests {
    @Autowired CinemaService service;
    @Autowired SeatHoldService holds;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired SessionService sessions;
    @Autowired ObjectMapper json;

    private AccountPrincipal owner, staff;
    private long city, branch, other, screen, seat, movie;
    private final OffsetDateTime start = OffsetDateTime.now().plusDays(2).withSecond(0).withNano(0);
    private final String base = "/api/v1/admin/cinema";

    private AccountPrincipal admin(String role) {
        String email = UUID.randomUUID() + "@booktix.test";
        long id =
                db.queryForObject(
                        """
                        INSERT INTO account(email,email_key,password_hash,role) VALUES (?,?,'!',?) RETURNING account_id
                        """,
                        Long.class,
                        email,
                        email,
                        role);
        db.update("INSERT INTO admin(account_id,admin_type) VALUES (?,?)", id, role);
        return new AccountPrincipal(id, email, "!", role);
    }

    private MockHttpSession session(AccountPrincipal principal) {
        var session = new MockHttpSession();
        sessions.create(principal.accountId(), new MockHttpServletRequest(), session);
        return session;
    }

    @BeforeEach
    void setup() {
        owner = admin("SUPER_ADMIN");
        staff = admin("BRANCH_ADMIN");
        city = service.city(owner, new City("City " + UUID.randomUUID()));
        branch = service.create(owner, new Branch(city, "West", "Street 1", true));
        other = service.create(owner, new Branch(city, "East", "Street 2", true));
        service.staff(owner, branch, 0, staff.accountId(), true);
        screen = service.screen(staff, branch, 1, null, new Screen("Hall A"));
        seat = service.seat(staff, branch, 2, screen, new Seat("A1", "STANDARD"));
        movie =
                db.queryForObject(
                        "INSERT INTO movie(title,duration_min) VALUES (?,90) RETURNING movie_id",
                        Long.class,
                        "Film " + UUID.randomUUID());
    }

    private Show show(int offset) {
        return new Show(movie, start.plusMinutes(offset), new BigDecimal("950.50"));
    }

    private long schedule() {
        return service.show(staff, branch, 3, screen, null, show(0));
    }

    @Test
    void usesDurationAllowsAdjacentShowsAndBuildsPerShowInventory() {
        long first = schedule();
        service.show(staff, branch, 4, screen, null, show(90));
        assertEquals(
                2,
                db.queryForObject(
                        "SELECT count(*) FROM screening_seat WHERE seat_id=?",
                        Integer.class,
                        seat));
        assertTrue(
                db.queryForObject(
                        "SELECT ends_at-starts_at=interval '90 minutes' FROM screening WHERE"
                            + " screening_id=?",
                        Boolean.class,
                        first));
        service.show(staff, branch, 5, screen, first, show(200));
        assertEquals(
                1,
                db.queryForObject(
                        "SELECT count(*) FROM screening_seat WHERE screening_id=?",
                        Integer.class,
                        first));
    }

    @Test
    void overlapRejectedByPostgres() {
        schedule();
        assertThrows(
                DataIntegrityViolationException.class,
                () -> service.show(staff, branch, 4, screen, null, show(89)));
    }

    @Test
    void rejectsStaleRevision() {
        var ex =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.seat(staff, branch, 2, screen, new Seat("B1", "STD")));
        assertEquals(409, ex.getStatusCode().value());
    }

    @Test
    void heldSeatCannotBeBlocked() {
        long id = schedule();
        db.update("UPDATE screening_seat SET state='HELD' WHERE screening_id=?", id);
        assertThrows(
                ResponseStatusException.class,
                () -> service.availability(staff, branch, 4, seat, true));
    }

    @Test
    void bookedShowCannotMove() {
        long id = schedule();
        db.update("UPDATE screening_seat SET state='BOOKED' WHERE screening_id=?", id);
        assertThrows(
                ResponseStatusException.class,
                () -> service.show(staff, branch, 4, screen, id, show(60)));
    }

    @Test
    void policyReviewIsPairedVersionedAndAudited() {
        service.propose(staff, branch, 3, new Cutoffs(60, 0));
        service.decide(owner, branch, 4, 1, true);
        service.propose(staff, branch, 5, new Cutoffs(90, 30));
        service.decide(owner, branch, 6, 2, false);
        assertEquals(
                2,
                db.queryForObject(
                        """
                        SELECT count(*) FROM policy WHERE branch_id=? AND decision='APPROVED'
                          AND effective_at IS NOT NULL AND version=1 AND approved_by=?
                        """,
                        Integer.class,
                        branch,
                        owner.accountId()));
        assertEquals(
                1,
                db.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE actor_id=? AND action='REJECT_V2'",
                        Integer.class,
                        owner.accountId()));
    }

    @Test
    void cutoffsCannotCoincide() {
        assertThrows(
                ResponseStatusException.class,
                () -> service.propose(staff, branch, 3, new Cutoffs(15, 15)));
    }

    @Test
    void reassignChecksCurrentMembershipEvenForExistingSession() throws Exception {
        var session = session(staff);
        mvc.perform(get(base).with(user(staff)).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.branches.length()").value(1));
        mvc.perform(get(base + "/" + branch).with(user(staff)).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.seats[0].label").value("A1"));
        service.move(owner, branch, 3, staff.accountId(), other, 0);
        mvc.perform(get(base + "/" + other).with(user(staff)).session(session))
                .andExpect(status().isOk());
        mvc.perform(get(base + "/" + branch).with(user(staff)).session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void foreignScreenIsNotAccessibleByGuessingId() {
        long id =
                db.queryForObject(
                        "INSERT INTO screen(branch_id,name) VALUES (?,'Other') RETURNING screen_id",
                        Long.class,
                        other);
        var ex =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.seat(staff, branch, 3, id, new Seat("A2", "STD")));
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void requiresRoleAndCsrfAndRejectsNegativePrices() throws Exception {
        mvc.perform(get(base)).andExpect(status().isUnauthorized());
        mvc.perform(get(base).with(user("guest").roles("CUSTOMER")))
                .andExpect(status().isForbidden());
        var path = base + "/" + branch + "/screens/" + screen + "/shows?revision=3";
        mvc.perform(post(path).with(user(staff)).session(session(staff)))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(path)
                                .with(user(staff))
                                .session(session(staff))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        json.writeValueAsString(
                                                new Show(movie, start, new BigDecimal("-1")))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void publicScheduleShowsBranchCopyAndOmitsUnavailableBranches() throws Exception {
        long id = schedule();
        service.film(staff, branch, 4, movie, new Film("Local description"));
        var day = start.atZoneSameInstant(java.time.ZoneId.of("Asia/Karachi")).toLocalDate();
        String path = "/api/v1/showtimes?date=" + day + "&movie=" + movie + "&branch=" + branch;
        mvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shows[0].available").value(1))
                .andExpect(jsonPath("$.data.shows[0].description").value("Local description"));
        service.availability(staff, branch, 5, seat, true);
        mvc.perform(get(path)).andExpect(jsonPath("$.data.shows[0].available").value(0));
        mvc.perform(get("/api/v1/showtimes/" + id + "/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].state").value("BLOCKED"));
        service.edit(owner, branch, 6, new Branch(city, "West", "Street 1", false));
        mvc.perform(get(path)).andExpect(jsonPath("$.data.shows.length()").value(0));
    }

    @Test
    void deactivateRevokesExistingSession() throws Exception {
        var oldSession = session(staff);
        mvc.perform(
                        post(base + "/staff/" + staff.accountId() + "/deactivate")
                                .with(csrf())
                                .session(session(owner))
                                .with(user(owner)))
                .andExpect(status().isOk());
        mvc.perform(get(base).session(oldSession).with(user(staff)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void superAdminSeesStaffAndScheduleCanBeCreatedThroughHttp() throws Exception {
        mvc.perform(get(base).with(user(owner)).session(session(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staff").isArray());
        mvc.perform(
                        post(base + "/" + branch + "/screens/" + screen + "/shows?revision=3")
                                .session(session(staff))
                                .with(user(staff))
                                .with(csrf())
                                .contentType("application/json")
                                .content(json.writeValueAsString(show(0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").isNumber());
        mvc.perform(get(base + "/" + branch).with(user(staff)).session(session(staff)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shows[0].price").value(950.50));
    }

    @Test
    void invitationRequiresOtpAndCannotBeReplayed() throws Exception {
        String email = UUID.randomUUID() + "@booktix.test";
        String response =
                mvc.perform(
                                post(base + "/invitations")
                                        .session(session(owner))
                                        .with(user(owner))
                                        .with(csrf())
                                        .contentType("application/json")
                                        .content(
                                                json.writeValueAsString(
                                                        new BranchInvitations.Invite(email))))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String token = json.readTree(response).get("data").asString();
        var mac = Mac.getInstance("HmacSHA1");
        mac.init(
                new SecretKeySpec(
                        "12345678901234567890".getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        "HmacSHA1"));
        byte[] hash =
                mac.doFinal(
                        ByteBuffer.allocate(8)
                                .putLong(Instant.now().getEpochSecond() / 30)
                                .array());
        int value = ByteBuffer.wrap(hash).getInt(hash[19] & 15) & 0x7fffffff;
        String otp = String.format(Locale.ROOT, "%06d", value % 1000000);
        String path = "/api/v1/auth/branch-invitations/accept";
        String payload =
                json.writeValueAsString(
                        new BranchInvitations.Accept(
                                token,
                                "long-test-password",
                                "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
                                otp));
        mvc.perform(post(path).with(csrf()).contentType("application/json").content(payload))
                .andExpect(status().isOk());
        mvc.perform(post(path).with(csrf()).contentType("application/json").content(payload))
                .andExpect(status().isBadRequest());
        assertEquals(
                1,
                db.queryForObject(
                        """
                        SELECT count(*) FROM account a JOIN admin_authenticator d ON a.account_id=d.admin_id
                        WHERE email_key=? AND a.status='ACTIVE' AND role='BRANCH_ADMIN'
                        """,
                        Integer.class,
                        email));
    }
    private AccountPrincipal customerPrincipal() {
        String email = UUID.randomUUID() + "@booktix.test";
        long id = db.queryForObject(
            "INSERT INTO account(email,email_key,password_hash,role) VALUES (?,?,'!','CUSTOMER') RETURNING account_id",
            Long.class,email,email);
        db.update("INSERT INTO customer(account_id,full_name) VALUES (?,'Seat Test')",id);
        return new AccountPrincipal(id,email,"!","CUSTOMER");
    }

    private long customer() {
        return customerPrincipal().accountId();
    }

    @Test
    void createsExclusiveCustomerHoldAndReleasesIt() {
        long screening = schedule();
        long customerId = customer();
        OffsetDateTime beforeCreate = OffsetDateTime.now();
        var result = holds.create(customerId,screening,List.of(seat));
        assertTrue(result.expiresAt().isAfter(beforeCreate.plusMinutes(7).plusSeconds(50)));
        assertTrue(result.expiresAt().isBefore(beforeCreate.plusMinutes(8).plusSeconds(10)));
        assertEquals(List.of("A1"),result.seats());
        assertEquals(new BigDecimal("950.50"),result.total());
        assertEquals(new BigDecimal("950.50"),db.queryForObject(
            "SELECT price FROM hold_line WHERE hold_id=?",BigDecimal.class,result.holdId()));
        assertEquals("HELD",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
        assertThrows(ResponseStatusException.class,()->holds.create(customerId,screening,List.of(seat)));
        holds.release(customerId,result.holdId());
        assertEquals("AVAILABLE",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }

    @Test
    void holdLimitAndDuplicateSeatIdsAreRejected() {
        long screening=schedule();
        long customerId=customer();
        assertThrows(ResponseStatusException.class,()->holds.create(customerId,screening,List.of(seat,seat)));
        assertThrows(ResponseStatusException.class,()->holds.create(customerId,screening,java.util.Collections.nCopies(13,seat)));
    }

    @Test
    void expiredHoldReturnsSeatToInventory() {
        long screening=schedule();
        long customerId=customer();
        var result=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE seat_hold SET created_at=now()-interval '10 minutes', expires_at=now()-interval '1 minute' WHERE hold_id=?",result.holdId());
        var inventory=holds.seats(screening);
        assertEquals("AVAILABLE",inventory.getFirst().get("state"));
        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,result.holdId()));
    }

    @Test
    void releasingAnExpiredHoldMarksItExpiredAndFreesItsSeats() {
        long screening = schedule();
        long customerId = customer();
        var result = holds.create(customerId, screening, List.of(seat));
        db.update(
            "UPDATE seat_hold SET created_at=now()-interval '10 minutes', expires_at=now()-interval '1 minute' WHERE hold_id=?",
            result.holdId());

        boolean expired = holds.release(customerId, result.holdId());

        assertTrue(expired);
        assertEquals("EXPIRED", db.queryForObject(
            "SELECT status FROM seat_hold WHERE hold_id=?", String.class, result.holdId()));
        assertEquals("RELEASED", db.queryForObject(
            "SELECT status FROM hold_line WHERE hold_id=?", String.class, result.holdId()));
        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    @Test
    void customerCanCreateAndReleaseHoldThroughHttpWithSessionAndCsrf() throws Exception {
        long screening = schedule();
        AccountPrincipal buyer = customerPrincipal();

        String response = mvc.perform(
                post("/api/v1/showtimes/" + screening + "/holds")
                    .with(user(buyer)).session(session(buyer)).with(csrf())
                    .contentType("application/json")
                    .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.holdId").isNumber())
            .andReturn().getResponse().getContentAsString();

        long holdId = json.readTree(response).get("data").get("holdId").asLong();
        assertEquals("HELD", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));

        mvc.perform(delete("/api/v1/holds/" + holdId)
                .with(user(buyer)).session(session(buyer)).with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        assertEquals("RELEASED", db.queryForObject(
            "SELECT status FROM seat_hold WHERE hold_id=?", String.class, holdId));
        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    @Test
    void holdEndpointsRejectAnonymousAndNonCustomerRoles() throws Exception {
        long screening = schedule();
        String path = "/api/v1/showtimes/" + screening + "/holds";

        mvc.perform(post(path).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isUnauthorized());

        mvc.perform(post(path).with(user(staff)).session(session(staff)).with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isForbidden());

        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    @Test
    void customerCannotReleaseAnotherCustomersHoldThroughHttp() throws Exception {
        long screening = schedule();
        AccountPrincipal ownerCustomer = customerPrincipal();
        AccountPrincipal otherCustomer = customerPrincipal();

        String response = mvc.perform(
                post("/api/v1/showtimes/" + screening + "/holds")
                    .with(user(ownerCustomer)).session(session(ownerCustomer)).with(csrf())
                    .contentType("application/json")
                    .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        long holdId = json.readTree(response).get("data").get("holdId").asLong();

        mvc.perform(delete("/api/v1/holds/" + holdId)
                .with(user(otherCustomer)).session(session(otherCustomer)).with(csrf()))
            .andExpect(status().isNotFound());

        assertEquals("ACTIVE", db.queryForObject(
            "SELECT status FROM seat_hold WHERE hold_id=?", String.class, holdId));
        assertEquals("HELD", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));

        mvc.perform(delete("/api/v1/holds/" + holdId)
                .with(user(ownerCustomer)).session(session(ownerCustomer)).with(csrf()))
            .andExpect(status().isOk());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentCustomersCannotHoldTheSameSeat() throws Exception {
        long screening = schedule();
        long firstCustomer = customer();
        long secondCustomer = customer();
        var ready = new java.util.concurrent.CountDownLatch(2);
        var startGate = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);

        try {
            var first = executor.submit(() -> {
                ready.countDown();
                startGate.await();
                try {
                    holds.create(firstCustomer, screening, List.of(seat));
                    return true;
                } catch (ResponseStatusException conflict) {
                    return false;
                }
            });
            var second = executor.submit(() -> {
                ready.countDown();
                startGate.await();
                try {
                    holds.create(secondCustomer, screening, List.of(seat));
                    return true;
                } catch (ResponseStatusException conflict) {
                    return false;
                }
            });

            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
            startGate.countDown();
            boolean firstSucceeded = first.get(10, java.util.concurrent.TimeUnit.SECONDS);
            boolean secondSucceeded = second.get(10, java.util.concurrent.TimeUnit.SECONDS);

            assertNotEquals(firstSucceeded, secondSucceeded,
                "Exactly one customer may acquire a hold for the same seat.");
            assertEquals(1, db.queryForObject(
                "SELECT count(*) FROM seat_hold WHERE screening_id=? AND status='ACTIVE'",
                Integer.class, screening));
            assertEquals("HELD", db.queryForObject(
                "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
                String.class, screening, seat));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void holdCreationRequiresCsrfToken() throws Exception {
        long screening = schedule();
        AccountPrincipal buyer = customerPrincipal();
        mvc.perform(post("/api/v1/showtimes/" + screening + "/holds")
                .with(user(buyer)).session(session(buyer))
                .contentType("application/json")
                .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isForbidden());

        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    @Test
    void invalidHoldPayloadsAreRejectedOverHttpWithoutInventoryMutation() throws Exception {
        long screening = schedule();
        AccountPrincipal buyer = customerPrincipal();
        var buyerSession = session(buyer);
        String path = "/api/v1/showtimes/" + screening + "/holds";
        List<String> invalidBodies = List.of(
            "{\"seatIds\":[]}",
            "{\"seatIds\":[null]}",
            "{\"seatIds\":[0]}",
            "{\"seatIds\":[-1]}",
            "{\"seatIds\":[" + seat + "," + seat + "]}",
            "{\"seatIds\":[1,2,3,4,5,6,7,8,9,10,11,12,13]}"
        );

        for (String body : invalidBodies) {
            mvc.perform(post(path).with(user(buyer)).session(buyerSession).with(csrf())
                    .contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        }

        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
        assertEquals(0, db.queryForObject(
            "SELECT count(*) FROM seat_hold WHERE screening_id=?",
            Integer.class, screening));
    }

    @Test
    void releasingUnknownOrAlreadyReleasedHoldReturnsSafeStatus() throws Exception {
        long screening = schedule();
        AccountPrincipal buyer = customerPrincipal();
        var buyerSession = session(buyer);

        mvc.perform(delete("/api/v1/holds/9223372036854775807")
                .with(user(buyer)).session(buyerSession).with(csrf()))
            .andExpect(status().isNotFound());

        var hold = holds.create(buyer.accountId(), screening, List.of(seat));
        holds.release(buyer.accountId(), hold.holdId());

        mvc.perform(delete("/api/v1/holds/" + hold.holdId())
                .with(user(buyer)).session(buyerSession).with(csrf()))
            .andExpect(status().isConflict());

        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    @Test
    void holdCreationIsRejectedAfterScreeningStarts() throws Exception {
        long screening = schedule();
        db.update("UPDATE screening SET starts_at=now()-interval '1 minute' WHERE screening_id=?", screening);
        AccountPrincipal buyer = customerPrincipal();

        mvc.perform(post("/api/v1/showtimes/" + screening + "/holds")
                .with(user(buyer)).session(session(buyer)).with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isNotFound());

        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    private void assertInactiveParentRejectsHold(String updateSql, long entityId) throws Exception {
        long screening = schedule();
        db.update(updateSql, entityId);
        AccountPrincipal buyer = customerPrincipal();

        mvc.perform(get("/api/v1/showtimes/" + screening + "/seats"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(0));

        mvc.perform(post("/api/v1/showtimes/" + screening + "/holds")
                .with(user(buyer)).session(session(buyer)).with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(
                    new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isNotFound());

        assertEquals(0, db.queryForObject(
            "SELECT count(*) FROM seat_hold WHERE screening_id=?", Integer.class, screening));
        assertEquals(0, db.queryForObject(
            "SELECT count(*) FROM hold_line WHERE screening_id=?", Integer.class, screening));
        assertEquals("AVAILABLE", db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",
            String.class, screening, seat));
    }

    @Test
    void holdCreationRejectsScreeningWhenCinemaBranchIsInactive() throws Exception {
        assertInactiveParentRejectsHold(
            "UPDATE cinema_branch SET status='INACTIVE' WHERE branch_id=?", branch);
    }

    @Test
    void holdCreationRejectsScreeningWhenScreenIsInactive() throws Exception {
        assertInactiveParentRejectsHold(
            "UPDATE screen SET status='INACTIVE' WHERE screen_id=?", screen);
    }

    @Test
    void holdCreationRejectsScreeningWhenCityIsInactive() throws Exception {
        assertInactiveParentRejectsHold(
            "UPDATE city SET status='INACTIVE' WHERE city_id=?", city);
    }

    @Test
    void holdCreationRejectsScreeningWhenMovieIsInactive() throws Exception {
        assertInactiveParentRejectsHold(
            "UPDATE movie SET status='INACTIVE' WHERE movie_id=?", movie);
    }


    @Autowired CheckoutService checkout;

    private long checkoutShow() {
        long showId = schedule();
        service.propose(staff, branch, 4, new Cutoffs(60, 0));
        service.decide(owner, branch, 5, 1, true);
        return showId;
    }

    private CheckoutController.Attempt approve() {
        return new CheckoutController.Attempt(branch, CheckoutController.Simulation.APPROVE);
    }

    @Test
    void declinedAttemptPreservesDeadlineAndRetryConfirmsExactlyOnce() {
        long showId = checkoutShow();
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat));
        var decline = new CheckoutController.Attempt(branch, CheckoutController.Simulation.DECLINE);
        var failed = checkout.pay(buyer, hold.holdId(), "first", decline);
        assertNull(failed.bookingId());
        assertEquals(failed, checkout.pay(buyer, hold.holdId(), "first", decline));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM booking WHERE hold_id=?", Integer.class, hold.holdId()));
        assertEquals(hold.expiresAt().toInstant().toEpochMilli(), db.queryForObject(
                "SELECT expires_at FROM seat_hold WHERE hold_id=?", OffsetDateTime.class, hold.holdId()).toInstant().toEpochMilli());
        db.update("UPDATE screening SET price=100 WHERE screening_id=?", showId);
        var paid = checkout.pay(buyer, hold.holdId(), "second", approve());
        assertNotNull(paid.bookingId());
        assertEquals(hold.total(), paid.total());
        assertEquals(paid, checkout.pay(buyer, hold.holdId(), "second", approve()));
        assertEquals("BOOKED", db.queryForObject(
                "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?", String.class, showId, seat));
        assertEquals(1, db.queryForObject("""
                SELECT count(*) FROM booking b JOIN booking_seat s USING(booking_id)
                JOIN payment p USING(booking_id) JOIN ledger_entry e USING(booking_id,operation_id)
                WHERE b.booking_id=? AND b.cancellation_cutoff_minutes=60 AND p.amount=b.total
                  AND e.amount=p.amount AND p.status='SUCCESS' AND s.price=b.total
                """, Integer.class, paid.bookingId()));
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "third", approve()));
    }

    @Test
    void checkoutRejectsWrongOwnerAndChangedPayload() {
        long showId = checkoutShow();
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat));
        var denied = assertThrows(ResponseStatusException.class,
                () -> checkout.pay(customer(), hold.holdId(), "foreign", approve()));
        assertEquals(404, denied.getStatusCode().value());
        checkout.pay(buyer, hold.holdId(), "key", new CheckoutController.Attempt(branch, CheckoutController.Simulation.DECLINE));
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "key", approve()));
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "wrong",
                new CheckoutController.Attempt(other, CheckoutController.Simulation.APPROVE)));
    }

    @Test
    void expiredCheckoutCannotConvertInventory() {
        long showId = checkoutShow();
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat));
        db.update("UPDATE seat_hold SET created_at=now()-interval '9 minutes',expires_at=now() WHERE hold_id=?", hold.holdId());
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "late", approve()));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM booking WHERE hold_id=?", Integer.class, hold.holdId()));
    }

    @Test
    void checkoutRequiresCsrfAndSupportsHttpReplay() throws Exception {
        long showId = checkoutShow();
        var buyer = customerPrincipal();
        var hold = holds.create(buyer.accountId(), showId, List.of(seat));
        String url = "/api/v1/holds/" + hold.holdId() + "/checkout";
        var login = session(buyer);
        mvc.perform(post(url).with(user(buyer)).session(login)).andExpect(status().isForbidden());
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(url).with(user(buyer)).session(login).with(csrf())
                    .header("Idempotency-Key", "repeat").contentType("application/json")
                    .content(json.writeValueAsString(approve())))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.bookingId").isNumber())
                    .andExpect(jsonPath("$.data.currency").value("PKR"));
        }
        assertEquals(1, db.queryForObject("SELECT count(*) FROM booking WHERE hold_id=?", Integer.class, hold.holdId()));
    }

    @Test
    void showStartOverridesAnUnexpiredHold() {
        long showId = checkoutShow();
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat));
        db.update("UPDATE screening SET starts_at=now() WHERE screening_id=?", showId);
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "started", approve()));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM booking WHERE hold_id=?", Integer.class, hold.holdId()));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousPaymentKeysCannotSellTheSameHoldTwice() throws Exception {
        long showId = checkoutShow();
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat));
        var gate = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> pay = () -> {
                gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
                try {
                    return checkout.pay(buyer, hold.holdId(), UUID.randomUUID().toString(), approve()).bookingId() != null;
                } catch (ResponseStatusException e) {
                    assertEquals(409, e.getStatusCode().value());
                    return false;
                }
            };
            var first = pool.submit(pay);
            var second = pool.submit(pay);
            assertNotEquals(first.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(10, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(1, db.queryForObject("""
                SELECT count(*) FROM payment JOIN booking USING(booking_id) WHERE hold_id=?
                """, Integer.class, hold.holdId()));
    }

    @Test
    void missingPolicyAndChangedInventoryCannotCreateBookings() {
        long showId = schedule();
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat));
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "no-policy", approve()));
        service.propose(staff, branch, 4, new Cutoffs(60, 0));
        service.decide(owner, branch, 5, 1, true);
        db.update("UPDATE screening_seat SET state='BLOCKED' WHERE screening_id=?", showId);
        assertThrows(ResponseStatusException.class, () -> checkout.pay(buyer, hold.holdId(), "blocked", approve()));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM booking WHERE hold_id=?", Integer.class, hold.holdId()));
    }
}
