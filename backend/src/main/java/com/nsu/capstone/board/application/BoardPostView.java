package com.nsu.capstone.board.application;

import com.nsu.capstone.community.author.AuthorDisplay;
import java.time.Instant;
import java.util.UUID;

/** 호출자가 본 게시글 하나(14 게시판 API §4). */
public record BoardPostView(
        UUID id,
        BoardCategory category,
        String title,
        String body,
        AuthorDisplay author,
        boolean isMine,
        Instant createdAt) {}
