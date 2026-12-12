package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * ADR external_links/01 9번: 서버는 YouTube·Vimeo를 부르지 않는다. 소스 문자열 검사는 {@code URI.toURL().openStream()}처럼 금지 이름을
 * 남기지 않는 호출을 놓치므로, 이 패키지의 컴파일된 클래스를 ClassFile API로 읽어 참조하는 타입과 메서드를 모두 본다.
 * 리플렉션으로 이름을 문자열로 만들어 부르는 호출은 잡지 못해 리플렉션 참조 자체를 금지한다.
 */
class PerformanceVideoLinkNoExternalCallTest {

    private static final Set<String> ALLOWED_JAVA_NET = Set.of("java/net/URI", "java/net/URISyntaxException");
    private static final List<String> FORBIDDEN_PREFIXES = List.of(
            "java/net/http/",
            "java/nio/channels/",
            "org/springframework/web/client/",
            "org/springframework/web/reactive/",
            "okhttp3/",
            "org/apache/hc/",
            "java/lang/reflect/");
    private static final Set<String> FORBIDDEN_METHODS = Set.of("java/net/URI.toURL", "java/lang/Class.forName");
    private static final Pattern DESCRIPTOR_TYPE = Pattern.compile("L([\\w/$]+);");

    @Test
    void 패키지의_컴파일된_클래스는_외부로_나가는_타입과_메서드를_참조하지_않는다() throws Exception {
        Path packageDir = Path.of(VideoUrlParser.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .resolve(VideoUrlParser.class.getPackageName().replace('.', '/'));
        List<Path> classes;
        try (Stream<Path> files = Files.walk(packageDir)) {
            classes = files.filter(path -> path.toString().endsWith(".class")).toList();
        }
        assertThat(classes).as("검사할 클래스").isNotEmpty();

        Set<String> violations = new TreeSet<>();
        for (Path path : classes) {
            violations.addAll(violations(Files.readAllBytes(path)));
        }

        assertThat(violations).as("외부 호출에 쓰일 수 있는 참조").isEmpty();
    }

    @Test
    void 검사는_URI로_해석만_하는_클래스는_통과시키고_toURL로_여는_클래스는_잡는다() throws IOException {
        assertThat(violations(bytesOf(ParsesOnly.class))).isEmpty();
        assertThat(violations(bytesOf(OpensUrl.class))).contains("java/net/URI.toURL", "java/net/URL");
    }

    /** 참조하는 타입 이름(클래스 항목과 서술자 안의 타입)과 메서드 참조를 모아 금지 목록과 대조한다. */
    static Set<String> violations(byte[] bytes) {
        ClassModel model = ClassFile.of().parse(bytes);
        Set<String> found = new TreeSet<>();
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof ClassEntry type) {
                checkType(type.asInternalName(), found);
            } else if (entry instanceof Utf8Entry text) {
                Matcher matcher = DESCRIPTOR_TYPE.matcher(text.stringValue());
                while (matcher.find()) {
                    checkType(matcher.group(1), found);
                }
            } else if (entry instanceof MemberRefEntry member) {
                String method =
                        member.owner().asInternalName() + "." + member.name().stringValue();
                if (FORBIDDEN_METHODS.contains(method)) {
                    found.add(method);
                }
            }
        }
        return found;
    }

    private static void checkType(String name, Set<String> found) {
        if (name.startsWith("java/net/") && !name.startsWith("java/net/http/") && !ALLOWED_JAVA_NET.contains(name)) {
            found.add(name);
        }
        if (FORBIDDEN_PREFIXES.stream().anyMatch(name::startsWith)) {
            found.add(name);
        }
    }

    private static byte[] bytesOf(Class<?> type) throws IOException {
        try (InputStream in = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            return in.readAllBytes();
        }
    }

    /** 검사를 검증하는 예시: 주소를 해석만 한다. */
    static final class ParsesOnly {

        static String host(String raw) throws URISyntaxException {
            return new URI(raw).getHost();
        }
    }

    /** 검사를 검증하는 예시: 금지 이름을 소스에 남기지 않고 주소를 연다. */
    static final class OpensUrl {

        static InputStream open(String raw) throws Exception {
            return new URI(raw).toURL().openStream();
        }
    }
}
