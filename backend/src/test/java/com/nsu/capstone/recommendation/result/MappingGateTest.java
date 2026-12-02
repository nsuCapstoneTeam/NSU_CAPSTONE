package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.event.domain.Keyphrase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class MappingGateTest {

    private final MappingGate gate = new MappingGate();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(MappingGate.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    @Test
    void keepsASentenceOfAnUnverifiedMappingFromTheAiAndWarns() {
        assertThat(gate.admit(keyphrase(false))).isEmpty();

        assertThat(logs.list)
                .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN, "검증되지 않은 검색 문구 매핑이라 AI를 부르지 않았다: mappingVersion 7"));
    }

    @Test
    void opensTheGateForASentenceOfAVerifiedMapping() {
        assertThat(gate.admit(keyphrase(true))).contains(new SearchQuery("a bright dance song", 7));

        assertThat(logs.list).isEmpty();
    }

    /** 검증된 버전은 상수라 실제 {@link Keyphrase}로는 두 경우를 다 만들 수 없다. */
    private static Keyphrase keyphrase(boolean verified) {
        Keyphrase keyphrase = mock(Keyphrase.class);
        when(keyphrase.text()).thenReturn("a bright dance song");
        when(keyphrase.mappingVersion()).thenReturn(7);
        when(keyphrase.mappingVerified()).thenReturn(verified);
        return keyphrase;
    }
}
