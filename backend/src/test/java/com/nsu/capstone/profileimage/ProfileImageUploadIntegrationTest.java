package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.identity.domain.User;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

/** 올리기는 실제 Tomcat의 multipart 파싱과 LocalStack으로 확인한다(ADR profile_image/00 P). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProfileImageUploadIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @LocalServerPort
    private int port;

    @Test
    void 처음_올리면_다시_그린_JPEG를_저장하고_행을_만든다() {
        ResponseEntity<String> response = upload(artist, photo(1024, 768));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(imageKeys(artist)).hasSize(1);
        String key = imageKeys(artist).getFirst();
        assertThat(storedKeys()).containsExactly(key);
        HeadObjectResponse object = S3.headObject(request -> request.bucket(BUCKET).key(key));
        assertThat(object.contentType()).isEqualTo("image/jpeg");
        assertThat(object.cacheControl()).isEqualTo("private, no-cache");
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT width, height, byte_size FROM profile_images WHERE user_id = ?", artist.getId()))
                .containsEntry("width", 512)
                .containsEntry("height", 384)
                .containsEntry("byte_size", object.contentLength().intValue());
        // 확정된 키는 삭제 대기열에 남지 않는다
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 다시_올리면_키를_바꾸고_응답_전에_옛_객체를_지운다() {
        upload(artist, photo(64, 64));
        String oldKey = imageKeys(artist).getFirst();

        assertThat(upload(artist, photo(64, 64)).getStatusCode().value()).isEqualTo(200);

        String newKey = imageKeys(artist).getFirst();
        assertThat(newKey).isNotEqualTo(oldKey);
        assertThat(storedKeys()).containsExactly(newKey);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM profile_image_deletions WHERE deleted_at IS NOT NULL", String.class))
                .containsExactly(oldKey);
    }

    @Test
    void 정지된_계정은_403이고_저장소에_아무것도_올리지_않는다() {
        changeStatus(artist, "SUSPENDED");

        ResponseEntity<String> response = upload(artist, photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody()).contains("ACCESS_DENIED");
        assertThat(storedKeys()).isEmpty();
        assertThat(queuedKeys()).isEmpty();
    }

    static byte[] photo(int width, int height) {
        return ProfileImageCodecTest.encode(ProfileImageCodecTest.filled(width, height, Color.BLUE), "png");
    }

    ResponseEntity<String> upload(User caller, byte[] file) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("image", attachment(file));
        return send(caller, body);
    }

    static ByteArrayResource attachment(byte[] file) {
        return new ByteArrayResource(file) {
            @Override
            public String getFilename() {
                return "me.png";
            }
        };
    }

    ResponseEntity<String> send(User caller, MultiValueMap<String, Object> body) {
        return RestClient.create("http://localhost:" + port)
                .method(HttpMethod.PUT)
                .uri("/api/v1/me/profile-image")
                .header("Authorization", bearer(caller))
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .headers(response.getHeaders())
                        .body(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }
}
