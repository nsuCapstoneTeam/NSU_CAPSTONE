package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MusicRevisionTest {

    @Test
    void rejectsAudioRevisionBelowOne() {
        assertThatThrownBy(() -> new MusicRevision(UUID.randomUUID(), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("audioRevision");
    }
}
