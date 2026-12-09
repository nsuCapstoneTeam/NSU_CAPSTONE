package com.nsu.capstone.global.validation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MaxUtf8BytesValidatorTest {

    private final MaxUtf8BytesValidator validator = new MaxUtf8BytesValidator();

    MaxUtf8BytesValidatorTest() {
        validator.initialize(new MaxUtf8Bytes() {
            @Override
            public int value() {
                return 72;
            }

            @Override
            public String message() {
                return "";
            }

            @Override
            public Class<?>[] groups() {
                return new Class<?>[0];
            }

            @SuppressWarnings("unchecked")
            @Override
            public Class<? extends jakarta.validation.Payload>[] payload() {
                return new Class[0];
            }

            @Override
            public Class<? extends java.lang.annotation.Annotation> annotationType() {
                return MaxUtf8Bytes.class;
            }
        });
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
