package com.nsu.capstone.comment.application;

import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PUBLIC 행사의 댓글과 1단계 답글(10 행사 댓글 API). 모든 공개 메서드가 한 트랜잭션이다.
 */
@Service
@RequiredArgsConstructor
public class EventComments {

    private final CommentWriters writers;
    private final AuthorNames authorNames;
    private final EventAccess events;
    private final EventCommentStore store;
    private final UuidV7Generator ids;
    private final Clock clock;

    @Transactional
    public CommentView post(UUID callerId, UUID eventId, String rawBody) {
        writers.require(callerId);
        Event event = events.load(eventId, callerId, EventAccess.Operation.VIEW);
        // cursor와 DB 값이 같도록 저장 전에 마이크로초로 자른다(ADR event_comments/00 "목록 모양과 cursor")
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        EventComment saved = new EventComment(ids.generate(), eventId, null, callerId, rawBody, now, null, null);
        store.insert(saved);
        AuthorName author = authorNames.find(List.of(callerId)).get(callerId);
        return new CommentView(
                saved.id(),
                null,
                saved.body(),
                new CommentView.Author(
                        author.role(), author.name(), event.getEventPartnerId().equals(callerId)),
                true,
                false,
                saved.createdAt(),
                null,
                0);
    }
}
