package com.nsu.capstone.admin.auth;

import java.util.UUID;

/** 인증된 운영자. 관리자 컨트롤러는 `@AuthenticationPrincipal AdminOperator`로 받는다. */
public record AdminOperator(OperatorLogin login, UUID keyId) {}
