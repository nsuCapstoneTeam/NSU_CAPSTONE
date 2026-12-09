package com.nsu.capstone.board.application;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 삭제 판정에 필요한 글의 작성자와 삭제 시각. 지운 글이어도 읽을 수 있다. */
record PostOwner(UUID authorId, @Nullable Instant deletedAt) {}
