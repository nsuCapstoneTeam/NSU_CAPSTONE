package com.nsu.capstone.profileimage;

import com.nsu.capstone.global.image.NormalizedImage;
import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/** 저장소를 끈 환경. 올리기는 여기까지 오지 않고, 지우기는 키가 대기열에 남는다. */
class DisabledProfileImageStore implements ProfileImageStore {

    @Override
    public void put(String objectKey, NormalizedImage image) {
        throw new IllegalStateException("프로필 이미지 저장소가 꺼져 있다");
    }

    @Override
    public void requirePermanentDeletes() {
        // 쓰는 저장소가 없다
    }

    @Override
    public Optional<SignedUrl> presign(String objectKey, Duration ttl) {
        return Optional.empty();
    }

    @Override
    public Set<String> deleteAll(Collection<String> objectKeys) {
        return Set.of();
    }
}
