package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.partner.profile.application.EventPartnerProfileService;
import com.nsu.capstone.partner.profile.application.ProfileContent;
import com.nsu.capstone.verification.externalaccount.application.ConnectRequest;
import com.nsu.capstone.verification.externalaccount.application.ExternalAccountService;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountProvider;
import com.nsu.capstone.verification.externalaccount.provider.ProviderProfile;
import com.nsu.capstone.verification.externalaccount.redis.ProfileCache;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 계정 행을 잠그지 않던 쓰기가 탈퇴한 계정의 데이터를 되살리지 않는다(ADR authentication/02 D3, Verification). */
@TestPropertySource(
        properties = {
            "external-account.spotify.enabled=true",
            "external-account.spotify.client-id=spotify-client",
            "external-account.spotify.client-secret=spotify-secret"
        })
class WithdrawalWriteOverlapIntegrationTest extends WithdrawalOverlapTestBase {

    private static final String SPOTIFY_ID = "4Z8W4fKeB5YxbusRsdQVPb";

    @MockitoSpyBean
    private EventRepository eventRepository;

    @Autowired
    private EventPartnerProfileService profileService;

    @Autowired
    private ExternalAccountService externalAccountService;

    @Autowired
    private ProfileCache profileCache;

    @Test
    void 행사_등록_중에_탈퇴가_먼저_커밋하면_403이고_행사가_남지_않는다() throws Exception {
        Future<Integer> registration = writeDuringWithdrawal(
                partner,
                () -> register(partner, validBody()).andReturn().getResponse().getStatus());

        assertThat(registration.get()).isEqualTo(403);
        assertThat(count("events", "event_partner_id", partner)).isZero();
    }

    @Test
    void 같은_키_충돌_뒤_탈퇴로_키가_사라졌으면_500이_아니라_403이다() throws Exception {
        String key = java.util.UUID.randomUUID().toString();
        register(partner, validBody(), key).andExpect(status().isCreated());
        // 충돌 뒤 다시 찾을 때는 탈퇴가 키를 비운 뒤라서 행을 찾지 못하는 상황
        doReturn(Optional.empty()).when(eventRepository).findByEventPartnerIdAndIdempotencyKey(any(), any());

        register(partner, validBody(), key)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void 행사_등록이_먼저면_탈퇴가_기다렸다가_그_행사를_지운다() throws Exception {
        int status = withdrawalDuringWrite(
                partner,
                "events",
                () -> register(partner, validBody()).andReturn().getResponse().getStatus());

        assertThat(status).isEqualTo(201);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM events WHERE event_partner_id = ? AND deleted_at IS NULL",
                        Long.class,
                        partner.getId()))
                .isZero();
    }

    @Test
    void 담당자_프로필_저장_중에_탈퇴가_먼저_커밋하면_거절하고_행이_없다() throws Exception {
        Future<Object> save = writeDuringWithdrawal(partner, () -> profileService.save(partner.getId(), profile()));

        assertThatThrownBy(save::get)
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(count("event_partner_profiles", "user_id", partner)).isZero();
    }

    @Test
    void 담당자_프로필_저장이_먼저면_탈퇴가_그_행을_지운다() throws Exception {
        withdrawalDuringWrite(partner, "event_partner_profiles", () -> profileService.save(partner.getId(), profile()));

        assertThat(count("event_partner_profiles", "user_id", partner)).isZero();
    }

    @Test
    void 외부_계정_연결_중에_탈퇴가_먼저_커밋하면_거절하고_연결과_감사_기록이_없다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        cacheSpotifyArtist();

        Future<Object> connect = writeDuringWithdrawal(artist, () -> connectSpotify(artist));

        assertThatThrownBy(connect::get)
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThat(count("external_accounts", "artist_id", artist)).isZero();
        assertThat(count("external_account_audit_events", "artist_id", artist)).isZero();
    }

    @Test
    void 외부_계정_연결이_먼저면_탈퇴가_교착_없이_연결과_감사_기록을_지운다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");
        cacheSpotifyArtist();

        withdrawalDuringWrite(artist, "external_accounts", () -> connectSpotify(artist));

        assertThat(count("external_accounts", "artist_id", artist)).isZero();
        assertThat(count("external_account_audit_events", "artist_id", artist)).isZero();
    }

    @Test
    void AI_분석_동의_저장_중에_탈퇴가_먼저_커밋하면_401이_아닌_403이고_동의_행이_없다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        Future<Integer> turnOn = writeDuringWithdrawal(artist, () -> turnOnAiRecommendation(artist));

        assertThat(turnOn.get()).isEqualTo(403);
        assertThat(count("ai_analysis_consents", "artist_id", artist)).isZero();
    }

    @Test
    void AI_분석_동의_저장이_먼저면_탈퇴가_교착_없이_기다렸다가_동의_행을_지운다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "artist@example.com");

        int status = withdrawalDuringWrite(artist, "ai_analysis_consents", () -> turnOnAiRecommendation(artist));

        assertThat(status).isEqualTo(200);
        assertThat(count("ai_analysis_consents", "artist_id", artist)).isZero();
        assertThat(count("ai_recommendation_revisions", "artist_id", artist)).isZero();
    }

    private int turnOnAiRecommendation(User artist) throws Exception {
        return mockMvc.perform(put("/api/v1/me/ai-recommendation")
                        .header("Authorization", bearer(artist))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"consentVersion\": \"v1\", \"revision\": 0}"))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private void cacheSpotifyArtist() {
        profileCache.put(ExternalAccountProvider.SPOTIFY, "artist", SPOTIFY_ID, new ProviderProfile("밴드", null));
    }

    private Object connectSpotify(User artist) {
        return externalAccountService.connect(
                artist.getId(),
                new ConnectRequest.SpotifyConnect("https://open.spotify.com/artist/" + SPOTIFY_ID, null));
    }

    private static ProfileContent profile() {
        return new ProfileContent("담당자", null, null, List.of("CONCERT"), List.of());
    }
}
