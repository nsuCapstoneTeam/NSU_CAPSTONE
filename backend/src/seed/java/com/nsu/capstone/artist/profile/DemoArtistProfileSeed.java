package com.nsu.capstone.artist.profile;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** 회차 시드의 아티스트 프로필. 저장 메서드와 본문 타입이 package-private라 seed 소스의 같은 패키지에 둔다(ADR demo_environment/03 §6). */
public final class DemoArtistProfileSeed {

    private DemoArtistProfileSeed() {}

    public static void save(ArtistProfiles profiles, UUID artistId, String name, String regionCode) {
        profiles.save(
                artistId,
                new ArtistProfileRequest(
                        name,
                        "시연용 가상 아티스트입니다.",
                        List.of("SOLO"),
                        List.of("POP", "BALLAD", "ACOUSTIC"),
                        List.of(regionCode),
                        BigDecimal.valueOf(300_000),
                        BigDecimal.valueOf(700_000)));
    }
}
