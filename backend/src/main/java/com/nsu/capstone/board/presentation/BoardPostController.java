package com.nsu.capstone.board.presentation;

import com.nsu.capstone.board.application.BoardPostKeyReusedException;
import com.nsu.capstone.board.application.BoardPosts;
import com.nsu.capstone.board.application.PostSubmission;
import com.nsu.capstone.board.presentation.dto.BoardPostKeyReusedResponse;
import com.nsu.capstone.board.presentation.dto.BoardPostRequest;
import com.nsu.capstone.board.presentation.dto.BoardPostResponse;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "게시판")
@RequestMapping("/api/v1/board-posts")
@RequiredArgsConstructor
public class BoardPostController {

    private static final Pattern LOWERCASE_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final BoardPosts posts;

    @PostMapping
    @UserRequestLimit(RequestBudget.BOARD_POST)
    @ResponseStatus(HttpStatus.CREATED)
    public BoardPostResponse create(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(required = true) @RequestHeader(value = "Idempotency-Key", required = false)
                    String idempotencyKey,
            @RequestBody BoardPostRequest request) {
        UUID key = idempotencyKey(idempotencyKey);
        PostSubmission submission = new PostSubmission(request.category(), request.title(), request.body());
        return BoardPostResponse.from(posts.create(userId(jwt), key, submission));
    }

    @DeleteMapping("/{postId}")
    @UserRequestLimit(RequestBudget.BOARD_POST)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        posts.delete(userId(jwt), postId(postId));
    }

    /** 이 컨트롤러만 {@code postId}를 더한 422 본문을 낸다. 전역 오류 형식(`ErrorResponse`)은 바꾸지 않는다. */
    @ExceptionHandler(BoardPostKeyReusedException.class)
    ResponseEntity<BoardPostKeyReusedResponse> keyReused(BoardPostKeyReusedException exception) {
        return ResponseEntity.status(exception.getErrorCode().getHttpStatus())
                .body(BoardPostKeyReusedResponse.from(exception));
    }

    /**
     * 키를 직접 검사한다. 헤더 누락을 Spring이 처리하면 표준 400이 되는데(03 §5.3.1), 이 API는 {@code VALIDATION_ERROR}로
     * 돌려준다.
     */
    // shortcut: EventController의 같은 검사를 복사했다. 세 번째 사용처가 생기면 global.web으로 올린다
    private static UUID idempotencyKey(String value) {
        if (value == null || !LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return UUID.fromString(value);
    }

    /** 경로 값은 문자열로 받아 직접 검사한다. UUID 타입으로 받으면 변환 실패가 Spring 표준 400이 된다(00 §8). */
    private static UUID postId(String value) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_BOARD_POST_ID);
        }
        return UUID.fromString(value);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
