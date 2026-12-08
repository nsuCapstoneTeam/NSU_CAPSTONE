package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.nsu.capstone.global.logging.LogCapture;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요청 하나를 보내고 그 동안 남은 로그를 함께 돌려준다. 완료 줄은 응답을 보낸 뒤 RequestIdFilter의 finally에서 남으므로 줄이 모일 때까지 기다린다. 고정 sleep은 쓰지
 * 않는다. response는 서버가 응답 없이 연결을 닫은 경우 null이다.
 */
record ObservedExchange(RawSocket.Response response, List<String> lines) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Duration COMPLETION_LINE_TIMEOUT = Duration.ofSeconds(10);

    private static final String REQUEST_ID_FILTER = "com.nsu.capstone.global.logging.RequestIdFilter";

    private static final String COMPLETION_MESSAGE = "요청 처리 완료";

    /** 요청을 보내는 동작. */
    @FunctionalInterface
    interface Exchange {
        RawSocket.Response send() throws Exception;
    }

    static ObservedExchange observe(Environment environment, Exchange exchange) throws Exception {
        try (LogCapture capture = LogCapture.start(environment)) {
            RawSocket.Response response = exchange.send();
            awaitCompletionLine(capture);
            return new ObservedExchange(response, List.copyOf(capture.lines()));
        }
    }

    /** 400 미만의 완료 줄은 DEBUG다. 성공 응답도 완료 줄로 로그가 다 모였는지 알 수 있게 이 로거만 DEBUG로 두고, 원래 수준을 돌려준다. */
    static Level showSuccessCompletionLines() {
        Logger filterLogger = (Logger) LoggerFactory.getLogger(REQUEST_ID_FILTER);
        Level original = filterLogger.getLevel();
        filterLogger.setLevel(Level.DEBUG);
        return original;
    }

    static void restoreCompletionLines(Level original) {
        ((Logger) LoggerFactory.getLogger(REQUEST_ID_FILTER)).setLevel(original);
    }

    /** 인코더 출력 줄을 JSON으로 읽은 것. */
    List<JsonNode> events() {
        return lines.stream().map(JSON::readTree).toList();
    }

    List<JsonNode> completionLines() {
        return events().stream()
                .filter(event -> event.path("message").asString("").contains(COMPLETION_MESSAGE))
                .toList();
    }

    /** ERROR·WARN 줄이 없다. 실패 메시지에는 줄의 내용이 아니라 로거 이름만 싣는다. */
    void assertNoWarnOrError(String label) {
        assertThat(events().stream()
                        .filter(event -> List.of("WARN", "ERROR")
                                .contains(event.path("level").asString("")))
                        .map(event -> event.path("logger_name").asString("(로거 이름 없음)")))
                .as(label + " WARN·ERROR 줄의 로거")
                .isEmpty();
    }

    /** ERROR 줄이 없다. 로거 이름만 싣는다. */
    void assertNoError(String label) {
        assertThat(events().stream()
                        .filter(event -> "ERROR".equals(event.path("level").asString("")))
                        .map(event -> event.path("logger_name").asString("(로거 이름 없음)")))
                .as(label + " ERROR 줄의 로거")
                .isEmpty();
    }

    /**
     * 응답과 로그 줄 전체에 값이 없다. 값이 `message`·`stack_trace`가 아닌 필드(MDC 등)에 실려도 잡도록 줄 문자열 전체에서 찾는다.
     * 실패 메시지에는 값이 아니라 값이 든 줄의 로거 이름만 싣는다.
     */
    void assertNoValue(String value, String label) {
        if (response != null) {
            assertThat(response.bodyText()).as(label + " 응답 본문").doesNotContain(value);
        }
        String escaped = JSON.writeValueAsString(value);
        String escapedValue = escaped.substring(1, escaped.length() - 1);
        assertThat(lines.stream()
                        .filter(line -> line.contains(value) || line.contains(escapedValue))
                        .map(line -> JSON.readTree(line).path("logger_name").asString("(로거 이름 없음)")))
                .as(label + " 값이 든 줄의 로거")
                .isEmpty();
    }

    private static void awaitCompletionLine(LogCapture capture) throws InterruptedException {
        Instant deadline = Instant.now().plus(COMPLETION_LINE_TIMEOUT);
        while (capture.lines().stream().noneMatch(line -> line.contains(COMPLETION_MESSAGE))
                && Instant.now().isBefore(deadline)) {
            Thread.sleep(20);
        }
    }
}
