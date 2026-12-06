package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import jakarta.servlet.Filter;
import java.util.ArrayList;
import java.util.List;
import org.apache.catalina.Container;
import org.apache.catalina.Context;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.FormContentFilter;

/**
 * 실행 중인 서버에 FormContentFilter가 없다(ADR request_body_limit/01 테스트 기준 9). 이 필터는 Security보다 먼저 PUT·PATCH·DELETE의 폼
 * 본문을 해석해, 잘못 인코딩한 본문이 인증 전에 필터 밖으로 예외를 던진다. 속성, 재정의 bean, FilterRegistrationBean,
 * ServletContext#addFilter, Security 체인 어느 길로 들어와도 잡도록 bean 타입 조회가 아니라 Tomcat 컨텍스트의 필터 정의와 Security 체인의 필터를 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FormContentFilterAbsenceIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    ServletWebServerApplicationContext serverContext;

    @Autowired
    ConfigurableApplicationContext applicationContext;

    @Test
    void 서블릿_필터_등록에_FormContentFilter가_없다() throws ClassNotFoundException {
        List<String> found = new ArrayList<>();
        for (Container child : ((TomcatWebServer) serverContext.getWebServer())
                .getTomcat()
                .getHost()
                .findChildren()) {
            for (FilterDef definition : ((Context) child).findFilterDefs()) {
                if (isFormContentFilter(definition)) {
                    found.add(definition.getFilterName());
                }
            }
        }

        assertThat(found).as("FormContentFilter인 서블릿 필터 등록").isEmpty();
    }

    @Test
    void Security_체인의_필터에_FormContentFilter가_없다() {
        List<String> found = new ArrayList<>();
        for (FilterChainProxy proxy :
                applicationContext.getBeansOfType(FilterChainProxy.class).values()) {
            for (SecurityFilterChain chain : proxy.getFilterChains()) {
                for (Filter filter : chain.getFilters()) {
                    if (filter instanceof FormContentFilter) {
                        found.add(filter.getClass().getName());
                    }
                }
            }
        }

        assertThat(found).as("FormContentFilter인 Security 체인 필터").isEmpty();
    }

    private static boolean isFormContentFilter(FilterDef definition) throws ClassNotFoundException {
        if (definition.getFilter() != null) {
            return definition.getFilter() instanceof FormContentFilter;
        }
        return definition.getFilterClass() != null
                && FormContentFilter.class.isAssignableFrom(Class.forName(definition.getFilterClass()));
    }
}
