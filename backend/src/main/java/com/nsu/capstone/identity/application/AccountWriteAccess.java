package com.nsu.capstone.identity.application;

import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 쓰기를 하려는 계정의 상태를 확인한다. 역할과 관계없이 쓴다(ADR event_comments/00 "탈퇴·정지와 쓰기의 겹침").
 */
@Component
@RequiredArgsConstructor
public class AccountWriteAccess {

    private final JdbcClient jdbc;

    /** 계정이 없거나 {@code ACTIVE}가 아니면 403 {@code ACCESS_DENIED}다. 아니면 계정의 역할을 돌려준다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UserRole requireActive(UUID userId) {
        return jdbc.sql("SELECT role FROM users WHERE id = :userId AND status = 'ACTIVE'")
                .param("userId", userId)
                .query(String.class)
                .optional()
                .map(UserRole::valueOf)
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCESS_DENIED));
    }
}
