package com.nakshatra.auth.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Enforces the shared Nakshatra password policy including BCrypt's 72-byte UTF-8 input limit.
 */
public class ValidPasswordValidator implements ConstraintValidator<ValidPassword, String> {

    private static final int MIN_BYTES = 8;
    private static final int MAX_BCRYPT_BYTES = 72;
    private static final Pattern COMPLEXITY_PATTERN =
            Pattern.compile("^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).+$");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return false;
        }
        int utf8Length = value.getBytes(StandardCharsets.UTF_8).length;
        if (utf8Length < MIN_BYTES || utf8Length > MAX_BCRYPT_BYTES) {
            return false;
        }
        return COMPLEXITY_PATTERN.matcher(value).matches();
    }
}
