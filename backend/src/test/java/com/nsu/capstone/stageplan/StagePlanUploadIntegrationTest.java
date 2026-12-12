package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

/** 올리기는 실제 Tomcat의 multipart 파싱과 LocalStack으로 확인한다(계약 20 §2, ADR event_stage_plan/00 P). */
class StagePlanUploadIntegrationTest extends StagePlanUploadTestBase {

    @Test
    void 처음_올리면_다시_그린_JPEG를_저장하고_행을_만든다() throws Exception {
        UUID eventId = newEvent();

        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(4096, 1024));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(planKeys(eventId)).hasSize(1);
        String key = planKeys(eventId).getFirst();
        assertThat(storedKeys()).containsExactly(key);
        HeadObjectResponse object =
                S3.headObject(request -> request.bucket(BUCKET).key(key));
        assertThat(object.contentType()).isEqualTo("image/jpeg");
        assertThat(object.cacheControl()).isEqualTo("private, no-cache");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT byte_size FROM event_stage_plans WHERE event_id = ?", Integer.class, eventId))
                .isEqualTo(object.contentLength().intValue());
        var body = objectMapper.readTree(response.getBody()).get("stagePlan");
        assertThat(body.get("contentType").asString()).isEqualTo("image/jpeg");
        assertThat(body.get("byteSize").asInt())
                .isEqualTo(object.contentLength().intValue());
        assertThat(body.get("url").asString()).contains(key);
        // 확정된 키는 삭제 대기열에 남지 않는다
        assertThat(queuedKeys()).isEmpty();
    }

    @Test
    void 다시_올리면_키를_바꾸고_응답_전에_옛_객체를_지운다() throws Exception {
        UUID eventId = newEvent();
        upload(partner, eventId.toString(), photo(64, 64));
        String oldKey = planKeys(eventId).getFirst();

        assertThat(upload(partner, eventId.toString(), photo(64, 64))
                        .getStatusCode()
                        .value())
                .isEqualTo(200);

        String newKey = planKeys(eventId).getFirst();
        assertThat(newKey).isNotEqualTo(oldKey);
        assertThat(storedKeys()).containsExactly(newKey);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM event_stage_plan_deletions WHERE deleted_at IS NOT NULL", String.class))
                .containsExactly(oldKey);
    }
}
