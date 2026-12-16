package com.nsu.capstone.global.codestyle;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 허용 목록(jdbc-access-allowlist.txt)에 없는 파일이 JDBC를 쓰거나, 어느 파일이든 닫지 않는 스트림을 만들면 실패 메시지를 돌려준다. */
final class JdbcAccessFiles {

    private static final String MAIN_SOURCES = "src/main/java";

    private JdbcAccessFiles() {}

    /**
     * @param backendRoot 허용 목록의 경로가 상대 경로로 시작하는 기준 디렉터리(backend/)
     * @param allowlistContent 허용 목록 파일의 내용
     * @return 실패 메시지. 비어 있으면 통과다.
     */
    static List<String> check(Path backendRoot, String allowlistContent) {
        SortedSet<String> allowed = allowedPaths(allowlistContent);
        List<String> failures = new ArrayList<>();
        Set<String> usingJdbc = new TreeSet<>();
        for (Path file : mainSources(backendRoot)) {
            String path = key(backendRoot.relativize(file));
            String source = read(file);
            if (JdbcAccessChecker.usesJdbc(source)) {
                usingJdbc.add(path);
            }
            for (int line : JdbcAccessChecker.unclosedStreamLines(source)) {
                failures.add(path + ":" + line + " 닫지 않는 스트림이다. 트랜잭션 밖에서는 스트림을 닫을 때까지 DB 연결을 풀에 돌려주지 않는다(PR #475)."
                        + " list()로 받는다");
            }
        }
        for (String path : usingJdbc) {
            if (!allowed.contains(path)) {
                failures.add(path + " JDBC를 새로 쓸 수 없다. 새 데이터 접근은 JPA로 쓴다(jpa-practice 스킬, NSU-270)."
                        + " JDBC를 꼭 써야 하면 사용자 결정을 받아 허용 목록에 더한다");
            }
        }
        for (String path : allowed) {
            if (!usingJdbc.contains(path)) {
                failures.add(path + " 허용 목록에 있지만 더는 JDBC를 쓰지 않는다(JPA로 옮겼거나 파일이 없다). 목록에서 지운다");
            }
        }
        return failures;
    }

    private static SortedSet<String> allowedPaths(String allowlistContent) {
        return allowlistContent
                .lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .map(line -> key(Path.of(line)))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** 운영체제와 표기(`./`, 겹친 구분자)가 달라도 같은 파일은 같은 문자열이 되게 `/`로 이은 경로로 바꾼다. */
    private static String key(Path path) {
        return path.normalize().toString().replace(File.separatorChar, '/');
    }

    private static List<Path> mainSources(Path backendRoot) {
        try (Stream<Path> files = Files.walk(backendRoot.resolve(MAIN_SOURCES))) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
