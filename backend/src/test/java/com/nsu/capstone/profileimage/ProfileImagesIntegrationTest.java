package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;

/** 다른 모듈이 쓰는 읽기 창구(ADR profile_image/00 R). */
@Import(StatementCountingConfiguration.class)
class ProfileImagesIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @Autowired
    private ProfileImages profileImages;

    @Autowired
    private StatementLog statements;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void 자기_이미지가_있으면_그_객체의_서명_주소를_준다() {
        String key = insertImage(artist);
        changeStatus(artist, "SUSPENDED");

        assertThat(profileImages.mine(token(artist)))
                .hasValueSatisfying(url -> assertThat(url.value()).contains(key).contains("X-Amz-Signature="));
        assertThat(profileImages.mine(token(partner))).isEmpty();
    }

    @Test
    void 아티스트_목록은_ACTIVE_ARTIST의_이미지만_문장_하나로_읽는다() {
        User suspended = newUser(UserRole.ARTIST, "suspended@example.com");
        User withoutImage = newUser(UserRole.ARTIST, "empty@example.com");
        insertImage(artist);
        insertImage(suspended);
        insertImage(partner);
        changeStatus(suspended, "SUSPENDED");
        List<UUID> ids = new ArrayList<>(
                List.of(artist.getId(), suspended.getId(), partner.getId(), withoutImage.getId()));
        Stream.generate(UUID::randomUUID).limit(96).forEach(ids::add);
        statements.clear();

        Map<UUID, ProfileImageUrl> urls = profileImages.ofArtists(ids);

        assertThat(statements.count()).isEqualTo(1);
        assertThat(urls).containsOnlyKeys(artist.getId());
    }

    @Test
    void 아티스트_목록이_비면_DB를_읽지_않는다() {
        statements.clear();

        assertThat(profileImages.ofArtists(List.of())).isEmpty();

        assertThat(statements.count()).isZero();
    }

    @Test
    void 트랜잭션_안에서_부르면_실패한다() {
        assertThatThrownBy(() -> transaction.execute(status -> profileImages.mine(token(artist))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("프로필 이미지 주소는 트랜잭션 밖에서만 만든다");
        assertThatThrownBy(() -> transaction.execute(status -> profileImages.ofArtists(List.of(artist.getId()))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("프로필 이미지 주소는 트랜잭션 밖에서만 만든다");
    }

    private static Jwt token(User user) {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(user.getId().toString())
                .build();
    }
}
