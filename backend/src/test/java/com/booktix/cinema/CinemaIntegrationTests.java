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
    void inactiveSeatIsNotListedOrHeld() {
        long screening=schedule();
        long customerId=customer();
        db.update("UPDATE seat SET status='INACTIVE' WHERE seat_id=?",seat);

        assertTrue(holds.seats(screening).isEmpty());
        assertThrows(ResponseStatusException.class,()->holds.create(customerId,screening,List.of(seat)));
        assertEquals(0,db.queryForObject(
            "SELECT count(*) FROM seat_hold WHERE screening_id=?",Integer.class,screening));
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

    private long addSeatToScreening(long screening, String label) {
        long extra=db.queryForObject(
            "INSERT INTO seat(screen_id,label,seat_type) VALUES (?,?,'STANDARD') RETURNING seat_id",
            Long.class,screen,label);
        db.update("INSERT INTO screening_seat(screening_id,screen_id,seat_id,state) VALUES (?,?,?,'AVAILABLE')",
            screening,screen,extra);
        return extra;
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


    @Test
    void holdExpiryHonors599600And601SecondBoundaries() {
        long beforeScreening=schedule();
        long atScreening=schedule();
        long afterScreening=schedule();
        long customerId=customer();

        var before=holds.create(customerId,beforeScreening,List.of(seat));
        var at=holds.create(customerId,atScreening,List.of(seat));
        var after=holds.create(customerId,afterScreening,List.of(seat));

        db.update("UPDATE seat_hold SET created_at=now()-interval '599 seconds', expires_at=now()+interval '1 second' WHERE hold_id=?",before.holdId());
        db.update("UPDATE seat_hold SET created_at=now()-interval '600 seconds', expires_at=now() WHERE hold_id=?",at.holdId());
        db.update("UPDATE seat_hold SET created_at=now()-interval '601 seconds', expires_at=now()-interval '1 second' WHERE hold_id=?",after.holdId());

        holds.seats(beforeScreening);
        holds.seats(atScreening);
        holds.seats(afterScreening);

        assertEquals("ACTIVE",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,before.holdId()));
        assertEquals("HELD",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,beforeScreening,seat));
        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,at.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,atScreening,seat));
        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,after.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,afterScreening,seat));
    }

    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void replacingExpiredHoldCommitsExpiryAndReleasesInventory() {
        long screening=schedule();
        long secondSeat=addSeatToScreening(screening,"A2");
        long customerId=customer();
        var original=holds.create(customerId,screening,List.of(seat));
        db.update("UPDATE seat_hold SET created_at=now()-interval '601 seconds', expires_at=now()-interval '1 second' WHERE hold_id=?",original.holdId());

        assertThrows(ResponseStatusException.class,
            ()->holds.replace(customerId,original.holdId(),List.of(secondSeat)));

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

        assertThrows(ResponseStatusException.class,
            ()->holds.replace(customerId,original.holdId(),List.of(secondSeat)));

        assertEquals("EXPIRED",db.queryForObject("SELECT status FROM seat_hold WHERE hold_id=?",String.class,original.holdId()));
        assertEquals("RELEASED",db.queryForObject("SELECT status FROM hold_line WHERE hold_id=?",String.class,original.holdId()));
        assertEquals("AVAILABLE",db.queryForObject("SELECT state FROM screening_seat WHERE screening_id=? AND seat_id=?",String.class,screening,seat));
    }

}
