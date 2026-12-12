package com.nsu.capstone.artist.performancevideo;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.util.StringUtils;

/**
 * 사용자가 넣은 영상 주소를 화면 {@code parseVideoUrl}과 같은 호스트·경로·ID 규칙으로 해석한다(17 §2.1). 주소는 RFC 3986({@link URI})으로
 * 읽는다. 그래서 WHATWG URL이 고쳐 읽는 비정상 주소(빗금 없는 {@code https:youtu.be/ID}, 역슬래시, 주소 안의 공백, 전각 호스트)는 거절한다.
 */
final class VideoUrlParser {

    static final int MAX_LENGTH = 2048;

    // 화면의 \w는 ASCII다. 정규식 엔진마다 \w의 범위가 달라질 수 있어 집합을 적는다. 끝 줄바꿈 앞에서도 맞는 $ 대신 matches()로 본다
    private static final Pattern YOUTUBE_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern VIMEO_ID = Pattern.compile("[0-9]{6,12}");
    private static final Pattern VIMEO_HASH = Pattern.compile("[0-9a-f]{6,20}");
    private static final Pattern HOST_PREFIX = Pattern.compile("^(www\\.|m\\.)");
    private static final List<String> YOUTUBE_ID_PATHS = List.of("shorts", "embed", "live");
    // 화면(WHATWG URL)은 점 조각을 정리해 다른 영상을 읽으므로 거절한다(17 §2.1 화면과 다른 점)
    private static final Pattern DOT_SEGMENT = Pattern.compile("(?i)(\\.|%2e){1,2}");

    static Optional<ParsedVideo> parse(String raw) {
        String trimmed = trimLikeEcmaScript(raw);
        if (trimmed.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException exception) {
            return Optional.empty();
        }
        if (!isHttp(uri.getScheme()) || uri.getHost() == null) {
            return Optional.empty();
        }
        String host =
                HOST_PREFIX.matcher(uri.getHost().toLowerCase(Locale.ROOT)).replaceFirst("");
        List<String> parts = segments(uri.getRawPath());
        if (parts.stream().anyMatch(part -> DOT_SEGMENT.matcher(part).matches())) {
            return Optional.empty();
        }
        String query = uri.getRawQuery();
        return switch (host) {
            case "youtu.be" -> youtube(part(parts, 0));
            case "youtube.com", "youtube-nocookie.com" ->
                youtube(
                        !parts.isEmpty() && YOUTUBE_ID_PATHS.contains(parts.get(0))
                                ? part(parts, 1)
                                : queryValue(query, "v"));
            case "vimeo.com" -> vimeo(part(parts, 0), part(parts, 1) != null ? part(parts, 1) : queryValue(query, "h"));
            case "player.vimeo.com" ->
                "video".equals(part(parts, 0)) ? vimeo(part(parts, 1), queryValue(query, "h")) : Optional.empty();
            default -> Optional.empty();
        };
    }

    private static boolean isHttp(String scheme) {
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    private static Optional<ParsedVideo> youtube(String videoId) {
        if (videoId == null || !YOUTUBE_ID.matcher(videoId).matches()) {
            return Optional.empty();
        }
        return Optional.of(new ParsedVideo(VideoPlatform.YOUTUBE, videoId, null));
    }

    /** 해시가 형식에 맞지 않으면 오류가 아니라 해시 없이 받는다(17 §2.1 7). */
    private static Optional<ParsedVideo> vimeo(String videoId, String hash) {
        if (videoId == null || !VIMEO_ID.matcher(videoId).matches()) {
            return Optional.empty();
        }
        String vimeoHash = hash != null && VIMEO_HASH.matcher(hash).matches() ? hash : null;
        return Optional.of(new ParsedVideo(VideoPlatform.VIMEO, videoId, vimeoHash));
    }

    /** 경로 조각은 화면의 {@code URL.pathname}처럼 퍼센트 인코딩을 풀지 않는다. */
    private static List<String> segments(String rawPath) {
        if (rawPath == null) {
            return List.of();
        }
        return Arrays.stream(rawPath.split("/")).filter(part -> !part.isEmpty()).toList();
    }

    private static String part(List<String> parts, int index) {
        return index < parts.size() ? parts.get(index) : null;
    }

    /**
     * 화면의 {@code searchParams.get}처럼 같은 이름의 첫 값을 풀어서 돌려준다. 풀 수 없는 값은 null이다. 화면은 풀지 못한 {@code %}를 남기는데,
     * 그 값은 ID·해시 형식에 맞지 않아 결과가 같다.
     */
    private static String queryValue(String rawQuery, String name) {
        if (rawQuery == null) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            int equals = pair.indexOf('=');
            String rawName = equals < 0 ? pair : pair.substring(0, equals);
            if (name.equals(decode(rawName))) {
                return decode(equals < 0 ? "" : pair.substring(equals + 1));
            }
        }
        return null;
    }

    /**
     * {@code %xy}만 푼다. 화면은 {@code +}도 공백으로 바꾸지만 {@code +}와 공백 모두 ID·해시 형식에 없어 결과가 같다. {@code java.net.URLDecoder}는
     * 외부 호출 없음 검사의 허용 목록(ADR external_links/01 9번) 밖이라 쓰지 않는다.
     */
    private static String decode(String value) {
        try {
            return StringUtils.uriDecode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** ECMAScript {@code String.prototype.trim}이 지우는 글자(공백·줄 끝 문자, NBSP, BOM, 공백 구분자)를 앞뒤에서 지운다. */
    private static String trimLikeEcmaScript(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && ecmaScriptSpace(value.charAt(start))) {
            start++;
        }
        while (end > start && ecmaScriptSpace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean ecmaScriptSpace(char c) {
        return switch (c) {
            case '\t', '\n', '\u000B', '\f', '\r', '\uFEFF', '\u2028', '\u2029' -> true;
            default -> Character.getType(c) == Character.SPACE_SEPARATOR;
        };
    }
}
