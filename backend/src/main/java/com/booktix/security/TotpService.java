package com.booktix.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TotpService {

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private final String encryptionKey;

    public TotpService(
        @Value("${booktix.security.totp-encryption-key:}") String encryptionKey
    ) {
        this.encryptionKey = encryptionKey;
    }

    public boolean verify(String base32Secret, String submittedCode, Instant now) {
        if (submittedCode == null || !submittedCode.matches("\\d{6}")) {
            return false;
        }
        byte[] secret = decodeBase32(base32Secret);
        long counter = now.getEpochSecond() / 30;
        int matches = 0;
        for (long offset = -1; offset <= 1; offset++) {
            String expected = code(secret, counter + offset);
            matches |= constantTimeEquals(expected, submittedCode) ? 1 : 0;
        }
        return matches == 1;
    }

    public byte[] encrypt(String base32Secret) {
        byte[] secret = decodeBase32(base32Secret);
        byte[] nonce = new byte[12];
        new java.security.SecureRandom().nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, nonce));
            byte[] encrypted = cipher.doFinal(secret);
            ByteBuffer result = ByteBuffer.allocate(nonce.length + encrypted.length);
            return result.put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not encrypt authenticator secret", ex);
        }
    }

    public String decrypt(byte[] encryptedSecret) {
        if (encryptedSecret == null || encryptedSecret.length < 29) {
            throw new IllegalArgumentException("Invalid encrypted authenticator secret");
        }
        byte[] nonce = Arrays.copyOfRange(encryptedSecret, 0, 12);
        byte[] ciphertext = Arrays.copyOfRange(encryptedSecret, 12, encryptedSecret.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, nonce));
            return encodeBase32(cipher.doFinal(ciphertext));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not decrypt authenticator secret", ex);
        }
    }

    private SecretKeySpec encryptionKey() {
        try {
            byte[] key = Base64.getDecoder().decode(encryptionKey);
            if (key.length != 32) {
                throw new IllegalStateException("Authenticator encryption key must decode to 32 bytes");
            }
            return new SecretKeySpec(key, "AES");
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Authenticator encryption key must be Base64 encoded", ex);
        }
    }

    private static String code(byte[] secret, long counter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(counter).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                | ((hash[offset + 1] & 0xff) << 16)
                | ((hash[offset + 2] & 0xff) << 8)
                | (hash[offset + 3] & 0xff);
            return String.format(java.util.Locale.ROOT, "%06d", binary % 1_000_000);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not verify authenticator code", ex);
        }
    }

    private static boolean constantTimeEquals(String expected, String submitted) {
        return java.security.MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.US_ASCII),
            submitted.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] decodeBase32(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Authenticator secret is missing");
        }
        String normalized = value.replace("=", "").replaceAll("\\s", "")
            .toUpperCase(java.util.Locale.ROOT);
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char character : normalized.toCharArray()) {
            int digit = BASE32_ALPHABET.indexOf(character);
            if (digit < 0) {
                throw new IllegalArgumentException("Authenticator secret is not valid Base32");
            }
            buffer = (buffer << 5) | digit;
            bits += 5;
            if (bits >= 8) {
                output.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        byte[] result = output.toByteArray();
        if (result.length < 10) {
            throw new IllegalArgumentException("Authenticator secret is too short");
        }
        return result;
    }

    private static String encodeBase32(byte[] value) {
        StringBuilder encoded = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte item : value) {
            buffer = (buffer << 8) | (item & 0xff);
            bits += 8;
            while (bits >= 5) {
                encoded.append(BASE32_ALPHABET.charAt((buffer >> (bits - 5)) & 0x1f));
                bits -= 5;
            }
        }
        if (bits > 0) {
            encoded.append(BASE32_ALPHABET.charAt((buffer << (5 - bits)) & 0x1f));
        }
        return encoded.toString();
    }
}
