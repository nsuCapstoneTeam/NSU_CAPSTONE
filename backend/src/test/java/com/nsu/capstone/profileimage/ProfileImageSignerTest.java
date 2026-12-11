package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 주소 재사용(ADR profile_image/00 R4). 서명은 네트워크 없이 된다. 자격 증명을 꺼낼 때마다 키가 달라 새 서명을 알아본다. */
class ProfileImageSignerTest {

    private static final Duration TTL = Duration.ofMinutes(10);

    private final Instant start = Instant.now();
    private final MutableClock clock = new MutableClock();

    @Test
    void 남은_시간이_서명_기간의_절반_이상이면_같은_주소다() {
        ProfileImageSigner signer = signer(n -> AwsBasicCredentials.create("key" + n, "secret"));
        ProfileImageUrl first = sign(signer, Duration.ZERO);

        assertThat(sign(signer, Duration.ofMinutes(4))).isEqualTo(first);
        assertThat(sign(signer, Duration.ofMinutes(6))).isNotEqualTo(first);
    }

    @Test
    void 자격_증명이_주소보다_먼저_만료되면_그_시각을_기준으로_다시_서명한다() {
        ProfileImageSigner signer = signer(n -> temporary(n, start.plus(Duration.ofMinutes(6))));
        ProfileImageUrl first = sign(signer, Duration.ZERO);

        assertThat(sign(signer, Duration.ofSeconds(30))).isEqualTo(first);
        assertThat(sign(signer, Duration.ofSeconds(90))).isNotEqualTo(first);
    }

    @Test
    void 만료를_알_수_없는_임시_자격_증명의_주소는_다시_쓰지_않는다() {
        ProfileImageSigner signer = signer(n -> temporary(n, null));

        assertThat(sign(signer, Duration.ZERO)).isNotEqualTo(sign(signer, Duration.ZERO));
    }

    @Test
    void 주소를_담는_값들의_문자열_표현에는_주소가_없다() {
        ProfileImageUrl url = new ProfileImageUrl("https://storage.example/key?X-Amz-Signature=secretvalue");

        assertThat(url.toString()).doesNotContain("secretvalue");
        assertThat(new ProfileImageResponse(url).toString()).doesNotContain("secretvalue");
        assertThat(new SignedUrl(url.value(), start).toString()).doesNotContain("secretvalue");
    }

    private ProfileImageUrl sign(ProfileImageSigner signer, Duration afterStart) {
        clock.set(start.plus(afterStart));
        return signer.sign("private/profile-images/00000000-0000-4000-8000-000000000000")
                .orElseThrow();
    }

    private ProfileImageSigner signer(IntFunction<AwsCredentials> credentials) {
        AtomicInteger resolved = new AtomicInteger();
        return new ProfileImageSigner(
                new S3ProfileImageStore(
                        S3Client.builder().region(Region.AP_NORTHEAST_2).build(),
                        S3Presigner.builder().region(Region.AP_NORTHEAST_2).build(),
                        () -> credentials.apply(resolved.incrementAndGet()),
                        "bucket"),
                TTL,
                clock);
    }

    private static AwsCredentials temporary(int n, Instant expiresAt) {
        return AwsSessionCredentials.builder()
                .accessKeyId("key" + n)
                .secretAccessKey("secret")
                .sessionToken("token")
                .expirationTime(expiresAt)
                .build();
    }
}
