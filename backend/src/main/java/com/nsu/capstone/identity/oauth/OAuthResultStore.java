package com.nsu.capstone.identity.oauth;

import com.nsu.capstone.global.exception.ErrorCode;
import java.util.Optional;
import java.util.UUID;

/**
 * 결과 코드는 결합이 확인된 흐름에만 만든다. 모든 save 메서드는 그 흐름의 결합 digest를
 * 결과와 함께 저장하고, 교환하는 쪽이 {@link OAuthResult#bindingDigest()}를 쿠키와 비교한다.
 */
public interface OAuthResultStore {

    String saveLogin(UUID userId, String bindingDigest);

    String saveSignupRequired(String oauthSignupSessionId, String bindingDigest);

    String saveError(ErrorCode errorCode, String bindingDigest);

    /**
     * 결과를 지우지 않고 읽는다. 값이 있어도 교환해도 된다는 판정이 아니다. 성공은 {@link #consume}이 정한다.
     */
    Optional<OAuthResult> find(String code);

    Optional<OAuthResult> consume(String code);

    /** 거절한 결과를 지운다. 없는 코드여도 같은 결과다. */
    void discard(String code);
}
