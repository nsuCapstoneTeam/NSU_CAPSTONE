package com.nsu.capstone.verification.externalaccount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.artist.performancevideo.PerformanceVideoLinkRunbookSql;
import com.nsu.capstone.artist.performancevideo.PerformanceVideoLinkRunbookSql.Step;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.verification.externalaccount.repository.ExternalAccountRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;

/**
 * runbook(docs/runbook/external_account_takedown.md)의 삭제 SQL을 실제 PostgreSQL에서 돌려 본다(ADR external_links/00 2번·7번·8번).
 * 신고를 받으면 24시간 안에 지워야 하므로, 사고가 난 날 처음 돌려 보다 틀린 것을 알게 되지 않도록 문서의 SQL을 그대로 검증한다.
 *
 * <p>Gradle은 runbook(.md)을 테스트 입력으로 알지 못한다. runbook만 고쳤을 때는 테스트가 건너뛰어지므로
 * {@code ./gradlew cleanTest test --tests '*ExternalAccountTakedownRunbookTest'}로 강제로 돌린다.
 */
class ExternalAccountTakedownRunbookTest extends ExternalAccountIntegrationTestBase {

    private static final Path RUNBOOK = Paths.get("../docs/runbook/external_account_takedown.md");
    private static final String CHANNEL_LOOKUP = "### 채널·아티스트 링크";
    private static final String VIDEO_LOOKUP = "### 영상 링크";
    private static final String DELETE_SQL = "## 삭제 SQL";
    private static final String VERIFY_SQL = "## 삭제 뒤 확인";

    @Autowired
    ExternalAccountRepository repository;

    @Test
    void runbook은_ADR이_정한_네_가지_항목을_모두_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);

        assertThat(runbook).contains("## 접수 창구", "## 처리 기한", "## 삭제 SQL", "## 아티스트 알림 문구");
        assertThat(runbook).as("처리 기한은 접수 뒤 24시간이다").contains("24시간");
    }

    /** 2026-11-18 사용자가 접수 메일 주소를 정했다(ADR 2번·14번). 접수 창구와 아티스트 알림 문구에 같은 주소가 있고 미정 표시는 없다. */
    @Test
    void 접수_창구와_아티스트_알림_문구에_메일_주소를_적고_미정_표시는_남기지_않는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        String intake = runbook.substring(runbook.indexOf("## 접수 창구"), runbook.indexOf("## 처리 기한"));
        String notice = runbook.substring(runbook.indexOf("## 아티스트 알림 문구"), runbook.indexOf("## 같은 링크를 다시 걸 때"));

        assertThat(intake).contains("404notfound.kdy@gmail.com");
        assertThat(notice).contains("404notfound.kdy@gmail.com");
        assertThat(runbook).doesNotContain("결정 필요", "{팀 메일 주소}");
    }

    /** 보안 리뷰 지적: 신고자가 준 링크에서 뽑은 값은 믿을 수 없는 입력이다. SQL 문자열에 붙이지 않고 \prompt로 받아 \bind로 넘긴다. */
    @Test
    void 신고자가_준_값을_SQL_따옴표_안에_직접_붙이라고_안내하지_않는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);

        assertThat(runbook).doesNotContain("'<플랫폼 계정 ID>'");
        assertThat(runbook).contains("\\prompt '채널·아티스트 ID: ' platform_id", "\\bind :provider :platform_id \\g");
    }

    /**
     * psql 슬래시 명령(\set, \prompt, \bind, \if)은 줄 끝의 {@code --}를 주석으로 보지 않는다. 그대로 복사하면 변수 이름이나 매개변수에 주석이
     * 붙어 조회가 0줄이 되고, 24시간 안에 처리해야 하는 신고에서 연결이 없다고 잘못 판단할 수 있다.
     */
    @Test
    void 슬래시_명령_줄에는_줄_끝_주석을_붙이지_않는다() throws IOException {
        List<String> offending = Files.readAllLines(RUNBOOK).stream()
                .filter(line -> line.stripLeading().startsWith("\\") && line.contains("--"))
                .toList();

        assertThat(offending).isEmpty();
    }

    /** \set 줄은 값을 해석해 따옴표가 닫히면 뒤가 새 명령(셸 실행 \!)이 된다. 값은 모두 \prompt로 받고 \set은 ON_ERROR_STOP과, \gset 앞에서 판단 변수를 false로 두는 데에만 쓴다. */
    @Test
    void set_줄은_ON_ERROR_STOP과_판단_변수_false_초기화뿐이고_값은_모두_prompt로_받는다() throws IOException {
        List<String> sets = Files.readAllLines(RUNBOOK).stream()
                .map(String::strip)
                .filter(line -> line.startsWith("\\set"))
                .toList();

        assertThat(sets)
                .as("\\set 줄")
                .isNotEmpty()
                .allMatch(line -> line.equals("\\set ON_ERROR_STOP on") || line.matches("^\\\\set [a-z_]+ false$"));
    }

    /** `:'이름'` 치환은 값이 SQL 문장에 붙어 오류 때 서버 로그에 남는다(ADR external_links/01 13번). 값은 \bind·\if 줄에서만 쓴다. */
    @Test
    void sql_블록은_bind_if_줄_밖에서_psql_변수_치환을_쓰지_않는다() throws IOException {
        Pattern substitution = Pattern.compile("(?<![:\\w'\\[])(:'[A-Za-z_]\\w*'|:[A-Za-z_]\\w*)");
        List<String> blocks = sqlBlocks();

        List<String> offending = blocks.stream()
                .flatMap(String::lines)
                .map(String::strip)
                .filter(line -> !line.startsWith("\\bind ") && !line.startsWith("\\if "))
                .filter(line -> substitution.matcher(line).find())
                .toList();

        assertThat(blocks).as("sql 블록 수").hasSizeGreaterThanOrEqualTo(11);
        assertThat(offending).isEmpty();
    }

    /** 형식이 틀린 값을 ::uuid 변환이나 DB 제약이 거절하게 두면 오류 문구에 값이 실려 서버 로그에 남는다. 첫 문장이 형식을 확인하고 참일 때만 실행한다. */
    @Test
    void prompt가_있는_sql_블록은_형식_확인_input_ok를_gset으로_받고_if_안에서만_실행한다() throws IOException {
        List<String> prompting = sqlBlocks().stream()
                .filter(block -> block.contains("\\prompt "))
                .toList();

        assertThat(prompting).as("\\prompt가 있는 블록 수").hasSizeGreaterThanOrEqualTo(9);
        for (String block : prompting) {
            assertThat(block).as(block).contains("AS input_ok", "\\gset", "\\if :input_ok", "\\endif");
            if (block.contains("BEGIN;")) {
                assertThat(block.indexOf("BEGIN;"))
                        .as("BEGIN은 형식 확인 뒤 \\if 안이다: " + block)
                        .isGreaterThan(block.indexOf("\\if :input_ok"));
            }
        }
    }

    /** 확인 문장이 취소되거나 실패하면 \gset이 변수를 바꾸지 않아 같은 접속의 앞 블록이 남긴 참이 이번 값에 쓰인다. 확인 문장 바로 앞에서 거짓으로 초기화한다. */
    @Test
    void prompt가_있는_sql_블록은_값을_받은_뒤_형식_확인_문장_바로_앞에서_input_ok를_거짓으로_초기화한다() throws IOException {
        List<String> prompting = sqlBlocks().stream()
                .filter(block -> block.contains("\\prompt "))
                .toList();

        assertThat(prompting).as("\\prompt가 있는 블록 수").hasSizeGreaterThanOrEqualTo(9);
        for (String block : prompting) {
            List<String> afterPrompts = block.lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty()
                            && !line.startsWith("\\prompt ")
                            && !line.startsWith("\\unset ")
                            && !line.equals("\\set ON_ERROR_STOP on"))
                    .toList();
            assertThat(afterPrompts.get(0)).as("값을 받은 다음 줄: " + block).isEqualTo("\\set input_ok false");
            assertThat(afterPrompts.get(1)).as("초기화 다음 줄은 형식 확인 문장: " + block).startsWith("SELECT");
            assertThat(block.lines().filter(line -> line.strip().equals("\\set input_ok false")))
                    .as("초기화는 블록마다 한 번: " + block)
                    .hasSize(1);
        }
    }

    /**
     * \prompt를 취소하거나 값을 읽지 못하면 변수는 바뀌지 않아, 같은 접속에서 앞 신고의 값(빈 사칭 대상 포함)으로 이번 블록이 실행된다.
     * 받을 변수를 \prompt 앞에서 하나씩 unset한다. unset은 한 줄에 변수 하나만 받고 나머지는 무시한다.
     */
    @Test
    void prompt가_있는_sql_블록은_받을_변수마다_그_prompt_앞에서_unset_한_줄씩_둔다() throws IOException {
        Pattern prompt = Pattern.compile("^\\\\prompt\\s+'[^']*'\\s+(\\w+)$");
        List<String> prompting = sqlBlocks().stream()
                .filter(block -> block.contains("\\prompt "))
                .toList();

        assertThat(prompting).as("\\prompt가 있는 블록 수").hasSizeGreaterThanOrEqualTo(9);
        int prompts = 0;
        for (String block : prompting) {
            List<String> lines = block.lines().map(String::strip).toList();
            for (int index = 0; index < lines.size(); index++) {
                if (!lines.get(index).startsWith("\\prompt ")) {
                    continue;
                }
                Matcher matcher = prompt.matcher(lines.get(index));
                assertThat(matcher.matches())
                        .as("\\prompt 줄 모양: " + lines.get(index))
                        .isTrue();
                prompts++;
                assertThat(lines.subList(0, index))
                        .as("\\prompt 앞의 \\unset: " + lines.get(index))
                        .contains("\\unset " + matcher.group(1));
            }
            assertThat(lines.stream().filter(line -> line.startsWith("\\unset")))
                    .as("\\unset은 한 줄에 변수 하나: " + block)
                    .allMatch(line -> line.matches("^\\\\unset \\w+$"));
        }
        assertThat(prompts).as("\\prompt 줄 수").isGreaterThanOrEqualTo(19);
    }

    /** \prompt는 첫 줄만 값으로 읽고 남은 줄은 psql 명령으로 실행된다. 형식 확인은 첫 줄만 보므로 붙이기 전에 한 줄인지 본다. */
    @Test
    void 접속과_값_넣기는_붙이기_전에_한_줄인지_확인하는_명령을_적는다() throws IOException {
        String section = sectionBody(Files.readString(RUNBOOK), "## 접속과 값 넣기");

        assertThat(section)
                .contains("pbpaste | LC_ALL=C tr -d '\\040-\\176\\200-\\377' | wc -c")
                .doesNotContain("[:print:]");
    }

    /** 문서의 한 줄 확인 명령을 pbpaste만 입력으로 바꿔 실제 셸에서 돌린다. 한글 이메일은 0, 개행·탭·제어 문자는 0이 아니다. */
    @Test
    void 한_줄_확인_명령은_ASCII와_한글_이메일은_0바이트_개행_탭_제어_문자는_1바이트_이상으로_센다() throws Exception {
        String section = sectionBody(Files.readString(RUNBOOK), "## 접속과 값 넣기");
        Matcher command = Pattern.compile("`pbpaste \\| ([^`]+)`").matcher(section);
        assertThat(command.find()).as("문서의 한 줄 확인 명령").isTrue();
        String pipeline = command.group(1);

        assertThat(countLeftover(pipeline, "artist@example.com"))
                .as("ASCII 이메일")
                .isZero();
        assertThat(countLeftover(pipeline, "한글@example.com"))
                .as("한글 이메일(UTF-8)")
                .isZero();
        assertThat(countLeftover(pipeline, "a b@example.com")).as("공백도 보이는 글자다").isZero();
        assertThat(countLeftover(pipeline, "artist@example.com\n")).as("끝 개행").isEqualTo(1);
        assertThat(countLeftover(pipeline, "artist@example.com\nrest"))
                .as("둘째 줄")
                .isEqualTo(1);
        assertThat(countLeftover(pipeline, "artist\t@example.com")).as("탭").isEqualTo(1);
        assertThat(countLeftover(pipeline, "artist@example.com" + (char) 7))
                .as("제어 문자")
                .isEqualTo(1);
    }

    private static long countLeftover(String pipeline, String input) throws Exception {
        Process process = new ProcessBuilder("sh", "-c", pipeline)
                .redirectErrorStream(true)
                .start();
        try (java.io.OutputStream stdin = process.getOutputStream()) {
            stdin.write(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as("명령 종료 코드: " + output).isZero();
        return Long.parseLong(output.strip());
    }

    /**
     * 같은 접속에서 \prompt가 취소되면 변수는 앞의 unset으로 비어 있고 \bind가 ':이름' 글자를 넘긴다. 값이 빈 문자열일 수도 있다.
     * 어느 블록이든 형식 확인 문장은 받는 값 하나가 이렇게 틀리면 거짓이어야 하고, 오류로 끝나도 안 된다(오류 문구에 값이 실린다).
     */
    @Test
    void prompt가_있는_모든_블록의_형식_확인은_값_하나가_비거나_이름_글자거나_ALL이_소문자여도_거짓이다() throws IOException {
        String uuid = "11111111-1111-4111-8111-111111111111";
        Map<String, String> valid = Map.ofEntries(
                Map.entry("provider", "YOUTUBE"),
                Map.entry("platform", "YOUTUBE"),
                Map.entry("video_id", "dQw4w9WgXcQ"),
                Map.entry("platform_id", "UCrunbookvideo0000000000"),
                Map.entry("account_id", uuid),
                Map.entry("artist_id", uuid),
                Map.entry("reason", "TAKEDOWN_RIGHTS"),
                Map.entry("target_artist_id", uuid),
                Map.entry("takedown_id", uuid),
                Map.entry("artist_email", "artist@example.com"));
        int checkedBlocks = 0;
        for (String raw : sqlBlocks()) {
            if (!raw.contains("\\prompt ")) {
                continue;
            }
            String block = raw.stripIndent();
            List<String> names = block.lines()
                    .map(String::strip)
                    .filter(line -> line.startsWith("\\prompt "))
                    .map(line -> line.substring(line.lastIndexOf(' ') + 1))
                    .toList();
            List<Step> checks = PerformanceVideoLinkRunbookSql.steps(block).stream()
                    .filter(Step::checksInput)
                    .toList();
            assertThat(checks).as("형식 확인 문장은 블록마다 하나: " + block).hasSize(1);
            Step check = checks.get(0);
            assertThat(new java.util.HashSet<>(check.bindNames()))
                    .as("형식 확인이 받는 값을 모두 본다: " + block)
                    .isEqualTo(new java.util.HashSet<>(names));
            Map<String, String> values = new java.util.HashMap<>();
            for (String name : names) {
                assertThat(valid).as("유효한 예시값이 있는 변수: " + name).containsKey(name);
                values.put(name, valid.get(name));
            }

            assertThat(formatCheckPasses(check, values))
                    .as("유효한 값 묶음은 참: " + block)
                    .isTrue();
            for (String name : names) {
                assertThat(formatCheckPasses(check, withValue(values, name, "")))
                        .as(name + "이 빈 값: " + block)
                        .isFalse();
                assertThat(formatCheckPasses(check, withValue(values, name, ":" + name)))
                        .as(name + "이 ':이름' 글자: " + block)
                        .isFalse();
            }
            if (check.sql().contains("'ALL'")) {
                assertThat(formatCheckPasses(check, withValue(values, "target_artist_id", "ALL")))
                        .as("대문자 ALL은 영상 전체 신호다: " + block)
                        .isTrue();
                assertThat(formatCheckPasses(check, withValue(values, "target_artist_id", "all")))
                        .as("소문자 all은 거절한다: " + block)
                        .isFalse();
            }
            checkedBlocks++;
        }
        assertThat(checkedBlocks).as("검사한 prompt 블록 수(신고 처리 SQL과 기록 찾기 포함)").isGreaterThanOrEqualTo(9);
    }

    /** 형식 확인이 참이면 뒤 단계(표지 문장)가 돌아 한 줄이 나오고, 거짓이면 psql의 \if처럼 거기서 멈춘다. */
    private boolean formatCheckPasses(Step check, Map<String, String> values) {
        return !runSteps(List.of(check, new Step("SELECT 1 AS reached", List.of(), false)), values)
                .isEmpty();
    }

    private static Map<String, String> withValue(Map<String, String> values, String name, String value) {
        Map<String, String> changed = new java.util.HashMap<>(values);
        changed.put(name, value);
        return changed;
    }

    /** 조회는 읽기 전용 기본 접속, 쓰기 절은 --write 접속이다. 쓰기 절을 기본 접속에서 이으면 25006으로 실패한다. */
    @Test
    void 접속_표는_쓰기_절_넷을_write_접속으로_조회_절_넷을_기본_접속으로_적고_각_절_본문도_같다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        List<String> rows = sectionBody(runbook, "## 접속과 값 넣기")
                .lines()
                .filter(line -> line.startsWith("| ") && line.contains("psql.sh") && !line.startsWith("| 절 "))
                .toList();
        assertThat(rows).as("접속 표의 줄").hasSize(2);
        String writeRow =
                rows.stream().filter(row -> row.contains("--write")).findFirst().orElseThrow();
        String readRow = rows.stream()
                .filter(row -> !row.contains("--write"))
                .findFirst()
                .orElseThrow();

        List<String> writeSections = cells(writeRow);
        List<String> readSections = cells(readRow);

        assertThat(writeSections).containsExactly("삭제 SQL", "공연 영상 링크 신고 처리 SQL", "공연 영상 링크 기록 만료 정리(앱 롤백 중)");
        assertThat(readSections)
                .containsExactly(
                        "대상 찾기",
                        "삭제 뒤 확인",
                        "공연 영상 링크 찾기",
                        "공연 영상 링크 신고 처리 ID 만들기",
                        "공연 영상 링크 신고 처리 기록 찾기",
                        "공연 영상 링크 문의 처리");
        assertThat(readRow).contains("psql.sh`").doesNotContain("--write");
        for (String name : writeSections) {
            assertThat(sectionBody(runbook, headingOf(name)))
                    .as("쓰기 절: " + name)
                    .contains("psql.sh --write");
        }
        for (String name : readSections) {
            assertThat(sectionBody(runbook, headingOf(name)))
                    .as("조회 절: " + name)
                    .contains("읽기 전용")
                    .doesNotContain("psql.sh --write");
        }
    }

    private static List<String> cells(String tableRow) {
        return java.util.Arrays.stream(tableRow.split("\\|")[1].split(","))
                .map(String::strip)
                .toList();
    }

    private static String headingOf(String sectionName) {
        return List.of("삭제 SQL", "대상 찾기", "삭제 뒤 확인").contains(sectionName) ? "## " + sectionName : "### " + sectionName;
    }

    /** 제목 줄 다음부터 같거나 높은 단계의 다음 제목 앞까지다. */
    private static String sectionBody(String runbook, String heading) {
        int start = runbook.indexOf("\n" + heading + "\n");
        assertThat(start).as("runbook의 '" + heading + "'").isNotNegative();
        int level = heading.indexOf(' ');
        Matcher next = Pattern.compile("(?m)^#{1," + level + "} ").matcher(runbook);
        int end = next.find(start + heading.length() + 2) ? next.start() : runbook.length();
        return runbook.substring(start, end);
    }

    private static List<String> sqlBlocks() throws IOException {
        Matcher blocks = Pattern.compile("(?s)```sql\\n(.*?)```").matcher(Files.readString(RUNBOOK));
        List<String> found = new java.util.ArrayList<>();
        while (blocks.find()) {
            found.add(blocks.group(1));
        }
        return found;
    }

    @Test
    void ID_종류별_길이를_적고_영상_링크와_다시_찾기_경로를_안내한다() throws IOException {
        String runbook = Files.readString(RUNBOOK);

        assertThat(runbook).contains("YouTube 채널 24자", "Spotify 아티스트 22자", "YouTube 영상 11자");
        assertThat(runbook).contains("watch?v=<영상 ID>");
        assertThat(runbook)
                .as("INSERT 0 0이면 대상 찾기부터 다시 하지 않고 같은 연결 ID로 삭제 뒤 확인을 한다")
                .contains("같은 연결 ID로 \"삭제 뒤 확인\"을 해서 가린다. \"대상 찾기\"부터 다시 하지 않는다")
                .doesNotContain("\"대상 찾기\"부터 다시 한다");
        assertThat(runbook).as("영상 하나만 지우는 절차는 두지 않는다").contains("영상 하나만 지우는 절차는 두지 않는다");
    }

    /** PR #232 Claude 대체 리뷰: 처음 runbook은 채널·아티스트 ID로만 찾아 영상 링크(watch?v=) 신고를 처리하지 못했다. */
    @Test
    void 영상_ID로_그_영상을_고른_연결을_찾아_삭제_SQL로_지우면_연결과_영상이_사라지고_운영자_감사_기록이_남는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-video@example.com");
        User other = newUser(UserRole.ARTIST, "runbook-video-other@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookvideo0000000000");
        UUID otherAccountId = insertAccount(other.getId(), "YOUTUBE", "UCrunbookvideoother00000");
        insertWork(accountId, artist.getId(), "abcDEF12345", 0);
        insertWork(accountId, artist.getId(), "zzzzzzzzzzz", 1);
        insertWork(otherAccountId, other.getId(), "yyyyyyyyyyy", 0);

        List<Map<String, String>> rows = runBlock(VIDEO_LOOKUP, Map.of("video_id", "abcDEF12345"));
        assertThat(rows).hasSize(1);
        Map<String, String> found = rows.get(0);

        assertThat(found)
                .containsEntry("id", accountId.toString())
                .containsEntry("artist_id", artist.getId().toString())
                .containsEntry("provider", "YOUTUBE");
        runRunbookSql(
                UUID.fromString(found.get("id")),
                UUID.fromString(found.get("artist_id")),
                found.get("provider"),
                "TAKEDOWN_RIGHTS",
                "5s");

        assertThat(count("external_accounts", artist.getId())).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM external_account_works WHERE external_account_id = ?",
                        Integer.class,
                        accountId))
                .isZero();
        assertThat(providersOf(other.getId())).containsExactly("YOUTUBE");
        assertThat(jdbcTemplate.queryForMap(
                        "SELECT actor, reason FROM external_account_audit_events WHERE artist_id = ?", artist.getId()))
                .containsEntry("actor", "OPERATOR")
                .containsEntry("reason", "TAKEDOWN_RIGHTS");
    }

    @Test
    void 삭제_SQL은_연결과_고른_영상을_지우고_운영자_감사_기록을_남긴다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-delete@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookchannel0000000000");
        insertWork(accountId, artist.getId(), "video000001", 0);
        insertWork(accountId, artist.getId(), "video000002", 1);

        runRunbookSql(accountId, artist.getId(), "YOUTUBE", "TAKEDOWN_RIGHTS", "5s");

        assertThat(count("external_accounts", artist.getId())).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM external_account_works WHERE external_account_id = ?",
                        Integer.class,
                        accountId))
                .isZero();
        Map<String, Object> audit = jdbcTemplate.queryForMap(
                "SELECT * FROM external_account_audit_events WHERE artist_id = ?", artist.getId());
        assertThat(audit)
                .containsEntry("external_account_id", accountId)
                .containsEntry("provider", "YOUTUBE")
                .containsEntry("event_type", "DISCONNECTED")
                .containsEntry("actor", "OPERATOR")
                .containsEntry("reason", "TAKEDOWN_RIGHTS");
        assertThat(audit.get("occurred_at")).isNotNull();
    }

    @Test
    void 삭제_SQL은_지정한_아티스트의_지정한_플랫폼만_지운다() throws IOException {
        User target = newUser(UserRole.ARTIST, "runbook-target@example.com");
        User other = newUser(UserRole.ARTIST, "runbook-other@example.com");
        insertAccount(target.getId(), "YOUTUBE", "UCrunbooktarget00000000000");
        UUID targetSpotify = insertAccount(target.getId(), "SPOTIFY", "1vCWHaC5f2uS3yhpwWbIA6");
        insertAccount(other.getId(), "SPOTIFY", "1vCWHaC5f2uS3yhpwWbIA6");

        runRunbookSql(targetSpotify, target.getId(), "SPOTIFY", "TAKEDOWN_IMPERSONATION", "5s");

        assertThat(providersOf(target.getId())).containsExactly("YOUTUBE");
        assertThat(providersOf(other.getId())).containsExactly("SPOTIFY");
    }

    /**
     * PR #232 Codex 리뷰: 대상 찾기에서 얻은 연결 ID로 지운다. 아티스트와 플랫폼만으로 지우면, 조회한 뒤 아티스트가 연결을
     * 바꿨을 때 신고와 무관한 새 연결을 지운다.
     */
    @Test
    void 대상을_찾은_뒤_아티스트가_연결을_바꾸면_삭제_SQL은_새_연결을_지우지_않고_감사_기록도_남기지_않는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-replaced@example.com");
        UUID reported = insertAccount(artist.getId(), "SPOTIFY", "1vCWHaC5f2uS3yhpwWbIA6");
        // 운영자가 대상을 찾은 뒤, 아티스트가 신고된 연결을 해제하고 다른 아티스트 페이지로 다시 연결했다
        jdbcTemplate.update("DELETE FROM external_accounts WHERE id = ?", reported);
        UUID replacement = insertAccount(artist.getId(), "SPOTIFY", "2vCWHaC5f2uS3yhpwWbIA7");

        runRunbookSql(reported, artist.getId(), "SPOTIFY", "TAKEDOWN_IMPERSONATION", "5s");

        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM external_accounts WHERE artist_id = ?", UUID.class, artist.getId()))
                .containsExactly(replacement);
        assertThat(count("external_account_audit_events", artist.getId())).isZero();
    }

    /** PR #232 사람 리뷰(5956360956) 2번의 회귀 시험: YouTube는 새 연결 Y의 고른 영상까지 보존되고 Y에 삭제 감사 기록이 생기지 않는다. */
    @Test
    void 대상을_찾은_뒤_아티스트가_YouTube_연결을_바꿔_영상을_골랐어도_삭제_SQL은_새_연결과_영상을_지우지_않는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-replaced-youtube@example.com");
        UUID reported = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookreported0000000");
        insertWork(reported, artist.getId(), "reportedv01", 0);
        // 운영자가 영상 링크로 X를 찾는다
        UUID found = UUID.fromString(
                runBlock(VIDEO_LOOKUP, Map.of("video_id", "reportedv01")).get(0).get("id"));
        assertThat(found).isEqualTo(reported);
        // 삭제 잠금을 얻기 전에 아티스트가 X를 해제하고 다른 채널 Y를 연결해 영상 2개를 골랐다
        jdbcTemplate.update("DELETE FROM external_accounts WHERE id = ?", reported);
        UUID replacement = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookreplacement000");
        insertWork(replacement, artist.getId(), "replacev01", 0);
        insertWork(replacement, artist.getId(), "replacev02", 1);

        runRunbookSql(found, artist.getId(), "YOUTUBE", "TAKEDOWN_RIGHTS", "5s");

        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM external_accounts WHERE artist_id = ?", UUID.class, artist.getId()))
                .containsExactly(replacement);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT provider_work_id FROM external_account_works WHERE external_account_id = ?"
                                + " ORDER BY position",
                        String.class,
                        replacement))
                .containsExactly("replacev01", "replacev02");
        assertThat(count("external_account_audit_events", artist.getId())).isZero();
    }

    @Test
    void 지울_연결이_없으면_감사_기록도_남기지_않는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-none@example.com");

        runRunbookSql(UUID.randomUUID(), artist.getId(), "YOUTUBE", "TAKEDOWN_RIGHTS", "5s");

        assertThat(count("external_account_audit_events", artist.getId())).isZero();
    }

    @Test
    void 사유가_규칙에_맞지_않으면_형식_확인에서_멈춰_연결도_감사_기록도_바뀌지_않는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-bad-reason@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookbadreason000000000");

        runRunbookSql(accountId, artist.getId(), "YOUTUBE", "NO_SUCH_REASON", "5s");

        assertThat(count("external_accounts", artist.getId())).isEqualTo(1);
        assertThat(count("external_account_audit_events", artist.getId())).isZero();
    }

    /** runbook은 "DB 제약도 거절한다"고 적는다. 형식 확인 문장만 빼고 돌려도 틀린 사유로는 아무것도 바뀌지 않는다. */
    @Test
    void 형식_확인을_건너뛰어도_DB_제약이_틀린_사유를_거절해_연결도_감사_기록도_바뀌지_않는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-no-gate@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbooknogate0000000000");
        List<Step> withoutInputCheck =
                PerformanceVideoLinkRunbookSql.steps(PerformanceVideoLinkRunbookSql.rawBlock(DELETE_SQL)).stream()
                        .filter(step -> !step.checksInput())
                        .filter(step -> step.directive() == null
                                || !step.directive().name().equals("input_ok"))
                        .toList();

        assertThatThrownBy(() -> runSteps(
                        withoutInputCheck,
                        Map.of(
                                "input_ok",
                                "true",
                                "account_id",
                                accountId.toString(),
                                "artist_id",
                                artist.getId().toString(),
                                "provider",
                                "YOUTUBE",
                                "reason",
                                "NO_SUCH_REASON")))
                .hasMessageContaining("ck_external_account_audit_events_actor_reason");

        assertThat(count("external_accounts", artist.getId())).isEqualTo(1);
        assertThat(count("external_account_audit_events", artist.getId())).isZero();
    }

    @Test
    void 연결_ID_아티스트_ID_플랫폼_코드의_형식이_틀리면_삭제_SQL은_아무것도_실행하지_않는다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-bad-format@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookbadformat0000000");
        String account = accountId.toString();
        String owner = artist.getId().toString();

        runDelete(deleteValues("x' OR '1'='1", owner, "YOUTUBE", "TAKEDOWN_RIGHTS"), "5s");
        runDelete(deleteValues(account, "not-a-uuid", "YOUTUBE", "TAKEDOWN_RIGHTS"), "5s");
        runDelete(deleteValues(account, owner, "youtube", "TAKEDOWN_RIGHTS"), "5s");
        runDelete(deleteValues(account, owner, "YOUTUBE", "TAKEDOWN_RIGHTS'; --"), "5s");

        assertThat(count("external_accounts", artist.getId())).isEqualTo(1);
        assertThat(count("external_account_audit_events", artist.getId())).isZero();
    }

    private static Map<String, String> deleteValues(String accountId, String artistId, String provider, String reason) {
        return Map.of("account_id", accountId, "artist_id", artistId, "provider", provider, "reason", reason);
    }

    /** "대상 찾기" 두 조회 중 첫째: 플랫폼과 ID로 연결을 찾고, 형식이 틀린 값은 조회하지 않는다. */
    @Test
    void 대상_찾기의_채널_아티스트_조회는_플랫폼과_ID로_연결을_찾고_형식이_틀린_값은_0줄이다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-find-channel@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookfindchannel0000");

        List<Map<String, String>> found =
                runBlock(CHANNEL_LOOKUP, Map.of("provider", "YOUTUBE", "platform_id", "UCrunbookfindchannel0000"));

        assertThat(found)
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("id", accountId.toString())
                        .containsEntry("artist_id", artist.getId().toString())
                        .containsEntry("provider", "YOUTUBE"));
        assertThat(runBlock(CHANNEL_LOOKUP, Map.of("provider", "YOUTUBE", "platform_id", "UCrunbookfind'; --000000")))
                .as("작은따옴표가 든 채널 ID")
                .isEmpty();
        assertThat(runBlock(CHANNEL_LOOKUP, Map.of("provider", "SPOTIFY", "platform_id", "UCrunbookfindchannel0000")))
                .as("플랫폼의 길이(22자)와 맞지 않는 ID")
                .isEmpty();
        assertThat(runBlock(VIDEO_LOOKUP, Map.of("video_id", "abc'defghij")))
                .as("작은따옴표가 든 영상 ID")
                .isEmpty();
    }

    @Test
    void 삭제_뒤_확인은_방금_남긴_운영자_감사_기록을_보여_주고_형식이_틀린_값은_0줄이다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-verify@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookverify00000000");
        runRunbookSql(accountId, artist.getId(), "YOUTUBE", "TAKEDOWN_RIGHTS", "5s");

        List<Map<String, String>> rows = runBlock(
                VERIFY_SQL,
                Map.of(
                        "account_id",
                        accountId.toString(),
                        "artist_id",
                        artist.getId().toString()));

        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row)
                    .containsEntry("provider", "YOUTUBE")
                    .containsEntry("event_type", "DISCONNECTED")
                    .containsEntry("actor", "OPERATOR")
                    .containsEntry("reason", "TAKEDOWN_RIGHTS");
            assertThat(row.get("occurred_at")).isNotNull();
        });
        assertThat(runBlock(VERIFY_SQL, Map.of("account_id", accountId.toString(), "artist_id", "not-a-uuid'")))
                .isEmpty();
        assertThat(runBlock(
                        VERIFY_SQL,
                        Map.of(
                                "account_id",
                                "not-a-uuid'",
                                "artist_id",
                                artist.getId().toString())))
                .isEmpty();
    }

    /** h. 같은 아티스트가 같은 사유로 연결 둘을 지워도, 확인은 접수 기록의 연결 ID 한 건의 감사 기록만 보여 준다. */
    @Test
    void 삭제_뒤_확인은_같은_아티스트의_다른_연결_감사_기록을_섞지_않고_그_연결_ID_것만_보여_준다() throws IOException {
        User artist = newUser(UserRole.ARTIST, "runbook-verify-two@example.com");
        UUID youtube = insertAccount(artist.getId(), "YOUTUBE", "UCrunbookverifytwo000000");
        UUID spotify = insertAccount(artist.getId(), "SPOTIFY", "1234567890123456789012");
        runRunbookSql(youtube, artist.getId(), "YOUTUBE", "TAKEDOWN_RIGHTS", "5s");
        runRunbookSql(spotify, artist.getId(), "SPOTIFY", "TAKEDOWN_RIGHTS", "5s");

        assertThat(runBlock(
                        VERIFY_SQL,
                        Map.of(
                                "account_id",
                                youtube.toString(),
                                "artist_id",
                                artist.getId().toString())))
                .as("YouTube 연결 ID의 기록")
                .extracting(row -> row.get("provider") + "/" + row.get("event_type"))
                .containsExactly("YOUTUBE/DISCONNECTED");
        assertThat(runBlock(
                        VERIFY_SQL,
                        Map.of(
                                "account_id",
                                spotify.toString(),
                                "artist_id",
                                artist.getId().toString())))
                .as("Spotify 연결 ID의 기록")
                .extracting(row -> row.get("provider") + "/" + row.get("event_type"))
                .containsExactly("SPOTIFY/DISCONNECTED");
    }

    @Test
    void 삭제_SQL은_앱과_같은_아티스트_잠금을_먼저_잡는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "runbook-lock@example.com");
        UUID accountId = insertAccount(artist.getId(), "YOUTUBE", "UCrunbooklock00000000000000");
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // 앱의 쓰기(연결·고르기·해제)가 하듯 아티스트 잠금을 잡고 놓지 않는 다른 트랜잭션
            Future<?> app = executor.submit(() -> inTransaction(() -> {
                repository.lockArtist(artist.getId());
                locked.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> runRunbookSql(accountId, artist.getId(), "YOUTUBE", "TAKEDOWN_RIGHTS", "1s"))
                    .hasMessageContaining("lock timeout");

            assertThat(count("external_accounts", artist.getId())).isEqualTo(1);
            release.countDown();
            app.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * 문서의 "삭제 SQL" 블록을 psql처럼 한 연결에서 돌린다. \prompt로 받는 네 값은 \bind 매개변수로 넘어간다.
     *
     * @param accountId "대상 찾기"에서 얻은 연결 ID
     */
    private void runRunbookSql(UUID accountId, UUID artistId, String provider, String reason, String lockTimeout)
            throws IOException {
        runDelete(
                Map.of(
                        "account_id",
                        accountId.toString(),
                        "artist_id",
                        artistId.toString(),
                        "provider",
                        provider,
                        "reason",
                        reason),
                lockTimeout);
    }

    private void runDelete(Map<String, String> variables, String lockTimeout) throws IOException {
        runSteps(
                PerformanceVideoLinkRunbookSql.withLockTimeout(
                        PerformanceVideoLinkRunbookSql.steps(PerformanceVideoLinkRunbookSql.rawBlock(DELETE_SQL)),
                        lockTimeout),
                variables);
    }

    private List<Map<String, String>> runBlock(String heading, Map<String, String> variables) throws IOException {
        return runSteps(
                PerformanceVideoLinkRunbookSql.steps(PerformanceVideoLinkRunbookSql.rawBlock(heading)), variables);
    }

    /** 실패하면 psql에서 운영자가 하듯 ROLLBACK하고 예외를 올린다. */
    private List<Map<String, String>> runSteps(List<Step> steps, Map<String, String> variables) {
        return jdbcTemplate.execute((ConnectionCallback<List<Map<String, String>>>)
                connection -> PerformanceVideoLinkRunbookSql.run(connection, steps, variables));
    }

    @Test
    void 영상_링크_절은_사칭_대상을_특정하면_그_아티스트_줄만_지운다는_기준을_적는다() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        int start = runbook.indexOf("### 영상 링크");
        String videoLinks = runbook.substring(start, runbook.indexOf("\n## ", start));

        assertThat(videoLinks).contains("사칭 신고에서 대상 아티스트를 특정했으면: `artist_id`가 그 아티스트인 줄만 지운다");
        assertThat(runbook).contains("사칭 대상을 특정했으면 그 아티스트의 줄만");
    }

    private UUID insertAccount(UUID artistId, String provider, String providerAccountId) {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        jdbcTemplate.update("""
                INSERT INTO external_accounts (id, artist_id, provider, provider_account_id, connected_at, refreshed_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, artistId, provider, providerAccountId, now, now);
        return id;
    }

    private void insertWork(UUID accountId, UUID artistId, String workId, int position) {
        jdbcTemplate.update("""
                INSERT INTO external_account_works (external_account_id, artist_id, provider_work_id, position, refreshed_at)
                VALUES (?, ?, ?, ?, ?)
                """, accountId, artistId, workId, position, OffsetDateTime.now());
    }

    private int count(String table, UUID artistId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE artist_id = ?", Integer.class, artistId);
    }

    private List<String> providersOf(UUID artistId) {
        return jdbcTemplate.queryForList(
                "SELECT provider FROM external_accounts WHERE artist_id = ? ORDER BY provider", String.class, artistId);
    }
}
