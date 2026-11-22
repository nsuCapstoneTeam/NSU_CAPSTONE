package com.nsu.capstone.comment.application;

import com.nsu.capstone.identity.application.AccountWriteAccess;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link CommentWriters}를 계정 상태 확인({@link AccountWriteAccess})으로 잇는 어댑터. */
@Component
@RequiredArgsConstructor
class AccountCommentWriters implements CommentWriters {

    private final AccountWriteAccess accounts;

    @Override
    public Writer require(UUID userId) {
        return new Writer(userId, accounts.requireActive(userId));
    }
}
