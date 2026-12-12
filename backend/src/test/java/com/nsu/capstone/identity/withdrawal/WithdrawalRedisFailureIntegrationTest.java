package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.signup.RedisPublicRequestLimitStore;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 비밀번호 실패 한도를 Redis에서 예약하지 못하면 탈퇴하지 않고 503이다(API 19 §3). 로그인은 같은 장애에서 계속된다. */
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.withdrawal.capacity=1000",
            "user-request-limit.budgets.withdrawal.refill-every=PT1S"
        })
class WithdrawalRedisFailureIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    private static final String PASSWORD = "correct-password-1!";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private RedisPublicRequestLimitStore limits;

    @Test
    void 실패_한도를_예약하지_못하면_503이고_계정과_데이터가_그대로다() throws Exception {
        User user = newUser(UserRole.ARTIST, "local@example.com");
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE id = ?", passwordEncoder.encode(PASSWORD), user.getId());
        // 로그인은 Redis 장애에서 한도 없이 계속하므로 null을 돌려준다
        when(limits.login(any(), any())).thenReturn(null);

        mockMvc.perform(post("/api/v1/me/withdrawal")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("password", PASSWORD))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_UNAVAILABLE"));

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, user.getId()))
                .isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT email FROM users WHERE id = ?", String.class, user.getId()))
                .isEqualTo("local@example.com");
    }
}
