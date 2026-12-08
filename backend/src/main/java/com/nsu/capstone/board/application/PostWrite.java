package com.nsu.capstone.board.application;

/** {@link BoardPostStore#insert}의 결과. 같은 (작성자, 키)의 글이 이미 있는지에 따라 셋 중 하나다(14 게시판 API §5). */
sealed interface PostWrite {

    /** 새 글을 저장했다. */
    record Created(BoardPost post) implements PostWrite {}

    /** 같은 키로 먼저 저장한 지우지 않은 글이 있다. {@code requestHash}는 그 글을 저장할 때 기록한 내용 해시다. */
    record Existing(BoardPost post, String requestHash) implements PostWrite {}

    /** 같은 키로 먼저 저장한 글을 지웠다. */
    record Deleted() implements PostWrite {}
}
