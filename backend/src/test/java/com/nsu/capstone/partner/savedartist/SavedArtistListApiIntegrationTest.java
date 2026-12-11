package com.nsu.capstone.partner.savedartist;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

/** 목록 API(계약 18 §2, §10 "목록 API"). */
class SavedArtistListApiIntegrationTest extends SavedArtistIntegrationTestBase {

    @Test
    void 빈_목록() throws Exception {
        list(partner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
    }
}
