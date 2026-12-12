package com.nsu.capstone.identity.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.oauth.OAuthOpaqueValueService;
import com.nsu.capstone.identity.oauth.OAuthResult;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import com.nsu.capstone.identity.oauth.OAuthSignupSessionStore;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.AuthTokenIssuer;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 결과 교환의 오류 코드로 프런트가 문의 코드에 쓸 요청 ID를 고른다(NSU-160, docs/api/artist-oauth-signup.md). 콜백에서 저장한 실패
 * 결과는 그 오류 코드 그대로이고(URL의 requestId), 교환 요청에서 생긴 실패는 OAUTH_RESULT_INVALID다(교환 응답의 X-Request-Id).
 */
class OAuthResultServiceTest {

    private static final String CODE = "result-code";
    private static final String NONCE = "binding-nonce";
    private static final String DIGEST = "binding-digest";

    private final OAuthResultStore resultStore = mock(OAuthResultStore.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final OAuthOpaqueValueService opaqueValueService = mock(OAuthOpaqueValueService.class);
    private OAuthResultService service;

    @BeforeEach
    void setUp() {
        service = new OAuthResultService(
                resultStore,
                mock(OAuthSignupSessionStore.class),
                userRepository,
                mock(AuthTokenIssuer.class),
                opaqueValueService);
        when(opaqueValueService.digest(NONCE)).thenReturn(DIGEST);
    }

    @ParameterizedTest
    @EnumSource(
            value = ErrorCode.class,
            names = {"OAUTH_AUTHENTICATION_FAILED", "OAUTH_PROVIDER_UNAVAILABLE", "EMAIL_ALREADY_EXISTS"})
    void storedCallbackFailureKeepsItsErrorCode(ErrorCode stored) {
        storedResult(OAuthResult.error(stored, DIGEST));

        assertEquals(stored, exchangeError());
        verify(resultStore).consume(CODE);
    }

    @Test
    void accountMissingAtExchangeIsAnExchangeFailure() {
        UUID userId = UUID.randomUUID();
        storedResult(OAuthResult.login(userId, DIGEST));
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertEquals(ErrorCode.OAUTH_RESULT_INVALID, exchangeError());
        verify(resultStore).discard(CODE);
    }

    @Test
    void accountNotActiveAtExchangeIsAnExchangeFailure() {
        UUID userId = UUID.randomUUID();
        User user = mock(User.class);
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        storedResult(OAuthResult.login(userId, DIGEST));
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        assertEquals(ErrorCode.OAUTH_RESULT_INVALID, exchangeError());
        verify(resultStore).discard(CODE);
    }

    private void storedResult(OAuthResult result) {
        when(resultStore.find(CODE)).thenReturn(Optional.of(result));
        when(resultStore.consume(CODE)).thenReturn(Optional.of(result));
    }

    private ErrorCode exchangeError() {
        return assertThrows(BusinessException.class, () -> service.exchange(CODE, NONCE))
                .getErrorCode();
    }
}
