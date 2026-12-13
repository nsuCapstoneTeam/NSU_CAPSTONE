package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.music.AudioUrls;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** 즉시 추천의 재생 표(ADR recommendation_generation/04 D2~D4). 저장소 없이 서명과 검사만 본다. */
class PlaybackTokensTest {

    private static final Instant NOW = Instant.parse("2026-12-14T01:00:00.700Z");
    private static final String KEY = Base64.getEncoder().encodeToString(testKeyBytes(32));
    private static final UUID USER = UUID.fromString("0198a000-0000-7000-8000-000000000001");
    private static final UUID MUSIC = UUID.fromString("0198a000-0000-7000-8000-0000000000a1");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PlaybackTokens tokens = tokens(KEY);

    @Test
    void givesBackTheShownRevisionToTheMemberWhoReceivedTheSongWhileTheTokenLives() {
        Instant expiresAt = tokens.expiryFromNow();

        String token = tokens.issue(USER, new MusicRevision(MUSIC, 7), expiresAt);

        assertThat(tokens.verify(token, USER, MUSIC)).isEqualTo(new MusicRevision(MUSIC, 7));
    }

    /** 받은 회원·곡·음원 버전·만료와 하나라도 다르면 어느 검사에서 걸렸는지 알리지 않고 같은 409다. */
    private enum Mismatch {
        OTHER_MEMBER,
        OTHER_MUSIC,
        CHANGED_AUDIO_REVISION,
        CHANGED_EXPIRY,
        CHANGED_SIGNATURE,
        OTHER_KEY,
        TOO_SHORT,
        TOO_LONG,
        UNKNOWN_FORMAT_VERSION,
        SPARE_BITS_OF_LAST_CHARACTER_CHANGED,
        EXPIRED_AT_THE_EXPIRY,
        EXPIRED_ONE_SECOND_AFTER
    }

    @ParameterizedTest
    @EnumSource(Mismatch.class)
    void refusesATokenThatIsNotThisMembersLiveTokenForThisSong(Mismatch mismatch) {
        Instant expiresAt = tokens.expiryFromNow();
        UUID user = USER;
        UUID music = MUSIC;
        PlaybackTokens verifier = tokens;
        String token = tokens.issue(USER, new MusicRevision(MUSIC, 7), expiresAt);
        switch (mismatch) {
            case OTHER_MEMBER -> user = UUID.randomUUID();
            case OTHER_MUSIC -> music = UUID.randomUUID();
            case CHANGED_AUDIO_REVISION -> token = withBytes(token, bytes -> flip(bytes, 1 + 7));
            case CHANGED_EXPIRY -> token = withBytes(token, bytes -> flip(bytes, 1 + 8 + 7));
            case CHANGED_SIGNATURE -> token = withBytes(token, bytes -> flip(bytes, bytes.length - 1));
            case OTHER_KEY -> verifier = tokens(Base64.getEncoder().encodeToString(testKeyBytes(32)));
            case TOO_SHORT -> token = token.substring(1);
            case TOO_LONG -> token = token + "A";
            case UNKNOWN_FORMAT_VERSION -> token = withBytes(token, bytes -> flip(bytes, 0));
            case SPARE_BITS_OF_LAST_CHARACTER_CHANGED -> token = withChangedSpareBits(token);
            case EXPIRED_AT_THE_EXPIRY -> verifier = tokens(KEY, expiresAt);
            case EXPIRED_ONE_SECOND_AFTER -> verifier = tokens(KEY, expiresAt.plusSeconds(1));
        }
        String presented = token;
        UUID presentedUser = user;
        UUID presentedMusic = music;
        PlaybackTokens presentedTo = verifier;

        assertThatThrownBy(() -> presentedTo.verify(presented, presentedUser, presentedMusic))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INSTANT_RECOMMENDATION_EXPIRED));
    }

    @Test
    void stillAcceptsTheTokenOneSecondBeforeItExpires() {
        Instant expiresAt = tokens.expiryFromNow();
        String token = tokens.issue(USER, new MusicRevision(MUSIC, 7), expiresAt);

        assertThat(tokens(KEY, expiresAt.minusSeconds(1)).verify(token, USER, MUSIC))
                .isEqualTo(new MusicRevision(MUSIC, 7));
    }

    @Test
    void expiresTwentyFourHoursAfterNowDroppingTheFractionOfASecond() {
        assertThat(tokens.expiryFromNow()).isEqualTo(Instant.parse("2026-12-15T01:00:00Z"));
    }

    @Test
    void isSixtySixBase64UrlCharactersAndTheSameForTheSameInput() {
        Instant expiresAt = tokens.expiryFromNow();

        String token = tokens.issue(USER, new MusicRevision(MUSIC, 7), expiresAt);

        assertThat(token).matches("[A-Za-z0-9_-]{66}");
        assertThat(tokens.issue(USER, new MusicRevision(MUSIC, 7), expiresAt)).isEqualTo(token);
    }

    @Test
    void warnsWithMemberSongAndReasonOnlyWhenTheFormatOrTheSignatureIsWrongAndNeverWritesTheToken() {
        Instant expiresAt = tokens.expiryFromNow();
        String token = tokens.issue(USER, new MusicRevision(MUSIC, 7), expiresAt);
        String tampered = withBytes(token, bytes -> flip(bytes, bytes.length - 1));
        Logger logger = (Logger) LoggerFactory.getLogger(PlaybackTokens.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            refused(() -> tokens.verify(token.substring(1), USER, MUSIC));
            refused(() -> tokens.verify(tampered, USER, MUSIC));
            refused(() -> tokens.verify(token, UUID.randomUUID(), MUSIC));
            refused(() -> tokens(KEY, expiresAt).verify(token, USER, MUSIC));
        } finally {
            logger.detachAppender(appender);
        }

        List<ILoggingEvent> warnings = appender.list;
        assertThat(warnings)
                .hasSize(3)
                .allSatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
        assertThat(warnings.get(0).getFormattedMessage()).contains(USER.toString(), MUSIC.toString(), "FORMAT");
        assertThat(warnings.get(1).getFormattedMessage()).contains(USER.toString(), MUSIC.toString(), "SIGNATURE");
        assertThat(warnings.get(2).getFormattedMessage()).contains(MUSIC.toString(), "SIGNATURE");
        assertThat(warnings)
                .noneSatisfy(event -> assertThat(event.getFormattedMessage()).contains(token))
                .noneSatisfy(event -> assertThat(event.getFormattedMessage()).contains(tampered));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "not-base-64!", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=="})
    void refusesToStartWithTheSwitchOnAndAKeyThatCannotSign(String secret) {
        assertThatThrownBy(() -> tokens(secret))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("recommendation.instant.playback-token-secret")
                .hasMessageContaining("MUSIC_PLAYBACK_TOKEN_SECRET")
                .hasNoCause()
                .satisfies(e -> {
                    if (!secret.isBlank()) {
                        assertThat(e.getMessage()).doesNotContain(secret);
                    }
                });
    }

    @Test
    void startsWithTheSwitchOffAndNoKey() {
        AudioUrls off = mock(AudioUrls.class);
        when(off.isEnabled()).thenReturn(false);

        assertThatCode(() -> new PlaybackTokens(new InstantSearchProperties(4, ""), off, clock))
                .doesNotThrowAnyException();
    }

    @Test
    void doesNotPrintTheKeyOfTheSettings() {
        assertThat(new InstantSearchProperties(4, KEY).toString())
                .doesNotContain(KEY)
                .contains("설정됨");
        assertThat(new InstantSearchProperties(4, "").toString()).contains("없음");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "ab=", "a+b", "a/b", "a b", "한글"})
    void asksForABase64UrlHeaderOrAnswersValidationError(String header) {
        assertThatThrownBy(() -> PlaybackTokens.requireWellFormed(header))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    @Test
    void acceptsAnyBase64UrlHeaderAndLeavesTheVerdictToTheSignature() {
        assertThatCode(() -> PlaybackTokens.requireWellFormed("Az09-_")).doesNotThrowAnyException();
    }

    private static void refused(Runnable verification) {
        assertThatThrownBy(verification::run).isInstanceOf(BusinessException.class);
    }

    private static String withBytes(String token, UnaryOperator<byte[]> change) {
        byte[] bytes = Base64.getUrlDecoder().decode(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(change.apply(bytes));
    }

    private static byte[] flip(byte[] bytes, int index) {
        bytes[index] ^= 1;
        return bytes;
    }

    /** 마지막 문자는 6비트 중 4비트가 남는다. 그 비트만 바꾸면 JDK 디코더는 같은 바이트로 읽는다. */
    private static String withChangedSpareBits(String token) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        char last = token.charAt(token.length() - 1);
        int index = alphabet.indexOf(last);
        char changed = alphabet.charAt(index ^ 1);
        return token.substring(0, token.length() - 1) + changed;
    }

    private PlaybackTokens tokens(String secret, Instant now) {
        AudioUrls audioUrls = mock(AudioUrls.class);
        when(audioUrls.isEnabled()).thenReturn(true);
        return new PlaybackTokens(new InstantSearchProperties(4, secret), audioUrls, Clock.fixed(now, ZoneOffset.UTC));
    }

    private PlaybackTokens tokens(String secret) {
        AudioUrls audioUrls = mock(AudioUrls.class);
        when(audioUrls.isEnabled()).thenReturn(true);
        return new PlaybackTokens(new InstantSearchProperties(4, secret), audioUrls, clock);
    }

    private static byte[] testKeyBytes(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
