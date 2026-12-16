package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import com.nsu.capstone.StatementCountingConfiguration;
import com.nsu.capstone.StatementLog;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;

/** 다른 모듈이 쓰는 읽기 창구(ADR profile_image/00 R). */
@Import(StatementCountingConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ProfileImagesIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @Autowired
    private ProfileImages profileImages;

    @Autowired
    private StatementLog statements;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private DataSource dataSource;

    @MockitoSpyBean
    private ProfileImageTable table;

    @MockitoSpyBean
    private ProfileImageStore objectStore;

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
        List<UUID> ids =
                new ArrayList<>(List.of(artist.getId(), suspended.getId(), partner.getId(), withoutImage.getId()));
        Stream.generate(UUID::randomUUID).limit(96).forEach(ids::add);
        statements.clear();

        Map<UUID, ProfileImageUrl> urls = profileImages.ofArtists(ids);

        assertThat(statements.count()).isEqualTo(1);
        assertThat(urls).containsOnlyKeys(artist.getId());
    }

    @Test
    void 아티스트_목록을_연결_풀_크기보다_많이_읽어도_매번_이미지를_준다() throws SQLException {
        insertImage(artist);
        int poolSize = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();

        for (int call = 1; call <= poolSize + 1; call++) {
            assertThat(profileImages.ofArtists(List.of(artist.getId())))
                    .as("%d번째 조회", call)
                    .containsOnlyKeys(artist.getId());
        }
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

    @Test
    void 이미지_조회가_실패하면_빈_결과이고_오류를_한_번_남긴다(CapturedOutput output) {
        doThrow(new CannotGetJdbcConnectionException("연결을 얻지 못했다")).when(table).keyOf(any());
        doThrow(new QueryTimeoutException("시간 초과")).when(table).activeArtistKeys(any());

        assertThat(profileImages.mine(token(artist))).isEmpty();
        assertThat(profileImages.ofArtists(List.of(artist.getId()))).isEmpty();

        assertThat(output.getAll().split("프로필 이미지를 조회하지 못했다", -1)).hasSize(3);
    }

    @Test
    void 여러_이미지의_서명이_실패해도_오류는_호출에_한_번이고_키를_남기지_않는다(CapturedOutput output) {
        User other = newUser(UserRole.ARTIST, "other@example.com");
        String first = insertImage(artist);
        String second = insertImage(other);
        doThrow(SdkClientException.create("자격 증명을 얻지 못했다")).when(objectStore).presign(anyString(), any());

        assertThat(profileImages.ofArtists(List.of(artist.getId(), other.getId())))
                .isEmpty();

        assertThat(output.getAll().split("프로필 이미지 주소를 만들지 못했다", -1)).hasSize(2);
        assertThat(output.getAll()).contains("프로필 이미지 주소를 만들지 못했다: 2개").doesNotContain(first, second);
    }

    private static Jwt token(User user) {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(user.getId().toString())
                .build();
    }
}
