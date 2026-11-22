package com.nsu.capstone.comment.application;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** event_comments를 읽고 쓰는 유일한 클래스(ADR event_comments/00 "모듈 경계"). */
@Repository
@RequiredArgsConstructor
class EventCommentStore {

    private final JdbcClient jdbc;

    void insert(EventComment comment) {
        jdbc.sql("""
                INSERT INTO event_comments (id, event_id, author_id, parent_id, body, created_at)
                VALUES (:id, :eventId, :authorId, :parentId, :body, :createdAt)""")
                .param("id", comment.id())
                .param("eventId", comment.eventId())
                .param("authorId", comment.authorId())
                .param("parentId", comment.parentId())
                .param("body", comment.body())
                .param("createdAt", OffsetDateTime.ofInstant(comment.createdAt(), ZoneOffset.UTC))
                .update();
    }
}
