package com.nsu.capstone.comment.application;

import java.util.UUID;

/**
 * 댓글을 쓸 자격(10 행사 댓글 API §2)을 확인하는 입구. 호출하는 트랜잭션 안에서 사용자의 {@code users} 행을
 * 잠그고 확인한다. 자격이 없으면 403 {@code ACCESS_DENIED}, {@code IDENTITY_VERIFICATION_REQUIRED},
 * {@code PROFILE_REQUIRED} 순으로 거절한다.
 */
interface CommentWriters {

    Writer require(UUID userId);
}
