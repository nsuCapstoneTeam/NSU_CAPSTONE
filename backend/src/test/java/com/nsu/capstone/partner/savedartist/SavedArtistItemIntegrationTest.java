package com.nsu.capstone.partner.savedartist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.profileimage.ProfileImageStorageIntegrationTestBase;
import com.nsu.capstone.trust.profile.application.VerificationReader;
import com.nsu.capstone.trust.profile.domain.VerificationItem;
import com.nsu.capstone.trust.profile.domain.VerificationType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

/** 목록 항목의 내용(계약 18 §2.2, §10 목록 API "항목"). 이미지 저장소를 켠 설정이다. */
class SavedArtistItemIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @MockitoBean
    VerificationReader verificationReader;

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM saved_artists");
        jdbcTemplate.update("DELETE FROM artist_profiles");
    }

    @Test
    void 항목_artist는_09_열람_응답의_같은_필드와_같고_trustProfile은_01_조회_응답_전체와_같다() throws Exception {
        mockMvc.perform(put("/api/v1/me/artist-profile")
                        .header("Authorization", bearer(artist))
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name": "노을밴드", "bio": "소개", "artistTypes": ["BAND", "SOLO"], "genres": ["ROCK", "POP"],
                                 "regionCodes": ["26", "11"], "feeMin": 500000, "feeMax": 1500000}"""))
                .andExpect(status().isOk());
        insertImage(artist);
        Mockito.when(verificationReader.findVerifiedByArtistIds(any()))
                .thenReturn(Map.of(artist.getId(), List.of(new VerificationItem(VerificationType.IDENTITY, null))));
        saveRow(partner, artist);

        JsonNode profile = json(get("/api/v1/artists/{id}/profile", artist.getId()));
        JsonNode trustProfile = json(get("/api/v1/artists/{artistId}/trust-profile", artist.getId()));
        JsonNode item = json(get("/api/v1/me/saved-artists")).get("items").get(0);

        JsonNode card = item.get("artist");
        assertThat(card.propertyNames())
                .containsExactlyInAnyOrder(
                        "name", "profileImageUrl", "artistTypes", "genres", "regionCodes", "feeMin", "feeMax");
        for (String field : List.of("name", "artistTypes", "genres", "regionCodes", "feeMin", "feeMax")) {
            assertThat(card.get(field)).as(field).isEqualTo(profile.get(field));
        }
        // 서명 주소는 만든 시각이 들어가므로 쿼리 앞의 객체 주소로 비교한다
        assertThat(withoutQuery(card.get("profileImageUrl"))).isEqualTo(withoutQuery(profile.get("profileImageUrl")));
        assertThat(item.get("trustProfile")).isEqualTo(trustProfile);
        assertThat(trustProfile.get("verifications")).isNotEmpty();
    }

    @Test
    void 프로필_없음_프로필이_없는_ACTIVE_아티스트도_나오고_빈_값의_키가_모두_있다() throws Exception {
        saveRow(partner, artist);

        JsonNode card =
                json(get("/api/v1/me/saved-artists")).get("items").get(0).get("artist");

        assertThat(card.propertyNames())
                .containsExactlyInAnyOrder(
                        "name", "profileImageUrl", "artistTypes", "genres", "regionCodes", "feeMin", "feeMax");
        for (String field : List.of("name", "profileImageUrl", "feeMin", "feeMax")) {
            assertThat(card.get(field).isNull()).as(field).isTrue();
        }
        for (String field : List.of("artistTypes", "genres", "regionCodes")) {
            assertThat(card.get(field).isArray() && card.get(field).isEmpty())
                    .as(field)
                    .isTrue();
        }
    }

    @Test
    void 이미지_주소를_만들지_못하면_그_항목의_profileImageUrl만_null이고_200이다() throws Exception {
        insertImage(artist);
        saveRow(partner, artist);
        // 서명에 쓸 자격 증명을 얻지 못하는 상황. 다음 테스트 전에 기반 클래스가 다시 넣는다
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");

        JsonNode item = json(get("/api/v1/me/saved-artists")).get("items").get(0);

        assertThat(item.get("artist").get("profileImageUrl").isNull()).isTrue();
        assertThat(item.get("artistId").asString()).isEqualTo(artist.getId().toString());
        assertThat(item.get("trustProfile").isObject()).isTrue();
    }

    private JsonNode json(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return objectMapper.readTree(mockMvc.perform(request.header("Authorization", bearer(partner)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private static String withoutQuery(JsonNode url) {
        assertThat(url.isString()).as("이미지 주소가 있다").isTrue();
        return url.asString().substring(0, url.asString().indexOf('?'));
    }

    private void insertImage(User owner) {
        jdbcTemplate.update(
                "INSERT INTO profile_images (user_id, object_key, width, height, byte_size, updated_at)"
                        + " VALUES (?, ?, 1, 1, 1, now())",
                owner.getId(),
                "private/profile-images/" + UUID.randomUUID());
    }

    private void saveRow(User eventPartner, User savedArtist) {
        jdbcTemplate.update(
                "INSERT INTO saved_artists (event_partner_id, artist_id, saved_at) VALUES (?, ?, now())",
                eventPartner.getId(),
                savedArtist.getId());
    }
}
