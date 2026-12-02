package com.nsu.capstone.music;

import com.nsu.capstone.verification.identity.IdentityName;

/** 등록부 레코드가 곡 제호와 본인확인 이름에 맞는지 판정한다(04 §3.2 대조 기준) */
final class RegistryMatch {

    private static final String MUSIC = "음악";

    private RegistryMatch() {}

    static boolean isMatched(RegistryRecord record, MusicTitle title, IdentityName name) {
        return record.classification().equals(MUSIC)
                && record.title().equals(title.value())
                && record.holderNames().contains(name.value());
    }
}
