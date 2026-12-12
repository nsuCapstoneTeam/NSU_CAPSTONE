package com.nsu.capstone.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** 응답과 로그에 출연료·메시지가 새지 않는다(ADR offers/00 결정 18). 로그는 루트 로거로 모든 클래스에서 모은다. */
class OfferLogSafetyIntegrationTest extends OfferIntegrationTestBase {

    private static final String SECRET_MESSAGE = "비밀 메시지 연락처 공개 금지";
    private static final String SECRET_FEE = "7654321";

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> captured = new ListAppender<>();

    @BeforeEach
    void startCapture() {
        captured.start();
        root.addAppender(captured);
    }

    @AfterEach
    void stopCapture() {
        root.detachAppender(captured);
        captured.stop();
    }

    private String body() {
        return offerBody(artist, "\"fee\": " + SECRET_FEE + ", \"message\": \"" + SECRET_MESSAGE + "\"");
    }

    private List<String> everythingLogged() {
        return captured.list.stream()
                .map(event -> event.getLevel() + " " + event.getLoggerName() + " " + event.getFormattedMessage() + " "
                        + (event.getThrowableProxy() == null
                                ? ""
                                : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .toList();
    }

    @Test
    void 성공과_중복_거절의_로그에_출연료와_메시지가_없다() throws Exception {
        UUID eventId = newEvent();

        sendOffer(partner, eventId, body()).andExpect(status().isCreated());
        sendOffer(partner, eventId, body()).andExpect(status().isConflict());

        assertThat(everythingLogged()).noneMatch(line -> line.contains(SECRET_MESSAGE) || line.contains(SECRET_FEE));
    }

    @Test
    void 잠금_대기_초과의_503은_SQLState만_WARN으로_남기고_출연료와_메시지가_없다() throws Exception {
        UUID eventId = newEvent();

        try (HeldLock holder = new HeldLock("SELECT 1 FROM events WHERE id = '" + eventId + "' FOR UPDATE")) {
            sendOffer(partner, eventId, body())
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("OFFER_BUSY"));
        }

        List<String> logged = everythingLogged();
        assertThat(logged)
                .filteredOn(line -> line.contains("섭외 건 쓰기가 다른 쓰기와 겹쳐"))
                .singleElement()
                .satisfies(line -> {
                    assertThat(line).startsWith("WARN ").contains("SQLState 55P03");
                });
        assertThat(logged).noneMatch(line -> line.contains(SECRET_MESSAGE) || line.contains(SECRET_FEE));
    }

    @Test
    void 두_목록의_응답은_연락처를_담지_않는다() throws Exception {
        UUID eventId = newEvent();
        sendOffer(partner, eventId, body()).andExpect(status().isCreated());

        String partnerSide =
                eventOffers(partner, eventId).andReturn().getResponse().getContentAsString();
        String artistSide = myOffers(artist).andReturn().getResponse().getContentAsString();

        for (String response : List.of(partnerSide, artistSide)) {
            for (String forbidden :
                    List.of(artist.getEmail(), partner.getEmail(), "\"phone", "\"email\"", "\"mobile")) {
                assertThat(response).as(forbidden).doesNotContain(forbidden);
            }
        }
    }
}
