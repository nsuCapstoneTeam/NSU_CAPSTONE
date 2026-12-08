package com.nsu.capstone.profileimage;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.Jwt;

/** 다른 모듈이 프로필 이미지 주소를 얻는 유일한 길(ADR profile_image/00 D11). */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ProfileImages {

    private final ProfileImageTable table;
    private final ProfileImageSigner signer;
    private final boolean storageEnabled;

    /** 호출자 자신의 이미지. 계정 상태는 보지 않는다. */
    public Optional<ProfileImageUrl> mine(Jwt caller) {
        return table.keyOf(UUID.fromString(caller.getSubject())).flatMap(signer::sign);
    }

    /** ACTIVE ARTIST의 이미지만 돌려준다. 이미지가 없거나 서명에 실패한 아티스트는 맵에 없다. 조회는 1번이다. */
    public Map<UUID, ProfileImageUrl> ofArtists(Collection<UUID> artistIds) {
        if (artistIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ProfileImageUrl> urls = new HashMap<>();
        table.activeArtistKeys(artistIds)
                .forEach((artistId, objectKey) -> signer.sign(objectKey).ifPresent(url -> urls.put(artistId, url)));
        return urls;
    }
}
