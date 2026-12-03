package com.nsu.capstone.admin.auth;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 컨트롤러(ADR admin_system/00 3번·7번). 체인의 URL 규칙이 빠져도 운영자가 아니면 거절한다.
 * 권한 문자열은 {@link AdminAuthority#OPERATOR}와 같아야 한다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@RestController
@PreAuthorize("hasAuthority('OPERATOR')")
public @interface AdminApi {}
