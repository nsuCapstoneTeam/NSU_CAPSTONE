package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.application.EventService;
import com.nsu.capstone.global.image.ImageNormalizerTest;
import java.awt.Color;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

/** 올리기는 실제 Tomcat의 multipart 파싱과 LocalStack으로 확인한다(계약 20 §2, ADR event_stage_plan/00 P). */
class StagePlanUploadIntegrationTest extends StagePlanUploadTestBase {

    @Autowired
    EventService eventService;

    @Autowired
    StagePlanSweeper sweeper;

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
    void 응답은_저장하지_않는_머리글을_가진다() throws Exception {
        UUID eventId = newEvent();

        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void 파일_이름과_형식_머리글이_아니라_내용으로_가린다() throws Exception {
        UUID eventId = newEvent();
        byte[] pdf = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n".getBytes();

        ResponseEntity<String> disguised = uploadAs(partner, eventId.toString(), pdf, "stage.jpg", "image/jpeg");
        ResponseEntity<String> misnamed = uploadAs(
                partner,
                eventId.toString(),
                ImageNormalizerTest.encode(ImageNormalizerTest.filled(64, 64, Color.BLUE), "jpeg"),
                "stage.pdf",
                "application/pdf");

        assertThat(disguised.getStatusCode().value()).isEqualTo(400);
        assertThat(disguised.getBody()).contains("UNSUPPORTED_STAGE_PLAN_FORMAT");
        assertThat(misnamed.getStatusCode().value()).isEqualTo(200);
        assertThat(storedKeys()).hasSize(1);
    }

    @Test
    void 응답의_서명_주소로_저장한_JPEG를_받는다() throws Exception {
        UUID eventId = newEvent();
        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

        URI url = URI.create(objectMapper
                .readTree(response.getBody())
                .get("stagePlan")
                .get("url")
                .asString());
        HttpResponse<byte[]> image;
        try (HttpClient browser = HttpClient.newHttpClient()) {
            image = browser.send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.body())
                .isEqualTo(S3.getObjectAsBytes(request ->
                                request.bucket(BUCKET).key(planKeys(eventId).getFirst()))
                        .asByteArray());
        assertThat(image.headers().firstValue("Cache-Control")).contains("private, must-revalidate");
        assertThat(ZonedDateTime.parse(
                                image.headers().firstValue("Expires").orElseThrow(),
                                DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant())
                .isBetween(
                        Instant.now().plus(Duration.ofMinutes(9)), Instant.now().plus(Duration.ofMinutes(10)));
    }

    @Test
    void 행사를_지우면_도면이_사라지고_정리_작업이_파일을_지우며_취소하면_도면이_남는다() throws Exception {
        UUID cancelled = newEvent();
        upload(partner, cancelled.toString(), photo(64, 64));
        UUID deleted = newEvent();
        upload(partner, deleted.toString(), photo(64, 64));
        String deletedKey = planKeys(deleted).getFirst();

        eventService.cancel(cancelled, partner.getId());
        eventService.delete(deleted, partner.getId());

        assertThat(planKeys(cancelled)).hasSize(1);
        assertThat(planKeys(deleted)).isEmpty();
        assertThat(queuedKeys()).containsExactly(deletedKey);
        sweeper.sweep();
        assertThat(storedKeys()).containsExactly(planKeys(cancelled).getFirst());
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
