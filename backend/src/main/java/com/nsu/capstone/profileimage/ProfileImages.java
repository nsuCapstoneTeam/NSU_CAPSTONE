package com.nsu.capstone.profileimage;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 다른 모듈이 프로필 이미지 주소를 얻는 유일한 길(ADR profile_image/00 D11). */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ProfileImages {

    private final ProfileImageTable table;
    private final ProfileImageSigner signer;
    private final boolean storageEnabled;

    /** 호출자 자신의 이미지. 계정 상태는 보지 않는다. */
    public Optional<ProfileImageUrl> mine(Jwt caller) {
        requireNoTransaction();
        if (!storageEnabled) {
            return Optional.empty();
        }
        UUID userId = UUID.fromString(caller.getSubject());
        return readSafely(() -> table.keyOf(userId), Optional.<String>empty()).flatMap(signer::sign);
    }

    /** ACTIVE ARTIST의 이미지만 돌려준다. 이미지가 없거나 서명에 실패한 아티스트는 맵에 없다. 조회는 1번이다. */
    public Map<UUID, ProfileImageUrl> ofArtists(Collection<UUID> artistIds) {
        requireNoTransaction();
        if (!storageEnabled || artistIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ProfileImageUrl> urls = new HashMap<>();
        readSafely(() -> table.activeArtistKeys(artistIds), Map.<UUID, String>of())
                .forEach((artistId, objectKey) -> signer.sign(objectKey).ifPresent(url -> urls.put(artistId, url)));
        return urls;
    }

    /** 이미지 때문에 본 응답이 실패하지 않는다. 본 응답의 쓰기는 이미 커밋됐을 수 있다(ADR D11). */
    private static <T> T readSafely(Supplier<T> read, T fallback) {
        try {
            return read.get();
        } catch (DataAccessException e) {
            log.error("프로필 이미지를 조회하지 못했다", e);
            return fallback;
        }
    }

    /** 서명은 자격 증명을 갱신하며 네트워크를 쓸 수 있다. 그동안 DB 연결을 잡지 않는다(ADR D11). */
    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("프로필 이미지 주소는 트랜잭션 밖에서만 만든다");
        }
    }
}
