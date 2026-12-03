package com.nsu.capstone.admin.auth;

import java.net.InetAddress;
import java.net.UnknownHostException;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.Connector;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** 관리자 포트의 Tomcat 커넥터(ADR admin_system/00 4번). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AdminServerProperties.class, TomcatServerProperties.class})
@Slf4j
public class AdminServerConfig {

    /** `admin.server.port`가 있고 HTTP가 켜져 있을 때만 커넥터를 하나 더한다. `server.port`와 같으면 시작하지 않는다. */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> adminConnector(
            AdminServerProperties admin, TomcatServerProperties tomcat, Environment environment) {
        int serverPort = environment.getProperty("server.port", Integer.class, 8080);
        // 음수 `server.port`는 HTTP를 끈 프로세스(시드)다. 서버와 같은 환경을 받아도 관리자 포트를 열지 않는다
        if (admin.port() == null || serverPort < 0) {
            return factory -> {};
        }
        if (admin.port() == serverPort) {
            throw new IllegalStateException("admin.server.port는 server.port와 달라야 한다: " + admin.port());
        }
        // 한 번만 해석한다. 이름을 넘기면 Tomcat이 다시 해석해 검사한 주소와 다른 곳에 열 수 있다
        InetAddress address = resolve(admin.address());
        // 컨테이너 안에서는 0.0.0.0이 필요할 수 있어 거절하지 않는다. 게시 범위는 배포 설정이 지킨다
        if (!address.isLoopbackAddress()) {
            log.warn("관리자 포트가 루프백이 아닌 주소에 열린다: {}", admin.address());
        }
        return factory -> {
            Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            connector.setPort(admin.port());
            connector.setProperty("address", address.getHostAddress());
            // Boot는 폼 파싱 상한을 주 커넥터에만 건다(00 §12, ADR request_body_limit/00 Decision 8)
            connector.setMaxPostSize(
                    Math.toIntExact(tomcat.getMaxHttpFormPostSize().toBytes()));
            factory.addAdditionalConnectors(connector);
        };
    }

    /** 해석할 수 없는 주소는 Tomcat이 버리고 모든 인터페이스에 연다. 그래서 시작을 거절한다. */
    private static InetAddress resolve(String address) {
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("admin.server.address를 해석할 수 없다: [" + address + "]", e);
        }
    }
}
