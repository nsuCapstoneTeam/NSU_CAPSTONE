package com.nsu.capstone.event.presentation.dto;

import com.nsu.capstone.event.domain.ArtistType;
import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.EventDetails;
import com.nsu.capstone.event.domain.EventStatus;
import com.nsu.capstone.event.domain.EventType;
import com.nsu.capstone.event.domain.Genre;
import com.nsu.capstone.event.domain.Mood;
import com.nsu.capstone.event.domain.Tempo;
import com.nsu.capstone.event.domain.VenueType;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.domain.Vocal;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/** 행사 응답(03 행사 API §3.5). 보는 사람과 관계없이 모양이 같고, 삭제 정보는 내보내지 않는다. */
public record EventResponse(
        UUID id,
        UUID eventPartnerId,
        EventStatus status,
        String name,
        EventType eventType,
        String startDate,
        String startTime,
        String endDate,
        String endTime,
        int performanceMinutes,
        String venue,
        @Schema(types = {"string", "null"}) VenueType venueType,
        @Schema(types = {"string", "null"}) String venueAddress,
        String regionCode,
        @Schema(types = {"string", "null"}) ArtistType artistType,
        List<Genre> genres,
        @Schema(types = {"string", "null"}) Mood mood,
        @Schema(types = {"string", "null"}) Tempo tempo,
        @Schema(types = {"string", "null"}) Vocal vocal,
        long budgetMin,
        long budgetMax,
        int expectedAudience,
        String description,
        Visibility visibility,
        Details details,
        String createdAt,
        String updatedAt,
        long revision) {

    /** 선택정보(03 §3.4). 불리언 이름은 is로 시작한다(00 §2). 도메인 이름과 따로 둔다. */
    public record Details(
            @Schema(types = {"string", "null"}) String rehearsal,
            @Schema(types = {"string", "null"}) String stageSize,
            @Schema(types = {"boolean", "null"}) Boolean isPaProvided,
            @Schema(types = {"string", "null"}) String microphones,
            @Schema(types = {"string", "null"}) String instruments,
            @Schema(types = {"boolean", "null"}) Boolean isWaitingRoomProvided,
            @Schema(types = {"boolean", "null"}) Boolean isMealProvided,
            @Schema(types = {"boolean", "null"}) Boolean isTransportationFeeProvided,
            @Schema(types = {"boolean", "null"}) Boolean isAccommodationProvided,
            @Schema(types = {"string", "null"}) String otherConditions) {

        static Details from(EventDetails details) {
            return new Details(
                    details.rehearsal(),
                    details.stageSize(),
                    details.paProvided(),
                    details.microphones(),
                    details.instruments(),
                    details.waitingRoomProvided(),
                    details.mealProvided(),
                    details.transportationFeeProvided(),
                    details.accommodationProvided(),
                    details.otherConditions());
        }
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter INSTANT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx").withZone(Event.ZONE);

    public static EventResponse from(Event event) {
        LocalDateTime start = LocalDateTime.ofInstant(event.getStartAt(), Event.ZONE);
        LocalDateTime end = LocalDateTime.ofInstant(event.getEndAt(), Event.ZONE);
        return new EventResponse(
                event.getId(),
                event.getEventPartnerId(),
                event.getStatus(),
                event.getName(),
                event.getEventType(),
                DATE.format(start),
                TIME.format(start),
                DATE.format(end),
                TIME.format(end),
                event.getPerformanceMinutes(),
                event.getVenue(),
                event.getVenueType(),
                event.getVenueAddress(),
                event.getRegionCode(),
                event.getArtistType(),
                event.getGenres().stream().sorted().toList(),
                event.getMood(),
                event.getTempo(),
                event.getVocal(),
                event.getBudgetMin(),
                event.getBudgetMax(),
                event.getExpectedAudience(),
                event.getDescription(),
                event.getVisibility(),
                Details.from(event.getDetails()),
                format(event.getCreatedAt()),
                format(event.getUpdatedAt()),
                event.getRevision());
    }

    private static String format(Instant instant) {
        return INSTANT.format(instant);
    }
}
