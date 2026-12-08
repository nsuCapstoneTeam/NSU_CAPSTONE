package com.nsu.capstone.profileimage;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 이미지를 바꾸고 지우는 순서를 정한다. 트랜잭션 안에서는 저장소를 부르지 않는다(ADR profile_image/00 D7). */
@Component
@RequiredArgsConstructor
class ProfileImageWriter {

    private final ProfileImageTable table;
    private final TransactionTemplate transaction;

    /** 계정 상태는 보지 않는다. 이미지가 없어도 성공이다. */
    void remove(UUID userId) {
        transaction.executeWithoutResult(status -> {
            table.limitLockWait();
            table.remove(userId).ifPresent(table::enqueueDeletion);
        });
    }
}
