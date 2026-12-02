package com.nsu.capstone.admin.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 관리자 포트 설정(계약 12 §1.1). `port`가 없으면 관리자 API가 닫힌다. */
@ConfigurationProperties("admin.server")
public record AdminServerProperties(Integer port, String address) {

    public boolean isAdminPort(int localPort) {
        return port != null && port == localPort;
    }
}
