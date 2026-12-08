package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;

/** 다른 모듈이 쓰는 읽기 창구(ADR profile_image/00 R). */
@Import(StatementCountingConfiguration.class)
class ProfileImagesIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @Autowired
    private ProfileImages profileImages;

    @Autowired
    private StatementLog statements;

    @Test
    void 자기_이미지가_있으면_그_객체의_서명_주소를_준다() {
        String key = insertImage(artist);
        changeStatus(artist, "SUSPENDED");

        assertThat(profileImages.mine(token(artist)))
                .hasValueSatisfying(url -> assertThat(url.value()).contains(key).contains("X-Amz-Signature="));
        assertThat(profileImages.mine(token(partner))).isEmpty();
    }

    private static Jwt token(User user) {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(user.getId().toString())
                .build();
    }
}
