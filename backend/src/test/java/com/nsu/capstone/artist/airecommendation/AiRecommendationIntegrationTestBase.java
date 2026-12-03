package com.nsu.capstone.artist.airecommendation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.ResultActions;

abstract class AiRecommendationIntegrationTestBase extends EventIntegrationTestBase {

    static final String PATH = "/api/v1/me/ai-recommendation";

    protected User artist;

    @BeforeEach
    void createArtist() {
        artist = newUser(UserRole.ARTIST, "artist@example.com");
    }

    ResultActions getSetting(User caller) throws Exception {
        return mockMvc.perform(get(PATH).header("Authorization", bearer(caller)));
    }
}
