package com.nsu.capstone.comment.application;

/** 스레드 목록의 한 줄. 최상위 댓글과, 같은 문장에서 센 지우지 않은 답글 수다. */
record CommentThread(EventComment root, int replyCount) {}
