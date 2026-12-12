package com.nsu.capstone.verification.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.trust.profile.application.VerificationSource;
import com.nsu.capstone.trust.profile.infrastructure.CompositeVerificationReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * 계약 21 §10 "Trust Profile·배지와 분리". 증빙 확인을 희망해도 Trust Profile 응답과 {@code verifications}가 바뀌지 않는다. 기록 쪽은 runbook SQL로,
 * 희망 쪽은 HTTP로 만든다.
 */
class EvidenceVerificationWishSeparationIntegrationTest extends EvidenceVerificationIntegrationTestBase {

    private static final String WISHES = "/api/v1/me/evidence-verification-wishes/";
    private static final List<String> ALL_TYPES =
            List.of("BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY");

    @Autowired
    CompositeVerificationReader verificationReader;

    @Autowired
    ApplicationContext context;

    private EvidenceRunbook runbook;
    private User artist;

    @BeforeEach
    void setUp() {
        runbook = new EvidenceRunbook(jdbcTemplate);
        artist = newUser(UserRole.ARTIST, "wish-separation@example.com");
    }

    @AfterEach
    void deleteWishes() {
        jdbcTemplate.update("DELETE FROM evidence_verification_wishes");
    }

    @Test
    void 세_항목을_희망해도_Trust_Profile_응답_본문은_같고_verifications에_세_항목이_없다() throws Exception {
        String partnerBefore = trustProfileBody(partner);
        String selfBefore = trustProfileBody(artist);

        wishAll();

        assertThat(trustProfileBody(partner)).isEqualTo(partnerBefore);
        assertThat(trustProfileBody(artist)).isEqualTo(selfBefore);
        assertThat(verificationTypes(partner)).isEmpty();
    }

    @Test
    void 기록_하나와_함께_세_항목을_희망해도_verifications에는_그_기록_하나만_있다() throws Exception {
        runbook.record(uuidV7Generator.generate(), artist.getId(), "PERFORMANCE_PARTICIPATION", "evidence-operator");

        wishAll();

        assertThat(verificationTypes(partner)).containsExactly("PERFORMANCE_PARTICIPATION");
    }

    @Test
    void VerificationSource_빈_가운데_wish_패키지의_클래스가_없고_희망해도_합쳐_읽은_항목이_같다() throws Exception {
        Set<String> sourceClasses = new java.util.HashSet<>();
        context.getBeansOfType(VerificationSource.class)
                .values()
                .forEach(source -> sourceClasses.add(org.springframework.aop.support.AopUtils.getTargetClass(source)
                        .getName()));
        assertThat(sourceClasses)
                .isNotEmpty()
                .noneMatch(name -> name.startsWith("com.nsu.capstone.verification.evidence.wish."));

        var before = verificationReader.findVerifiedByArtistIds(List.of(artist.getId()));
        wishAll();

        assertThat(verificationReader.findVerifiedByArtistIds(List.of(artist.getId())))
                .isEqualTo(before);
    }

    private void wishAll() throws Exception {
        for (String type : ALL_TYPES) {
            mockMvc.perform(put(WISHES + type).header("Authorization", bearer(artist)))
                    .andExpect(status().isNoContent());
        }
    }

    private List<String> verificationTypes(User caller) throws Exception {
        List<String> types = new ArrayList<>();
        JsonNode verifications = objectMapper.readTree(trustProfileBody(caller)).get("verifications");
        verifications.forEach(item -> types.add(item.get("type").asString()));
        return types;
    }

    private String trustProfileBody(User caller) throws Exception {
        return mockMvc.perform(get("/api/v1/artists/{artistId}/trust-profile", artist.getId())
                        .header("Authorization", bearer(caller)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }
}
