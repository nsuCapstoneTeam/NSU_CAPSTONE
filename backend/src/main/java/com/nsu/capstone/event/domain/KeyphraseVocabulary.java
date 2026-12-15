package com.nsu.capstone.event.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 검색 문구의 영어 문구와 문장 틀, 매핑 버전(ADR recommendation_search_input/00 결정 3~6). 문구를 바꾸면
 * {@link #MAPPING_VERSION}을 올린다.
 *
 * <p>문장 틀의 칸마다 조각을 만들고 이어 붙인다. 조각은 빈 문자열이거나 앞 공백 하나로 시작한다.
 */
final class KeyphraseVocabulary {

    static final int MAPPING_VERSION = 1;

    /** AI 담당이 검증한 매핑 버전. 0은 검증된 버전이 없다는 뜻이다. 검증 근거가 있을 때만 바꾼다. */
    static final int VERIFIED_MAPPING_VERSION = 1;

    /**
     * VERIFIED_MAPPING_VERSION의 검증 범위. 2026-12-15부터 고를 수 있는 값을 모두 연다(행사 종류 OTHER 제외). 시연용 제한
     * 사용이며 전체 운영 검증 완료를 뜻하지 않는다(서버 협의 026, ADR recommendation_search_input/02). 바꾸려면 근거
     * 테스트의 근거 표를 함께 바꾼다. 값은 하나씩 나열하고 allOf를 쓰지 않는다. 선택지가 늘어도 근거 없이 열리지 않게
     * 하려는 것이다.
     */
    static final VerifiedScope VERIFIED_SCOPE = new VerifiedScope(
            EnumSet.of(
                    EventType.UNIVERSITY_FESTIVAL,
                    EventType.CAMPUS_EVENT,
                    EventType.LOCAL_FESTIVAL,
                    EventType.CORPORATE_EVENT,
                    EventType.CONCERT,
                    EventType.SMALL_VENUE,
                    EventType.WEDDING),
            EnumSet.of(
                    Genre.POP,
                    Genre.BALLAD,
                    Genre.ROCK,
                    Genre.HIPHOP,
                    Genre.RNB_SOUL,
                    Genre.JAZZ,
                    Genre.ELECTRONIC,
                    Genre.ACOUSTIC,
                    Genre.CLASSICAL,
                    Genre.TROT),
            EnumSet.of(Mood.ENERGETIC, Mood.CHEERFUL, Mood.EMOTIONAL, Mood.CALM, Mood.ROMANTIC, Mood.GRAND),
            EnumSet.of(Tempo.SLOW, Tempo.MEDIUM, Tempo.FAST),
            EnumSet.of(Vocal.INSTRUMENTAL, Vocal.WITH_VOCALS, Vocal.MALE_VOCALS, Vocal.FEMALE_VOCALS));

    /** 한 매핑 버전의 검증 범위. 축마다 검증된 선택지 코드의 목록이다. 만든 뒤에는 바뀌지 않는다. */
    record VerifiedScope(
            Set<EventType> eventTypes, Set<Genre> genres, Set<Mood> moods, Set<Tempo> tempos, Set<Vocal> vocals) {

        VerifiedScope {
            eventTypes = Set.copyOf(eventTypes);
            genres = Set.copyOf(genres);
            moods = Set.copyOf(moods);
            tempos = Set.copyOf(tempos);
            vocals = Set.copyOf(vocals);
        }

        /** 고른 값이 모두 범위 안이면 true다. 고르지 않은 축과 행사 종류 OTHER는 문장에 들어가지 않으므로 보지 않는다. */
        boolean admits(MusicConditions conditions) {
            return (conditions.eventType() == EventType.OTHER || unchosenOrIn(eventTypes, conditions.eventType()))
                    && genres.containsAll(conditions.genres())
                    && unchosenOrIn(moods, conditions.mood())
                    && unchosenOrIn(tempos, conditions.tempo())
                    && unchosenOrIn(vocals, conditions.vocal());
        }
    }

    private static final String MUSIC = " music";

    private KeyphraseVocabulary() {}

    /**
     * 검증된 매핑 버전과 같고 고른 값이 모두 검증 범위 안일 때만 검증된 것이다. 문구를 바꿔 {@link #MAPPING_VERSION}을
     * 올리면 두 번호가 달라져 범위와 관계없이 검증되지 않은 것이 된다. 고르지 않은 축과 행사 종류 OTHER는 문장에
     * 들어가지 않으므로 보지 않는다.
     */
    static boolean isVerified(int mappingVersion, int verifiedMappingVersion, MusicConditions conditions) {
        return isVerified(mappingVersion, verifiedMappingVersion, VERIFIED_SCOPE, conditions);
    }

    /** 범위를 인자로 받는다. 테스트가 시연 범위나 값을 뺀 범위를 넣어 판정 규칙을 시험하기 위해서다. */
    static boolean isVerified(
            int mappingVersion, int verifiedMappingVersion, VerifiedScope scope, MusicConditions conditions) {
        return verifiedMappingVersion != 0 && mappingVersion == verifiedMappingVersion && scope.admits(conditions);
    }

    private static <T> boolean unchosenOrIn(Set<T> scope, T chosen) {
        return chosen == null || scope.contains(chosen);
    }

    static String sentence(MusicConditions conditions) {
        return String.join("", pieces(conditions)).substring(1);
    }

    /** 조건이 {@link #slotPieces()}와 같은 칸 순서로 만드는 조각. 고르지 않은 칸은 빈 문자열이다. */
    static List<String> pieces(MusicConditions conditions) {
        return List.of(
                moodPiece(conditions.mood()),
                tempoPiece(conditions.tempo()),
                instrumentalPiece(conditions.vocal()),
                genresPiece(conditions.genres()),
                MUSIC,
                vocalAfterMusic(conditions.vocal()),
                forClause(conditions.eventType()));
    }

    /**
     * 문장 틀의 칸 순서대로, 칸마다 고를 수 있는 모든 조각(앞 공백 포함, 빈 조각 제외). 길이 증명과 버전 가드
     * 테스트가 쓴다.
     */
    static List<List<String>> slotPieces() {
        return List.of(
                Arrays.stream(Mood.values()).map(KeyphraseVocabulary::moodPiece).toList(),
                Arrays.stream(Tempo.values())
                        .map(KeyphraseVocabulary::tempoPiece)
                        .toList(),
                List.of(instrumentalPiece(Vocal.INSTRUMENTAL)),
                genreCombinationPieces(),
                List.of(MUSIC),
                Arrays.stream(Vocal.values())
                        .map(KeyphraseVocabulary::vocalAfterMusic)
                        .filter(piece -> !piece.isEmpty())
                        .toList(),
                Arrays.stream(EventType.values())
                        .map(KeyphraseVocabulary::forClause)
                        .filter(piece -> !piece.isEmpty())
                        .toList());
    }

    /** 장르를 1개부터 {@link MusicConditions#MAX_GENRES}개까지 선언 순서로 고른 모든 조합의 조각이다. */
    private static List<String> genreCombinationPieces() {
        List<String> pieces = new ArrayList<>();
        collectGenreCombinations(List.of(), 0, pieces);
        return pieces;
    }

    private static void collectGenreCombinations(List<Genre> chosen, int from, List<String> pieces) {
        if (!chosen.isEmpty()) {
            pieces.add(genresPiece(chosen));
        }
        if (chosen.size() == MusicConditions.MAX_GENRES) {
            return;
        }
        Genre[] all = Genre.values();
        for (int i = from; i < all.length; i++) {
            List<Genre> next = new ArrayList<>(chosen);
            next.add(all[i]);
            collectGenreCombinations(next, i + 1, pieces);
        }
    }

    private static String moodPiece(Mood mood) {
        if (mood == null) {
            return "";
        }
        return switch (mood) {
            case ENERGETIC -> " energetic";
            case CHEERFUL -> " cheerful";
            case EMOTIONAL -> " emotional";
            case CALM -> " calm";
            case ROMANTIC -> " romantic";
            case GRAND -> " grand";
        };
    }

    private static String tempoPiece(Tempo tempo) {
        if (tempo == null) {
            return "";
        }
        return switch (tempo) {
            case SLOW -> " slow-tempo";
            case MEDIUM -> " mid-tempo";
            case FAST -> " fast-tempo";
        };
    }

    /** 연주곡은 부정형(without vocals) 대신 장르 앞 꾸밈말로 쓴다. */
    private static String instrumentalPiece(Vocal vocal) {
        return vocal == Vocal.INSTRUMENTAL ? " instrumental" : "";
    }

    /** 하나는 그대로, 둘은 {@code A or B}, 셋은 {@code A, B, or C}다. 이음말은 "이 중 아무 장르나"를 뜻하는 or다. */
    private static String genresPiece(List<Genre> genres) {
        List<String> phrases = genres.stream().map(KeyphraseVocabulary::phrase).toList();
        return switch (phrases.size()) {
            case 0 -> "";
            case 1 -> " " + phrases.get(0);
            case 2 -> " " + phrases.get(0) + " or " + phrases.get(1);
            default -> " " + String.join(", ", phrases.subList(0, phrases.size() - 1)) + ", or " + phrases.getLast();
        };
    }

    /** 곡에 들리는 목소리 문구. 연주곡(INSTRUMENTAL)은 장르 앞에서 쓰므로 여기서는 빠진다. */
    private static String vocalAfterMusic(Vocal vocal) {
        if (vocal == null) {
            return "";
        }
        return switch (vocal) {
            case INSTRUMENTAL -> "";
            case WITH_VOCALS -> " with vocals";
            case MALE_VOCALS -> " with male vocals";
            case FEMALE_VOCALS -> " with female vocals";
        };
    }

    /** 행사 종류 칸. 고르지 않았거나 기타(OTHER)면 칸 전체가 빠진다. */
    private static String forClause(EventType eventType) {
        if (eventType == null) {
            return "";
        }
        return switch (eventType) {
            case UNIVERSITY_FESTIVAL -> " for a university festival";
            case CAMPUS_EVENT -> " for a campus event";
            case LOCAL_FESTIVAL -> " for a local festival";
            case CORPORATE_EVENT -> " for a corporate event";
            case CONCERT -> " for a concert";
            case SMALL_VENUE -> " for a small cafe performance";
            case WEDDING -> " for a wedding";
            case OTHER -> "";
        };
    }

    static String phrase(Genre genre) {
        return switch (genre) {
            case POP -> "pop";
            case BALLAD -> "ballad";
            case ROCK -> "rock";
            case HIPHOP -> "hip hop";
            case RNB_SOUL -> "R&B";
            case JAZZ -> "jazz";
            case ELECTRONIC -> "electronic";
            case ACOUSTIC -> "acoustic folk";
            case CLASSICAL -> "classical";
            case TROT -> "Korean trot";
        };
    }
}
