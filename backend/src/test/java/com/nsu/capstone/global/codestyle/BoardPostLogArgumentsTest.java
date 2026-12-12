package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.CatchTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * 원칙 테스트(14 게시판 API §9·§10 "로그"): board 패키지의 로그 호출은 식별자(postId·userId·callerId·authorId)와 예외 객체만
 * 인자로 넘긴다. 제목·본문·작성자 이름은 개인정보를 담을 수 있고, 짧은 글은 내용 해시로 되찾을 수 있다. 기존
 * LogSafetyChecker는 body·title을 민감 이름으로 보지 않아 이것만으로는 막지 못한다. 그래서 넘겨도 되는 이름을 적어 두는
 * 방식으로 검사한다.
 */
class BoardPostLogArgumentsTest {

    /** 검색어가 든 값이 로그로 나가지 않게 board와, 작성자 이름을 읽는 community.author를 함께 본다(14 §13.4). */
    private static final List<Path> ROOTS = List.of(
            Path.of("src/main/java/com/nsu/capstone/board"),
            Path.of("src/main/java/com/nsu/capstone/community/author"));

    private static final Set<String> LEVELS = Set.of("trace", "debug", "info", "warn", "error");
    private static final Set<String> IDENTIFIERS = Set.of("postId", "userId", "callerId", "authorId", "candidateCount");

    @Test
    void board와_community_author_패키지의_로그_호출은_식별자와_예외_객체만_넘긴다() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path root : ROOTS) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path path :
                        files.filter(file -> file.toString().endsWith(".java")).toList()) {
                    violationsIn(Files.readString(path))
                            .forEach(line -> violations.add(path.getFileName() + ":" + line));
                }
            }
        }

        assertThat(violations).as("식별자와 예외 객체 밖의 값을 넘기는 로그 호출").isEmpty();
    }

    @Test
    void 검사가_제목_본문_해시를_넘기는_호출을_실제로_찾아낸다() {
        String source = """
                class Sample {
                    void run(java.util.UUID postId, java.util.UUID userId, Draft draft, String title, String requestHash) {
                        log.info("본문 {}", draft.body());
                        log.info("제목 {}", title);
                        log.info("해시 {}", requestHash);
                        log.info("이어 붙임 " + title);
                        log.atInfo().addArgument(title).log("제목 {}");
                        log.info("식별자 {} {}", postId, userId);
                        log.warn("작성자 후보 수 {}", candidateCount);
                        try {
                            work();
                        } catch (RuntimeException failure) {
                            log.warn("실패했다 callerId={}", callerId, failure);
                            log.warn("메시지 {}", failure.getMessage());
                        }
                        log.warn("catch 밖의 이름 {}", failure);
                    }
                }
                """;

        assertThat(violationsIn(source)).containsExactly(3, 4, 5, 6, 7, 14, 16);
    }

    /** {@code log}의 호출 가운데 {@link #isSafe}가 아닌 것의 줄 번호를 돌려준다. */
    private static List<Integer> violationsIn(String source) {
        JavaFileObject file =
                new SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return source;
                    }
                };
        JavacTask task = (JavacTask) ToolProvider.getSystemJavaCompiler()
                .getTask(null, null, null, List.of("-proc:none"), null, List.of(file));
        List<Integer> violations = new ArrayList<>();
        SourcePositions positions = Trees.instance(task).getSourcePositions();
        for (CompilationUnitTree unit : parse(task)) {
            new TreeScanner<Void, Set<String>>() {
                @Override
                public Void visitCatch(CatchTree node, Set<String> exceptions) {
                    Set<String> inner = new HashSet<>(exceptions);
                    inner.add(node.getParameter().getName().toString());
                    return super.visitCatch(node, inner);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree node, Set<String> exceptions) {
                    if (node.getMethodSelect() instanceof MemberSelectTree select
                            && select.getExpression() instanceof IdentifierTree owner
                            && owner.getName().contentEquals("log")
                            && !isSafe(select.getIdentifier().toString(), node.getArguments(), exceptions)) {
                        long start = positions.getStartPosition(unit, node);
                        violations.add((int) unit.getLineMap().getLineNumber(start));
                    }
                    return super.visitMethodInvocation(node, exceptions);
                }
            }.scan(unit, Set.of());
        }
        return violations;
    }

    /** 레벨 메서드만 허용한다. 첫 인자는 문자열 상수, 나머지는 식별자 이름이나 catch한 예외 변수 그대로여야 한다. */
    private static boolean isSafe(String method, List<? extends ExpressionTree> arguments, Set<String> exceptions) {
        return LEVELS.contains(method)
                && arguments.getFirst() instanceof LiteralTree
                && arguments.stream()
                        .skip(1)
                        .allMatch(argument -> argument instanceof IdentifierTree name
                                && (IDENTIFIERS.contains(name.getName().toString())
                                        || exceptions.contains(name.getName().toString())));
    }

    private static Iterable<? extends CompilationUnitTree> parse(JavacTask task) {
        try {
            return task.parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
