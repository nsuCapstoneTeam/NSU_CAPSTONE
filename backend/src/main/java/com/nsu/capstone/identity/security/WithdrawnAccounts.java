package com.nsu.capstone.identity.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Access Token의 계정이 탈퇴했는지. 토큰에는 계정 상태가 없어 요청마다 DB에서 읽는다(ADR authentication/02 D3). */
@Component
@RequiredArgsConstructor
public class WithdrawnAccounts {

    /**
     * 비밀번호로 가입한 계정의 이메일을 담는 요청 속성. 시연 쓰기 판정({@link DemoWriteFilter})이 같은 계정 행을 다시 읽으면 요청마다 DB 연결을
     * 한 번 더 빌려 곡 경로의 연결 대기 예산(ADR db_timeouts/01)을 넘는다. 그래서 여기서 한 번에 읽어 넘긴다.
     */
    static final String PASSWORD_LOGIN_EMAIL = WithdrawnAccounts.class.getName() + ".passwordLoginEmail";

    private final JdbcClient jdbc;

    /** 탈퇴했거나 계정 행이 없으면 true다. {@code userId}는 서명을 확인한 Access Token의 subject다. */
    public boolean isWithdrawnOrMissing(String userId, HttpServletRequest request) {
        Optional<Account> account = jdbc.sql("""
                        SELECT status, CASE WHEN password_hash IS NOT NULL THEN email END AS password_login_email
                        FROM users WHERE id = :userId
                        """)
                .param("userId", UUID.fromString(userId))
                .query((rs, rowNum) -> new Account(rs.getString("status"), rs.getString("password_login_email")))
                .optional();
        if (account.isEmpty() || account.get().status().equals("WITHDRAWN")) {
            return true;
        }
        request.setAttribute(PASSWORD_LOGIN_EMAIL, account.get().passwordLoginEmail());
        return false;
    }

    private record Account(String status, String passwordLoginEmail) {}
}
