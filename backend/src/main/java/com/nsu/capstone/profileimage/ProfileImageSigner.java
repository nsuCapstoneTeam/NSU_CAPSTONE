package com.nsu.capstone.profileimage;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 객체 키를 서명 주소로 바꾼다(ADR profile_image/00 D12). */
@Slf4j
@RequiredArgsConstructor
class ProfileImageSigner {

    /** 항목 하나는 1KB 미만이다 */
    private static final int MAX_REMEMBERED = 10_000;

    private final ProfileImageStore store;
    private final Duration ttl;
    private final Clock clock;
    private final Map<String, SignedUrl> issued = new ConcurrentHashMap<>();

    /** {@link #signAll}의 한 개짜리 */
    Optional<ProfileImageUrl> sign(String objectKey) {
        return Optional.ofNullable(signAll(Map.of(objectKey, objectKey)).get(objectKey));
    }

    /**
     * 서명에 실패한 항목은 결과에 없다. 이미지 때문에 본 응답이 실패하지 않는다. 오류는 몇 개가 실패했든 호출에 한 번만 남기고
     * 객체 키는 적지 않는다(ADR D11).
     */
    <K> Map<K, ProfileImageUrl> signAll(Map<K, String> objectKeys) {
        Map<K, ProfileImageUrl> urls = new HashMap<>();
        RuntimeException failure = null;
        int failed = 0;
        for (Map.Entry<K, String> entry : objectKeys.entrySet()) {
            try {
                signOne(entry.getValue()).ifPresent(url -> urls.put(entry.getKey(), url));
            } catch (RuntimeException e) {
                failure = e;
                failed++;
            }
        }
        if (failure != null) {
            log.error("프로필 이미지 주소를 만들지 못했다: {}개", failed, failure);
        }
        return urls;
    }

    /** 남은 시간이 서명 기간의 절반 이상인 주소는 다시 내준다. 같은 주소라야 브라우저 캐시가 맞는다. */
    private Optional<ProfileImageUrl> signOne(String objectKey) {
        SignedUrl memo = issued.get(objectKey);
        if (memo != null && isFreshEnough(memo)) {
            return Optional.of(new ProfileImageUrl(memo.url()));
        }
        return store.presign(objectKey, ttl).map(signed -> {
            remember(objectKey, signed);
            return new ProfileImageUrl(signed.url());
        });
    }

    private boolean isFreshEnough(SignedUrl signed) {
        return !signed.reusableUntil().isBefore(clock.instant().plus(ttl.dividedBy(2)));
    }

    private void remember(String objectKey, SignedUrl signed) {
        if (issued.size() >= MAX_REMEMBERED) {
            issued.values().removeIf(memo -> !isFreshEnough(memo));
            // shortcut: 모두 살아 있으면 통째로 비운다, 서버 하나가 10분 안에 1만 개 넘게 서명하게 되면 다시 본다
            if (issued.size() >= MAX_REMEMBERED) {
                issued.clear();
            }
        }
        issued.put(objectKey, signed);
    }
}
