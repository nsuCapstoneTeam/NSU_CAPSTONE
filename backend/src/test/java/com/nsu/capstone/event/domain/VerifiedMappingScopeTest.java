package com.nsu.capstone.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
                            "calm instrumental music for a wedding"),
                    grant("RG-TEMPO", onlyTempo(Tempo.SLOW), onlyTempo(Tempo.MEDIUM), onlyTempo(Tempo.FAST)),
                    grant(
                            "RG-VOCAL",
                            onlyVocal(Vocal.WITH_VOCALS),
                            onlyVocal(Vocal.MALE_VOCALS),
                            onlyVocal(Vocal.FEMALE_VOCALS)),
                    grant(
                            "RG-MOOD",
                            onlyMood(Mood.ENERGETIC),
                            onlyMood(Mood.CHEERFUL),
                            onlyMood(Mood.EMOTIONAL),
                            onlyMood(Mood.ROMANTIC)),
                    grant(
                            "RG-GENRE",
                            onlyGenre(Genre.POP),
                            onlyGenre(Genre.BALLAD),
                            onlyGenre(Genre.ROCK),
                            onlyGenre(Genre.HIPHOP),
                            onlyGenre(Genre.RNB_SOUL),
                            onlyGenre(Genre.ELECTRONIC),
                            onlyGenre(Genre.ACOUSTIC),
                            onlyGenre(Genre.TROT)),
                    grant(
                            "RG-EVENT",
                            onlyEventType(EventType.UNIVERSITY_FESTIVAL),
                            onlyEventType(EventType.CAMPUS_EVENT),
                            onlyEventType(EventType.LOCAL_FESTIVAL),
                            onlyEventType(EventType.CORPORATE_EVENT))));

    private static Evidence sentenceRow(String id, MusicConditions choices, String sentence) {
        return new Evidence(id, List.of(choices), sentence, SENTENCE_SOURCE);
    }

    /**
     * 범위 승인 행의 출처(ADR recommendation_search_input/02 결정 3). AI 담당의 서면 확인이 오면 이 상수 한 줄을 그 링크로
     * 바꾼다.
     */
    static final String PENDING_SOURCE =
            "AI 담당 12-12 동의(이성범 님 전달, #dev 12-14 23:03 ts 1797256980.369609), 2026-12-15 사용자(김동엽) 확정, AI 담당 서면 확인 없음";

    private static Evidence grant(String id, MusicConditions... choices) {
        return new Evidence(id, List.of(choices), null, PENDING_SOURCE);
    }

    private static MusicConditions onlyTempo(Tempo tempo) {
        return new MusicConditions(null, List.of(), null, tempo, null);
    }

    private static MusicConditions onlyEventType(EventType eventType) {
        return new MusicConditions(eventType, List.of(), null, null, null);
    }

    private static MusicConditions onlyGenre(Genre genre) {
        return new MusicConditions(null, List.of(genre), null, null, null);
    }

    private static MusicConditions onlyMood(Mood mood) {
        return new MusicConditions(null, List.of(), mood, null, null);
    }

    private static MusicConditions onlyVocal(Vocal vocal) {
        return new MusicConditions(null, List.of(), null, null, vocal);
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

    /** 만들 수 있는 모든 유효한 조합. 아무것도 고르지 않은 둘(없음, 행사 종류만 OTHER)은 뺀다. */
    private static final List<MusicConditions> ALL_COMBINATIONS = allCombinations();

    private static List<MusicConditions> allCombinations() {
        List<MusicConditions> combinations = new ArrayList<>();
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
                            if (!nothingChosen) {
                                combinations.add(new MusicConditions(eventType, genres, mood, tempo, vocal));
                            }
                        }
                    }
                }
            }
        }
        return combinations;
    }

    /** 범위 코드 집합으로 따로 구한 기대값. 고르지 않은 축과 OTHER는 보지 않는다. 범위 클래스를 거치지 않는다. */
    private static boolean expectedFrom(Set<Enum<?>> codes, MusicConditions choices) {
        return (choices.eventType() == null
                        || choices.eventType() == EventType.OTHER
                        || codes.contains(choices.eventType()))
                && codes.containsAll(choices.genres())
                && (choices.mood() == null || codes.contains(choices.mood()))
                && (choices.tempo() == null || codes.contains(choices.tempo()))
                && (choices.vocal() == null || codes.contains(choices.vocal()));
    }

    private static boolean verified(MusicConditions choices) {
        return Keyphrase.of(choices).mappingVerified();
    }

    /** 예시 몇 개로는 "장르 중 마지막 값만 보는" 식의 구현을 놓친다. 기대값은 범위 상수가 아니라 근거에서 구한다. */
    @Test
    @DisplayName("만들 수 있는 모든 조합에서 판정이 근거로 구한 기대값과 같다")
    void everyCombinationIsJudgedByTheEvidenceCodes() {
        Set<Enum<?>> codes = evidenceCodes();
        List<MusicConditions> wrong = ALL_COMBINATIONS.stream()
                .filter(choices -> verified(choices) != (inVerifiedState() && expectedFrom(codes, choices)))
                .toList();

        assertThat(wrong).isEmpty();
        // 행사 종류 9 × 장르 176 × 분위기 7 × 템포 4 × 보컬 5에서 아무것도 고르지 않은 둘(없음, OTHER)을 뺀다.
        assertThat(ALL_COMBINATIONS).hasSize(9 * 176 * 7 * 4 * 5 - 2);
    }

    @Test
    @DisplayName("시연 범위에서도 모든 조합의 판정이 범위 코드로 구한 기대값과 같다")
    void everyCombinationIsJudgedByTheDemoScopeCodes() {
        Set<Enum<?>> demoCodes = Set.of(
                EventType.WEDDING,
                EventType.CONCERT,
                EventType.SMALL_VENUE,
                Genre.JAZZ,
                Genre.CLASSICAL,
                Mood.CALM,
                Mood.GRAND,
                Vocal.INSTRUMENTAL);
        List<MusicConditions> wrong = ALL_COMBINATIONS.stream()
                .filter(choices -> verifiedIn(DEMO_SCOPE, choices) != expectedFrom(demoCodes, choices))
                .toList();

        assertThat(wrong).isEmpty();
    }

    @Test
    @DisplayName("시연 범위에서도 고르지 않은 축과 행사 종류 OTHER는 보지 않는다")
    void unchosenAxesAndTheOtherEventTypeAreIgnoredInTheDemoScopeToo() {
        assertThat(verifiedIn(DEMO_SCOPE, new MusicConditions(null, List.of(Genre.JAZZ), null, null, null)))
                .isTrue();
        assertThat(verifiedIn(DEMO_SCOPE, new MusicConditions(EventType.OTHER, List.of(Genre.JAZZ), null, null, null)))
                .isTrue();
    }

    @Test
    @DisplayName("운영 범위에서 값 하나를 빼면 그 값을 고른 선택만 검증되지 않은 것이 된다")
    void withdrawingOneValueUnverifiesOnlyTheChoicesThatPickIt() {
        KeyphraseVocabulary.VerifiedScope production = KeyphraseVocabulary.VERIFIED_SCOPE;
        List<Enum<?>> scopeCodes = new ArrayList<>();
        scopeCodes.addAll(production.eventTypes());
        scopeCodes.addAll(production.genres());
        scopeCodes.addAll(production.moods());
        scopeCodes.addAll(production.tempos());
        scopeCodes.addAll(production.vocals());

        List<String> wrong = new ArrayList<>();
        for (Enum<?> code : scopeCodes) {
            KeyphraseVocabulary.VerifiedScope without = new KeyphraseVocabulary.VerifiedScope(
                    minus(production.eventTypes(), code),
                    minus(production.genres(), code),
                    minus(production.moods(), code),
                    minus(production.tempos(), code),
                    minus(production.vocals(), code));
            for (MusicConditions choices : ALL_COMBINATIONS) {
                boolean expected = verifiedIn(production, choices) && !picks(choices, code);
                if (verifiedIn(without, choices) != expected) {
                    wrong.add(code + " 뺀 범위: " + choices);
                }
            }
        }

        assertThat(wrong).isEmpty();
        assertThat(scopeCodes).as("범위 코드를 하나도 읽지 못하면 이 시험은 아무것도 보지 않는다").isNotEmpty();
    }

    private static <E> Set<E> minus(Set<E> scope, Enum<?> code) {
        Set<E> copy = new HashSet<>(scope);
        copy.remove(code);
        return copy;
    }

    private static boolean picks(MusicConditions choices, Enum<?> code) {
        return choices.eventType() == code
                || choices.genres().contains(code)
                || choices.mood() == code
                || choices.tempo() == code
                || choices.vocal() == code;
    }

    /** 고를 수 있는 값마다 그 값 하나만 고른 선택. 행사 종류 OTHER는 문장에 들어가지 않아 뺀다. */
    private static Map<Enum<?>, MusicConditions> choosableValues() {
        Map<Enum<?>, MusicConditions> values = new LinkedHashMap<>();
        for (EventType code : EventType.values()) {
            if (code != EventType.OTHER) {
                values.put(code, onlyEventType(code));
            }
        }
        for (Genre code : Genre.values()) {
            values.put(code, onlyGenre(code));
        }
        for (Mood code : Mood.values()) {
            values.put(code, onlyMood(code));
        }
        for (Tempo code : Tempo.values()) {
            values.put(code, onlyTempo(code));
        }
        for (Vocal code : Vocal.values()) {
            values.put(code, onlyVocal(code));
        }
        return values;
    }

    @Test
    @DisplayName("고를 수 있는 값을 하나씩 고르면 판정이 근거 표에 그 값이 있는지와 같다")
    void eachChoosableValueIsVerifiedExactlyWhenTheEvidenceHasIt() {
        Set<Enum<?>> codes = evidenceCodes();
        Map<Enum<?>, MusicConditions> values = choosableValues();

        assertThat(values).hasSize(30);
        values.forEach((code, choices) -> assertThat(verified(choices))
                .as("%s를 하나만 골랐을 때", code)
                .isEqualTo(inVerifiedState() && codes.contains(code)));
    }

    @Test
    @DisplayName("범위 승인 행은 문장 없이 값 하나씩의 선택을 담고 모든 행이 같은 출처를 쓴다")
    void grantRowsHaveNoSentenceAndShareOneSource() {
        List<Evidence> rows =
                EVIDENCE_BY_VERSION.values().stream().flatMap(List::stream).toList();
        List<Evidence> grants =
                rows.stream().filter(evidence -> evidence.sentence() == null).toList();

        assertThat(rows).allSatisfy(evidence -> assertThat(evidence.source()).isNotBlank());
        assertThat(grants).allSatisfy(evidence -> {
            assertThat(evidence.source()).isEqualTo(PENDING_SOURCE);
            assertThat(evidence.choices())
                    .isNotEmpty()
                    .allSatisfy(choices -> assertThat(chosenCount(choices))
                            .as("%s의 선택은 값 하나만 고른다", evidence.id())
                            .isEqualTo(1));
        });
    }

    private static int chosenCount(MusicConditions choices) {
        return (choices.eventType() == null ? 0 : 1)
                + choices.genres().size()
                + (choices.mood() == null ? 0 : 1)
                + (choices.tempo() == null ? 0 : 1)
                + (choices.vocal() == null ? 0 : 1);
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

    /** 서버 협의 022의 시연 범위. 범위를 인자로 받는 판정 규칙을 시험하려고 테스트가 직접 만들어 넣는다. */
    private static final KeyphraseVocabulary.VerifiedScope DEMO_SCOPE = new KeyphraseVocabulary.VerifiedScope(
            EnumSet.of(EventType.WEDDING, EventType.CONCERT, EventType.SMALL_VENUE),
            EnumSet.of(Genre.JAZZ, Genre.CLASSICAL),
            EnumSet.of(Mood.CALM, Mood.GRAND),
            EnumSet.noneOf(Tempo.class),
            EnumSet.of(Vocal.INSTRUMENTAL));

    private static boolean verifiedIn(KeyphraseVocabulary.VerifiedScope scope, MusicConditions conditions) {
        return KeyphraseVocabulary.isVerified(
                KeyphraseVocabulary.MAPPING_VERSION, KeyphraseVocabulary.MAPPING_VERSION, scope, conditions);
    }

    @Test
    @DisplayName("시연 범위에서 J01-0 선택은 검증된 것이다")
    void theDemoScopeAdmitsTheJ01Choice() {
        assertThat(verifiedIn(
                        DEMO_SCOPE,
                        new MusicConditions(
                                EventType.WEDDING, List.of(Genre.JAZZ), Mood.CALM, null, Vocal.INSTRUMENTAL)))
                .isTrue();
    }

    @ParameterizedTest(name = "{0}만 범위 밖")
    @MethodSource("oneAxisOutsideTheScope")
    @DisplayName("시연 범위에서는 한 축만 범위 밖 값이어도 검증되지 않은 것이다")
    void oneChoiceOutsideTheDemoScopeIsNotVerified(
            String axis, EventType eventType, Genre genre, Mood mood, Tempo tempo, Vocal vocal) {
        assertThat(verifiedIn(DEMO_SCOPE, new MusicConditions(eventType, List.of(genre), mood, tempo, vocal)))
                .isFalse();
    }
}
