package com.nsu.capstone.board.application;

import com.nsu.capstone.community.author.AuthorDisplay;
import com.nsu.capstone.community.author.CommunityAuthors;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.text.LikePattern;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 자유게시판 글의 작성·삭제·목록·상세(14 게시판 API). 모든 공개 메서드가 DB를 한 트랜잭션에서 읽고 쓴다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BoardPosts {

    /** PostgreSQL SQL state {@code lock_not_available}: {@code lock_timeout}을 넘겨 끊긴 대기 */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final CommunityAuthors authors;
    private final BoardPostStore store;
    private final UuidV7Generator ids;
    private final Clock clock;
    private final PlatformTransactionManager transactions;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BoardPostView create(UUID callerId, UUID idempotencyKey, PostSubmission submission) {
        return withLockCap(callerId, () -> doCreate(callerId, idempotencyKey, submission));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BoardPostView edit(UUID callerId, UUID postId, PostSubmission submission) {
        return withLockCap(callerId, () -> doEdit(callerId, postId, submission));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(UUID callerId, UUID postId) {
        withLockCap(callerId, () -> {
            doDelete(callerId, postId);
            return null;
        });
    }

    /** 쿼리 값을 먼저 검사하고, 맞으면 한 스냅숏에서 읽는다. {@code rawQuery}가 있으면 검색어에 맞는 글만 읽는다. */
    public BoardPostSlice list(
            UUID callerId,
            @Nullable String rawCursor,
            @Nullable String rawSize,
            @Nullable String rawCategory,
            @Nullable String rawQuery) {
        PageSize size = PageSize.parse(rawSize);
        PostCursor cursor = PostCursor.parse(rawCursor);
        BoardCategory category = rawCategory == null ? null : PostDraft.category(rawCategory);
        LikePattern pattern = rawQuery == null ? null : LikePattern.containing(PostDraft.title(rawQuery));
        // 격리 수준을 정한 트랜잭션은 시작할 때 연결을 빌린다. 틀린 값의 400이 연결을 빌리지 않게 검사를 트랜잭션 밖에 둔다
        return readOnlySnapshot().execute(status -> {
            if (pattern != null) {
                store.limitSearchLifetime();
            }
            return page(callerId, category, cursor, size, pattern);
        });
    }

    private BoardPostSlice page(
            UUID callerId,
            @Nullable BoardCategory category,
            @Nullable PostCursor cursor,
            PageSize size,
            @Nullable LikePattern pattern) {
        // 한 건 더 읽어 다음 쪽이 있는지 안다. 그래야 마지막 쪽 뒤에 빈 쪽이 오지 않는다
        List<BoardPost> fetched = pattern == null
                ? store.latest(category, cursor, size.value() + 1)
                : store.search(category, cursor, size.value() + 1, pattern, authors.idsNamedLike(pattern));
        boolean hasNext = fetched.size() > size.value();
        List<BoardPost> page = hasNext ? fetched.subList(0, size.value()) : fetched;
        // 작성자 이름은 한 쪽에 한 번 모아 읽는다. 쪽 하나의 SQL 문장 수가 작성자 수와 관계없이 같다(14 §13.3)
        Map<UUID, AuthorDisplay> authorsById = authors.displayOf(
                page.stream().map(BoardPost::authorId).distinct().toList());
        List<BoardPostView> items =
                page.stream().map(post -> view(post, callerId, authorsById)).toList();
        return new BoardPostSlice(items, hasNext ? PostCursor.of(page.getLast()).encode() : null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BoardPostView get(UUID callerId, UUID postId) {
        BoardPost post = store.find(postId).orElseThrow(() -> new BusinessException(ErrorCode.BOARD_POST_NOT_FOUND));
        return view(post, callerId);
    }

    private BoardPostView doEdit(UUID callerId, UUID postId, PostSubmission submission) {
        // 쓰기 자격이 내용 검사와 글 조회보다 앞이다. 자격이 없는 사람은 글이 있는지, 누구 글인지 알 수 없다(14 §7.1)
        authors.requireWriter(callerId);
        PostDraft draft = PostDraft.parse(submission);
        BoardPost post = store.lockOwnLive(postId, callerId).orElseThrow(() -> notEditable(postId, callerId));
        if (post.hasSameContent(draft)) {
            return view(post, callerId);
        }
        // DB 값과 같도록 저장 전에 마이크로초로 자른다
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        store.update(postId, draft, now);
        return view(post.edited(draft, now), callerId);
    }

    /**
     * 작성자의 지우지 않은 글을 잠그지 못했다. 지운 글은 작성자에게도 없는 글과 같다. 지우지 않은 남의 글만 403이다(14 §7.1).
     */
    private BusinessException notEditable(UUID postId, UUID callerId) {
        boolean othersLivePost = store.owner(postId)
                .filter(owner -> owner.deletedAt() == null && !owner.authorId().equals(callerId))
                .isPresent();
        return new BusinessException(othersLivePost ? ErrorCode.ACCESS_DENIED : ErrorCode.BOARD_POST_NOT_FOUND);
    }

    private void doDelete(UUID callerId, UUID postId) {
        if (store.softDelete(postId, callerId, clock.instant().truncatedTo(ChronoUnit.MICROS))) {
            return;
        }
        PostOwner owner = store.owner(postId).orElseThrow(() -> new BusinessException(ErrorCode.BOARD_POST_NOT_FOUND));
        if (!owner.authorId().equals(callerId)) {
            // 작성자가 아닌 사람에게는 지운 글이 없는 글과 같아야 한다(14 계약 §7.1)
            throw new BusinessException(
                    owner.deletedAt() != null ? ErrorCode.BOARD_POST_NOT_FOUND : ErrorCode.ACCESS_DENIED);
        }
        // 남은 경우는 작성자가 이미 지운 글이다. 그대로 성공이다(멱등)
    }

    private BoardPostView doCreate(UUID callerId, UUID idempotencyKey, PostSubmission submission) {
        // 쓰기 자격이 내용 검사보다 앞이다. 자격이 없는 사람에게 내용 규칙을 알려 주지 않는다(14 §7.1)
        authors.requireWriter(callerId);
        PostDraft draft = PostDraft.parse(submission);
        // DB 값과 같도록 저장 전에 마이크로초로 자른다
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return switch (store.insert(ids.generate(), callerId, idempotencyKey, draft, now)) {
            case PostWrite.Created created -> view(created.post(), callerId);
            case PostWrite.Existing existing -> replay(existing, draft, callerId);
            case PostWrite.Deleted deleted -> throw new BusinessException(ErrorCode.BOARD_POST_NOT_FOUND);
        };
    }

    /**
     * 잠금 하나를 3초까지만 기다리게 하고, 그 시간을 넘긴 오류만 503 {@code BOARD_POST_BUSY}로 옮긴다. 다른 DB 오류는 그대로
     * 올려 500과 오류 로그로 남긴다(14 계약 §8.1).
     */
    private <T> T withLockCap(UUID callerId, Supplier<T> action) {
        // shortcut: 잠금 하나당 3초만 제한하고 요청 전체의 상한은 없다(작성·수정은 최대 2번 약 6초), 계약 §8.1이 바뀌면 다시 본다
        store.limitLockWait();
        try {
            return action.get();
        } catch (DataAccessException e) {
            if (isLockTimeout(e)) {
                // 전역 핸들러는 BusinessException을 기록하지 않는다. 여기서 남기지 않으면 DB 지연을 서버 로그로 알 수 없다
                log.warn("게시글 잠금을 3초 안에 잡지 못했다: 사용자 {}", callerId);
                throw new BusinessException(ErrorCode.BOARD_POST_BUSY);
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

    /** 같은 키의 글이 있다. 내용 해시가 같으면 그 글을 그대로 돌려주고, 다르면 그 글의 id와 함께 거절한다. */
    private BoardPostView replay(PostWrite.Existing existing, PostDraft draft, UUID callerId) {
        if (!existing.requestHash().equals(draft.requestHash())) {
            throw new BoardPostKeyReusedException(existing.post().id());
        }
        return view(existing.post(), callerId);
    }

    private TransactionTemplate readOnlySnapshot() {
        TransactionTemplate template = new TransactionTemplate(transactions);
        template.setReadOnly(true);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return template;
    }

    private BoardPostView view(BoardPost post, UUID callerId) {
        return view(post, callerId, authors.displayOf(List.of(post.authorId())));
    }

    private static BoardPostView view(BoardPost post, UUID callerId, Map<UUID, AuthorDisplay> authorsById) {
        AuthorDisplay author = authorsById.get(post.authorId());
        return new BoardPostView(
                post.id(),
                post.category(),
                post.title(),
                post.body(),
                author,
                post.authorId().equals(callerId),
                post.createdAt(),
                post.editedAt());
    }
}
