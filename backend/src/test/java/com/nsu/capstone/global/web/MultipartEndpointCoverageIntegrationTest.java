package com.nsu.capstone.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.event.EventIntegrationTestBase;
import jakarta.servlet.http.Part;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartRequest;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * multipart를 받는 매핑과 {@link MultipartEndpoint}가 붙은 매핑은 같다(ADR music_upload/04 §7.2·§13). 어긋나면 업로드가 415가 되거나,
 * 파일을 받지 않는 매핑이 본문 상한을 지나친다.
 */
class MultipartEndpointCoverageIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private ApplicationContext context;

    @Test
    void multipart를_받는_매핑에만_MultipartEndpoint가_붙어_있다() {
        Set<String> receiving = mappings(MultipartEndpointCoverageIntegrationTest::receivesMultipart);
        Set<String> marked = mappings(mapping -> mapping.handler().hasMethodAnnotation(MultipartEndpoint.class));

        assertThat(marked).isEqualTo(receiving).isNotEmpty();
    }

    private record Mapping(RequestMappingInfo info, HandlerMethod handler) {}

    private Set<String> mappings(Predicate<Mapping> filter) {
        Set<String> found = new TreeSet<>();
        context.getBeansOfType(RequestMappingHandlerMapping.class)
                .values()
                .forEach(handlers -> handlers.getHandlerMethods().forEach((info, handler) -> {
                    if (filter.test(new Mapping(info, handler))) {
                        found.add(info.toString());
                    }
                }));
        return found;
    }

    private static boolean receivesMultipart(Mapping mapping) {
        boolean consumes = mapping.info().getConsumesCondition().getConsumableMediaTypes().stream()
                .anyMatch(type -> "multipart".equals(type.getType()));
        return consumes
                || Arrays.stream(mapping.handler().getMethodParameters())
                        .anyMatch(MultipartEndpointCoverageIntegrationTest::isMultipartParameter);
    }

    private static boolean isMultipartParameter(MethodParameter parameter) {
        Class<?> type = parameter.nestedIfOptional().getNestedParameterType();
        return parameter.hasParameterAnnotation(RequestPart.class)
                || MultipartRequest.class.isAssignableFrom(type)
                || MultipartFile.class.isAssignableFrom(type)
                || Part.class.isAssignableFrom(type);
    }
}
