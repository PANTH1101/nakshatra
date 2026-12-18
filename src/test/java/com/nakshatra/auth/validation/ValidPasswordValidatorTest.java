package com.nakshatra.auth.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ValidPasswordValidatorTest {

    private final ValidPasswordValidator validator = new ValidPasswordValidator();

    @Test
    void acceptsValidPasswordsUpTo72Utf8Bytes() {
        assertThat(validator.isValid("Abcdef1!", null)).isTrue();
        // Exactly 72 ASCII bytes
        assertThat(validator.isValid("Aa1!" + "a".repeat(68), null)).isTrue();
    }

    @Test
    void rejectsPasswordsExceeding72Utf8BytesIncludingMultibyteCharacters() {
        // 73 ASCII bytes
        assertThat(validator.isValid("Aa1!" + "a".repeat(69), null)).isFalse();
        // 22 chars total (< 72 chars), but 20 * 4-byte emoji + 4 ASCII = 84 UTF-8 bytes > 72
        String multibyte = "Aa1!" + "\uD83D\uDE00".repeat(20);
        assertThat(multibyte.length()).isLessThan(72);
        assertThat(validator.isValid(multibyte, null)).isFalse();
    }

    @Test
    void rejectsBlankTooShortOrMissingComplexity() {
        assertThat(validator.isValid(null, null)).isFalse();
        assertThat(validator.isValid("   ", null)).isFalse();
        assertThat(validator.isValid("Aa1!abc", null)).isFalse();
        assertThat(validator.isValid("alllowercase1!", null)).isFalse();
        assertThat(validator.isValid("ALLUPPERCASE1!", null)).isFalse();
        assertThat(validator.isValid("NoDigitsHere!!", null)).isFalse();
        assertThat(validator.isValid("NoSpecialChar1", null)).isFalse();
    }
}
