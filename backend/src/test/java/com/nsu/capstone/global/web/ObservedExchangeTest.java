package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 로그에 값이 없다는 단언이 `message`·`stack_trace` 밖의 필드에 실린 값도 잡는다. */
class ObservedExchangeTest {

    private static final String VALUE = "%zz";

    @Test
    void 값이_다른_JSON_필드에_실려도_로그에_값이_있다고_실패한다() {
        ObservedExchange observed = new ObservedExchange(
                null,
                List.of("{\"level\":\"INFO\",\"logger_name\":\"probe\",\"message\":\"요청 처리 완료\",\"mdc\":{\"form\":\""
                        + VALUE
                        + "\"}}"));

        assertThatThrownBy(() -> observed.assertNoValue(VALUE, "필드 밖"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("probe")
                .hasMessageNotContaining(VALUE);
    }

    @Test
    void 값이_없는_로그는_통과한다() {
        ObservedExchange observed = new ObservedExchange(
                null, List.of("{\"level\":\"INFO\",\"logger_name\":\"probe\",\"message\":\"요청 처리 완료\"}"));

        observed.assertNoValue(VALUE, "깨끗한 로그");
    }
}
