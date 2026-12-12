package com.nsu.capstone.stageplan;

import com.nsu.capstone.global.image.NormalizedImage;
import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

// shortcut: 프로필 이미지 저장·서명·정리 코드를 복사했다, 세 번째 파일 기능을 만들 때 global로 합친다
/** 저장소를 끈 환경. 올리기는 여기까지 오지 않고, 지우기는 키가 대기열에 남는다. */
class DisabledStagePlanStore implements StagePlanStore {

    @Override
    public void put(String objectKey, NormalizedImage image) {
        throw new IllegalStateException("무대 도면 저장소가 꺼져 있다");
    }

    @Override
    public void requirePermanentDeletes() {
        // 쓰는 저장소가 없다
    }

    @Override
    public Optional<SignedUrl> presign(String objectKey, Duration ttl) {
        StagePlanStore.requireNoTransaction();
        return Optional.empty();
    }

    @Override
    public Set<String> deleteAll(Collection<String> objectKeys) {
        StagePlanStore.requireNoTransaction();
        return Set.of();
    }
}
