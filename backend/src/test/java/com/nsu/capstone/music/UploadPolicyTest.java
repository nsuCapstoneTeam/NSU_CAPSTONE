package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.global.exception.ErrorCode;
import java.io.InputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class UploadPolicyTest {

    private static final long MAX_LICENSE_BYTES = 5 * 1024 * 1024;

    private final UploadPolicy policy =
            new UploadPolicy(Duration.ofSeconds(56), Duration.ofSeconds(60), MAX_LICENSE_BYTES);

    @ParameterizedTest
    @ValueSource(longs = {56_000_000, 58_123_456, 60_000_000})
    void 길이가_56초에서_60초면_통과한다(long micros) {
        AudioFacts audio = new AudioFacts(AudioFormat.MP3, micros);

        assertThat(policy.contentVerdict(Optional.of(audio), List.of()))
                .isEqualTo(new ContentVerdict.Accepted(audio, List.of()));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 55_999_999, 60_000_001, 180_000_000})
    void 길이가_범위_밖이면_거절한다(long micros) {
        assertThat(policy.contentVerdict(Optional.of(new AudioFacts(AudioFormat.MP3, micros)), List.of()))
                .isEqualTo(new ContentVerdict.Rejected(ErrorCode.AUDIO_DURATION_OUT_OF_RANGE));
    }

    @Test
    void 통과한_이용허락서를_저장할_값으로_담는다() {
        AudioFacts audio = new AudioFacts(AudioFormat.MP3, 58_000_000);
        IncomingFile pdf = sized(100);
        IncomingFile png = sized(MAX_LICENSE_BYTES);

        ContentVerdict verdict = policy.contentVerdict(
                Optional.of(audio),
                List.of(license(pdf, "aa", EvidenceFormat.PDF), license(png, "bb", EvidenceFormat.PNG)));

        assertThat(verdict)
                .isEqualTo(new ContentVerdict.Accepted(
                        audio,
                        List.of(
                                new ContentVerdict.License(pdf, new Sha256("aa"), EvidenceFormat.PDF),
                                new ContentVerdict.License(png, new Sha256("bb"), EvidenceFormat.PNG))));
    }

    @Test
    void 서류_형식이_아닌_이용허락서가_있으면_거절한다() {
        AudioFacts audio = new AudioFacts(AudioFormat.MP3, 58_000_000);

        ContentVerdict verdict = policy.contentVerdict(
                Optional.of(audio),
                List.of(license(sized(100), "aa", EvidenceFormat.PDF), license(sized(100), "bb", null)));

        assertThat(verdict).isEqualTo(new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_LICENSE_FORMAT));
    }

    @Test
    void 이용허락서가_5MiB를_1바이트라도_넘으면_거절한다() {
        AudioFacts audio = new AudioFacts(AudioFormat.MP3, 58_000_000);

        ContentVerdict verdict = policy.contentVerdict(
                Optional.of(audio), List.of(license(sized(MAX_LICENSE_BYTES + 1), "aa", EvidenceFormat.PDF)));

        assertThat(verdict).isEqualTo(new ContentVerdict.Rejected(ErrorCode.LICENSE_TOO_LARGE));
    }

    private static final UploadFingerprint REQUESTED = fingerprint("봄비");

    private static final ContentVerdict.Accepted ACCEPTED =
            new ContentVerdict.Accepted(new AudioFacts(AudioFormat.MP3, 58_000_000), List.of());

    @Test
    void 같은_파일도_중단_기록도_없고_곡이_3개_미만이면_새로_만든다() {
        assertThat(policy.decide(Optional.empty(), false, false, 2, REQUESTED, ACCEPTED))
                .isEqualTo(new UploadDecision.Create(ACCEPTED));
    }

    @Test
    void 같은_파일을_같은_입력으로_다시_올리면_다른_검사보다_먼저_기존_곡을_돌려준다() {
        ExistingUpload existing = new ExistingUpload(UUID.randomUUID(), fingerprint("봄비", "aa"));

        UploadDecision decision = policy.decide(
                Optional.of(existing),
                true,
                true,
                3,
                fingerprint("봄비", "aa"),
                new ContentVerdict.Rejected(ErrorCode.AUDIO_DURATION_OUT_OF_RANGE));

        assertThat(decision).isEqualTo(new UploadDecision.ReturnExisting(existing.musicId()));
    }

    @Test
    void 이용허락서는_보낸_순서가_달라도_같은_입력이다() {
        ExistingUpload existing = new ExistingUpload(UUID.randomUUID(), fingerprint("봄비", "aa", "bb"));

        UploadDecision decision =
                policy.decide(Optional.of(existing), false, false, 1, fingerprint("봄비", "bb", "aa"), ACCEPTED);

        assertThat(decision).isEqualTo(new UploadDecision.ReturnExisting(existing.musicId()));
    }

    static Stream<UploadFingerprint> 다른_입력() {
        MusicTitle title = new MusicTitle("봄비");
        RightsDeclaration rights = new RightsDeclaration(false, true, true, false, "v1");
        List<Sha256> licenses = List.of(new Sha256("aa"));
        return Stream.of(
                new UploadFingerprint(new MusicTitle("여름비"), rights, licenses),
                new UploadFingerprint(title, new RightsDeclaration(false, true, false, false, "v1"), licenses),
                new UploadFingerprint(title, new RightsDeclaration(false, true, true, false, "v2"), licenses),
                new UploadFingerprint(title, rights, List.of(new Sha256("bb"))),
                new UploadFingerprint(title, rights, List.of(new Sha256("aa"), new Sha256("aa"))));
    }

    @ParameterizedTest
    @MethodSource("다른_입력")
    void 같은_파일에_다른_입력을_보내면_거절한다(UploadFingerprint requested) {
        ExistingUpload existing = new ExistingUpload(UUID.randomUUID(), fingerprint("봄비", "aa"));

        UploadDecision decision = policy.decide(Optional.of(existing), false, false, 1, requested, ACCEPTED);

        assertThat(decision).isEqualTo(new UploadDecision.Reject(ErrorCode.MUSIC_ALREADY_UPLOADED));
    }

    @Test
    void 권리_중단_기록이_남은_파일은_AI_거절_기록과_곡_수와_파일_내용보다_먼저_거절한다() {
        UploadDecision decision = policy.decide(
                Optional.empty(),
                true,
                true,
                3,
                REQUESTED,
                new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_AUDIO_FORMAT));

        assertThat(decision).isEqualTo(new UploadDecision.Reject(ErrorCode.MUSIC_RIGHTS_SUSPENDED));
    }

    @Test
    void AI가_거절해_지운_파일은_곡_수와_파일_내용보다_먼저_거절한다() {
        UploadDecision decision = policy.decide(
                Optional.empty(),
                false,
                true,
                3,
                REQUESTED,
                new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_AUDIO_FORMAT));

        assertThat(decision).isEqualTo(new UploadDecision.Reject(ErrorCode.MUSIC_AUDIO_REJECTED));
    }

    @Test
    void 삭제하지_않은_곡이_3개면_파일_내용보다_먼저_거절한다() {
        UploadDecision decision = policy.decide(
                Optional.empty(),
                false,
                false,
                3,
                REQUESTED,
                new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_AUDIO_FORMAT));

        assertThat(decision).isEqualTo(new UploadDecision.Reject(ErrorCode.MUSIC_LIMIT_EXCEEDED));
    }

    @Test
    void 새_파일의_내용_검사가_실패하면_그_오류로_거절한다() {
        UploadDecision decision = policy.decide(
                Optional.empty(),
                false,
                false,
                0,
                REQUESTED,
                new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_LICENSE_FORMAT));

        assertThat(decision).isEqualTo(new UploadDecision.Reject(ErrorCode.UNSUPPORTED_LICENSE_FORMAT));
    }

    private static UploadFingerprint fingerprint(String title, String... licenseHashes) {
        return new UploadFingerprint(
                new MusicTitle(title),
                new RightsDeclaration(false, true, licenseHashes.length > 0, false, "v1"),
                Arrays.stream(licenseHashes).map(Sha256::new).toList());
    }

    private static IncomingFile sized(long size) {
        return new IncomingFile(size, InputStream::nullInputStream);
    }

    private static MeasuredLicense license(IncomingFile file, String hash, EvidenceFormat format) {
        return new MeasuredLicense(file, new Sha256(hash), Optional.ofNullable(format));
    }

    @Test
    void 받는_음원_형식이_아니면_길이보다_먼저_거절한다() {
        assertThat(policy.contentVerdict(Optional.empty(), List.of()))
                .isEqualTo(new ContentVerdict.Rejected(ErrorCode.UNSUPPORTED_AUDIO_FORMAT));
    }
}
