package com.nsu.capstone.identity.withdrawal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.verification.port.SmsSender;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/** 탈퇴 API와 재인증(API 19, ADR authentication/02 D9). */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(
        properties = {
            "user-request-limit.budgets.withdrawal.capacity=1000",
            "user-request-limit.budgets.withdrawal.refill-every=PT1S"
        })
class WithdrawalApiIntegrationTest extends AccountWithdrawalIntegrationTestBase {

    private static final String PATH = "/api/v1/me/withdrawal";
    private static final String SEND = PATH + "/phone-verification/send";
    private static final String PASSWORD = "correct-password-1!";

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private DataSource dataSource;

    @MockitoBean
    private SmsSender smsSender;

    /** 재전송 대기와 발송·오답 횟수가 다른 테스트로 넘어가지 않게 지운다. */
    @BeforeEach
    void deleteVerificationKeys() {
        Set<String> keys = redis.keys("signup:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    @Test
    void 비밀번호가_맞으면_204이고_탈퇴하며_그_토큰은_더_쓸_수_없다() throws Exception {
        User user = passwordAccount("local");

        withdrawWith(user, Map.of("password", PASSWORD)).andExpect(status().isNoContent());

        assertThat(statusOf(user)).isEqualTo("WITHDRAWN");
        mockMvc.perform(get("/api/v1/me/events").header("Authorization", bearer(user)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 비밀번호가_틀리면_400이고_아무것도_바뀌지_않는다() throws Exception {
        User user = passwordAccount("local");

        withdrawWith(user, Map.of("password", "wrong-password"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_PASSWORD_INVALID"));

        assertThat(statusOf(user)).isEqualTo("ACTIVE");
    }

    @Test
    void 비밀번호를_거듭_틀리면_로그인과_같은_실패_한도로_429다() throws Exception {
        User user = passwordAccount("local");
        for (int attempt = 0; attempt < 10; attempt++) {
            withdrawWith(user, Map.of("password", "wrong-password")).andExpect(status().isBadRequest());
        }

        withdrawWith(user, Map.of("password", PASSWORD))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));

        assertThat(statusOf(user)).isEqualTo("ACTIVE");
    }

    @Test
    void 재인증_값은_하나만_보내야_한다() throws Exception {
        User user = passwordAccount("local");

        for (Map<String, String> body : java.util.List.of(
                Map.<String, String>of(),
                Map.of("password", PASSWORD, "verificationCode", "123456"),
                Map.of("password", " "))) {
            withdrawWith(user, body)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        assertThat(statusOf(user)).isEqualTo("ACTIVE");
    }

    @Test
    void 계정의_가입_방식과_다른_재인증은_409다() throws Exception {
        User local = passwordAccount("local");
        User social = socialAccount("social");

        withdrawWith(local, Map.of("verificationCode", "123456"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_METHOD_MISMATCH"));
        sendCode(local)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_METHOD_MISMATCH"));
        withdrawWith(social, Map.of("password", PASSWORD))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_METHOD_MISMATCH"));

        verifyNoInteractions(smsSender);
        assertThat(statusOf(social)).isEqualTo("ACTIVE");
    }

    @Test
    void 정지한_계정은_403이고_발송도_하지_않는다() throws Exception {
        User local = passwordAccount("local");
        User social = socialAccount("social");
        changeStatus(local, "SUSPENDED");
        changeStatus(social, "SUSPENDED");

        withdrawWith(local, Map.of("password", PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        sendCode(social).andExpect(status().isForbidden());

        verifyNoInteractions(smsSender);
        assertThat(statusOf(local)).isEqualTo("SUSPENDED");
    }

    @Test
    void 소셜_계정은_문자로_받은_인증번호로_탈퇴한다() throws Exception {
        User user = socialAccount("social");
        sendCode(user).andExpect(status().isNoContent());
        String code = sentCode();

        withdrawWith(user, Map.of("verificationCode", other(code)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_INVALID"));
        assertThat(statusOf(user)).isEqualTo("ACTIVE");

        withdrawWith(user, Map.of("verificationCode", code)).andExpect(status().isNoContent());
        assertThat(statusOf(user)).isEqualTo("WITHDRAWN");
    }

    @Test
    void 다른_계정에_보낸_인증번호로는_탈퇴할_수_없다() throws Exception {
        User user = socialAccount("social");
        User sameNumber = socialAccount("same-number");
        sendCode(user).andExpect(status().isNoContent());

        withdrawWith(sameNumber, Map.of("verificationCode", sentCode()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));

        assertThat(statusOf(sameNumber)).isEqualTo("ACTIVE");
    }

    @Test
    void 인증번호는_한_번만_쓴다() throws Exception {
        User user = socialAccount("social");
        sendCode(user).andExpect(status().isNoContent());
        String code = sentCode();
        // 코드를 쓴 뒤 DB 처리가 실패한 상황: 계정 행을 잠가 탈퇴가 시간 안에 끝나지 못하게 한다
        try (Connection holder = dataSource.getConnection();
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            try {
                statement.execute("SELECT 1 FROM users WHERE id = '" + user.getId() + "' FOR UPDATE");
                withdrawWith(user, Map.of("verificationCode", code))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(jsonPath("$.code").value("WITHDRAWAL_BUSY"));
            } finally {
                holder.rollback();
                holder.setAutoCommit(true);
            }
        }

        withdrawWith(user, Map.of("verificationCode", code))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VERIFICATION_CODE_EXPIRED"));
        assertThat(statusOf(user)).isEqualTo("ACTIVE");
    }

    @Test
    void 재전송_대기_중에는_429와_Retry_After이고_발송은_서버_전체_SMS_한도에_함께_센다() throws Exception {
        User user = socialAccount("social");
        sendCode(user).andExpect(status().isNoContent());

        sendCode(user)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("VERIFICATION_REQUEST_LIMIT_EXCEEDED"))
                .andExpect(header().exists("Retry-After"));

        Set<String> total = redis.keys("signup:limit:*total-phone*");
        assertThat(total).hasSize(1);
        assertThat(redis.opsForValue().get(total.iterator().next())).isEqualTo("1");
    }

    @Test
    void 계정_행을_잠시_못_잠그면_다시_시도해_탈퇴한다() throws Exception {
        User user = passwordAccount("local");
        CompletableFuture<Void> release;
        try (Connection holder = dataSource.getConnection();
                Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            try {
                statement.execute("SELECT 1 FROM users WHERE id = '" + user.getId() + "' FOR UPDATE");
                // 첫 시도의 잠금 대기(3초)가 끝난 뒤에 푼다
                release = CompletableFuture.runAsync(
                        () -> {
                            try {
                                holder.rollback();
                            } catch (java.sql.SQLException e) {
                                throw new IllegalStateException(e);
                            }
                        },
                        CompletableFuture.delayedExecutor(4, TimeUnit.SECONDS));
                withdrawWith(user, Map.of("password", PASSWORD)).andExpect(status().isNoContent());
                release.get(10, TimeUnit.SECONDS);
            } finally {
                holder.rollback();
                holder.setAutoCommit(true);
            }
        }
        assertThat(statusOf(user)).isEqualTo("WITHDRAWN");
    }

    /** 숫자·불리언으로 보낸 값은 문자열로 바뀌어 검증까지 가지 않고 타입 오류가 된다(계약 19 §3). */
    @Test
    void 숫자나_불리언으로_보낸_재인증_값은_타입_오류이고_같은_값을_문자열로_보내면_통과한다() throws Exception {
        User local = passwordAccount("local");
        // 첫 자리가 0이면 JSON 숫자 문법 오류로도 400이 되어 역직렬화기가 빠져도 통과하므로 0이 아닌 번호를 쓴다
        User social = socialAccountWithCodeNotStartingWithZero();
        String sent = sentCode();

        for (String body : java.util.List.of(
                "{\"password\": 12345678}", "{\"password\": true}", "{\"verificationCode\": " + sent + "}")) {
            for (User user : java.util.List.of(local, social)) {
                mockMvc.perform(post(PATH)
                                .header("Authorization", bearer(user))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.code").doesNotExist());
            }
        }
        assertThat(statusOf(local)).isEqualTo("ACTIVE");
        assertThat(statusOf(social)).isEqualTo("ACTIVE");

        withdrawWith(local, Map.of("password", PASSWORD)).andExpect(status().isNoContent());
        withdrawWith(social, Map.of("verificationCode", sent)).andExpect(status().isNoContent());
    }

    @Test
    void 비밀번호와_인증번호는_로그에_남지_않는다(CapturedOutput output) throws Exception {
        User local = passwordAccount("local");
        User social = socialAccount("social");
        sendCode(social).andExpect(status().isNoContent());
        String sent = sentCode();

        withdrawWith(local, Map.of("password", "Zq9-never-log-this-pw")).andExpect(status().isBadRequest());
        withdrawWith(social, Map.of("verificationCode", other(sent))).andExpect(status().isBadRequest());
        mockMvc.perform(post(PATH)
                        .header("Authorization", bearer(local))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"Zq9-broken-json-pw\""))
                .andExpect(status().isBadRequest());
        withdrawWith(local, Map.of("password", PASSWORD)).andExpect(status().isNoContent());
        withdrawWith(social, Map.of("verificationCode", sent)).andExpect(status().isNoContent());

        assertThat(output.getAll())
                .doesNotContain("Zq9-never-log-this-pw", "Zq9-broken-json-pw", PASSWORD, sent, other(sent));
    }

    @Test
    void 토큰이_없으면_401이다() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(SEND)).andExpect(status().isUnauthorized());
    }

    private User passwordAccount(String name) {
        User user = newUser(UserRole.ARTIST, name + "@example.com");
        jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE id = ?", passwordEncoder.encode(PASSWORD), user.getId());
        return user;
    }

    private User socialAccount(String name) {
        User user = newUser(UserRole.EVENT_PARTNER, name + "@example.com");
        jdbcTemplate.update("UPDATE users SET password_hash = NULL WHERE id = ?", user.getId());
        jdbcTemplate.update(
                """
                INSERT INTO oauth_accounts (id, user_id, provider, provider_user_id, created_at)
                VALUES (?, ?, 'KAKAO', ?, now())
                """, uuidV7Generator.generate(), user.getId(), UUID.randomUUID().toString());
        return user;
    }

    /** 발송한 인증번호의 첫 자리가 0이 아닌 소셜 계정을 만든다. 마지막으로 발송한 번호가 {@link #sentCode()}로 읽힌다. */
    private User socialAccountWithCodeNotStartingWithZero() throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            User user = socialAccount("social-nonzero-" + attempt);
            sendCode(user).andExpect(status().isNoContent());
            if (sentCode().charAt(0) != '0') {
                return user;
            }
        }
        throw new AssertionError("첫 자리가 0이 아닌 인증번호가 나오지 않았다");
    }

    private ResultActions withdrawWith(User user, Map<String, String> body) throws Exception {
        return mockMvc.perform(post(PATH)
                .header("Authorization", bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions sendCode(User user) throws Exception {
        return mockMvc.perform(post(SEND).header("Authorization", bearer(user)));
    }

    private String sentCode() {
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(smsSender, atLeastOnce()).sendVerificationCode(anyString(), code.capture(), any());
        return code.getValue();
    }

    private static String other(String code) {
        return (code.charAt(0) == '0' ? "1" : "0") + code.substring(1);
    }

    private String statusOf(User user) {
        return jdbcTemplate.queryForObject("SELECT status FROM users WHERE id = ?", String.class, user.getId());
    }
}
