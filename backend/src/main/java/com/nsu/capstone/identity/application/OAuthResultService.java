package com.nsu.capstone.identity.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.oauth.OAuthOpaqueValueService;
import com.nsu.capstone.identity.oauth.OAuthResult;
import com.nsu.capstone.identity.oauth.OAuthResultStore;
import com.nsu.capstone.identity.oauth.OAuthSignupSession;
import com.nsu.capstone.identity.oauth.OAuthSignupSessionStore;
import com.nsu.capstone.identity.presentation.dto.OAuthResultResponse;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.AuthTokenIssuer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Service;

@Service
public class OAuthResultService {

    private final OAuthResultStore resultStore;
    private final OAuthSignupSessionStore signupSessionStore;
    private final UserRepository userRepository;
    private final AuthTokenIssuer tokenIssuer;
    private final OAuthOpaqueValueService opaqueValueService;

    public OAuthResultService(
            OAuthResultStore resultStore,
            OAuthSignupSessionStore signupSessionStore,
            UserRepository userRepository,
            AuthTokenIssuer tokenIssuer,
            OAuthOpaqueValueService opaqueValueService) {
        this.resultStore = resultStore;
        this.signupSessionStore = signupSessionStore;
        this.userRepository = userRepository;
        this.tokenIssuer = tokenIssuer;
        this.opaqueValueService = opaqueValueService;
    }

    /**
     * 결과를 읽어 시작한 브라우저의 쿠키 nonce와 맞는지 확인하고, 계정·가입 세션을 조회한 뒤 마지막에 꺼낸다(일회용).
     * 조회가 실패하면 결과가 남아 다시 보낼 수 있다. 맞지 않거나 쿠키가 없으면 결과가 없을 때와 같은 오류이고, 거절한 결과는
     * 지운다(ADR db_timeouts/02).
     */
    public OAuthResultResponse exchange(String code, String bindingNonce) {
        OAuthResult result =
                resultStore.find(code).orElseThrow(() -> new BusinessException(ErrorCode.OAUTH_RESULT_INVALID));
        if (!bindingMatches(result, bindingNonce)) {
            throw rejected(code);
        }
        return switch (result.type()) {
            case LOGIN -> login(code, result);
            case SIGNUP_REQUIRED -> signupRequired(code, result);
            case ERROR -> {
                consume(code);
                throw new BusinessException(result.errorCode());
            }
        };
    }

    private BusinessException rejected(String code) {
        resultStore.discard(code);
        return new BusinessException(ErrorCode.OAUTH_RESULT_INVALID);
    }

    private void consume(String code) {
        resultStore.consume(code).orElseThrow(() -> new BusinessException(ErrorCode.OAUTH_RESULT_INVALID));
    }

    private boolean bindingMatches(OAuthResult result, String bindingNonce) {
        if (bindingNonce == null || bindingNonce.isBlank() || result.bindingDigest() == null) {
            return false;
        }
        return MessageDigest.isEqual(
                opaqueValueService.digest(bindingNonce).getBytes(StandardCharsets.UTF_8),
                result.bindingDigest().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 콜백 뒤 교환 전에 계정이 없어지거나 비활성이 되면 교환 요청의 실패다. 콜백에서 저장한 실패(OAUTH_AUTHENTICATION_FAILED 등)와 코드를
     * 나눠, 프런트가 문의 코드로 교환 응답의 X-Request-Id를 고르게 한다(NSU-160, docs/api/artist-oauth-signup.md).
     */
    private OAuthResultResponse login(String code, OAuthResult result) {
        User user = userRepository.findById(result.userId()).orElseThrow(() -> rejected(code));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw rejected(code);
        }
        consume(code);
        return OAuthResultResponse.login(tokenIssuer.issue(user.getId(), user.getRole()), user);
    }

    private OAuthResultResponse signupRequired(String code, OAuthResult result) {
        OAuthSignupSession session = signupSessionStore
                .findById(result.oauthSignupSessionId())
                .orElseThrow(() -> rejected(code));
        consume(code);
        return OAuthResultResponse.signupRequired(session.oauthSignupSessionId(), session.emailVerified());
    }
}
