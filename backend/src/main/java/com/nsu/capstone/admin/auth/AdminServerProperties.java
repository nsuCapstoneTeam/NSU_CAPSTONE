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
    }

    public boolean isAdminPort(int localPort) {
        return port != null && port == localPort;
    }
}
