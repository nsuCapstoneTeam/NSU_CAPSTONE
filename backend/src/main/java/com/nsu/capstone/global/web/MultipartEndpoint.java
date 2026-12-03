package com.nsu.capstone.global.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** multipart 본문을 받는 매핑. 이 매핑만 RequestBodyLimitFilter의 64KiB 상한을 지나친다(ADR music_upload/04 §7.2). */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface MultipartEndpoint {}
