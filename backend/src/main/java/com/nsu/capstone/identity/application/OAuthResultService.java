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
     * 결과를 꺼내고(일회용) 시작한 브라우저의 쿠키 nonce와 맞을 때만 응답한다.
     * 맞지 않거나 쿠키가 없으면 결과가 없을 때와 같은 오류다. 결과는 이미 지워졌다.
     */
    public OAuthResultResponse exchange(String code, String bindingNonce) {
        OAuthResult result =
                resultStore.consume(code).orElseThrow(() -> new BusinessException(ErrorCode.OAUTH_RESULT_INVALID));
        if (!bindingMatches(result, bindingNonce)) {
            throw new BusinessException(ErrorCode.OAUTH_RESULT_INVALID);
        }
        return switch (result.type()) {
            case LOGIN -> login(result);
            case SIGNUP_REQUIRED -> signupRequired(result);
            case ERROR -> throw new BusinessException(result.errorCode());
        };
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
    private OAuthResultResponse login(OAuthResult result) {
        User user = userRepository
                .findById(result.userId())
                .orElseThrow(() -> new BusinessException(ErrorCode.OAUTH_RESULT_INVALID));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.OAUTH_RESULT_INVALID);
        }
        return OAuthResultResponse.login(tokenIssuer.issue(user.getId(), user.getRole()), user);
    }

    private OAuthResultResponse signupRequired(OAuthResult result) {
        OAuthSignupSession session = signupSessionStore
                .findById(result.oauthSignupSessionId())
                .orElseThrow(() -> new BusinessException(ErrorCode.OAUTH_RESULT_INVALID));
        return OAuthResultResponse.signupRequired(session.oauthSignupSessionId(), session.emailVerified());
    }
}
