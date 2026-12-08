package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/** 05·09 응답의 profileImageUrl(계약 16 §5·§6, ADR profile_image/00 R6). */
class ProfileImageInProfileResponsesIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    private static final String PARTNER_PROFILE = "/api/v1/me/event-partner-profile";

    @MockitoSpyBean
    private ProfileImageStore objectStore;

    /** 프로필이 users를 참조하므로 다른 테스트의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteProfiles() {
        jdbcTemplate.update("DELETE FROM event_partner_profiles");
        jdbcTemplate.update("DELETE FROM artist_profiles");
    }

    @Test
    void ARTIST는_자기_프로필_조회에서_이미지_주소를_받는다() throws Exception {
        String key = insertImage(artist);

        mockMvc.perform(get("/api/v1/me/artist-profile").header("Authorization", bearer(artist)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.updatedAt").value((Object) null))
                .andExpect(jsonPath("$.profileImageUrl").value(containsString(key)));
    }

    @Test
    void EVENT_PARTNER는_아티스트_프로필_열람에서_그_아티스트의_이미지_주소를_받는다() throws Exception {
        String key = insertImage(artist);
        insertImage(partner);

        mockMvc.perform(get("/api/v1/artists/{id}/profile", artist.getId()).header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileImageUrl").value(containsString(key)));
    }

    @Test
    void ARTIST_프로필_수정_응답에도_이미지_주소가_있다() throws Exception {
        String key = insertImage(artist);

        mockMvc.perform(put("/api/v1/me/artist-profile")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name": "노을밴드", "artistTypes": ["BAND"], "genres": ["ROCK"], "regionCodes": ["11"]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("노을밴드"))
                .andExpect(jsonPath("$.profileImageUrl").value(containsString(key)));
    }

    @Test
    void 글_프로필을_지워도_이미지는_남는다() throws Exception {
        insertImage(artist);
        insertImage(partner);

        mockMvc.perform(delete("/api/v1/me/artist-profile").header("Authorization", bearer(artist)))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete(PARTNER_PROFILE).header("Authorization", bearer(partner)))
                .andExpect(status().isNoContent());

        assertThat(imageKeys(artist)).hasSize(1);
        assertThat(imageKeys(partner)).hasSize(1);
    }

    @Test
    void 이미지_주소를_만들지_못해도_프로필_응답은_200이고_주소만_null이다() throws Exception {
        insertImage(artist);
        insertImage(partner);
        doThrow(SdkClientException.create("자격 증명을 얻지 못했다")).when(objectStore).presign(anyString(), any());

        for (var request : List.of(
                get("/api/v1/me/artist-profile").header("Authorization", bearer(artist)),
                get("/api/v1/artists/{id}/profile", artist.getId()).header("Authorization", bearer(partner)),
                get(PARTNER_PROFILE).header("Authorization", bearer(partner)))) {
            mockMvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.regionCodes").isEmpty())
                    .andExpect(jsonPath("$.profileImageUrl").value((Object) null));
        }
    }

    @Test
    void EVENT_PARTNER_프로필_수정_응답에도_이미지_주소가_있다() throws Exception {
        String key = insertImage(partner);

        mockMvc.perform(put(PARTNER_PROFILE)
                        .header("Authorization", bearer(partner))
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name": "김담당", "eventTypes": ["CAMPUS_EVENT"], "regionCodes": ["11"]}"""))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.name").value("김담당"))
                .andExpect(jsonPath("$.profileImageUrl").value(containsString(key)));
    }

    @Test
    void EVENT_PARTNER는_글_프로필이_없어도_자기_이미지_주소를_받는다() throws Exception {
        String key = insertImage(partner);

        mockMvc.perform(get(PARTNER_PROFILE).header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.name").value((Object) null))
                .andExpect(jsonPath("$.updatedAt").value((Object) null))
                .andExpect(jsonPath("$.profileImageUrl").value(containsString(key)));
    }
}
