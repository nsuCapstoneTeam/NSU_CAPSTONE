package com.nsu.capstone.profileimage;

import com.nsu.capstone.global.image.NormalizedImage;
import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/** 이미지 객체 저장소. S3 구현과 꺼짐 구현이 있다. */
interface ProfileImageStore {

    /** Content-Type과 Cache-Control 메타데이터를 함께 쓴다. */
    void put(String objectKey, NormalizedImage image);

    /** 지운 객체가 이전 버전으로 남는 버킷이거나 확인하지 못하면 {@link IllegalStateException}을 던진다. */
    void requirePermanentDeletes();

    /** 저장소를 껐으면 빈 값이다. */
    Optional<SignedUrl> presign(String objectKey, Duration ttl);

    /**
     * @param objectKeys 한 번에 1,000개까지
     * @return 지워진(또는 원래 없던) 키. 지우지 못한 키는 빠진다
     */
    Set<String> deleteAll(Collection<String> objectKeys);
}
