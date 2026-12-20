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
    @Test
    void emailVerificationAndResetLinksAreSingleUseAndExpire() throws Exception {
        var buyer=customerPrincipal();
        long screening=schedule();
        db.update("UPDATE account SET email_verified_at=NULL WHERE account_id=?",buyer.accountId());
        mvc.perform(post("/api/v1/showtimes/"+screening+"/holds").with(user(buyer)).session(session(buyer)).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isForbidden());
        String path="/api/v1/auth/email/complete";
        for(boolean reset:List.of(false,true)) {
            String token=(reset?"r":"v").repeat(43);
            String field=reset?"reset":"verification";
            byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            db.update("UPDATE account SET "+field+"_hash=?,"+field+"_sent=now()-interval '31 minutes' WHERE account_id=?",hash,buyer.accountId());
            String payload=json.writeValueAsString(new com.booktix.identity.EmailActions.Link(token,reset?"updated-test-password":null));
            mvc.perform(post(path).with(csrf()).contentType("application/json").content(payload)).andExpect(status().isUnauthorized());
            db.update("UPDATE account SET "+field+"_sent=now() WHERE account_id=?",buyer.accountId());
            mvc.perform(post(path).with(csrf()).contentType("application/json").content(payload)).andExpect(status().isOk());
            mvc.perform(post(path).with(csrf()).contentType("application/json").content(payload)).andExpect(status().isUnauthorized());
        }
        assertTrue(db.queryForObject("SELECT email_verified_at IS NOT NULL FROM account WHERE account_id=?",Boolean.class,buyer.accountId()));
    }
    @Autowired com.booktix.admin.OperationsService ops;

    @Test
    void branchReportsAreScopedAndPlatformMetricsRun() {
        assertTrue(ops.dashboard(owner).containsKey("trend"));
        assertTrue(ops.branchReport(staff,branch).containsKey("orders"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->ops.branchReport(staff,other));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->ops.dashboard(staff));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->ops.audit(staff,100));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->ops.backupStatus(staff));
    }

    @Test
    void categoryPricesFollowTheActualSeats() {
        long vip=service.seat(staff,branch,3,screen,new Seat("G1","VIP"));
        long id=service.show(staff,branch,4,screen,null,
            new Show(movie,start,new BigDecimal("800"),new BigDecimal("1200"),new BigDecimal("1600")));
        var result=holds.create(customer(),id,List.of(seat,vip));
        assertEquals(new BigDecimal("2400.00"),result.total());
        assertEquals(2,holds.seats(id).size());
    }

    @Test
    void demoDataIsIdempotentScopedAndUpcomingTitlesAreNotScheduled() throws Exception {
        var digests=String.join(",","a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64));
        var demo=new com.booktix.dev.PortfolioSetup(db,digests);
        demo.run(null);
        Long before=db.queryForObject("SELECT count(*) FROM screening WHERE demo_slot IS NOT NULL",Long.class);
        demo.run(null);
        assertTrue(before>0);
        assertEquals(before,db.queryForObject("SELECT count(*) FROM screening WHERE demo_slot IS NOT NULL",Long.class));
        assertEquals(3,db.queryForObject("SELECT count(*) FROM cinema_branch WHERE portfolio_demo",Integer.class));
        assertEquals(4,db.queryForObject("SELECT count(*) FROM admin WHERE demo_identity AND status='PENDING'",Integer.class));
        assertEquals(3,db.queryForObject("""
            SELECT count(*) FROM admin_assignment aa JOIN admin d ON d.account_id=aa.admin_id
              JOIN cinema_branch b USING(branch_id) WHERE d.demo_identity AND b.portfolio_demo
            """,Integer.class));
        assertEquals(0,db.queryForObject("""
            SELECT count(*) FROM screening s JOIN movie m USING(movie_id)
            WHERE s.demo_slot IS NOT NULL AND m.release_date > (now() AT TIME ZONE 'Asia/Karachi')::date
            """,Integer.class));
        assertEquals(before*112,db.queryForObject("""
            SELECT count(*) FROM screening_seat JOIN screening USING(screening_id) WHERE demo_slot IS NOT NULL
            """,Long.class));
    }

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
            "INSERT INTO account(email,email_key,password_hash,role,email_verified_at) VALUES (?,?,'!','CUSTOMER',now()) RETURNING account_id",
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
        assertTrue(result.expiresAt().isAfter(beforeCreate.plusMinutes(9).plusSeconds(50)));
        assertTrue(result.expiresAt().isBefore(beforeCreate.plusMinutes(10).plusSeconds(10)));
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

    @Autowired TicketService tickets;

    private String buyTicket(long buyer, long showId) {
        var hold = holds.create(buyer, showId, List.of(seat));
        checkout.pay(buyer, hold.holdId(), "ticket", approve());
        var pass = tickets.history(buyer, 0).getFirst();
        assertEquals("VALID", pass.status());
        assertEquals("SUCCESS", pass.payment());
        return tickets.reference(pass.seatId());
    }

    private String decode(java.awt.image.BufferedImage image) throws Exception {
        int w = image.getWidth(), h = image.getHeight();
        var pixels = new com.google.zxing.RGBLuminanceSource(w,h,image.getRGB(0,0,w,h,null,0,w));
        var bitmap = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(pixels));
        return new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText();
    }

    @Test
    void onlyOwnerCanRetrieveMatchingQrAndPdfIncludingAfterUse() throws Exception {
        var buyer = customerPrincipal();
        var otherBuyer = customerPrincipal();
        long showId = checkoutShow();
        String code = buyTicket(buyer.accountId(), showId);
        var pass = tickets.history(buyer.accountId(), 0).getFirst();
        String root = "/api/v1/account/bookings";
        String path = root + "/seats/" + pass.seatId();
        mvc.perform(get(root).with(user(buyer)).session(session(buyer))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].seat").value("A1"))
                .andExpect(jsonPath("$.data[0].payment").value("SUCCESS"));
        mvc.perform(get(root).with(user(otherBuyer)).session(session(otherBuyer)))
                .andExpect(jsonPath("$.data").isEmpty());
        for (String type : List.of("/qr","/pdf")) {
            mvc.perform(get(path + type).with(user(otherBuyer)).session(session(otherBuyer)))
                    .andExpect(status().isNotFound());
        }
        byte[] png = mvc.perform(get(path + "/qr").with(user(buyer)).session(session(buyer)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertEquals(code, decode(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png))));
        assertTrue(tickets.admit(staff.accountId(), showId, code).accepted());
        byte[] pdf = mvc.perform(get(path + "/pdf").with(user(buyer)).session(session(buyer)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertEquals(code, decode(new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(0, 2.5f)));
        }
        assertEquals("USED", tickets.open(buyer.accountId(), pass.seatId()).status());
        assertEquals("ALREADY_USED", tickets.admit(staff.accountId(), showId, code).result());
    }

    @Test
    void scannerRequiresAssignmentCsrfAndMatchingScreening() throws Exception {
        long showId = checkoutShow();
        String code = buyTicket(customer(), showId);
        var outsider = admin("BRANCH_ADMIN");
        var url = "/api/v1/admin/admission/" + showId;
        var body = "{\"code\":\"" + code + "\"}";
        mvc.perform(post(url).with(user(staff)).session(session(staff)).contentType("application/json")
                .content(body)).andExpect(status().isForbidden());
        mvc.perform(post(url).with(user(outsider)).session(session(outsider)).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        assertEquals("UNKNOWN", tickets.admit(staff.accountId(), showId, "bad").result());
        long otherShow = db.queryForObject("""
                INSERT INTO screening(movie_id,screen_id,starts_at,ends_at,price)
                VALUES (?,?,?,?,100) RETURNING screening_id
                """, Long.class, movie,screen,start.plusDays(1),start.plusDays(1).plusHours(2));
        assertEquals("WRONG_SCREENING", tickets.admit(staff.accountId(), otherShow, code).result());
        mvc.perform(post(url).with(user(staff)).session(session(staff)).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(true));
    }

    @Test
    void staleCopiesCannotAdmitCancelledOrSupersededTickets() {
        long showId = checkoutShow(), buyer = customer();
        String code = buyTicket(buyer, showId);
        db.update("UPDATE ticket SET status='SUPERSEDED' WHERE owner_id=?", buyer);
        assertFalse(tickets.admit(staff.accountId(), showId, code).accepted());
        db.update("UPDATE ticket SET status='VALID' WHERE owner_id=?", buyer);
        db.update("UPDATE booking SET status='CANCELLED' WHERE customer_id=?", buyer);
        assertFalse(tickets.admit(staff.accountId(), showId, code).accepted());
        assertNull(db.queryForObject("SELECT used_at FROM ticket WHERE owner_id=?", OffsetDateTime.class, buyer));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoScannersCanAdmitOnlyOnce() throws Exception {
        long showId = checkoutShow();
        String code = buyTicket(customer(), showId);
        var gate = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> scan = () -> {
                gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return tickets.admit(staff.accountId(), showId, code).result();
            };
            var a = pool.submit(scan);
            var b = pool.submit(scan);
            assertEquals(java.util.Set.of("ACCEPTED","ALREADY_USED"), java.util.Set.of(
                    a.get(10,java.util.concurrent.TimeUnit.SECONDS), b.get(10,java.util.concurrent.TimeUnit.SECONDS)));
        }
    }

    @Test
    void confirmedLegacyBookingReopensWithoutReplacingTheTicket() {
        long buyer = customer(), showId = checkoutShow();
        String code = buyTicket(buyer, showId);
        var pass = tickets.history(buyer, 0).getFirst();
        db.update("DELETE FROM ticket WHERE owner_id=?", buyer);
        assertEquals("READY", tickets.history(buyer, 0).getFirst().status());
        assertEquals(pass, tickets.open(buyer, pass.seatId()));
        assertEquals(pass, tickets.open(buyer, pass.seatId()));
        assertTrue(tickets.admit(staff.accountId(), showId, code).accepted());
    }

    @Test
    void revokedPaymentAndEndedScreeningDoNotConsumeTicket() {
        long buyer = customer(), showId = checkoutShow();
        String code = buyTicket(buyer, showId);
        assertTrue(tickets.screenings(staff.accountId(), other).isEmpty());
        assertEquals(showId, tickets.screenings(staff.accountId(), branch).getFirst().id());
        long booking = tickets.history(buyer, 0).getFirst().booking();
        db.update("UPDATE payment SET status='REVERSED' WHERE booking_id=?", booking);
        assertEquals("UNPAID", tickets.admit(staff.accountId(), showId, code).result());
        db.update("UPDATE payment SET status='SUCCESS' WHERE booking_id=?", booking);
        db.update("""
                UPDATE screening SET starts_at=now()-interval '2 hours', ends_at=now()-interval '1 hour'
                WHERE screening_id=?
                """, showId);
        assertFalse(tickets.admit(staff.accountId(), showId, code).accepted());
        assertNull(db.queryForObject("SELECT used_at FROM ticket WHERE owner_id=?", OffsetDateTime.class, buyer));
    }

    @Test
    void groupCheckoutIssuesIndependentSingleUseTickets() {
        long second = service.seat(staff, branch, 3, screen, new Seat("A2","STANDARD"));
        long showId = service.show(staff, branch, 4, screen, null, show(0));
        service.propose(staff, branch, 5, new Cutoffs(60, 0));
        service.decide(owner, branch, 6, 1, true);
        long buyer = customer();
        var hold = holds.create(buyer, showId, List.of(seat,second));
        checkout.pay(buyer, hold.holdId(), "group", approve());
        var passes = tickets.history(buyer, 0);
        assertEquals(2, passes.size());
        for (var pass : passes) {
            String code = tickets.reference(pass.seatId());
            assertEquals(pass.seat(), tickets.admit(staff.accountId(), showId, code).seat());
            assertFalse(tickets.admit(staff.accountId(), showId, code).accepted());
        }
    }

    @Autowired BookingChanges changes;
    @Autowired AftercareController desk;

    private record Trip(long buyer,long booking,long destination,long newSeat,long id,String code) {}

    private Trip requestTrip(int price) {
        long buyer=customer(), original=checkoutShow();
        String code=buyTicket(buyer,original);
        long booking=tickets.history(buyer,0).getFirst().booking();
        db.update("""
                UPDATE screening SET starts_at=now()+interval '30 minutes',ends_at=now()+interval '120 minutes'
                WHERE screening_id=?
                """,original);
        long city2=service.city(owner,new City("City "+UUID.randomUUID()));
        long site=service.create(owner,new Branch(city2,"South","Street 3",true));
        var assistant=admin("BRANCH_ADMIN");
        service.staff(owner,site,0,assistant.accountId(),true);
        long hall=service.screen(assistant,site,1,null,new Screen("Hall B"));
        long newSeat=service.seat(assistant,site,2,hall,new Seat("B1","STANDARD"));
        long destination=service.show(assistant,site,3,hall,null,new Show(movie,start,BigDecimal.valueOf(price)));
        service.propose(assistant,site,4,new Cutoffs(60,0));
        service.decide(owner,site,5,1,true);
        assertFalse(changes.destinations(buyer,booking).isEmpty());
        assertEquals(true,changes.terms(buyer).getFirst().get("can_transfer"));
        long id=changes.request(buyer,booking,destination,"Wrong city");
        assertEquals("PENDING",changes.transfers(buyer,null).getFirst().get("status"));
        return new Trip(buyer,booking,destination,newSeat,id,code);
    }

    @Test
    void cancellationRefundsOnceAndInvalidatesCopies() {
        long buyer=customer(), showId=checkoutShow();
        String code=buyTicket(buyer,showId);
        var terms=changes.terms(buyer).getFirst();
        assertEquals(true,terms.get("can_cancel"));
        long booking=(long)terms.get("booking_id");
        for(int i=0;i<2;i++) changes.cancel(buyer,booking,(long)terms.get("policy_id"));
        assertEquals("CANCELLED",tickets.history(buyer,0).getFirst().bookingStatus());
        assertFalse(tickets.admit(staff.accountId(),showId,code).accepted());
        assertEquals(new BigDecimal("950.50"),db.queryForObject("""
                SELECT sum(r.amount) FROM refund r JOIN payment p USING(payment_id) WHERE p.booking_id=?
                """,BigDecimal.class,booking));
        assertEquals("AVAILABLE",holds.seats(showId).getFirst().get("state"));
    }

    @Test
    void showCancellationNotifiesAndAudits() {
        long buyer=customer(), showId=checkoutShow();
        buyTicket(buyer,showId);
        changes.cancelShow(staff,branch,showId,"Projector unavailable");
        assertEquals("CANCELLED",tickets.history(buyer,0).getFirst().bookingStatus());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM notification WHERE customer_id=? AND event_type='BOOKING_CANCELLED'",Integer.class,buyer));
        assertEquals("Projector unavailable",db.queryForObject("SELECT reason FROM audit_event WHERE actor_id=? AND action='CANCEL_SHOW'",String.class,staff.accountId()));
    }

    @Test
    void positiveDifferenceChargesOnlyOnceAndReplacementCanBeRefunded() {
        Trip t=requestTrip(1100);
        changes.decide(staff,branch,t.id,true,null);
        long next=changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(1100),true);
        assertEquals(next,changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(1100),true));
        assertEquals(new BigDecimal("149.50"),db.queryForObject("SELECT amount FROM payment WHERE booking_id=?",BigDecimal.class,next));
        assertEquals("TRANSFERRED",db.queryForObject("SELECT status FROM booking WHERE booking_id=?",String.class,t.booking));
        var terms=changes.terms(t.buyer).stream().filter(row->row.get("booking_id").equals(next)).findFirst().orElseThrow();
        changes.cancel(t.buyer,next,(long)terms.get("policy_id"));
        assertEquals(0,db.queryForObject("SELECT booking_balance(?)",BigDecimal.class,next).signum());
    }

    @Test
    void cheaperTransferRefundsDifferenceAndOnlyDestinationQrWorks() {
        Trip t=requestTrip(800);
        changes.decide(staff,branch,t.id,true,null);
        long next=changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(800),false);
        assertEquals(new BigDecimal("150.50"),db.queryForObject("SELECT amount FROM ledger_entry WHERE transfer_id=?",BigDecimal.class,t.id));
        var pass=tickets.history(t.buyer,0).stream().filter(p->p.booking()==next).findFirst().orElseThrow();
        assertEquals("VALID",pass.status());
        long source=db.queryForObject("SELECT screening_id FROM booking WHERE booking_id=?",Long.class,t.booking);
        assertFalse(tickets.admit(staff.accountId(),source,t.code).accepted());
        long actor=db.queryForObject("SELECT admin_id FROM admin_assignment x JOIN screen r USING(branch_id) JOIN screening s USING(screen_id) WHERE screening_id=?",Long.class,t.destination);
        assertTrue(tickets.admit(actor,t.destination,tickets.reference(pass.seatId())).accepted());
    }

    @Test
    void equalTransferSkipsAdjustment() {
        Trip t=requestTrip(800);
        db.update("UPDATE screening SET price=950.50 WHERE screening_id=?",t.destination);
        changes.decide(staff,branch,t.id,true,null);
        changes.complete(t.buyer,t.id,List.of(t.newSeat),new BigDecimal("950.50"),false);
        assertEquals(0,db.queryForObject("SELECT count(*) FROM ledger_entry WHERE transfer_id=?",Integer.class,t.id));
    }

    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void failedOrExpiredMoveDoesNotReserveSeatsOrReplaceOriginal() {
        Trip t=requestTrip(1200);
        assertThrows(ResponseStatusException.class,()->changes.cancel(t.buyer,t.booking,1));
        assertThrows(ResponseStatusException.class,()->changes.decide(staff,other,t.id,true,null));
        assertThrows(ResponseStatusException.class,()->changes.decide(staff,branch,t.id,false," "));
        changes.decide(staff,branch,t.id,true,null);
        assertThrows(ResponseStatusException.class,()->changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(1200),false));
        assertEquals("AVAILABLE",holds.seats(t.destination).getFirst().get("state"));
        db.update("UPDATE city_transfer SET deadline=now() WHERE transfer_id=?",t.id);
        assertThrows(ResponseStatusException.class,()->changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(1200),true));
        assertEquals("VALID",tickets.history(t.buyer,0).getFirst().status());
    }

    @Test
    void admissionDuringReviewPreventsReplacement() {
        Trip t=requestTrip(800);
        long source=db.queryForObject("SELECT screening_id FROM booking WHERE booking_id=?",Long.class,t.booking);
        assertTrue(tickets.admit(staff.accountId(),source,t.code).accepted());
        assertThrows(ResponseStatusException.class,()->changes.decide(staff,branch,t.id,true,null));
    }

    @Test
    void supportIsScopedAndRepliesReachOwner() throws Exception {
        var buyer=customerPrincipal();
        buyTicket(buyer.accountId(),checkoutShow());
        long booking=tickets.history(buyer.accountId(),0).getFirst().booking();
        var question=new AftercareController.Question(branch,booking,"Ticket","Please help");
        long id=(long)desk.support(buyer,question).data();
        desk.respond(staff,branch,id,new AftercareController.Reply("More details?","DETAILS_REQUESTED"));
        desk.reply(buyer,id,new AftercareController.Reply("Found it",null));
        desk.respond(staff,branch,id,new AftercareController.Reply("Thanks","RESOLVED"));
        mvc.perform(get("/api/v1/account/activity").with(user(buyer)).session(session(buyer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.threads.length()").value(4))
                .andExpect(jsonPath("$.data.notices[0].event_type").value("SUPPORT_REPLY"));
        assertThrows(ResponseStatusException.class,()->desk.support(customerPrincipal(),question));
        assertThrows(ResponseStatusException.class,()->desk.branch(staff,other));
    }

    @Test
    void verifiedReviewCanBeReportedHiddenAndRestored() throws Exception {
        var buyer=customerPrincipal();
        long showId=checkoutShow();
        String code=buyTicket(buyer.accountId(),showId);
        long booking=tickets.history(buyer.accountId(),0).getFirst().booking();
        assertTrue(tickets.admit(staff.accountId(),showId,code).accepted());
        var review=new AftercareController.Review(4,"Nice");
        long id=(long)desk.review(buyer,booking,review).data();
        desk.report(customerPrincipal(),id,new AftercareController.Reason("Spoiler"));
        desk.moderate(owner,id,new AftercareController.Moderation(true,"Contains spoiler"));
        mvc.perform(get("/api/v1/movies/"+movie+"/reviews")).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        desk.moderate(owner,id,new AftercareController.Moderation(false,"Reviewed"));
        mvc.perform(get("/api/v1/movies/"+movie+"/reviews")).andExpect(jsonPath("$.data[0].rating").value(4));
        assertNotNull(desk.moderation(owner).data());
        assertThrows(ResponseStatusException.class,()->desk.review(buyer,booking,review));
    }

    @Autowired TransferExpiry expiry;

    @Test
    void expiredApprovalsCreateOnlyOneNotice() {
        Trip t=requestTrip(800);
        changes.decide(staff,branch,t.id,true,null);
        db.update("UPDATE city_transfer SET deadline=now() WHERE transfer_id=?",t.id);
        expiry.expire();
        expiry.expire();
        assertEquals(1,db.queryForObject("""
                SELECT count(*) FROM notification WHERE customer_id=? AND event_type='TRANSFER_EXPIRED'
                """,Integer.class,t.buyer));
        assertEquals("VALID",tickets.history(t.buyer,0).getFirst().status());
    }

    @Test
    void transferRejectionKeepsSourceAndRecordsReason() {
        Trip t=requestTrip(800);
        changes.decide(staff,branch,t.id,false,"No late transfers");
        assertEquals("No late transfers",changes.transfers(t.buyer,null).getFirst().get("rejection_reason"));
        assertEquals("VALID",tickets.history(t.buyer,0).getFirst().status());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM ledger_entry WHERE transfer_id=?",Integer.class,t.id));
    }

    @Test
    void unfamiliarBrowserAlertsOnlyTheCustomer() {
        var buyer=customerPrincipal();
        session(buyer);
        var newBrowser=new MockHttpServletRequest();
        newBrowser.addHeader("User-Agent","New browser");
        sessions.create(buyer.accountId(),newBrowser,new MockHttpSession());
        sessions.create(buyer.accountId(),newBrowser,new MockHttpSession());
        assertEquals(1,db.queryForObject("""
                SELECT count(*) FROM notification WHERE customer_id=? AND event_type='UNFAMILIAR_LOGIN'
                """,Integer.class,buyer.accountId()));
    }

    @Test
    void customerAndModerationHttpBoundaries() throws Exception {
        var buyer=customerPrincipal();
        var stranger=customerPrincipal();
        buyTicket(buyer.accountId(),checkoutShow());
        var terms=changes.terms(buyer.accountId()).getFirst();
        String path="/api/v1/account/bookings/"+terms.get("booking_id");
        String body="{\"policy\":"+terms.get("policy_id")+"}";
        mvc.perform(post(path+"/cancel").with(user(buyer)).session(session(buyer))
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post(path+"/cancel").with(user(stranger)).session(session(stranger)).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admin/moderation").with(user(staff)).session(session(staff)))
                .andExpect(status().isForbidden());
        mvc.perform(post(path+"/reviews").with(user(buyer)).session(session(buyer)).with(csrf())
                .contentType("application/json").content("{\"rating\":5}")).andExpect(status().isConflict());
    }

    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void simultaneousConfirmationsSettleOnce() throws Exception {
        Trip t=requestTrip(1000);
        changes.decide(staff,branch,t.id,true,null);
        var gate=new java.util.concurrent.CyclicBarrier(2);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Long> confirm=()-> {
                gate.await(5,java.util.concurrent.TimeUnit.SECONDS);
                return changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(1000),true);
            };
            var a=pool.submit(confirm);
            var b=pool.submit(confirm);
            assertEquals(a.get(10,java.util.concurrent.TimeUnit.SECONDS),b.get(10,java.util.concurrent.TimeUnit.SECONDS));
        }
        assertEquals(1,db.queryForObject("SELECT count(*) FROM ledger_entry WHERE transfer_id=?",Integer.class,t.id));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM booking WHERE root_booking_id=?",Integer.class,t.booking));
    }

    @Test
    void unavailableDestinationPreservesOriginal() {
        Trip t=requestTrip(800);
        changes.decide(staff,branch,t.id,true,null);
        holds.create(customer(),t.destination,List.of(t.newSeat));
        assertThrows(ResponseStatusException.class,()->changes.complete(t.buyer,t.id,List.of(t.newSeat),BigDecimal.valueOf(800),true));
        assertEquals("VALID",tickets.history(t.buyer,0).getFirst().status());
    }

    @Test
    void changedPolicyRequiresNewCustomerConfirmation() {
        long buyer=customer(), showId=checkoutShow();
        buyTicket(buyer,showId);
        var terms=changes.terms(buyer).getFirst();
        service.propose(staff,branch,6,new Cutoffs(120,0));
        service.decide(owner,branch,7,2,true);
        assertThrows(ResponseStatusException.class,()->changes.cancel(buyer,(long)terms.get("booking_id"),(long)terms.get("policy_id")));
        assertEquals("VALID",tickets.history(buyer,0).getFirst().status());
    }

    @Test
    void freeBookingCancellationCreatesNoRefund() {
        long buyer=customer(), showId=checkoutShow();
        db.update("UPDATE screening SET price=0 WHERE screening_id=?",showId);
        var hold=holds.create(buyer,showId,List.of(seat));
        var result=checkout.pay(buyer,hold.holdId(),"free",approve());
        changes.cancel(buyer,result.bookingId(),(long)changes.terms(buyer).getFirst().get("policy_id"));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM ledger_entry WHERE booking_id=?",Integer.class,result.bookingId()));
        assertEquals("CANCELLED",tickets.history(buyer,0).getFirst().status());
    }

    @Test
    void invitationDeliveryFailureIsLoggedWithoutSendingCredentials() {
        var delivery=new InvitationDelivery(db,json,"http://example.invalid","test","test@example.invalid");
        delivery.deliver(new InvitationDelivery.Invitation(owner.accountId(),staff.accountId(),"test@example.invalid","test"));
        assertEquals("FAILED",db.queryForObject("""
                SELECT outcome FROM audit_event WHERE actor_id=? AND action='INVITATION_EMAIL'
                """,String.class,owner.accountId()));
        assertEquals("ACTIVE",db.queryForObject("SELECT status FROM admin WHERE account_id=?",String.class,staff.accountId()));
    }

        private long addSeatToScreening(long screening, String label) {
        long extra=db.queryForObject(
            "INSERT INTO seat(screen_id,label,seat_type) VALUES (?,?,'STANDARD') RETURNING seat_id",
            Long.class,screen,label);
        db.update("INSERT INTO screening_seat(screening_id,screen_id,seat_id,state) VALUES (?,?,?,'AVAILABLE')",
            screening,screen,extra);
        return extra;
    }

        @Test
    void inactiveSeatRemainsVisibleAsBlockedAndCannotBeHeld() {
        long screening=schedule();
        long customerId=customer();
        service.availability(staff,branch,4,seat,true);

        assertEquals("BLOCKED",holds.seats(screening).getFirst().get("state"));
        assertThrows(ResponseStatusException.class,()->holds.create(customerId,screening,List.of(seat)));
        assertEquals(0,db.queryForObject(
            "SELECT count(*) FROM seat_hold WHERE screening_id=?",Integer.class,screening));
        assertEquals("BLOCKED",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }

        @Test
    void replacingHoldKeepsOriginalDeadlineAndReleasesOldSeat() {
        long screening=schedule();
        long secondSeat=addSeatToScreening(screening,"A2");
        long customerId=customer();
        var original=holds.create(customerId,screening,List.of(seat));

        var replaced=holds.replace(customerId,original.holdId(),List.of(secondSeat));

        assertEquals(original.holdId(),replaced.holdId());
        assertEquals(original.expiresAt(),replaced.expiresAt());
        assertEquals(List.of("A2"),replaced.seats());
        assertEquals("AVAILABLE",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
        assertEquals("HELD",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,secondSeat));
        assertEquals("RELEASED",db.queryForObject(
            "SELECT status FROM hold_line WHERE hold_id=? AND seat_id=?",String.class,original.holdId(),seat));
    }

        @Test
    void conflictingReplacementLeavesOriginalHoldAndInventoryUnchanged() {
        long screening=schedule();
        long secondSeat=addSeatToScreening(screening,"A2");
        long firstCustomer=customer();
        long secondCustomer=customer();
        var first=holds.create(firstCustomer,screening,List.of(seat));
        var second=holds.create(secondCustomer,screening,List.of(secondSeat));

        assertThrows(ResponseStatusException.class,
            ()->holds.replace(firstCustomer,first.holdId(),List.of(secondSeat)));

        assertEquals("HELD",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
        assertEquals("HELD",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,secondSeat));
        assertEquals("ACTIVE",db.queryForObject(
            "SELECT status FROM seat_hold WHERE hold_id=?",String.class,first.holdId()));
        assertEquals("ACTIVE",db.queryForObject(
            "SELECT status FROM seat_hold WHERE hold_id=?",String.class,second.holdId()));
    }

        @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void holdExpiryHonors599600And601SecondBoundaries() {
        long screening=schedule();
        long customerId=customer();

        var before=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE seat_hold SET created_at=now()-interval '599 seconds', expires_at=now()+interval '1 second' WHERE hold_id=?",before.holdId());
        holds.seats(screening);
        assertEquals("ACTIVE",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,before.holdId()));
        assertEquals("HELD",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));

        db.update("UPDATE seat_hold SET created_at=now()-interval '600 seconds', expires_at=now() WHERE hold_id=?",before.holdId());
        holds.seats(screening);
        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,before.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));

        var after=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE seat_hold SET created_at=now()-interval '601 seconds', expires_at=now()-interval '1 second' WHERE hold_id=?",after.holdId());
        holds.seats(screening);
        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,after.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }

        @Test
    void holdExpiresAtEarlierOfTenMinutesOrShowStart() {
        long screening=schedule();
        db.update("UPDATE screening SET starts_at=now()+interval '5 minutes' WHERE screening_id=?",screening);
        long customerId=customer();

        var result=holds.create(customerId,screening,List.of(seat));
        OffsetDateTime showStart=db.queryForObject(
            "SELECT starts_at FROM screening WHERE screening_id=?",OffsetDateTime.class,screening);

        assertTrue(!result.expiresAt().isAfter(showStart));
        assertTrue(result.expiresAt().isAfter(OffsetDateTime.now().plusMinutes(4)));
    }

        @Test
    void showStartExpiresActiveHoldAndReleasesSeat() {
        long screening=schedule();
        long customerId=customer();
        var result=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE screening SET starts_at=now()-interval '1 second' WHERE screening_id=?",screening);

        holds.seats(screening);

        assertEquals("EXPIRED",db.queryForObject(
            "SELECT status FROM seat_hold WHERE hold_id=?",String.class,result.holdId()));
        assertEquals("RELEASED",db.queryForObject(
            "SELECT status FROM hold_line WHERE hold_id=?",String.class,result.holdId()));
        assertEquals("AVAILABLE",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }

        @Test
    void customerCanReplaceOwnHoldThroughHttpWithoutResettingExpiry() throws Exception {
        long screening=schedule();
        long secondSeat=addSeatToScreening(screening,"A2");
        AccountPrincipal buyer=customerPrincipal();
        var buyerSession=session(buyer);
        String created=mvc.perform(post("/api/v1/showtimes/"+screening+"/holds")
                .with(user(buyer)).session(buyerSession).with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(seat)))))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        long holdId=json.readTree(created).get("data").get("holdId").asLong();
        String originalExpiry=json.readTree(created).get("data").get("expiresAt").asText();

        mvc.perform(put("/api/v1/holds/"+holdId)
                .with(user(buyer)).session(buyerSession).with(csrf())
                .contentType("application/json")
                .content(json.writeValueAsString(new SeatHoldController.CreateHoldRequest(List.of(secondSeat)))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.holdId").value(holdId))
            .andExpect(jsonPath("$.data.expiresAt").value(originalExpiry))
            .andExpect(jsonPath("$.data.seats[0]").value("A2"));

        assertEquals("AVAILABLE",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
        assertEquals("HELD",db.queryForObject(
            "SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,secondSeat));
    }

        @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void replacingExpiredHoldCommitsExpiryAndReleasesInventory() {
        long screening=schedule();
        long secondSeat=addSeatToScreening(screening,"A2");
        long customerId=customer();
        var original=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE seat_hold SET created_at=now()-interval '601 seconds', expires_at=now()-interval '1 second' WHERE hold_id=?",original.holdId());

        var expired=holds.replace(customerId,original.holdId(),List.of(secondSeat));
        assertTrue(expired.expired());

        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,original.holdId()));
        assertEquals("RELEASED",db.queryForObject("SELECT status FROM hold_line WHERE hold_id=?",String.class,original.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }

        @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void replacingHoldAtShowStartCommitsExpiryAndReleasesInventory() {
        long screening=schedule();
        long secondSeat=addSeatToScreening(screening,"A2");
        long customerId=customer();
        var original=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE screening SET starts_at=now()-interval '1 second' WHERE screening_id=?",screening);

        var expired=holds.replace(customerId,original.holdId(),List.of(secondSeat));
        assertTrue(expired.expired());

        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,original.holdId()));
        assertEquals("RELEASED",db.queryForObject("SELECT status FROM hold_line WHERE hold_id=?",String.class,original.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }
}
