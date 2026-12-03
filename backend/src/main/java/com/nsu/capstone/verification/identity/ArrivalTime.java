package com.nsu.capstone.verification.identity;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 요청이 도착한 시각({@link java.time.Instant})을 받는 컨트롤러 인자. Spring MVC는 인자를 모두 해석한 뒤에 advisor가 감싼 메서드를 부르므로, 요청 한도를
 * 확인하기 전에 읽은 시각이다(계약 08 §3).
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@interface ArrivalTime {}
