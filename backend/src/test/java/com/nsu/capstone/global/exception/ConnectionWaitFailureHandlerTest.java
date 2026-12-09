package com.nsu.capstone.global.exception;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLTransientConnectionException;
import java.util.concurrent.ExecutionException;
import org.hibernate.exception.JDBCConnectionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 처리기 선택 시험(ADR db_timeouts/03 시험 4). `GlobalExceptionHandler`를 먼저 넘겨도 연결 대기 처리기가 먼저 골라지는지는 인자 순서가 아니라
 * `@Order`가 정한다.
 */
class ConnectionWaitFailureHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler(), new ConnectionWaitFailureHandler())
                .build();
    }

    @Test
    void answersServerBusyWhenTheTransactionCannotGetAConnection() throws Exception {
        expectServerBusy(mockMvc.perform(get("/test/transaction")));
    }

    @Test
    void answersServerBusyForSpringJdbcFailures() throws Exception {
        expectServerBusy(mockMvc.perform(get("/test/jdbc")));
    }

    @Test
    void answersServerBusyWhenLoginAuthenticationWrapsTheFailure() throws Exception {
        expectServerBusy(mockMvc.perform(get("/test/login")));
    }

    @Test
    void answersServerBusyEvenWhenABusinessExceptionCarriesTheFailureAsItsCause() throws Exception {
        expectServerBusy(mockMvc.perform(get("/test/business-with-cause")));
    }

    @Test
    void answersJsonEvenWhenTheClientOnlyAcceptsHtml() throws Exception {
        expectServerBusy(mockMvc.perform(get("/test/transaction").accept(MediaType.TEXT_HTML)));
    }

    @Test
    void leavesABusinessExceptionWithoutTheFailureToItsOwnCode() throws Exception {
        mockMvc.perform(get("/test/business-without-cause"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_UNAVAILABLE"));
    }

    @Test
    void leavesOtherExceptionsAsInternalServerError() throws Exception {
        mockMvc.perform(get("/test/unrelated"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));
    }

    private static void expectServerBusy(ResultActions result) throws Exception {
        result.andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("SERVER_BUSY"))
                .andExpect(jsonPath("$.message").value("지금은 요청을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요."));
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {

        @GetMapping("/transaction")
        void transaction() {
            throw new CannotCreateTransactionException("연결을 열지 못했다", new SQLTransientConnectionException("대기 상한 초과"));
        }

        @GetMapping("/login")
        void login() {
            throw new InternalAuthenticationServiceException(
                    "인증하지 못했다",
                    new DataAccessResourceFailureException(
                            "연결 실패",
                            new JDBCConnectionException("연결 실패", new SQLTransientConnectionException("대기 상한 초과"))));
        }

        @GetMapping("/business-with-cause")
        void businessWithCause() {
            BusinessException exception = new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
            exception.initCause(new ExecutionException(new CannotCreateTransactionException(
                    "연결을 열지 못했다", new SQLTransientConnectionException("대기 상한 초과"))));
            throw exception;
        }

        @GetMapping("/business-without-cause")
        void businessWithoutCause() {
            throw new BusinessException(ErrorCode.RECOMMENDATION_UNAVAILABLE);
        }

        @GetMapping("/unrelated")
        void unrelated() {
            throw new IllegalStateException("관계없음");
        }

        @GetMapping("/jdbc")
        void jdbc() {
            throw new CannotGetJdbcConnectionException("연결을 얻지 못했다", new SQLTransientConnectionException("대기 상한 초과"));
        }
    }
}
