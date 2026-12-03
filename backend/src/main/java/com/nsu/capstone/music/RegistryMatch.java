package com.nsu.capstone.music;

import com.nsu.capstone.verification.identity.IdentityName;
import java.text.Normalizer;
import java.util.regex.Pattern;

/** 등록부 레코드가 곡 제호와 본인확인 이름에 맞는지 판정한다(04 §3.2 대조 기준) */
final class RegistryMatch {

    private static final String MUSIC = "음악";
    private static final Pattern SPACING = Pattern.compile("[\\p{javaWhitespace}\\p{Zs}]+");

    private RegistryMatch() {}

    static boolean isMatched(RegistryRecord record, MusicTitle title, IdentityName name) {
        String realName = comparableName(name.value());
        return isMusic(record.classification())
                && comparableTitle(record.title()).equals(comparableTitle(title.value()))
                && record.holderNames().stream()
                        .anyMatch(holder -> comparableName(holder).equals(realName));
    }

    /** 음악 저작물의 분류 값인지. 앞뒤 공백과 정규화 형식 차이는 보지 않는다. */
    static boolean isMusic(String classification) {
        return comparableText(classification).equals(MUSIC);
    }

    private static String comparableTitle(String title) {
        return comparableText(title)
                .codePoints()
                .map(c -> c >= 'A' && c <= 'Z' ? c - 'A' + 'a' : c)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
    }

    private static String comparableName(String name) {
        return comparableText(name).replace(" ", "");
    }

    /** NFC로 맞추고, 이어진 공백(NBSP 등 포함)은 하나로 보며, 앞뒤 공백은 지운다. */
    private static String comparableText(String value) {
        return SPACING.matcher(Normalizer.normalize(value, Normalizer.Form.NFC))
                .replaceAll(" ")
                .strip();
    }
}
