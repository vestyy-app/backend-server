package com.vestyy.backend.service.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EmailPinCodec {
    private static final SecureRandom RANDOM = new SecureRandom();

    @Value("${cognito.client-secret}")
    private String secret;

    /**
     * Generates a cryptographically random, zero-padded six-digit email PIN.
     *
     * @return six decimal digits, including any leading zeroes
     */
    public String generate() {
        return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
    }

    /**
     * Hashes a PIN with HMAC-SHA256, binding it to its record ID using the configured secret.
     *
     * @param id PIN record ID
     * @param pin plaintext PIN
     * @return hexadecimal keyed hash for storage
     * @throws IllegalStateException if the MAC cannot be initialized
     */
    public String hash(UUID id, String pin) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((id + ":" + pin).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot hash email PIN", failure);
        }
    }

    /**
     * Checks a supplied PIN against its stored hash using a constant-time digest comparison.
     *
     * @param id PIN record ID used to compute the stored hash
     * @param hash stored hexadecimal keyed hash
     * @param pin supplied plaintext PIN
     * @return true if the supplied PIN produces the stored hash
     */
    public boolean matches(UUID id, String hash, String pin) {
        return MessageDigest.isEqual(
                hash.getBytes(StandardCharsets.UTF_8), hash(id, pin).getBytes(StandardCharsets.UTF_8));
    }
}
