package com.nsu.capstone.comment.presentation;

import com.nsu.capstone.comment.application.EventComments;
import com.nsu.capstone.comment.presentation.dto.CommentBodyRequest;
import com.nsu.capstone.comment.presentation.dto.CommentResponse;
import com.nsu.capstone.comment.presentation.dto.CommentSliceResponse;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "댓글")
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class EventCommentController {

    private static final Pattern LOWERCASE_UUID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final EventComments comments;

    @PostMapping("/events/{eventId}/comments")
    @UserRequestLimit(RequestBudget.COMMENT)
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID, VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, IDENTITY_VERIFICATION_REQUIRED, PROFILE_REQUIRED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "COMMENT_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public CommentResponse post(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String eventId, @RequestBody CommentBodyRequest request) {
        return CommentResponse.from(comments.post(userId(jwt), eventId(eventId), request.body()));
    }

    @GetMapping("/events/{eventId}/comments")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_EVENT_ID, VALIDATION_ERROR(cursor·size)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "EVENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public CommentSliceResponse threads(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String eventId,
            @RequestParam(required = false) String cursor,
            @Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
                    @RequestParam(required = false)
                    String size) {
        return CommentSliceResponse.from(comments.threads(userId(jwt), eventId(eventId), cursor, size));
    }

    @PostMapping("/comments/{commentId}/replies")
    @UserRequestLimit(RequestBudget.COMMENT)
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "201")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_COMMENT_ID, VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED, IDENTITY_VERIFICATION_REQUIRED, PROFILE_REQUIRED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "COMMENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "COMMENT_NOT_REPLYABLE",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "COMMENT_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public CommentResponse reply(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String commentId, @RequestBody CommentBodyRequest request) {
        return CommentResponse.from(comments.reply(userId(jwt), commentId(commentId), request.body()));
    }

    @GetMapping("/comments/{commentId}/replies")
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_COMMENT_ID, VALIDATION_ERROR(cursor·size)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "COMMENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public CommentSliceResponse replies(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String commentId,
            @RequestParam(required = false) String cursor,
            @Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
                    @RequestParam(required = false)
                    String size) {
        return CommentSliceResponse.from(comments.replies(userId(jwt), commentId(commentId), cursor, size));
    }

    @PutMapping("/comments/{commentId}")
    @UserRequestLimit(RequestBudget.COMMENT)
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_COMMENT_ID, VALIDATION_ERROR. 잘못된 JSON·타입은 code 없는 ProblemDetail",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(계정 상태·작성자 아님), IDENTITY_VERIFICATION_REQUIRED, PROFILE_REQUIRED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "COMMENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "COMMENT_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public CommentResponse edit(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String commentId, @RequestBody CommentBodyRequest request) {
        return CommentResponse.from(comments.edit(userId(jwt), commentId(commentId), request.body()));
    }

    @DeleteMapping("/comments/{commentId}")
    @UserRequestLimit(RequestBudget.COMMENT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_COMMENT_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(작성자 아님)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "COMMENT_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "COMMENT_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String commentId) {
        comments.delete(userId(jwt), commentId(commentId));
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    private static UUID eventId(String value) {
        return pathId(value, ErrorCode.INVALID_EVENT_ID);
    }

    private static UUID commentId(String value) {
        return pathId(value, ErrorCode.INVALID_COMMENT_ID);
    }

    /** 경로의 id는 소문자 하이픈 표기 UUID만 받는다(00 §6). */
    private static UUID pathId(String value, ErrorCode invalid) {
        if (!LOWERCASE_UUID.matcher(value).matches()) {
            throw new BusinessException(invalid);
        }
        return UUID.fromString(value);
    }
}
