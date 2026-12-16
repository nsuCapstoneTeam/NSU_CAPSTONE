package com.nsu.capstone.global.codestyle;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

/** JDBC 직접 접근(JdbcClient 계열)과 닫지 않는 스트림을 JDK 파서의 구문 트리에서 찾는다. */
final class JdbcAccessChecker {

    // shortcut: JdbcClient 계열만 본다. java.sql.Connection이나 DataSource로 직접 쓰는 꼴은 막지 않는다, 그런 코드가 생기면 이 이름과 import 규칙에 더한다
    private static final Set<String> JDBC_TYPES = Set.of(
            "JdbcClient",
            "JdbcTemplate",
            "JdbcOperations",
            "NamedParameterJdbcTemplate",
            "NamedParameterJdbcOperations",
            "SimpleJdbcInsert",
            "SimpleJdbcCall");

    /** 이 패키지(와 하위 패키지)를 가져오면 import 한 줄로 JDBC 접근 도구를 쓰는 것이다. 와일드카드 import로 이름 검사를 피하지 못하게 한다. */
    private static final String JDBC_CORE_PACKAGE = "org.springframework.jdbc.core.";

    private JdbcAccessChecker() {}

    /** @return 소스가 JdbcClient 계열 타입을 쓰면 true. 주석과 문자열 안의 이름은 세지 않는다. */
    static boolean usesJdbc(String source) {
        if (!source.contains("Jdbc") && !source.contains("jdbc") && !hasUnicodeEscape(source)) {
            return false; // 모든 대상 이름과 import 경로에 들어 있는 글자가 없으면 파싱하지 않는다(전체 파일 검사 시간을 줄인다)
        }
        boolean[] found = {false};
        TreeScanner<Void, Void> scanner = new TreeScanner<>() {
            @Override
            public Void visitImport(ImportTree node, Void unused) {
                found[0] |= (node.getQualifiedIdentifier().toString() + ".").startsWith(JDBC_CORE_PACKAGE);
                return super.visitImport(node, unused);
            }

            @Override
            public Void visitIdentifier(IdentifierTree node, Void unused) {
                found[0] |= JDBC_TYPES.contains(node.getName().toString());
                return super.visitIdentifier(node, unused);
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                found[0] |= JDBC_TYPES.contains(node.getIdentifier().toString());
                return super.visitMemberSelect(node, unused);
            }
        };
        for (CompilationUnitTree unit : parse(task(source))) {
            scanner.scan(unit, null);
        }
        return found[0];
    }

    /** @return 닫지 않는 스트림을 만드는 호출의 줄 번호 */
    static List<Integer> unclosedStreamLines(String source) {
        boolean mayCall = source.contains("queryForStream") || (source.contains("query") && source.contains("stream"));
        if (!mayCall && !hasUnicodeEscape(source)) {
            return List.of(); // 대상 이름이 없으면 파싱하지 않는다(이름과 괄호 사이에 공백·주석이 와도 이름은 붙어 있다)
        }
        JavacTask task = task(source);
        SourcePositions positions = Trees.instance(task).getSourcePositions();
        List<Integer> lines = new ArrayList<>();
        for (CompilationUnitTree unit : parse(task)) {
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
                    if (isUnclosedStream(node)) {
                        long end = positions.getEndPosition(unit, node.getMethodSelect());
                        lines.add((int) unit.getLineMap().getLineNumber(end));
                    }
                    return super.visitMethodInvocation(node, unused);
                }
            }.scan(unit, null);
        }
        return lines;
    }

    /** {@code .query(..).stream()}이나 {@code queryForStream(..)}이다. 수신자 없이 부르는 {@code queryForStream}도 같다. */
    private static boolean isUnclosedStream(MethodInvocationTree call) {
        boolean queryForStream = switch (call.getMethodSelect()) {
            case MemberSelectTree select -> select.getIdentifier().contentEquals("queryForStream");
            case IdentifierTree name -> name.getName().contentEquals("queryForStream");
            default -> false;
        };
        return queryForStream
                || (call.getMethodSelect() instanceof MemberSelectTree select && isStreamOfQuery(call, select));
    }

    /** {@code .query(..).stream()} 꼴이다. 줄이 나뉘어도 구문 트리에서는 같은 호출이다. */
    // shortcut: 타입을 풀지 않고 호출 모양만 본다. query(..) 결과를 변수에 담았다가 그 변수의 stream()을 부르는 꼴은 못 잡는다, 그런 코드가 나오면 타입을 풀어 검사하도록 올린다
    private static boolean isStreamOfQuery(MethodInvocationTree call, MemberSelectTree select) {
        return select.getIdentifier().contentEquals("stream")
                && call.getArguments().isEmpty()
                && withoutParentheses(select.getExpression()) instanceof MethodInvocationTree receiver
                && receiver.getMethodSelect() instanceof MemberSelectTree query
                && query.getIdentifier().contentEquals("query");
    }

    /** {@code (a.query(..)).stream()}처럼 괄호로 감싼 수신자는 괄호를 벗겨서 본다. 겹쳐도 같다. */
    private static ExpressionTree withoutParentheses(ExpressionTree expression) {
        ExpressionTree current = expression;
        while (current instanceof ParenthesizedTree parenthesized) {
            current = parenthesized.getExpression();
        }
        return current;
    }

    /** 이름을 유니코드 이스케이프(백슬래시 u와 16진수 4자리)로 쓰면 글자 그대로 찾을 수 없다. 그런 소스는 거르지 않고 파싱한다. */
    private static boolean hasUnicodeEscape(String source) {
        return source.contains("\\u");
    }

    private static JavacTask task(String source) {
        JavaFileObject file =
                new SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return source;
                    }
                };
        return (JavacTask) ToolProvider.getSystemJavaCompiler()
                .getTask(null, null, null, List.of("-proc:none"), null, List.of(file));
    }

    private static Iterable<? extends CompilationUnitTree> parse(JavacTask task) {
        try {
            return task.parse();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
