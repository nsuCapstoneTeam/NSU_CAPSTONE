package com.nsu.capstone.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * runbook(docs/runbook/board_post_takedown.md)의 삭제·정정 SQL 블록을 문서에서 읽어 컨테이너의 {@code psql -f}로 실행한다
 * (14 게시판 API §10 "runbook SQL"). 블록의 {@code \set 이름 값} 줄만 바꾼다. 문서가 말하는 실행 경로({@code \set},
 * {@code \bind})까지 확인하려고 JDBC가 아니라 psql을 쓴다. AdminRunbook은 다른 패키지의 패키지 전용 클래스이고 문서 경로가
 * 고정이라 쓰지 못했다.
 *
 * <p>runbook(.md)은 {@code backend/build.gradle}의 test 입력으로 등록되어 있다.
 */
class BoardPostTakedownRunbookTest extends BoardPostIntegrationTestBase {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/board_post_takedown.md");
    private static final String TITLE = "원래 제목";
    private static final String BODY = "하나 둘 하나 셋";

    @Autowired
    PostgreSQLContainer postgres;

    // ---- 삭제 SQL ----

    @Test
    void 삭제_SQL은_조회_때의_행_버전이면_고친_글도_지우고_네_칸을_비운다() throws Exception {
        String id = createdId(TITLE, BODY);
        putBoard(writer(), id, "FREE", "고친 제목", BODY).andExpect(status().isOk());

        Output deleted = runDelete(id, rowVersion(id));
        Output checked = runSql(
                "\\set post_id " + quoted(id) + "\n" + sqlBlocks("삭제 뒤 확인").get(0));

        assertThat(deleted.exitCode()).as(deleted.stderr()).isZero();
        assertThat(deleted.stdout()).contains("UPDATE 1");
        assertThat(checked.exitCode()).as(checked.stderr()).isZero();
        assertThat(checked.stdout()).containsPattern("\\|\\s+4\\s*\\n");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NOT NULL AND num_nulls(title, body, request_hash, edited_at) = 4"
                                + " FROM board_posts WHERE id = ?::uuid",
                        Boolean.class,
                        id))
                .isTrue();
    }

    @Test
    void 삭제_SQL은_조회_뒤_작성자가_고친_글과_이미_지운_글에는_UPDATE_0이고_아무것도_바꾸지_않는다() throws Exception {
        String edited = createdId(TITLE, BODY);
        String staleVersion = rowVersion(edited);
        putBoard(writer(), edited, "FREE", "고친 제목", BODY).andExpect(status().isOk());
        String deleted = createdId("지울 제목", BODY);
        String deletedVersion = rowVersion(deleted);
        deleteBoard(writer(), deleted).andExpect(status().isNoContent());
        String editedBefore = snapshot(edited);
        String deletedBefore = snapshot(deleted);

        Output stale = runDelete(edited, staleVersion);
        Output already = runDelete(deleted, deletedVersion);

        assertThat(stale.exitCode()).as(stale.stderr()).isZero();
        assertThat(stale.stdout()).contains("UPDATE 0");
        assertThat(already.stdout()).contains("UPDATE 0");
        assertThat(snapshot(edited)).isEqualTo(editedBefore);
        assertThat(snapshot(deleted)).isEqualTo(deletedBefore);
    }

    @Test
    void 작성자_후보_조회는_지우지_않은_글의_행_버전을_보여_준다() throws Exception {
        String id = createdId(TITLE, BODY);
        String deleted = createdId("지운 글", BODY);
        deleteBoard(writer(), deleted).andExpect(status().isNoContent());
        String candidates = sqlBlocks("작성자 요청의 본인 확인과 대상").get(0);

        Output output = runSql(withValues(candidates, Map.of(), Map.of("author_email", "writer@example.com")));

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout().lines().filter(line -> line.contains(id)).toList())
                .singleElement()
                .satisfies(line -> assertThat(line).contains(" " + rowVersion(id) + " "));
        assertThat(output.stdout()).doesNotContain(deleted);
    }

    @Test
    void 본인_확인_조회는_가입_때처럼_공백을_지우고_소문자로_바꿔_계정과_글을_찾는다() throws Exception {
        User owner = partnerWithProfile("owner@example.com", "소문자 기획", "소문자 기획사");
        String id = postedId(owner, "소문자 글");

        Output output = runSql(withValues(
                sqlBlocks("작성자 요청의 본인 확인과 대상").get(0), Map.of(), Map.of("author_email", "  Owner@Example.COM ")));

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()
                        .lines()
                        .filter(line -> line.contains("owner@example.com"))
                        .toList())
                .singleElement()
                .satisfies(line ->
                        assertThat(line).contains(owner.getId().toString()).contains("ACTIVE"));
        assertThat(output.stdout().lines().filter(line -> line.contains(id)).toList())
                .hasSize(1);
    }

    @Test
    void 본인_확인_조회는_작은따옴표가_든_이메일도_찾는다() throws Exception {
        User owner = partnerWithProfile("o'brien@example.com", "따옴표 기획", "따옴표 기획사");
        String id = postedId(owner, "따옴표 글");

        Output output = runSql(withValues(
                sqlBlocks("작성자 요청의 본인 확인과 대상").get(0), Map.of(), Map.of("author_email", "o'brien@example.com")));

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()
                        .lines()
                        .filter(line -> line.contains("o'brien@example.com"))
                        .toList())
                .singleElement()
                .satisfies(line -> assertThat(line).contains(owner.getId().toString()));
        assertThat(output.stdout().lines().filter(line -> line.contains(id)).toList())
                .hasSize(1);
    }

    @Test
    void 본인_확인_조회는_백틱이_든_이메일을_셸_명령으로_실행하지_않고_계정을_찾지_못한다() throws Exception {
        String marker = "/tmp/pwned-" + UUID.randomUUID();
        partnerWithProfile("owner2@example.com", "백틱 기획", "백틱 기획사");

        Output output = runSql(withValues(
                sqlBlocks("작성자 요청의 본인 확인과 대상").get(0),
                Map.of(),
                Map.of("author_email", "`touch " + marker + "`@example.com")));

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout().split("\\(0 rows\\)", -1)).hasSize(3);
        assertThat(existsInContainer(marker)).as("표식 파일 " + marker).isFalse();
    }

    @Test
    void 복원_뒤_다시_실행하는_삭제는_행_버전_줄을_빼면_같은_글에_적용되고_한_번_더_하면_UPDATE_0이다() throws Exception {
        String id = createdId(TITLE, BODY);
        String withoutVersion = sqlBlocks("삭제 SQL").get(0).replace("  AND xmin = (:'row_version')::xid\n", "");
        assertThat(withoutVersion).doesNotContain("xmin");

        Output first = runSql(withValues(withoutVersion, Map.of("post_id", quoted(id))));
        Output second = runSql(withValues(withoutVersion, Map.of("post_id", quoted(id))));

        assertThat(first.exitCode()).as(first.stderr()).isZero();
        assertThat(first.stdout()).contains("UPDATE 1");
        assertThat(second.stdout()).contains("UPDATE 0");
    }

    // ---- 정정 SQL ----

    @Test
    void 정정_SQL은_문구가_한_번이면_그_칸만_바꾸고_분류와_내용_해시는_그대로이며_수정_시각이_채워진다() throws Exception {
        String id = createdId(TITLE, BODY);
        String hash = requestHash(id);
        String preview = runPreview(id, "body", "하나 둘", "새 문구").stdout();

        suspend(writer());
        Output output = runCorrection(id, rowVersion(id), "body", "하나 둘", "새 문구");

        assertThat(preview).containsPattern("\\|\\s+1\\s+\\|").contains("새 문구 하나 셋");
        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 1");
        assertThat(row(id)).isEqualTo(TITLE + "|새 문구 하나 셋|FREE|true");
        assertThat(requestHash(id)).isEqualTo(hash);
    }

    @Test
    void 정정_미리_보기는_새_문구가_이미_글에_있는지_보여_준다() throws Exception {
        String id = createdId(TITLE, BODY);

        Map<String, String> before = previewRow(id, "body", "하나 둘", "새 문구");
        suspend(writer());
        Output corrected = runCorrection(id, rowVersion(id), "body", "하나 둘", "새 문구");
        Map<String, String> after = previewRow(id, "body", "하나 둘", "새 문구");

        assertThat(before).containsEntry("matches", "1").containsEntry("new_present", "f");
        assertThat(corrected.stdout()).contains("UPDATE 1");
        assertThat(after).containsEntry("matches", "0").containsEntry("new_present", "t");
    }

    @Test
    void 정정_미리_보기의_corrected_md5는_고친_값의_MD5다() throws Exception {
        String id = createdId(TITLE, "회의는 오후 3시에 시작");
        suspend(writer());

        Map<String, String> preview = previewRow(id, "body", "오후 3시", "오후 3시 30분");

        String expected = jdbcTemplate.queryForObject(
                "SELECT md5(replace(body, '오후 3시', '오후 3시 30분')) FROM board_posts WHERE id = ?::uuid",
                String.class,
                id);
        assertThat(preview).containsEntry("corrected_md5", expected);
    }

    @Test
    void 정정_뒤_확인은_새_문구가_지금_문구를_품어도_저장된_값이_미리_본_값과_같으면_true다() throws Exception {
        String id = createdId(TITLE, "회의는 오후 3시에 시작");
        suspend(writer());
        String corrected = previewRow(id, "body", "오후 3시", "오후 3시 30분").get("corrected_md5");

        String beforeConfirm = confirmLine(id, "body", corrected);
        Output output = runCorrection(id, rowVersion(id), "body", "오후 3시", "오후 3시 30분");
        String afterConfirm = confirmLine(id, "body", corrected);
        Map<String, String> after = previewRow(id, "body", "오후 3시", "오후 3시 30분");

        assertThat(output.stdout()).contains("UPDATE 1");
        assertThat(beforeConfirm).endsWith(",f");
        assertThat(afterConfirm).endsWith(",t");
        assertThat(after).containsEntry("matches", "1");
    }

    @Test
    void 정정_SQL은_작은따옴표가_든_문구도_고친다() throws Exception {
        String id = createdId(TITLE, "Rock 그리고 Roll");
        suspend(writer());

        Output output = runCorrection(id, rowVersion(id), "body", "Rock 그리고 Roll", "Rock'n'Roll");

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 1");
        assertThat(row(id)).isEqualTo(TITLE + "|Rock'n'Roll|FREE|true");
    }

    @Test
    void 정정_SQL은_따옴표_역슬래시_백틱이_든_문구를_그대로_받아_고치고_셸_명령으로_실행하지_않는다() throws Exception {
        String marker = "/tmp/pwned-" + UUID.randomUUID();
        String oldText = "a'b\\c`touch " + marker + "`";
        String newText = "d'e\\f`touch " + marker + "`";
        String id = createdId(TITLE, "앞 " + oldText + " 뒤");
        suspend(writer());

        Map<String, String> preview = previewRow(id, "body", oldText, newText);
        Output output = runCorrection(id, rowVersion(id), "body", oldText, newText);

        assertThat(preview).containsEntry("matches", "1");
        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 1");
        assertThat(row(id)).isEqualTo(TITLE + "|앞 " + newText + " 뒤|FREE|true");
        assertThat(existsInContainer(marker)).as("표식 파일 " + marker).isFalse();
    }

    static Stream<Arguments> rejectedCorrections() {
        return Stream.of(
                Arguments.of("지금 문구가 0번", "body", "없는 문구", "새"),
                Arguments.of("지금 문구가 2번", "body", "하나", "새"),
                Arguments.of("지금 문구가 빈 값", "body", "", "새"),
                Arguments.of("칸 이름이 title·body가 아님", "category", "FREE", "새"),
                Arguments.of("새 문구가 지금 문구와 같음", "body", "셋", "셋"),
                Arguments.of("고친 값의 앞이 공백", "body", "하나 둘", " 시작"),
                Arguments.of("고친 값의 뒤가 공백", "body", "하나 셋", "끝 "),
                Arguments.of("고친 값이 빈 값", "body", BODY, ""),
                Arguments.of("제목 100자 초과", "title", "원래", "가".repeat(101)),
                Arguments.of("제목에 탭", "title", "원래", "a\tb"),
                Arguments.of("본문 3000자 초과", "body", "셋", "가".repeat(3001)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedCorrections")
    void 정정_SQL은_조건이_맞지_않으면_제약_오류_없이_UPDATE_0이고_아무것도_바꾸지_않는다(String name, String field, String oldText, String newText)
            throws Exception {
        String id = createdId(TITLE, BODY);
        suspend(writer());
        String before = snapshot(id);

        Output output = runCorrection(id, rowVersion(id), field, oldText, newText);

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 0");
        assertThat(output.stderr()).isEmpty();
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void 정정_SQL은_조회_뒤_고친_글과_지운_글에는_UPDATE_0이다() throws Exception {
        String edited = createdId(TITLE, BODY);
        String staleVersion = rowVersion(edited);
        putBoard(writer(), edited, "FREE", "고친 제목", BODY).andExpect(status().isOk());
        String deleted = createdId("지울 제목", BODY);
        String deletedVersion = rowVersion(deleted);
        deleteBoard(writer(), deleted).andExpect(status().isNoContent());
        String editedBefore = snapshot(edited);
        String deletedBefore = snapshot(deleted);

        suspend(writer());
        Output stale = runCorrection(edited, staleVersion, "body", "하나 둘", "새 문구");
        Output already = runCorrection(deleted, deletedVersion, "body", "하나 둘", "새 문구");

        assertThat(stale.exitCode()).as(stale.stderr()).isZero();
        assertThat(stale.stdout()).contains("UPDATE 0");
        assertThat(already.stdout()).contains("UPDATE 0");
        assertThat(snapshot(edited)).isEqualTo(editedBefore);
        assertThat(snapshot(deleted)).isEqualTo(deletedBefore);
    }

    @Test
    void 정정_SQL은_겹치는_문구를_두_자리로_세어_미리_보기는_2이고_정정은_UPDATE_0이다() throws Exception {
        String id = createdId(TITLE, "가111나");
        suspend(writer());
        String before = snapshot(id);

        Map<String, String> preview = previewRow(id, "body", "11", "22");
        Output output = runCorrection(id, rowVersion(id), "body", "11", "22");

        assertThat(preview).containsEntry("matches", "2");
        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 0");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void 정정_SQL은_작성자가_정지되지_않았으면_UPDATE_0이고_글은_그대로다() throws Exception {
        String id = createdId(TITLE, BODY);
        String before = snapshot(id);

        Output output = runCorrectionAs(id, rowVersion(id), writer().getId().toString(), "body", "하나 둘", "새 문구");

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 0");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void 정정_SQL은_정지된_작성자가_아닌_다른_사용자의_author_id면_UPDATE_0이고_글은_그대로다() throws Exception {
        String id = createdId(TITLE, BODY);
        suspend(writer());
        String before = snapshot(id);

        Output output = runCorrectionAs(id, rowVersion(id), UUID.randomUUID().toString(), "body", "하나 둘", "새 문구");

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 0");
        assertThat(snapshot(id)).isEqualTo(before);
    }

    @Test
    void 정정_SQL은_작성자가_정지됐고_author_id가_맞으면_고친다() throws Exception {
        String id = createdId(TITLE, BODY);
        suspend(writer());

        Output output = runCorrectionAs(id, rowVersion(id), writer().getId().toString(), "body", "하나 둘", "새 문구");

        assertThat(output.exitCode()).as(output.stderr()).isZero();
        assertThat(output.stdout()).contains("UPDATE 1");
        assertThat(row(id)).isEqualTo(TITLE + "|새 문구 하나 셋|FREE|true");
    }

    @Test
    void 정정_SQL을_실행해도_서버_로그에_지금_문구와_새_문구가_남지_않는다() throws Exception {
        String oldText = "OLDSECRET" + UUID.randomUUID().toString().substring(0, 8);
        String newText = "NEWSECRET" + UUID.randomUUID().toString().substring(0, 8);
        String id = createdId(TITLE, oldText + " 본문");

        runPreview(id, "body", oldText, newText);
        suspend(writer());
        runCorrection(id, rowVersion(id), "body", oldText, newText);
        runCorrection(id, rowVersion(id), "title", oldText, newText);
        runCorrection(id, rowVersion(id), "title", "원래", newText + "가".repeat(100));
        Output badId = runCorrection("not-a-uuid", "0", "body", oldText, newText);

        assertThat(badId.exitCode()).isNotZero();
        assertThat(badId.stderr()).contains("ERROR");
        assertThat(postgres.getLogs()).doesNotContain(oldText).doesNotContain(newText);
    }

    // ---- 실행 ----

    private Output runDelete(String id, String rowVersion) {
        return runSql(withValues(
                sqlBlocks("삭제 SQL").get(0), Map.of("post_id", quoted(id), "row_version", quoted(rowVersion))));
    }

    private Output runPreview(String id, String field, String oldText, String newText) {
        return runSql(withValues(
                sqlBlocks("정정 SQL").get(0),
                Map.of("post_id", quoted(id), "field", quoted(field)),
                Map.of("old_text", oldText, "new_text", newText)));
    }

    /** 미리 보기를 csv로 실행해 첫 결과 행을 열 이름으로 매핑한다. */
    private Map<String, String> previewRow(String id, String field, String oldText, String newText) {
        Script script = withValues(
                sqlBlocks("정정 SQL").get(0),
                Map.of("post_id", quoted(id), "field", quoted(field)),
                Map.of("old_text", oldText, "new_text", newText));
        Output output = runSql(new Script("\\pset format csv\n" + script.sql(), script.stdin()));
        assertThat(output.exitCode()).as(output.stderr()).isZero();
        List<String> lines =
                output.stdout().lines().filter(line -> !line.isBlank()).toList();
        int header = 0;
        while (header < lines.size() && !lines.get(header).contains("matches")) {
            header++;
        }
        assertThat(header).as("csv 머리줄(matches 열)").isLessThan(lines.size() - 1);
        String[] names = lines.get(header).split(",");
        String[] values = lines.get(header + 1).split(",");
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < names.length && i < values.length; i++) {
            row.put(names[i], values[i]);
        }
        return row;
    }

    /** 글 작성자의 author_id로 정정한다. 작성자가 정지되어 있어야 고쳐진다. */
    private Output runCorrection(String id, String rowVersion, String field, String oldText, String newText) {
        return runCorrectionAs(id, rowVersion, writer().getId().toString(), field, oldText, newText);
    }

    private Output runCorrectionAs(
            String id, String rowVersion, String authorId, String field, String oldText, String newText) {
        return runSql(withValues(
                sqlBlocks("정정 SQL").get(1),
                Map.of(
                        "post_id", quoted(id),
                        "author_id", quoted(authorId),
                        "row_version", quoted(rowVersion),
                        "field", quoted(field)),
                Map.of("old_text", oldText, "new_text", newText)));
    }

    /** 정정 뒤 확인 블록을 csv로 실행해 글의 결과 행을 돌려준다. */
    private String confirmLine(String id, String field, String correctedMd5) {
        Script script = withValues(
                sqlBlocks("정정 SQL").get(2),
                Map.of("post_id", quoted(id), "field", quoted(field), "corrected_md5", quoted(correctedMd5)));
        Output output = runSql(new Script("\\pset format csv\n" + script.sql(), script.stdin()));
        assertThat(output.exitCode()).as(output.stderr()).isZero();
        return output.stdout()
                .lines()
                .filter(line -> line.startsWith(id))
                .findFirst()
                .orElseThrow();
    }

    private void suspend(User user) {
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", user.getId());
    }

    /** {@code ## heading} 아래의 sql 블록을 문서 순서대로 돌려준다. */
    private static List<String> sqlBlocks(String heading) {
        String document;
        try {
            document = Files.readString(RUNBOOK);
        } catch (IOException e) {
            throw new UncheckedIOException("runbook을 읽지 못했다: " + RUNBOOK, e);
        }
        int start = document.indexOf("\n## " + heading + "\n");
        assertThat(start).as("runbook에 '## " + heading + "'가 있다").isNotNegative();
        int end = document.indexOf("\n## ", start + 1);
        Matcher matcher = Pattern.compile("(?s)```sql\n(.*?)```")
                .matcher(document.substring(start, end < 0 ? document.length() : end));
        List<String> blocks = new ArrayList<>();
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }
        assertThat(blocks).as("'## " + heading + "' 아래 sql 블록").isNotEmpty();
        return blocks;
    }

    /** \set 줄만 바꾼다. 블록에 \prompt 줄이 없는 값은 문서가 바뀐 것이다. */
    private static Script withValues(String sql, Map<String, String> setValues) {
        return withValues(sql, setValues, Map.of());
    }

    /**
     * {@code \set} 줄 가운데 {@code setValues}에 있는 것은 그 값으로 바꾸고(따옴표는 부르는 쪽이 붙인다), {@code \prompt} 줄의
     * 변수 값은 블록에 나온 순서대로 표준 입력(값마다 한 줄)으로 모은다. 어느 쪽이든 블록에 줄이 없는 변수는 문서가 바뀐 것이다.
     */
    private static Script withValues(String sql, Map<String, String> setValues, Map<String, String> promptValues) {
        Map<String, String> setLeft = new LinkedHashMap<>(setValues);
        Map<String, String> promptLeft = new LinkedHashMap<>(promptValues);
        StringBuilder result = new StringBuilder();
        StringBuilder stdin = new StringBuilder();
        for (String line : sql.split("\n", -1)) {
            String[] parts = line.split(" ", 3);
            if (parts.length == 3 && parts[0].equals("\\set") && setLeft.containsKey(parts[1])) {
                line = "\\set " + parts[1] + " " + setLeft.remove(parts[1]);
            } else if (line.startsWith("\\prompt ")) {
                String name = line.substring(line.lastIndexOf(' ') + 1);
                assertThat(promptLeft).as("값을 주지 않은 \\prompt 줄: " + name).containsKey(name);
                String value = promptLeft.remove(name);
                assertThat(value).as("\\prompt 값은 한 줄이다: " + name).doesNotContain("\n");
                stdin.append(value).append('\n');
            }
            result.append(line).append('\n');
        }
        assertThat(setLeft).as("블록에 \\set 줄이 없는 변수").isEmpty();
        assertThat(promptLeft).as("블록에 \\prompt 줄이 없는 변수").isEmpty();
        return new Script(result.toString(), stdin.toString());
    }

    /** 문자열 값의 {@code \set} 표기다. 작은따옴표는 두 번 적는다(runbook "정정 SQL"). */
    private static String quoted(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private Output runSql(String sql) {
        return runSql(new Script(sql, ""));
    }

    /** SQL 파일을 {@code psql -f}로 실행하고, 표준 입력({@code \prompt}가 읽는다)으로 값 파일을 준다. */
    private Output runSql(Script script) {
        String id = UUID.randomUUID().toString();
        String sqlPath = "/tmp/runbook-" + id + ".sql";
        String inputPath = "/tmp/runbook-" + id + ".in";
        postgres.copyFileToContainer(Transferable.of(script.sql().getBytes(StandardCharsets.UTF_8)), sqlPath);
        postgres.copyFileToContainer(Transferable.of(script.stdin().getBytes(StandardCharsets.UTF_8)), inputPath);
        try {
            ExecResult result = postgres.execInContainer(
                    "sh",
                    "-c",
                    "psql -X -U " + postgres.getUsername() + " -d " + postgres.getDatabaseName() + " -f " + sqlPath
                            + " < " + inputPath);
            return new Output(result.getExitCode(), result.getStdout(), result.getStderr());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("psql 실행이 중단됐다", e);
        }
    }

    private boolean existsInContainer(String path) {
        try {
            return postgres.execInContainer("test", "-e", path).getExitCode() == 0;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("확인이 중단됐다", e);
        }
    }

    private record Script(String sql, String stdin) {}

    private record Output(int exitCode, String stdout, String stderr) {}

    // ---- 글 ----

    private User writer;

    private User writer() {
        if (writer == null) {
            writer = partnerWithProfile("writer@example.com", "새벽 기획", "새벽 기획사");
        }
        return writer;
    }

    private String createdId(String title, String body) throws Exception {
        ResultActions created = postBoard(writer(), UUID.randomUUID(), "FREE", title, body);
        return objectMapper
                .readTree(created.andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
    }

    private String postedId(User author, String title) throws Exception {
        return objectMapper
                .readTree(postBoard(author, UUID.randomUUID(), "FREE", title, BODY)
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("id")
                .asString();
    }

    private String rowVersion(String id) {
        return jdbcTemplate.queryForObject("SELECT xmin::text FROM board_posts WHERE id = ?::uuid", String.class, id);
    }

    private String requestHash(String id) {
        return jdbcTemplate.queryForObject("SELECT request_hash FROM board_posts WHERE id = ?::uuid", String.class, id);
    }

    /** 제목|본문|분류|수정 시각이 있는지. */
    private String row(String id) {
        return jdbcTemplate.queryForObject(
                "SELECT title || '|' || body || '|' || category || '|' || (edited_at IS NOT NULL)"
                        + " FROM board_posts WHERE id = ?::uuid",
                String.class,
                id);
    }

    /** 행이 바뀌었는지 가린다. 행 버전, 칸 값, 지운 시각을 한 줄로 묶는다. */
    private String snapshot(String id) {
        return jdbcTemplate.queryForObject(
                "SELECT concat_ws('|', xmin::text, category, title, body, request_hash, edited_at, deleted_at)"
                        + " FROM board_posts WHERE id = ?::uuid",
                String.class,
                id);
    }
}
