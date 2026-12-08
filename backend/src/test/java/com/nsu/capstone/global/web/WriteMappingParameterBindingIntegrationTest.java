package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.http.converter.GenericHttpMessageConverter;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor;

/**
 * PUT·PATCH·DELETE 핸들러의 인자는 요청 파라미터를 읽지 않는다(ADR request_body_limit/01 테스트 기준 12). {@code FormContentFilter}를 끄면
 * 이 메서드들의 폼 본문은 파라미터가 되지 않으므로, {@code @RequestParam}·{@code @ModelAttribute}·{@code Pageable} 같은 인자는 필수 값이면 400이고 선택
 * 값이면 조용히 빈다. MockMvc는 모든 메서드의 폼 본문을 파라미터로 풀어 주므로 이 차이를 요청으로는 볼 수 없어, 어댑터가 인자마다 고르는 resolver로 판정한다.
 */
@SpringBootTest
class WriteMappingParameterBindingIntegrationTest extends EventIntegrationTestBase {

    /** 요청 파라미터를 읽지 않는다고 확인한 resolver의 클래스 이름. 새 방식이 나오면 테스트가 실패해 리뷰를 거치게 한다. */
    private static final Set<String> ALLOWED_RESOLVERS = Set.of(
            "org.springframework.web.servlet.mvc.method.annotation.PathVariableMethodArgumentResolver",
            "org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor",
            "org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver",
            "com.nsu.capstone.verification.identity.ArrivalTimeArgumentResolver");

    private static final Set<RequestMethod> WRITE_METHODS =
            Set.of(RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    @Autowired
    RequestMappingHandlerAdapter handlerAdapter;

    @Test
    void 우리_코드의_쓰기_매핑은_폼_본문을_파라미터로_받지_않는다() {
        Map<RequestMappingInfo, HandlerMethod> ours = handlerMapping.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().getName().startsWith("com.nsu.capstone"))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        Verdict verdict = judge(ours, handlerAdapter);

        assertThat(verdict.violations()).as("허용 목록 밖의 인자").isEmpty();
        // 판정이 빈 입력으로 통과하지 않게, 쓰기 매핑을 실제로 봤는지와 업로드가 빠졌는지 확인한다
        assertThat(verdict.checked()).contains("PUT /api/v1/events/{eventId}/cancellation");
        assertThat(verdict.checked()).doesNotContain("PUT /api/v1/me/music/{musicId}/copyright-registration");
    }

    @Test
    void 판정은_요청_파라미터를_읽는_인자를_위반으로_본다() {
        Verdict verdict = judge(
                samples(
                        sample("requestParamPut", RequestMethod.PUT),
                        sample("pageableDelete", RequestMethod.DELETE),
                        sample("servletRequestPatch", RequestMethod.PATCH),
                        sample("partWithoutConsumesPut", RequestMethod.PUT)),
                handlerAdapter);

        assertThat(flaggedMethods(verdict))
                .containsExactlyInAnyOrder(
                        "requestParamPut", "pageableDelete", "servletRequestPatch", "partWithoutConsumesPut");
    }

    @Test
    void 판정은_허용_목록의_인자와_multipart_전용_매핑을_통과시킨다() {
        Verdict verdict = judge(
                samples(
                        sample("allowedPut", RequestMethod.PUT),
                        sample("multipartOnlyPut", RequestMethod.PUT, MediaType.MULTIPART_FORM_DATA_VALUE)),
                handlerAdapter);

        assertThat(verdict.violations()).isEmpty();
        assertThat(verdict.checked()).hasSize(1);
    }

    @Test
    void 판정은_폼을_읽을_수_있는_RequestBody에_consumes의_폼_선언을_요구한다() {
        Verdict verdict = judge(
                samples(
                        sample("formBodyWithoutConsumesPut", RequestMethod.PUT),
                        sample(
                                "formBodyWithConsumesPut",
                                RequestMethod.PUT,
                                MediaType.APPLICATION_FORM_URLENCODED_VALUE)),
                handlerAdapter);

        assertThat(flaggedMethods(verdict)).containsExactly("formBodyWithoutConsumesPut");
    }

    private static Set<String> flaggedMethods(Verdict verdict) {
        return verdict.violations().stream()
                .map(violation -> violation.substring(0, violation.indexOf(' ')))
                .collect(Collectors.toSet());
    }

    /** 판정 결과. checked는 판정 대상이 된 매핑("PUT /경로"), violations는 위반이 있는 "메서드 이름 인자 -> 사유"다. */
    record Verdict(List<String> checked, List<String> violations) {}

    /**
     * 쓰기 매핑의 인자가 요청 파라미터를 읽는지 어댑터가 고르는 resolver로 판정한다. 메서드 조건이 없는 매핑은 쓰기 메서드도 받으므로 넣고, consumes가 모두 multipart인
     * 매핑은 폼 요청을 앞에서 415로 거절하므로 뺀다. 요청 파라미터를 읽는 resolver를 나열하는 금지 목록은 새 resolver나 HttpServletRequest 인자를 놓치므로, 처음 지원하는
     * resolver가 허용 목록에 있는지 본다.
     */
    static Verdict judge(Map<RequestMappingInfo, HandlerMethod> mappings, RequestMappingHandlerAdapter adapter) {
        List<String> checked = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        mappings.forEach((info, handler) -> {
            Set<RequestMethod> declared = info.getMethodsCondition().getMethods();
            Set<RequestMethod> writes = declared.isEmpty()
                    ? WRITE_METHODS
                    : declared.stream().filter(WRITE_METHODS::contains).collect(Collectors.toSet());
            if (writes.isEmpty() || isMultipartOnly(info)) {
                return;
            }
            info.getPatternValues().forEach(path -> writes.forEach(method -> checked.add(method + " " + path)));
            for (MethodParameter parameter : handler.getMethodParameters()) {
                HandlerMethodArgumentResolver resolver = adapter.getArgumentResolvers().stream()
                        .filter(candidate -> candidate.supportsParameter(parameter))
                        .findFirst()
                        .orElse(null);
                String resolverName =
                        resolver == null ? "(resolver 없음)" : resolver.getClass().getName();
                String where = handler.getMethod().getName() + " "
                        + parameter.getParameterType().getSimpleName();
                if (!ALLOWED_RESOLVERS.contains(resolverName)) {
                    violations.add(where + " -> " + resolverName);
                } else if (resolver instanceof RequestResponseBodyMethodProcessor
                        && canReadForm(adapter, parameter)
                        && !declaresForm(info)) {
                    violations.add(where + " -> @RequestBody가 폼을 읽을 수 있는데 consumes에 폼이 없다");
                }
            }
        });
        return new Verdict(checked, violations);
    }

    private static boolean isMultipartOnly(RequestMappingInfo info) {
        var expressions = info.getConsumesCondition().getExpressions();
        return !expressions.isEmpty()
                && expressions.stream()
                        .allMatch(expression -> !expression.isNegated()
                                && "multipart".equals(expression.getMediaType().getType()));
    }

    private static boolean declaresForm(RequestMappingInfo info) {
        return info.getConsumesCondition().getExpressions().stream()
                .anyMatch(expression -> !expression.isNegated()
                        && MediaType.APPLICATION_FORM_URLENCODED.equals(expression.getMediaType()));
    }

    /** 요청 본문을 읽는 방식(메시지 변환기 선택)과 같다. 하나라도 이 인자 타입을 폼으로 읽을 수 있으면 폼을 받는 것이다. */
    private static boolean canReadForm(RequestMappingHandlerAdapter adapter, MethodParameter parameter) {
        return adapter.getMessageConverters().stream()
                .anyMatch(converter -> converter instanceof GenericHttpMessageConverter<?> generic
                        ? generic.canRead(
                                parameter.getNestedGenericParameterType(),
                                parameter.getContainingClass(),
                                MediaType.APPLICATION_FORM_URLENCODED)
                        : converter.canRead(parameter.getNestedParameterType(), MediaType.APPLICATION_FORM_URLENCODED));
    }

    private static Map<RequestMappingInfo, HandlerMethod> samples(
            Map.Entry<RequestMappingInfo, HandlerMethod>... entries) {
        Map<RequestMappingInfo, HandlerMethod> samples = new LinkedHashMap<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : entries) {
            samples.put(entry.getKey(), entry.getValue());
        }
        return samples;
    }

    private static Map.Entry<RequestMappingInfo, HandlerMethod> sample(
            String methodName, RequestMethod method, String... consumes) {
        Method target = Arrays.stream(Samples.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
        RequestMappingInfo info = RequestMappingInfo.paths("/samples/" + methodName)
                .methods(method)
                .consumes(consumes)
                .build();
        return Map.entry(info, new HandlerMethod(new Samples(), target));
    }

    /** 컨트롤러로 등록하지 않는 표본이다. 판정이 위반과 통과를 가르는지 확인하는 데만 쓴다. */
    @SuppressWarnings("unused")
    static class Samples {

        @PutMapping
        void requestParamPut(@RequestParam String a) {}

        @DeleteMapping
        void pageableDelete(Pageable pageable) {}

        @PatchMapping
        void servletRequestPatch(HttpServletRequest request) {}

        @PutMapping
        void partWithoutConsumesPut(@RequestPart MultipartFile file, @RequestParam String a) {}

        @PutMapping
        void multipartOnlyPut(@RequestPart MultipartFile file, @RequestParam String a) {}

        @PutMapping
        void allowedPut(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, @RequestBody SampleJson body) {}

        @PutMapping
        void formBodyWithoutConsumesPut(@RequestBody MultiValueMap<String, String> form) {}

        @PutMapping
        void formBodyWithConsumesPut(@RequestBody MultiValueMap<String, String> form) {}
    }

    record SampleJson(String name) {}
}
