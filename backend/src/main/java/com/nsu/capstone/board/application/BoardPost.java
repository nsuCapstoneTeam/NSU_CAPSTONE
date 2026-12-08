package com.nsu.capstone.board.application;

import java.time.Instant;
import java.util.UUID;

/** 저장된 지우지 않은 게시글. */
record BoardPost(UUID id, UUID authorId, BoardCategory category, String title, String body, Instant createdAt) {}
