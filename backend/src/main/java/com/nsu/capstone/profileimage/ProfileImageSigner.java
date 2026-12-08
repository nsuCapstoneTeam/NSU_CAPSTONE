package com.nsu.capstone.profileimage;

import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;

/** 객체 키를 서명 주소로 바꾼다(ADR profile_image/00 D12). */
@RequiredArgsConstructor
class ProfileImageSigner {

    private final ProfileImageStore store;
    private final Duration ttl;

    Optional<ProfileImageUrl> sign(String objectKey) {
        return store.presign(objectKey, ttl).map(signed -> new ProfileImageUrl(signed.url()));
    }
}
