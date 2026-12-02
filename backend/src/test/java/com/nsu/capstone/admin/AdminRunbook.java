package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * runbook(docs/runbook/admin_operator_keys.md)의 SQL 블록을 그대로 ``psql -f``로 실행한다. 문서가 말하는 실행 경로(`\set` 변수와 슬래시
 * 명령)까지 확인하려고 JDBC가 아니라 컨테이너 안의 psql을 쓴다. 블록의 `\set 이름 값` 줄만 바꾼다.
 *
 * <p>runbook(.md)은 `backend/build.gradle`의 test 입력으로 등록되어 있다.
 */
final class AdminRunbook {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/admin_operator_keys.md");

    private final PostgreSQLContainer postgres;

    AdminRunbook(PostgreSQLContainer postgres) {
        this.postgres = postgres;
    }

    /** `## heading` 아래 첫 sql 블록이다. */
    static String block(String heading) {
        try {
            Matcher matcher = Pattern.compile("(?s)\n## " + Pattern.quote(heading) + "\\n.*?```sql\\n(.*?)```")
                    .matcher(Files.readString(RUNBOOK));
            assertThat(matcher.find())
                    .as("runbook에 '## %s' 아래 sql 블록이 있다", heading)
                    .isTrue();
            return matcher.group(1);
        } catch (IOException e) {
            throw new UncheckedIOException("runbook을 읽지 못했다: " + RUNBOOK, e);
        }
    }

    /** 첫 줄이 `firstLine`인 sql 블록이다. 한 제목 아래 블록이 여럿일 때 쓴다. */
    static String blockStartingWith(String firstLine) {
        try {
            Matcher matcher = Pattern.compile("(?s)```sql\\n(" + Pattern.quote(firstLine) + "\\n.*?)```")
                    .matcher(Files.readString(RUNBOOK));
            assertThat(matcher.find())
                    .as("runbook에 '%s'로 시작하는 sql 블록이 있다", firstLine)
                    .isTrue();
            return matcher.group(1);
        } catch (IOException e) {
            throw new UncheckedIOException("runbook을 읽지 못했다: " + RUNBOOK, e);
        }
    }

    /** `## heading`의 SQL을 `values`의 변수만 바꿔 실행한다. */
    Output run(String heading, Map<String, String> values) {
        return runSql(withValues(block(heading), values));
    }

    /** 블록의 `\set` 줄 가운데 `values`에 있는 것만 바꾼다. 블록에 없는 이름이면 문서가 바뀐 것이다. */
    static String withValues(String sql, Map<String, String> values) {
        Map<String, String> left = new LinkedHashMap<>(values);
        StringBuilder result = new StringBuilder();
        for (String line : sql.split("\n", -1)) {
            String[] parts = line.split(" ", 3);
            if (parts.length == 3 && parts[0].equals("\\set") && left.containsKey(parts[1])) {
                line = "\\set " + parts[1] + " " + left.remove(parts[1]);
            }
            result.append(line).append('\n');
        }
        assertThat(left).as("블록에 \\set 줄이 없는 변수").isEmpty();
        return result.toString();
    }

    /** 문자열 값의 `\set` 표기다. */
    static String quoted(Object value) {
        return "'" + value + "'";
    }

    Output runSql(String sql) {
        String path = "/tmp/runbook-" + UUID.randomUUID() + ".sql";
        postgres.copyFileToContainer(Transferable.of(sql.getBytes(StandardCharsets.UTF_8)), path);
        try {
            ExecResult result = postgres.execInContainer(
                    "psql", "-X", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-f", path);
            return new Output(result.getExitCode(), result.getStdout(), result.getStderr());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("psql 실행이 중단됐다", e);
        }
    }

    record Output(int exitCode, String stdout, String stderr) {}
}
