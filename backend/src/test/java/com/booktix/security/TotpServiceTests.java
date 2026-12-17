package com.booktix.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class TotpServiceTests {

    private final TotpService totpService =
        new TotpService("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");

    @Test
    void verifiesRfc6238SixDigitTotpCode() {
        assertTrue(totpService.verify(
            "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
            "287082",
            Instant.ofEpochSecond(59)));
    }

    @Test
    void rejectsIncorrectOrMalformedTotpCode() {
        String secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        assertFalse(totpService.verify(secret, "000000", Instant.ofEpochSecond(59)));
        assertFalse(totpService.verify(secret, "12x456", Instant.ofEpochSecond(59)));
    }

    @Test
    void encryptsAndDecryptsAuthenticatorSecrets() {
        String secret = "JBSWY3DPEHPK3PXP";
        byte[] ciphertext = totpService.encrypt(secret);
        assertFalse(new String(ciphertext, java.nio.charset.StandardCharsets.UTF_8).contains(secret));
        assertEquals(secret, totpService.decrypt(ciphertext));
    }
}
