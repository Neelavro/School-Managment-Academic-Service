package com.example.academic_service.security;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM for single database values. Stored form: {@code enc:v1:<base64(iv + ciphertext + tag)>}.
 * Without a key it stores plain text, so a school that has not set one works as before. Values without
 * the prefix are read back unchanged (rows written before encryption was switched on).
 */
public final class FieldCipher {

    public static final String PREFIX = "enc:v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile SecretKeySpec key;

    private FieldCipher() {}

    /** @param base64Key 32 random bytes in base64, or blank for no encryption */
    public static void configure(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            key = null;
            return;
        }
        byte[] raw = Base64.getDecoder().decode(base64Key.trim());
        if (raw.length != 32) throw new IllegalStateException("DATA_ENCRYPTION_KEY must be 32 bytes in base64");
        key = new SecretKeySpec(raw, "AES");
    }

    public static boolean enabled() {
        return key != null;
    }

    public static String encrypt(String plain) {
        SecretKeySpec k = key;
        if (plain == null || plain.isEmpty() || k == null) return plain;
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[IV_BYTES + body.length];
            System.arraycopy(iv, 0, out, 0, IV_BYTES);
            System.arraycopy(body, 0, out, IV_BYTES, body.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt a field", e);
        }
    }

    public static String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) return stored;
        SecretKeySpec k = key;
        if (k == null) throw new IllegalStateException("This value is encrypted but DATA_ENCRYPTION_KEY is not set");
        try {
            byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
            return new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not decrypt a field: wrong DATA_ENCRYPTION_KEY or damaged data", e);
        }
    }
}
