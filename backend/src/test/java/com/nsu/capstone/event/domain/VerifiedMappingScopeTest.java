package com.nsu.capstone.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 검색 문구 매핑의 검증 범위(ADR recommendation_search_input/01). */
@DisplayName("Keyphrase 검증 범위")
class VerifiedMappingScopeTest {

    /**
     * 검증 근거 한 줄. 문장 근거는 AI 담당이 MSCLAP으로 검색해 본 문장 하나와 그 문장을 만드는 선택이다. 범위 승인 행은
     * 문장 없이(sentence가 null) 고른 선택지 코드를 범위에 넣는 근거이고, 코드마다 그 코드만 고른 선택이 하나 있다.
     */
    record Evidence(String id, List<MusicConditions> choices, String sentence, String source) {}

    /** v1 문장 근거의 출처. AI 담당 회신(2026-12-07). */
    private static final String SENTENCE_SOURCE =
            "https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1796096977262739";

    /**
     * 검증된 매핑 버전별 근거. 범위를 넓히는 PR은 근거 행을 여기에 더한다(ADR recommendation_search_input/01 결정 6, 02
     * 결정 3).
     *
     * <p>v1: NSUAI-54의 baseline 문장 가운데 템포가 없는 다섯 개.
     */
    static final Map<Integer, List<Evidence>> EVIDENCE_BY_VERSION = Map.of(
            1,
            List.of(
                    sentenceRow("G01-0", choices(null, List.of(), Mood.GRAND, null), "grand music"),
                    sentenceRow(
                            "G02-0",
                            choices(EventType.CONCERT, List.of(Genre.CLASSICAL), Mood.GRAND, Vocal.INSTRUMENTAL),
                            "grand instrumental classical music for a concert"),
                    sentenceRow(
                            "V01-0",
                            choices(EventType.SMALL_VENUE, List.of(), null, null),
                            "music for a small cafe performance"),
                    sentenceRow(
                            "J01-0",
                            choices(EventType.WEDDING, List.of(Genre.JAZZ), Mood.CALM, Vocal.INSTRUMENTAL),
                            "calm instrumental jazz music for a wedding"),
                    sentenceRow(
                            "J01-1",
                            choices(EventType.WEDDING, List.of(), Mood.CALM, Vocal.INSTRUMENTAL),
                            "calm instrumental music for a wedding")));

    private static Evidence sentenceRow(String id, MusicConditions choices, String sentence) {
        return new Evidence(id, List.of(choices), sentence, SENTENCE_SOURCE);
    }

    /** 문장 근거에는 템포를 고른 선택이 없다. */
    private static MusicConditions choices(EventType eventType, List<Genre> genres, Mood mood, Vocal vocal) {
        return new MusicConditions(eventType, genres, mood, null, vocal);
    }

    /** 검증 상태가 아니면 검증 대기 상태다. 대기 상태에서는 어떤 선택도 검증된 것이 아니다(ADR 결정 6). */
    private static boolean inVerifiedState() {
        return KeyphraseVocabulary.VERIFIED_MAPPING_VERSION != 0
                && KeyphraseVocabulary.MAPPING_VERSION == KeyphraseVocabulary.VERIFIED_MAPPING_VERSION;
    }

    private static void assumeVerifiedState() {
        assumeTrue(inVerifiedState(), "검증 대기 상태라 검증 범위 안의 판정과 문장을 확인하지 않는다");
    }

    /** 검증된 매핑 버전의 근거에 나온 코드. 축마다 enum 타입이 달라 한 집합에 모아도 섞이지 않는다. */
    static Set<Enum<?>> evidenceCodes() {
        Set<Enum<?>> codes = new HashSet<>();
        for (Evidence evidence : verifiedEvidence()) {
            for (MusicConditions choices : evidence.choices()) {
                Stream.of(choices.eventType(), choices.mood(), choices.tempo(), choices.vocal())
                        .filter(code -> code != null)
                        .forEach(codes::add);
                codes.addAll(choices.genres());
            }
        }
        return codes;
    }

    static boolean verified(EventType eventType, List<Genre> genres, Mood mood, Tempo tempo, Vocal vocal) {
        return Keyphrase.of(new MusicConditions(eventType, genres, mood, tempo, vocal))
                .mappingVerified();
    }

    @Test
    @DisplayName("검증 범위 안 값만 고르면 mappingVerified가 true다")
    void choicesInsideTheScopeAreVerified() {
        assumeVerifiedState();
        assertThat(verified(EventType.WEDDING, List.of(Genre.JAZZ), Mood.CALM, null, Vocal.INSTRUMENTAL))
                .isTrue();
    }

    @Test
    @DisplayName("고르지 않은 축은 보지 않는다")
    void axesLeftUnchosenAreIgnored() {
        assumeVerifiedState();
        assertThat(verified(null, List.of(Genre.JAZZ), null, null, null)).isTrue();
    }

    @Test
    @DisplayName("행사 종류 OTHER는 문장에 들어가지 않으므로 보지 않는다")
    void theOtherEventTypeIsIgnored() {
        assumeVerifiedState();
        assertThat(verified(EventType.OTHER, List.of(Genre.JAZZ), null, null, null))
                .isTrue();
    }

    /** 예시 몇 개로는 "장르 중 마지막 값만 보는" 식의 구현을 놓친다. 기대값은 범위 상수가 아니라 근거에서 구한다. */
    @Test
    @DisplayName("만들 수 있는 모든 조합에서 판정이 근거로 구한 기대값과 같다")
    void everyCombinationIsJudgedByTheEvidenceCodes() {
        Set<Enum<?>> codes = evidenceCodes();
        List<MusicConditions> wrong = new ArrayList<>();
        int checked = 0;
        for (EventType eventType : orUnchosen(EventType.values())) {
            for (List<Genre> genres : genreChoices()) {
                for (Mood mood : orUnchosen(Mood.values())) {
                    for (Tempo tempo : orUnchosen(Tempo.values())) {
                        for (Vocal vocal : orUnchosen(Vocal.values())) {
                            boolean nothingChosen = (eventType == null || eventType == EventType.OTHER)
                                    && genres.isEmpty()
                                    && mood == null
                                    && tempo == null
                                    && vocal == null;
                            if (nothingChosen) {
                                continue;
                            }
                            checked++;
                            boolean expected = inVerifiedState()
                                    && (eventType == null || eventType == EventType.OTHER || codes.contains(eventType))
                                    && codes.containsAll(genres)
                                    && (mood == null || codes.contains(mood))
                                    && (tempo == null || codes.contains(tempo))
                                    && (vocal == null || codes.contains(vocal));
                            if (verified(eventType, genres, mood, tempo, vocal) != expected) {
                                wrong.add(new MusicConditions(eventType, genres, mood, tempo, vocal));
                            }
                        }
                    }
                }
            }
        }

        assertThat(wrong).isEmpty();
        // 행사 종류 9 × 장르 176 × 분위기 7 × 템포 4 × 보컬 5에서 아무것도 고르지 않은 둘(없음, OTHER)을 뺀다.
        assertThat(checked).isEqualTo(9 * 176 * 7 * 4 * 5 - 2);
    }

    private static <E> List<E> orUnchosen(E[] values) {
        List<E> choices = new ArrayList<>(List.of(values));
        choices.add(null);
        return choices;
    }

    /** 장르 0~3개를 고르는 모든 조합. */
    private static List<List<Genre>> genreChoices() {
        Genre[] all = Genre.values();
        return IntStream.range(0, 1 << all.length)
                .filter(mask -> Integer.bitCount(mask) <= MusicConditions.MAX_GENRES)
                .mapToObj(mask -> IntStream.range(0, all.length)
                        .filter(index -> (mask & (1 << index)) != 0)
                        .mapToObj(index -> all[index])
                        .toList())
                .toList();
    }

    @Test
    @DisplayName("검증 범위 안 코드는 모두 근거 선택에 나온다")
    void everyVerifiedCodeAppearsInTheEvidence() {
        Stream<Enum<?>> verifiedCodes = Stream.of(
                        Stream.of(EventType.values())
                                .filter(code -> code != EventType.OTHER)
                                .filter(code -> verified(code, List.of(), null, null, null)),
                        Stream.of(Genre.values()).filter(code -> verified(null, List.of(code), null, null, null)),
                        Stream.of(Mood.values()).filter(code -> verified(null, List.of(), code, null, null)),
                        Stream.of(Tempo.values()).filter(code -> verified(null, List.of(), null, code, null)),
                        Stream.of(Vocal.values()).filter(code -> verified(null, List.of(), null, null, code)))
                .flatMap(axis -> axis);

        assertThat(evidenceCodes()).containsAll(verifiedCodes.toList());
    }

    static List<Evidence> verifiedEvidence() {
        return EVIDENCE_BY_VERSION.getOrDefault(KeyphraseVocabulary.VERIFIED_MAPPING_VERSION, List.of());
    }

    // 검증 버전이 0이면 근거가 없어 호출이 0번이다. 0이 아닌데 근거가 없으면 theVerifiedVersionHasEvidence가 잡는다.
    @ParameterizedTest(allowZeroInvocations = true)
    @MethodSource("verifiedEvidence")
    @DisplayName("근거 선택은 모두 검증 범위 안이다")
    void everyEvidenceChoiceIsInsideTheScope(Evidence evidence) {
        assumeVerifiedState();
        for (MusicConditions choices : evidence.choices()) {
            assertThat(Keyphrase.of(choices).mappingVerified())
                    .as("근거 %s의 선택 %s", evidence.id(), choices)
                    .isTrue();
        }
    }

    static List<Evidence> sentenceEvidence() {
        return verifiedEvidence().stream()
                .filter(evidence -> evidence.sentence() != null)
                .toList();
    }

    @ParameterizedTest(allowZeroInvocations = true)
    @MethodSource("sentenceEvidence")
    @DisplayName("근거 문장은 그 선택으로 Keyphrase가 글자 그대로 만든다")
    void everyEvidenceSentenceIsWhatItsChoicesMake(Evidence evidence) {
        assumeVerifiedState();
        assertThat(Keyphrase.of(evidence.choices().getFirst()).text()).isEqualTo(evidence.sentence());
    }

    @Test
    @DisplayName("검증된 매핑 버전이 있으면 그 버전의 근거가 있다")
    void theVerifiedVersionHasEvidence() {
        if (KeyphraseVocabulary.VERIFIED_MAPPING_VERSION != 0) {
            assertThat(EVIDENCE_BY_VERSION)
                    .as("검증 버전 %d의 근거가 없다. AI 담당의 근거를 더한다", KeyphraseVocabulary.VERIFIED_MAPPING_VERSION)
                    .containsKey(KeyphraseVocabulary.VERIFIED_MAPPING_VERSION);
        }
    }

    static Stream<Arguments> oneAxisOutsideTheScope() {
        return Stream.of(
                Arguments.of("행사 종류", EventType.CAMPUS_EVENT, Genre.JAZZ, Mood.CALM, null, Vocal.INSTRUMENTAL),
                Arguments.of("장르", EventType.WEDDING, Genre.POP, Mood.CALM, null, Vocal.INSTRUMENTAL),
                Arguments.of("분위기", EventType.WEDDING, Genre.JAZZ, Mood.ENERGETIC, null, Vocal.INSTRUMENTAL),
                Arguments.of("템포", EventType.WEDDING, Genre.JAZZ, Mood.CALM, Tempo.SLOW, Vocal.INSTRUMENTAL),
                Arguments.of("보컬", EventType.WEDDING, Genre.JAZZ, Mood.CALM, null, Vocal.WITH_VOCALS));
    }

    @ParameterizedTest(name = "{0}만 범위 밖")
    @MethodSource("oneAxisOutsideTheScope")
    @DisplayName("한 축만 범위 밖 값이어도 mappingVerified가 false다")
    void oneChoiceOutsideTheScopeIsNotVerified(
            String axis, EventType eventType, Genre genre, Mood mood, Tempo tempo, Vocal vocal) {
        assertThat(verified(eventType, List.of(genre), mood, tempo, vocal)).isFalse();
    }
}
