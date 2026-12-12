package com.nsu.capstone.event.application;

import static com.nsu.capstone.event.application.EventAccess.Operation.VIEW;
import static com.nsu.capstone.event.application.EventAccessTest.BEFORE_START;
import static com.nsu.capstone.event.application.EventAccessTest.OTHER;
import static com.nsu.capstone.event.application.EventAccessTest.OWNER;
import static com.nsu.capstone.event.application.EventAccessTest.event;
import static com.nsu.capstone.event.domain.Visibility.PRIVATE;
import static com.nsu.capstone.event.domain.Visibility.PUBLIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nsu.capstone.event.domain.Event;
import com.nsu.capstone.event.region.RegionRepository;
import com.nsu.capstone.event.repository.EventRepository;
import com.nsu.capstone.identity.security.CapturedLogs;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 허용 로그는 등록자가 아닌 사람이 PRIVATE 행사의 상세 조회에 성공했을 때만 남긴다(ADR event_management/06 결정 8). */
@DisplayName("PRIVATE 행사 열람 허용 로그")
class EventViewLogTest {

    private static final String ALLOWED = "PRIVATE 행사 열람을 허용했다";

    private final EventRepository repository = mock(EventRepository.class);
    private final EventAccess access = new EventAccess(repository, (event, viewerId) -> true, BEFORE_START);
    private final EventService service =
            new EventService(repository, mock(RegionRepository.class), access, BEFORE_START, mock(HasOffers.class));

    @Test
    @DisplayName("등록자가 아닌 사람의 PRIVATE 상세 조회는 INFO 한 줄을 남긴다")
    void nonOwnerViewingAPrivateEventLeavesOneInfoLine() {
        Event event = stored(event(PRIVATE, false));

        try (CapturedLogs logs = CapturedLogs.of(EventService.class)) {
            service.get(event.getId(), OTHER);

            assertThat(logs.linesStartingWith(ALLOWED))
                    .containsExactly("INFO %s: eventId=%s, viewerId=%s".formatted(ALLOWED, event.getId(), OTHER));
        }
    }

    @Test
    @DisplayName("등록자의 조회와 PUBLIC 조회는 허용 로그를 남기지 않는다")
    void ownerAndPublicViewsLeaveNoAllowLine() {
        Event mine = stored(event(PRIVATE, false));
        Event open = stored(event(PUBLIC, false));

        try (CapturedLogs logs = CapturedLogs.of(EventService.class)) {
            service.get(mine.getId(), OWNER);
            service.get(open.getId(), OTHER);
            service.get(open.getId(), OWNER);

            assertThat(logs.linesStartingWith(ALLOWED)).isEmpty();
        }
    }

    @Test
    @DisplayName("댓글처럼 VIEW 판정만 빌려 쓰는 요청은 허용 로그를 남기지 않는다")
    void borrowingTheViewCheckLeavesNoAllowLine() {
        Event event = stored(event(PRIVATE, false));

        try (CapturedLogs fromAccess = CapturedLogs.of(EventAccess.class)) {
            access.load(event.getId(), OTHER, VIEW);

            assertThat(fromAccess.linesStartingWith(ALLOWED)).isEmpty();
        }
    }

    private Event stored(Event event) {
        when(repository.findByIdAndDeletedAtIsNull(event.getId())).thenReturn(Optional.of(event));
        return event;
    }
}
