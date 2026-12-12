package com.nsu.capstone.board.presentation;

import com.nsu.capstone.board.application.BoardCategory;
import com.nsu.capstone.board.application.BoardPostKeyReusedException;
import com.nsu.capstone.board.application.BoardPosts;
import com.nsu.capstone.board.application.PostSubmission;
import com.nsu.capstone.board.presentation.dto.BoardPostKeyReusedResponse;
import com.nsu.capstone.board.presentation.dto.BoardPostRequest;
import com.nsu.capstone.board.presentation.dto.BoardPostResponse;
import com.nsu.capstone.board.presentation.dto.BoardPostSliceResponse;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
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
    @ApiResponse(
            responseCode = "201",
            headers =
                    @Header(
                            name = "Location",
                            description = "만든 글의 상세 경로. 같은 키로 다시 보내도 같다",
                            schema = @Schema(types = "string")))
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, IDENTITY_VERIFICATION_REQUIRED, PROFILE_REQUIRED, DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "BOARD_POST_NOT_FOUND(같은 Idempotency-Key로 만든 글을 이미 지움)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "422",
            description = "IDEMPOTENCY_KEY_REUSED. 본문의 postId가 먼저 저장한 글의 id다",
            content = @Content(schema = @Schema(implementation = BoardPostKeyReusedResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "BOARD_POST_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<BoardPostResponse> create(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(required = true) @RequestHeader(value = "Idempotency-Key", required = false)
                    String idempotencyKey,
            @RequestBody BoardPostRequest request) {
        UUID key = idempotencyKey(idempotencyKey);
        PostSubmission submission = new PostSubmission(request.category(), request.title(), request.body());
        BoardPostResponse created = BoardPostResponse.from(posts.create(userId(jwt), key, submission));
        return ResponseEntity.created(URI.create("/api/v1/board-posts/" + created.id()))
                .body(created);
    }

    @PutMapping("/{postId}")
    @UserRequestLimit(RequestBudget.BOARD_POST)
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_BOARD_POST_ID, VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(작성자 아님·정지), IDENTITY_VERIFICATION_REQUIRED, PROFILE_REQUIRED,"
                    + " DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "BOARD_POST_NOT_FOUND(없는 글, 지운 글. 작성자도)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "BOARD_POST_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public BoardPostResponse edit(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String postId, @RequestBody BoardPostRequest request) {
        PostSubmission submission = new PostSubmission(request.category(), request.title(), request.body());
        return BoardPostResponse.from(posts.edit(userId(jwt), postId(postId), submission));
    }

    @DeleteMapping("/{postId}")
    @UserRequestLimit(RequestBudget.BOARD_POST)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_BOARD_POST_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "BOARD_POST_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "BOARD_POST_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        posts.delete(userId(jwt), postId(postId));
    }

    @GetMapping
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR(cursor·size·category·q)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @Parameter(
            name = "q",
            in = ParameterIn.QUERY,
            description = "검색어. 앞뒤 공백을 지운 뒤 1~100자(14 §13.4)",
            schema = @Schema(types = "string", minLength = 1))
    public BoardPostSliceResponse list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String cursor,
            @Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
                    @RequestParam(required = false)
                    String size,
            @Parameter(schema = @Schema(implementation = BoardCategory.class)) @RequestParam(required = false)
                    String category,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> query) {
        return BoardPostSliceResponse.from(posts.list(userId(jwt), cursor, size, category, searchQuery(query)));
    }

    @GetMapping("/{postId}")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_BOARD_POST_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "BOARD_POST_NOT_FOUND(없는 글, 지운 글)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public BoardPostResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable String postId) {
        return BoardPostResponse.from(posts.get(userId(jwt), postId(postId)));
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

    /**
     * 쿼리 전체에서 {@code q}를 읽는다. {@code @RequestParam String}은 {@code q=a&q=b}를 쉼표로 이어 {@code q=a,b}와 구별하지 못하므로
     * 값 개수를 직접 센다. 두 번 이상 보내면 같은 값이어도 400이다(14 §13.4, ADR board_posts/03 "검색어 규칙").
     */
    private static String searchQuery(MultiValueMap<String, String> query) {
        List<String> values = query.get("q");
        if (values == null) {
            return null;
        }
        if (values.size() > 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return values.getFirst();
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
