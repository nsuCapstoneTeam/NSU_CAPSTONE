package com.nsu.capstone.comment.presentation;

import com.nsu.capstone.comment.application.EventComments;
import com.nsu.capstone.comment.presentation.dto.CommentBodyRequest;
import com.nsu.capstone.comment.presentation.dto.CommentResponse;
import com.nsu.capstone.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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

    private final EventComments comments;

    @PostMapping("/events/{eventId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "201")
    public CommentResponse post(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String eventId, @RequestBody CommentBodyRequest request) {
        return CommentResponse.from(
                comments.post(UUID.fromString(jwt.getSubject()), UUID.fromString(eventId), request.body()));
    }
}
