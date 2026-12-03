package com.nsu.capstone.admin.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 관리자 포트 설정(계약 12 §1.1). `port`가 없으면 관리자 API가 닫힌다. */
@ConfigurationProperties("admin.server")
public record AdminServerProperties(Integer port, String address) {

    public AdminServerProperties {
        // 0은 Tomcat이 아무 빈 포트에나 여는 값이라 관리자 포트로 쓸 수 없다
        if (port != null && (port < 1 || port > 65535)) {
            throw new IllegalArgumentException("admin.server.port는 1~65535여야 한다: " + port);
        }
        // 빈 환경변수가 주소를 비우면 Tomcat이 모든 인터페이스에 연다
        if (address == null || address.isBlank()) {
            address = "127.0.0.1";
        }
    }

    public boolean isAdminPort(int localPort) {
        return port != null && port == localPort;
    }
}
