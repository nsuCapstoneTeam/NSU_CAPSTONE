package com.nsu.capstone.offer.presentation.dto;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.domain.EventDetails;
import com.nsu.capstone.event.domain.EventStatus;
import com.nsu.capstone.event.domain.Visibility;
import com.nsu.capstone.event.presentation.dto.EventResponse;
import com.nsu.capstone.offer.application.MyOfferView;
import com.nsu.capstone.offer.domain.OfferInitiator;
import com.nsu.capstone.offer.domain.OfferStatus;
import com.nsu.capstone.offer.repository.OfferEventRow;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** 아티스트 목록의 항목(계약 22 §3.2). 섭외 건 필드에 지금의 행사 요약이 더해진다. */
public record MyOfferResponse(
        UUID id,
        UUID eventId,
        UUID artistId,
        OfferInitiator initiator,
        OfferStatus status,
        long fee,
        @Schema(types = {"string", "null"}) String message,
        String createdAt,
        @Schema(types = {"string", "null"}) String closedAt,
        boolean isEventUpdated,
        EventSummary event) {

    /** 줄인 요약이면 {@code venue}와 {@code details}가 null이다. 필드는 빠지지 않는다. */
    public record EventSummary(
            UUID id,
            String name,
            EventStatus status,
            Visibility visibility,
            String startDate,
            String startTime,
            String endDate,
            String endTime,
            int performanceMinutes,
            String regionCode,
            @Schema(types = {"string", "null"}) String venue,
            EventResponse.Details details) {}

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    public static MyOfferResponse from(MyOfferView view) {
        OfferResponse offer = OfferResponse.of(view.offer(), view.event().revision());
        return new MyOfferResponse(
                offer.id(),
                offer.eventId(),
                offer.artistId(),
                offer.initiator(),
                offer.status(),
                offer.fee(),
                offer.message(),
                offer.createdAt(),
                offer.closedAt(),
                offer.isEventUpdated(),
                summary(view));
    }

    private static EventSummary summary(MyOfferView view) {
        OfferEventRow event = view.event();
        LocalDateTime start = LocalDateTime.ofInstant(event.startAt(), Event.ZONE);
        LocalDateTime end = LocalDateTime.ofInstant(event.endAt(), Event.ZONE);
        return new EventSummary(
                view.offer().eventId(),
                event.name(),
                event.status(),
                event.visibility(),
                DATE.format(start),
                TIME.format(start),
                DATE.format(end),
                TIME.format(end),
                event.performanceMinutes(),
                event.regionCode(),
                view.reduced() ? null : event.venue(),
                view.reduced() ? null : details(event.details()));
    }

    private static EventResponse.Details details(EventDetails details) {
        return new EventResponse.Details(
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
