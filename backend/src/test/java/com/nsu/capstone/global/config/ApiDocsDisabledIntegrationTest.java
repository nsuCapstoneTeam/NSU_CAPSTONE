package com.nsu.capstone.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.nsu.capstone.TestcontainersConfiguration;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.identity.security.JwtAccessTokenService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ContextConfiguration(initializers = ApiDocsDisabledIntegrationTest.DeploymentEnvironment.class)
@DisplayName("배포 설정에서 API 문서 끄기")
class ApiDocsDisabledIntegrationTest {

    /** 배포 설정을 환경 변수 이름 그대로 준다. runbook에 적는 이름이 실제로 먹는지까지 확인한다(ADR api_documentation/01). */
    static class DeploymentEnvironment implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            context.getEnvironment()
                    .getPropertySources()
                    .addFirst(new SystemEnvironmentPropertySource(
                            "test-systemEnvironment", Map.of("SPRINGDOC_API_DOCS_ENABLED", "false")));
        }
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JwtAccessTokenService accessTokenService;

    @Autowired
    ApplicationContext applicationContext;

    @Autowired
    UserRepository userRepository;

    @ParameterizedTest(name = "{0}: 로그인 없음 {1}, 로그인 {2}")
    @CsvSource({
        "/v3/api-docs, 404, 404",
        "/v3/api-docs.yaml, 401, 404",
        "/scalar, 404, 404",
        "/scalar/scalar.js, 404, 404"
    })
    @DisplayName("로그인 여부와 상관없이 API 명세를 주지 않는다")
    void doesNotServeApiDocs(String path, int anonymousStatus, int loggedInStatus) throws Exception {
        assertNoSpecification(get(path), anonymousStatus);

        UUID id = UUID.randomUUID();
        userRepository.saveAndFlush(User.createEventPartner(id, id + "@example.com", null, "01000000000"));
        String token = accessTokenService.issue(id, UserRole.EVENT_PARTNER).value();
        assertNoSpecification(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token), loggedInStatus);
    }

    @Test
    @DisplayName("문서 라이브러리의 요청 처리 메서드를 하나도 등록하지 않는다")
    void registersNoDocumentationHandlers() {
        List<String> documentationHandlers =
                applicationContext.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
                        .flatMap(mapping -> mapping.getHandlerMethods().values().stream())
                        .filter(ApiDocsDisabledIntegrationTest::isFromDocumentationLibrary)
                        .map(HandlerMethod::toString)
                        .toList();

        assertThat(documentationHandlers).isEmpty();
    }

    private static boolean isFromDocumentationLibrary(HandlerMethod handler) {
        String packageName = handler.getBeanType().getPackageName();
        return packageName.startsWith("org.springdoc") || packageName.startsWith("com.scalar");
    }

    private void assertNoSpecification(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(response.getContentAsString()).doesNotContain("openapi");
    }
}
