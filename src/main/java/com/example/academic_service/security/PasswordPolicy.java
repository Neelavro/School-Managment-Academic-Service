package com.example.academic_service.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Set;

/**
 * The one rule for every password somebody chooses: at least 10 characters, with a letter and a number,
 * not a well-known password, and not built around the person's own phone number or student ID.
 * Existing passwords keep working; the rule applies the next time one is set.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    /** BCrypt only reads the first 72 bytes. */
    private static final int MAX_BYTES = 72;

    private static final Set<String> COMMON_WORDS = Set.of(
            "password", "passw0rd", "p@ssword", "p@ssw0rd", "qwerty", "qwertyuiop", "1q2w3e4r", "1q2w3e4r5t",
            "admin", "administrator", "welcome", "letmein", "iloveyou", "abc", "abcd", "abcdef", "school", "student", "teacher");

    private PasswordPolicy() {}

    /** Throws a 400 saying what to change when the password is too weak. */
    public static void check(String password, String... ownIdentifiers) {
        String problem = problem(password, ownIdentifiers);
        if (problem != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, problem);
    }

    static String problem(String password, String... ownIdentifiers) {
        if (password == null || password.trim().length() < MIN_LENGTH)
            return "Password must be at least " + MIN_LENGTH + " characters";
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_BYTES)
            return "Password is too long";
        if (password.chars().noneMatch(Character::isLetter) || password.chars().noneMatch(Character::isDigit))
            return "Password must include a letter and a number";
        String lower = password.toLowerCase(Locale.ROOT);
        // "password123", "Admin@2026": a common word with only digits and symbols around it.
        if (COMMON_WORDS.contains(lower) || COMMON_WORDS.contains(lower.replaceAll("^[^a-z]+|[^a-z]+$", "")))
            return "That password is too easy to guess. Please choose another one";
        for (String id : ownIdentifiers) {
            if (id != null && id.trim().length() >= 5 && lower.contains(id.trim().toLowerCase(Locale.ROOT)))
                return "Password must not contain your phone number or ID";
        }
        return null;
    }
}
