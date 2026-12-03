package com.nsu.capstone.admin.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** 키 조회의 DB 오류를 넘기는 필터. 처리기가 응답을 만들지 못한 예외를 삼키면 빈 응답이 나간다. */
class AdminDatabaseFailureFilterTest {

    @Test
    void 처리하지_못한_DB_오류는_삼키지_않고_다시_던진다() {
        HandlerExceptionResolver unresolved = (request, response, handler, failure) -> null;
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("키 조회 실패");
        FilterChain failing = (request, response) -> {
            throw failure;
        };

        assertThatThrownBy(() -> AdminSecurityConfig.databaseFailureFilter(unresolved)
                        .doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), failing))
                .isSameAs(failure);
    }
}
