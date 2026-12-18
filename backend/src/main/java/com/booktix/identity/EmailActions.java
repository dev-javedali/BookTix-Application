package com.booktix.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/auth/email")
public class EmailActions {
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final ObjectMapper mapper;
    private final SecureRandom random = new SecureRandom();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    @Value("${RESEND_API_KEY:}") private String key;
    @Value("${BOOKTIX_MAIL_FROM:}") private String sender;
    @Value("${BOOKTIX_WEB_ORIGIN:}") private String origin;

    public EmailActions(JdbcTemplate db, PasswordEncoder encoder, ObjectMapper mapper) {
        this.db=db;
        this.encoder=encoder;
        this.mapper=mapper;
    }

    public record Request(@NotBlank @Email @Size(max=254) String email, boolean reset) {}
    public record Link(@NotBlank @Pattern(regexp="[a-zA-Z0-9_-]{43}") String token,
                       @Size(min=12,max=72) String password) {}

    private byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    @PostMapping("/request")
    @Transactional
    public ApiResponse<Void> request(@RequestBody @Valid Request input) {
        if (key.isBlank() || sender.isBlank() || !origin.startsWith("https://"))
            throw unavailable();
        byte[] bytes=new byte[32];
        random.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String email=AccountService.normalizeEmail(input.email());
        int count=db.update(input.reset() ? """
            UPDATE account SET reset_hash=?,reset_sent=now()
            WHERE email_key=? AND role='CUSTOMER' AND status='ACTIVE'
              AND (reset_sent IS NULL OR reset_sent<now()-interval '1 minute')
            """ : """
            UPDATE account SET verification_hash=?,verification_sent=now()
            WHERE email_key=? AND role='CUSTOMER' AND status='ACTIVE' AND email_verified_at IS NULL
              AND (verification_sent IS NULL OR verification_sent<now()-interval '1 minute')
            """,digest(token),email);
        if(count==1) send(email,input.reset(),token);
        return ApiResponse.ok("If eligible, check your inbox for a link valid for 30 minutes.",null);
    }

    private void send(String email, boolean reset, String token) {
        String title=reset?"Reset your BookTix password":"Verify your BookTix email";
        String url=origin+"/email#"+(reset?"reset":"verify")+"="+token;
        try {
            var body=mapper.writeValueAsString(Map.of("from",sender,"to",List.of(email),"subject",title,
                    "text",title+" within 30 minutes. Open "+url+"\nIgnore this message if you did not request it."));
            var request=HttpRequest.newBuilder(URI.create("https://api.resend.com/emails"))
                    .timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+key)
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            int status=client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
            if(status/100!=2) throw unavailable();
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch(java.io.IOException e) { throw unavailable(); }
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Email delivery is unavailable.");
    }

    @PostMapping("/complete")
    @Transactional
    public ApiResponse<Void> complete(@RequestBody @Valid Link input) {
        if(input.password()==null) {
            if(db.update("""
                UPDATE account SET email_verified_at=now(),verification_hash=NULL
                WHERE verification_hash=? AND verification_sent>now()-interval '30 minutes'
                  AND role='CUSTOMER' AND status='ACTIVE'
                """,digest(input.token()))!=1) throw new InvalidCredentialsException();
        } else {
            if(input.password().isBlank() || input.password().getBytes(StandardCharsets.UTF_8).length>72)
                throw new InvalidPasswordException();
            var ids=db.queryForList("""
                SELECT account_id FROM account WHERE reset_hash=? AND reset_sent>now()-interval '30 minutes'
                    AND role='CUSTOMER' AND status='ACTIVE' FOR UPDATE
                """,Long.class,digest(input.token()));
            if(ids.size()!=1) throw new InvalidCredentialsException();
            db.update("""
                UPDATE account SET password_hash=?,reset_hash=NULL,failed_logins=0,failure_window=NULL,updated_at=now()
                WHERE account_id=?
                """,encoder.encode(input.password()),ids.getFirst());
            db.update("UPDATE session SET revoked_at=now() WHERE account_id=? AND revoked_at IS NULL",ids.getFirst());
        }
        return ApiResponse.ok("Email action completed",null);
    }
}
