package com.nsu.capstone.identity.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserStatus;
import com.nsu.capstone.identity.presentation.dto.LoginResponse;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.AuthTokenIssuer;
import com.nsu.capstone.identity.security.RefreshTokenStore;
import com.nsu.capstone.identity.security.StoredRefreshToken;
import java.time.Clock;
import org.springframework.stereotype.Service;

@Service
public class AuthTokenService {

    private final RefreshTokenStore refreshTokenStore;
    private final UserRepository userRepository;
    private final AuthTokenIssuer tokenIssuer;
    private final Clock clock;

    public AuthTokenService(
            RefreshTokenStore refreshTokenStore,
            UserRepository userRepository,
            AuthTokenIssuer tokenIssuer,
            Clock clock) {
        this.refreshTokenStore = refreshTokenStore;
        this.userRepository = userRepository;
        this.tokenIssuer = tokenIssuer;
        this.clock = clock;
    }

    /**
     * Refresh Token은 일회용이다. 읽어서 확인하고 사용자를 조회한 뒤 마지막에 꺼내 새 토큰 쌍을 준다. 조회가 실패하면 토큰이 남아 다시 보낼 수
     * 있고, 거절한 토큰은 지운다. 성공은 토큰마다 한 번이며 꺼내기가 정한다(ADR db_timeouts/02).
     * 새 Refresh Token은 이전 토큰의 절대 만료를 물려받으므로 재발급을 반복해도 첫 로그인부터 TTL을 넘지 않는다.
     * 사용자는 DB에서 다시 읽어 ACTIVE인지 확인하고, role도 토큰이 아니라 DB의 현재 값을 쓴다.
     */
    public LoginResponse refresh(String refreshToken) {
        StoredRefreshToken stored = refreshTokenStore
                .find(refreshToken)
                .orElseThrow(() -> new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID));
        if (!stored.expiresAt().isAfter(clock.instant())) {
            throw rejected(refreshToken);
        }
        User user = userRepository
                .findById(stored.userId())
                .filter(found -> found.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> rejected(refreshToken));
        refreshTokenStore
                .consume(refreshToken)
                .orElseThrow(() -> new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID));
        return LoginResponse.of(
                tokenIssuer.reissue(user.getId(), user.getRole(), stored.expiresAt()),
                user.getId(),
                user.getRole(),
                user.getStatus());
    }

    private BusinessException rejected(String refreshToken) {
        refreshTokenStore.revoke(refreshToken);
        return new BusinessException(ErrorCode.REFRESH_TOKEN_INVALID);
    }

    /** 없거나 이미 지운 토큰도 같은 결과다. 이미 발급한 Access Token은 만료까지 유효하다. */
    public void logout(String refreshToken) {
        refreshTokenStore.revoke(refreshToken);
    }
}
