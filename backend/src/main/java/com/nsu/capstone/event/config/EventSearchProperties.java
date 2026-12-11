package com.nsu.capstone.event.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 행사 찾기 공개 스위치(15 행사 찾기 API §1, ADR event_management/07 결정 13). 시작할 때 한 번 읽는다.
 * 켜지 않은 서버는 찾기 API를 닫고, 켠 서버는 행사 수정에 revision을 요구한다.
 */
@ConfigurationProperties(prefix = "event.search")
public record EventSearchProperties(boolean enabled) {}
