package com.nsu.capstone.partner.savedartist.presentation;

import com.nsu.capstone.event.presentation.dto.PageResponse;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.global.exception.ErrorResponse;
import com.nsu.capstone.global.requestlimit.RequestBudget;
import com.nsu.capstone.global.requestlimit.UserRequestLimit;
import com.nsu.capstone.identity.application.ArtistReadAccess;
import com.nsu.capstone.partner.savedartist.application.SavedArtistList;
import com.nsu.capstone.partner.savedartist.application.SavedArtists;
import com.nsu.capstone.partner.savedartist.presentation.dto.SavedArtistResponse;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ApiResponse(
        responseCode = "401",
        description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "관심 아티스트")
@PreAuthorize("hasRole('EVENT_PARTNER')")
@RequestMapping("/api/v1/me/saved-artists")
@RequiredArgsConstructor
public class SavedArtistController {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    private final SavedArtistList savedArtistList;
    private final SavedArtists savedArtists;

    /**
     * 파라미터는 문자열로 받아 직접 검사한다. 타입 변환 실패가 Spring 표준 400이 되지 않게 하기 위해서다(MyEventController와 같다).
     * 그 클래스의 검사는 private 메서드라 쓰지 못했다.
     */
    @GetMapping
    @ApiResponse(responseCode = "200")
    @ApiResponse(
            responseCode = "400",
            description = "VALIDATION_ERROR(page·size가 정수가 아니거나 범위 밖)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(EVENT_PARTNER가 아님)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public PageResponse<SavedArtistResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @Parameter(schema = @Schema(types = "integer", minimum = "0", defaultValue = "0"))
                    @RequestParam(required = false)
                    String page,
            @Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
                    @RequestParam(required = false)
                    String size) {
        return PageResponse.from(
                savedArtistList.list(
                        UUID.fromString(jwt.getSubject()),
                        integer(page, 0, 0, Integer.MAX_VALUE),
                        integer(size, DEFAULT_SIZE, 1, MAX_SIZE)),
                SavedArtistResponse::from);
    }

    /** artistId를 문자열로 받는다. 변환을 MVC에 맡기면 INVALID_ARTIST_ID를 낼 수 없다. */
    @PutMapping("/{artistId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.SAVED_ARTIST)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_ARTIST_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(EVENT_PARTNER가 아니거나 계정이 ACTIVE가 아님), DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = "ARTIST_NOT_FOUND(없음, ARTIST가 아님, ACTIVE가 아님을 구분하지 않는다)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "SAVED_ARTIST_LIMIT_EXCEEDED(처음 저장인데 보이는 저장이 이미 100명)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "SAVED_ARTIST_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void save(@AuthenticationPrincipal Jwt jwt, @PathVariable String artistId) {
        savedArtists.save(UUID.fromString(jwt.getSubject()), ArtistReadAccess.parseArtistId(artistId));
    }

    @DeleteMapping("/{artistId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.SAVED_ARTIST)
    @ApiResponse(responseCode = "204")
    @ApiResponse(
            responseCode = "400",
            description = "INVALID_ARTIST_ID",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "403",
            description = "ACCESS_DENIED(EVENT_PARTNER가 아님), DEMO_WRITE_NOT_ALLOWED",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(
            responseCode = "503",
            description = "SAVED_ARTIST_BUSY(잠금 3초 대기 초과, Retry-After 없음)",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable String artistId) {
        savedArtists.remove(UUID.fromString(jwt.getSubject()), ArtistReadAccess.parseArtistId(artistId));
    }

    private static int integer(String value, int defaultValue, int min, int max) {
        if (value == null) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < min || parsed > max) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
