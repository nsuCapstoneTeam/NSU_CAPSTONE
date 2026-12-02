package com.nsu.capstone.comment.application;

import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.support.UuidV7Generator;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * PUBLIC 행사의 댓글과 1단계 답글(10 행사 댓글 API). 모든 공개 메서드가 한 트랜잭션이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EventComments {

    /** PostgreSQL SQL state {@code lock_not_available}: {@code lock_timeout}을 넘겨 끊긴 대기 */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final CommentWriters writers;
    private final AuthorNames authorNames;
    private final EventAccess events;
    private final EventCommentStore store;
    private final UuidV7Generator ids;
    private final Clock clock;

    @Transactional
    public CommentView post(UUID callerId, UUID eventId, @Nullable String rawBody) {
        return withLockCap(callerId, () -> doPost(callerId, eventId, rawBody));
    }

    private CommentView doPost(UUID callerId, UUID eventId, @Nullable String rawBody) {
        writers.require(callerId);
        CommentBody body = CommentBody.parse(rawBody);
        Event event = publicEvent(eventId, callerId, ErrorCode.EVENT_NOT_FOUND);
        return save(callerId, event, null, body);
    }

    @Transactional
    public CommentView reply(UUID callerId, UUID parentId, @Nullable String rawBody) {
        return withLockCap(callerId, () -> doReply(callerId, parentId, rawBody));
    }

    private CommentView doReply(UUID callerId, UUID parentId, @Nullable String rawBody) {
        writers.require(callerId);
        CommentBody body = CommentBody.parse(rawBody);
        EventComment parent =
                store.find(parentId).orElseThrow(() -> new BusinessException(ErrorCode.COMMENT_NOT_FOUND));
        Event event = publicEvent(parent.eventId(), callerId, ErrorCode.COMMENT_NOT_FOUND);
        if (parent.parentId() != null || parent.deletedAt() != null) {
            throw new BusinessException(ErrorCode.COMMENT_NOT_REPLYABLE);
        }
        return save(callerId, event, parentId, body);
    }

    @Transactional
    public CommentView edit(UUID callerId, UUID commentId, @Nullable String rawBody) {
        return withLockCap(callerId, () -> doEdit(callerId, commentId, rawBody));
    }

    private CommentView doEdit(UUID callerId, UUID commentId, @Nullable String rawBody) {
        writers.require(callerId);
        CommentBody body = CommentBody.parse(rawBody);
        // 숨은 댓글과 남의 댓글에 걸린 잠금이 503으로 드러나지 않도록 잠그기 전에 거절한다(10 계약 §7.1)
        EventComment found =
                store.find(commentId).orElseThrow(() -> new BusinessException(ErrorCode.COMMENT_NOT_FOUND));
        Event event = publicEvent(found.eventId(), callerId, ErrorCode.COMMENT_NOT_FOUND);
        if (found.deletedAt() != null) {
            throw new BusinessException(ErrorCode.COMMENT_NOT_FOUND);
        }
        if (!found.authorId().equals(callerId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        // 잠그고 다시 읽는다. 그 사이 겹친 삭제·수정이 끝난 뒤의 값을 봐야 한다(10 계약 §8.2)
        EventComment comment = store.findForEdit(commentId)
                .filter(locked -> locked.deletedAt() == null)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMENT_NOT_FOUND));
        EventComment result = comment;
        // 같은 본문이면 아무것도 바꾸지 않는다. editedAt도 그대로다(10 계약 §6)
        if (!body.value().equals(comment.body())) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            store.updateBody(commentId, body.value(), now);
            result = new EventComment(
                    comment.id(),
                    comment.eventId(),
                    comment.parentId(),
                    comment.authorId(),
                    body.value(),
                    comment.createdAt(),
                    now,
                    null);
        }
        Integer replyCount = comment.parentId() == null ? store.liveReplyCount(commentId) : null;
        return view(result, callerId, event, authorNames.find(List.of(callerId)), replyCount);
    }

    @Transactional
    public void delete(UUID callerId, UUID commentId) {
        withLockCap(callerId, () -> {
            doDelete(callerId, commentId);
            return null;
        });
    }

    private void doDelete(UUID callerId, UUID commentId) {
        EventComment comment =
                store.find(commentId).orElseThrow(() -> new BusinessException(ErrorCode.COMMENT_NOT_FOUND));
        if (!comment.authorId().equals(callerId)) {
            // 작성자가 아닌 사람에게는 지운 댓글이 없는 댓글과 같아야 한다(10 계약 §7.1)
            if (comment.deletedAt() != null) {
                throw new BusinessException(ErrorCode.COMMENT_NOT_FOUND);
            }
            publicEvent(comment.eventId(), callerId, ErrorCode.COMMENT_NOT_FOUND);
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        store.markDeleted(comment.id(), clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CommentSlice threads(UUID callerId, UUID eventId, @Nullable String rawCursor, @Nullable String rawSize) {
        // 검사 순서: cursor·size(400)가 행사 조회(404)보다 앞이다(10 계약 §7.1)
        PageSize size = PageSize.parse(rawSize);
        CommentCursor cursor = CommentCursor.parse(rawCursor);
        Event event = publicEvent(eventId, callerId, ErrorCode.EVENT_NOT_FOUND);
        // 한 건 더 읽어 다음 쪽이 있는지 안다. 그래야 마지막 쪽 뒤에 빈 쪽이 오지 않는다.
        List<CommentThread> fetched = cursor == null
                ? store.firstThreadPage(eventId, size.value() + 1)
                : store.threadPageAfter(eventId, cursor, size.value() + 1);
        boolean hasNext = fetched.size() > size.value();
        List<CommentThread> threads = hasNext ? fetched.subList(0, size.value()) : fetched;
        Map<UUID, AuthorName> names = authorNames.find(threads.stream()
                .map(CommentThread::root)
                .filter(root -> root.deletedAt() == null)
                .map(EventComment::authorId)
                .distinct()
                .toList());
        List<CommentView> items = threads.stream()
                .map(thread -> view(thread.root(), callerId, event, names, thread.replyCount()))
                .toList();
        String nextCursor = hasNext ? CommentCursor.of(threads.getLast().root()).encode() : null;
        return new CommentSlice(items, nextCursor);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CommentSlice replies(UUID callerId, UUID commentId, @Nullable String rawCursor, @Nullable String rawSize) {
        // 검사 순서: cursor·size(400)가 댓글 조회(404)보다 앞이다(10 계약 §7.1)
        PageSize size = PageSize.parse(rawSize);
        CommentCursor cursor = CommentCursor.parse(rawCursor);
        EventComment parent =
                store.find(commentId).orElseThrow(() -> new BusinessException(ErrorCode.COMMENT_NOT_FOUND));
        Event event = publicEvent(parent.eventId(), callerId, ErrorCode.COMMENT_NOT_FOUND);
        List<EventComment> fetched = cursor == null
                ? store.firstReplyPage(commentId, size.value() + 1)
                : store.replyPageAfter(commentId, cursor, size.value() + 1);
        boolean hasNext = fetched.size() > size.value();
        List<EventComment> replies = hasNext ? fetched.subList(0, size.value()) : fetched;
        Map<UUID, AuthorName> names = authorNames.find(
                replies.stream().map(EventComment::authorId).distinct().toList());
        List<CommentView> items = replies.stream()
                .map(reply -> view(reply, callerId, event, names, null))
                .toList();
        return new CommentSlice(
                items, hasNext ? CommentCursor.of(replies.getLast()).encode() : null);
    }

    /**
     * 잠금 하나를 3초까지만 기다리게 하고, 그 시간을 넘긴 오류만 503 {@code COMMENT_BUSY}로 옮긴다.
     * 다른 DB 오류는 그대로 올려 500과 오류 로그로 남긴다(10 계약 §8.1).
     */
    private <T> T withLockCap(UUID callerId, Supplier<T> action) {
        store.capLockWait();
        try {
            return action.get();
        } catch (DataAccessException e) {
            if (isLockTimeout(e)) {
                // 전역 핸들러는 BusinessException을 기록하지 않는다. 여기서 남기지 않으면 DB 지연을 서버 로그로 알 수 없다
                log.warn("댓글 잠금을 3초 안에 잡지 못했다: 사용자 {}", callerId);
                throw new BusinessException(ErrorCode.COMMENT_BUSY);
            }
            throw e;
        }
    }

    /** Spring이 이 오류를 어떤 예외로 옮기든 원인 {@link SQLException}의 SQL state가 lock_not_available(55P03)인지 본다. */
    private static boolean isLockTimeout(DataAccessException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return LOCK_NOT_AVAILABLE.equals(sql.getSQLState());
            }
        }
        return false;
    }

    private CommentView save(UUID callerId, Event event, @Nullable UUID parentId, CommentBody body) {
        // cursor와 DB 값이 같도록 저장 전에 마이크로초로 자른다(ADR event_comments/00 "목록 모양과 cursor")
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        EventComment saved =
                new EventComment(ids.generate(), event.getId(), parentId, callerId, body.value(), now, null, null);
        store.insert(saved);
        Map<UUID, AuthorName> names = authorNames.find(List.of(callerId));
        return view(saved, callerId, event, names, parentId == null ? 0 : null);
    }

    private static CommentView view(
            EventComment comment,
            UUID callerId,
            Event event,
            Map<UUID, AuthorName> names,
            @Nullable Integer replyCount) {
        if (comment.deletedAt() != null) {
            // 지운 댓글은 자리만 남긴다. 본문·작성자·수정 시각은 알리지 않는다(10 계약 §4 불변식)
            return new CommentView(comment.id(), null, null, null, false, true, comment.createdAt(), null, replyCount);
        }
        AuthorName author = names.get(comment.authorId());
        return new CommentView(
                comment.id(),
                comment.parentId(),
                comment.body(),
                new CommentView.Author(
                        author.role(), author.name(), event.getEventPartnerId().equals(comment.authorId())),
                comment.authorId().equals(callerId),
                false,
                comment.createdAt(),
                comment.editedAt(),
                replyCount);
    }

    /**
     * 댓글을 쓰고 읽을 수 있는 행사. {@code VIEW}를 통과해도 PUBLIC이 아니면(등록자의 PRIVATE 행사) 404다. 취소·시작한
     * 행사도 PUBLIC이면 허용한다(ADR event_comments/00 "행사 판정 위치"). 행사 id로 들어온 요청은 {@code
     * EVENT_NOT_FOUND}, 댓글 id로 들어온 요청은 {@code COMMENT_NOT_FOUND}로 거절해 행사가 있다는 사실이 새지 않게 한다.
     */
    private Event publicEvent(UUID eventId, UUID callerId, ErrorCode notFound) {
        Event event;
        try {
            event = events.load(eventId, callerId, EventAccess.Operation.VIEW);
        } catch (BusinessException e) {
            throw e.getErrorCode() == ErrorCode.EVENT_NOT_FOUND ? new BusinessException(notFound) : e;
        }
        if (event.getVisibility() != Visibility.PUBLIC) {
            throw new BusinessException(notFound);
        }
        return event;
    }
}
