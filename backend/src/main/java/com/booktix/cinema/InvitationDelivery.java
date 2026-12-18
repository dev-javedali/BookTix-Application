package com.booktix.cinema;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

@Component
public class InvitationDelivery {
    record Invitation(long actor,long recipient,String email,String token) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final String endpoint;
    private final String key;
    private final String sender;

    InvitationDelivery(JdbcTemplate db, ObjectMapper json,
            @Value("${BOOKTIX_MAIL_ENDPOINT:}") String endpoint,
            @Value("${BOOKTIX_MAIL_KEY:}") String key,
            @Value("${BOOKTIX_MAIL_FROM:}") String sender) {
        this.db=db;
        this.json=json;
        this.endpoint=endpoint;
        this.key=key;
        this.sender=sender;
    }

    // Keep provider failures separate from the committed invitation and account state.
    @TransactionalEventListener
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void deliver(Invitation invitation) {
        String outcome="NOT_CONFIGURED";
        if (!endpoint.isBlank() && !sender.isBlank() && !key.isBlank()) {
            outcome="FAILED";
            try (var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
                URI uri=URI.create(endpoint);
                if (!"https".equalsIgnoreCase(uri.getScheme())) throw new IllegalArgumentException();
                var body=Map.of("from",sender,"to",List.of(invitation.email),
                        "subject","Your BookTix Branch Admin invitation",
                        "text","Open Account and accept your Branch Admin invitation within 24 hours. Your code is "
                                +invitation.token);
                var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6))
                        .header("Authorization","Bearer "+key).header("Content-Type","application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
                int status=client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status>=200 && status<300) outcome="ACCEPTED";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (java.io.IOException | RuntimeException e) {
                // Provider exceptions may contain the invitation or credentials.
                outcome="FAILED";
            }
        }
        db.update("""
                INSERT INTO audit_event(actor_id,action,target_type,target_id,outcome)
                VALUES (?,'INVITATION_EMAIL','ADMIN',?,?)
                """,invitation.actor,Long.toString(invitation.recipient),outcome);
    }
}
