package com.nsu.capstone.global.validation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MaxUtf8BytesValidatorTest {

    private final MaxUtf8BytesValidator validator = new MaxUtf8BytesValidator();

    @MaxUtf8Bytes(72)
    private String sample;

    @BeforeEach
    void setUp() throws NoSuchFieldException {
        validator.initialize(getClass().getDeclaredField("sample").getAnnotation(MaxUtf8Bytes.class));
    }

    @Test
    void nullPasses() {
        assertTrue(validator.isValid(null, null));
    }

    @Test
    void countsUtf8BytesNotCharacters() {
        assertTrue(validator.isValid("A".repeat(72), null));
        assertFalse(validator.isValid("A".repeat(73), null));
        assertTrue(validator.isValid("가".repeat(24), null));
        assertFalse(validator.isValid("가".repeat(25), null));
        assertTrue(validator.isValid("😀".repeat(18), null));
        assertFalse(validator.isValid("😀".repeat(19), null));
    }
}
