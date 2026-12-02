package com.nsu.capstone.admin.auth;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 관리자 포트의 Tomcat 커넥터(ADR admin_system/00 4번). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminServerProperties.class)
public class AdminServerConfig {

    /** `admin.server.port`가 있을 때만 커넥터를 하나 더한다. */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> adminConnector(AdminServerProperties admin) {
        return factory -> {
            if (admin.port() == null) {
                return;
            }
            Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            connector.setPort(admin.port());
            connector.setProperty("address", admin.address());
            factory.addAdditionalConnectors(connector);
        };
    }
}
