package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** ADR logging/00 Decision 9, ci_lint/01 5절: 로그 안전 테스트와 백엔드 전체 테스트가 PR마다 CI에서 돈다. 워크플로에서 job이 조용히 빠지면 실패한다. */
@DisplayName("CI 워크플로")
class CiWorkflowTest {

    private static final String JOB = "backend-log-safety";
    private static final String COMMAND = "./gradlew test --tests 'com.nsu.capstone.global.logging.*'";

    private static final String LINT_TEST_COMMAND = "./gradlew test --tests 'com.nsu.capstone.global.codestyle.*'"
            + " --tests 'com.nsu.capstone.global.config.DatabaseTimeoutOrderTest'"
            + " --tests 'com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest'";

    /** 별도 JVM 테스트가 끝나지 않는 자식을 만나도 job이 기본 제한(6시간) 근처까지 붙잡히지 않는 상한(분) */
    private static final int MAX_TIMEOUT_MINUTES = 30;

    private static final String FULL_TEST_JOB = "backend-test";
    private static final String FULL_TEST_COMMAND = "./gradlew test";
    private static final int FULL_TEST_MAX_TIMEOUT_MINUTES = 45;
    private static final String ADD_KEY_GUIDE = "새 키를 쓰려면 CiWorkflowTest와 ADR ci_lint/01 5절을 함께 고친다";
    private static final List<String> STEPS_BEFORE_FULL_TEST =
            List.of("actions/checkout", "actions/setup-java", "gradle/actions/setup-gradle");
    private static final Pattern SECRETS_CONTEXT = Pattern.compile("\\bsecrets\\b", Pattern.CASE_INSENSITIVE);
    private static final String CONCURRENCY_GROUP = "ci-${{ github.event.pull_request.number || github.sha }}";

    private static String ciWorkflow() throws IOException {
        Path backendRoot = LombokStyleFiles.backendRoot(Path.of("").toAbsolutePath());
        return Files.readString(backendRoot.resolveSibling(".github/workflows/ci.yml"));
    }

    private static Map<?, ?> workflow(String workflowYaml) {
        Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(workflowYaml);
        return root instanceof Map<?, ?> workflow ? workflow : Map.of();
    }

    /** YAML로 읽어 jobs.<name>을 직접 찾는다. 없으면 빈 맵이다. */
    private static Map<?, ?> job(String workflowYaml, String name) {
        if (workflow(workflowYaml).get("jobs") instanceof Map<?, ?> jobs && jobs.get(name) instanceof Map<?, ?> job) {
            return job;
        }
        return Map.of();
    }

    /** jobs.backend-log-safety의 steps 중 하나의 run이 global.logging 테스트를 돌리는 명령 하나뿐이다. */
    static boolean jobRunsCommand(String workflowYaml) {
        return jobRunsCommand(workflowYaml, JOB, COMMAND);
    }

    private static boolean jobRunsCommand(String workflowYaml, String name, String command) {
        return !stepsRunning(job(workflowYaml, name), command).isEmpty();
    }

    /** run이 command 하나뿐인 step들 */
    private static List<Map<?, ?>> stepsRunning(Map<?, ?> job, String command) {
        if (!(job.get("steps") instanceof List<?> steps)) {
            return List.of();
        }
        return steps.stream()
                .<Map<?, ?>>mapMulti((step, sink) -> {
                    if (step instanceof Map<?, ?> map
                            && map.get("run") instanceof String script
                            && script.strip().equals(command)) {
                        sink.accept(map);
                    }
                })
                .toList();
    }

    /** jobs.backend-log-safety의 timeout-minutes가 1 이상 상한 이하의 숫자다. */
    static boolean jobHasBoundedTimeout(String workflowYaml) {
        return jobHasBoundedTimeout(workflowYaml, JOB, MAX_TIMEOUT_MINUTES);
    }

    private static boolean jobHasBoundedTimeout(String workflowYaml, String name, int maxMinutes) {
        return job(workflowYaml, name).get("timeout-minutes") instanceof Integer minutes
                && minutes >= 1
                && minutes <= maxMinutes;
    }

    /** jobs.backend-test의 한 step이 backend 폴더에서 전체 테스트 명령만 돌린다. */
    static boolean fullTestJobRunsAllTests(String workflowYaml) {
        return stepsRunning(job(workflowYaml, FULL_TEST_JOB), FULL_TEST_COMMAND).stream()
                .anyMatch(step -> "backend".equals(step.get("working-directory")));
    }

    /** ADR ci_lint/01 5절 1 */
    @Test
    void 전체_테스트_job이_backend에서_gradlew_test를_돌린다() throws IOException {
        assertThat(fullTestJobRunsAllTests(ciWorkflow()))
                .as("jobs.%s의 한 step이 backend에서 '%s'", FULL_TEST_JOB, FULL_TEST_COMMAND)
                .isTrue();
    }

    @Test
    void 전체_테스트_명령을_좁히거나_다른_폴더에서_돌리면_통과하지_못한다() {
        String template = """
                jobs:
                  backend-test:
                    steps:
                      - working-directory: %s
                        run: %s
                """;

        assertThat(fullTestJobRunsAllTests(template.formatted("backend", "./gradlew test")))
                .isTrue();
        assertThat(fullTestJobRunsAllTests(template.formatted("frontend", "./gradlew test")))
                .as("다른 폴더")
                .isFalse();
        assertThat(fullTestJobRunsAllTests(template.formatted("backend", "./gradlew test -x test")))
                .as("제외 옵션")
                .isFalse();
        assertThat(fullTestJobRunsAllTests(template.formatted("backend", "./gradlew test || true")))
                .as("실패 삼키기")
                .isFalse();
    }

    /** job과 테스트 step의 키, 테스트 앞의 step이 허용한 것뿐이고 최상위에 defaults·env가 없다. 버전 태그는 보지 않는다. */
    static boolean fullTestJobHasOnlyAllowedShape(String workflowYaml) {
        Map<?, ?> job = job(workflowYaml, FULL_TEST_JOB);
        int before = STEPS_BEFORE_FULL_TEST.size();
        if (!(job.get("steps") instanceof List<?> steps) || steps.size() <= before) {
            return false;
        }
        List<String> actionsBefore = steps.stream()
                .limit(before)
                .map(step -> step instanceof Map<?, ?> map && map.get("uses") instanceof String uses
                        ? uses.split("@")[0]
                        : "")
                .toList();
        return hasNoneOf(workflow(workflowYaml), "defaults", "env")
                && Set.of("runs-on", "timeout-minutes", "steps").containsAll(job.keySet())
                && actionsBefore.equals(STEPS_BEFORE_FULL_TEST)
                && steps.get(0) instanceof Map<?, ?> checkout
                && !checkout.containsKey("with")
                && steps.get(before) instanceof Map<?, ?> testStep
                && Set.of("name", "run", "working-directory").containsAll(testStep.keySet())
                && testStep.get("run") instanceof String script
                && script.strip().equals(FULL_TEST_COMMAND);
    }

    private static boolean hasNoneOf(Map<?, ?> map, String... keys) {
        return Arrays.stream(keys).noneMatch(map::containsKey);
    }

    /** ADR ci_lint/01 5절 2: 허용 목록이라 키나 step을 더하려면 이 단언과 ADR을 함께 고친다. */
    @Test
    void 전체_테스트_job은_허용한_모양_그대로다() throws IOException {
        assertThat(fullTestJobHasOnlyAllowedShape(ciWorkflow()))
                .as("jobs.%s의 키, 테스트 step의 키, 앞선 step. %s", FULL_TEST_JOB, ADD_KEY_GUIDE)
                .isTrue();
    }

    @Test
    void 허용하지_않은_키나_앞선_step이_있으면_통과하지_못한다() {
        String template = """
                %s
                jobs:
                  backend-test:
                    %s
                    steps:
                      - uses: actions/checkout@v7
                        %s
                      - uses: actions/setup-java@v6
                      - uses: gradle/actions/setup-gradle@v6
                      %s
                      - working-directory: backend
                        run: ./gradlew test
                        %s
                      - if: always()
                        uses: actions/upload-artifact@v7
                """;
        String none = "#";

        assertThat(fullTestJobHasOnlyAllowedShape(template.formatted(none, "runs-on: ubuntu-latest", none, none, none)))
                .isTrue();
        for (String top : List.of("defaults: {run: {shell: 'true {0}'}}", "env: {GRADLE_OPTS: -Dx}")) {
            assertThat(fullTestJobHasOnlyAllowedShape(template.formatted(top, none, none, none, none)))
                    .as("최상위 %s", top)
                    .isFalse();
        }
        for (String jobKey : List.of(
                "if: false",
                "needs: backend-lint",
                "continue-on-error: true",
                "name: 백엔드 테스트",
                "strategy: {matrix: {java: [25]}}",
                "env: {GRADLE_OPTS: -Dx}",
                "defaults: {run: {shell: 'true {0}'}}")) {
            assertThat(fullTestJobHasOnlyAllowedShape(template.formatted(none, jobKey, none, none, none)))
                    .as("job의 %s", jobKey)
                    .isFalse();
        }
        assertThat(fullTestJobHasOnlyAllowedShape(template.formatted(none, none, "with: {ref: main}", none, none)))
                .as("checkout이 다른 커밋을 받는다")
                .isFalse();
        for (String extraStep : List.of("- run: rm -rf backend/src/test", "- uses: some/action@v1")) {
            assertThat(fullTestJobHasOnlyAllowedShape(template.formatted(none, none, none, extraStep, none)))
                    .as("앞선 step %s", extraStep)
                    .isFalse();
        }
        for (String stepKey :
                List.of("if: false", "continue-on-error: true", "shell: 'true {0}'", "env: {GRADLE_OPTS: -Dx}")) {
            assertThat(fullTestJobHasOnlyAllowedShape(template.formatted(none, none, none, none, stepKey)))
                    .as("테스트 step의 %s", stepKey)
                    .isFalse();
        }
    }

    static boolean fullTestJobHasBoundedTimeout(String workflowYaml) {
        return jobHasBoundedTimeout(workflowYaml, FULL_TEST_JOB, FULL_TEST_MAX_TIMEOUT_MINUTES);
    }

    /** ADR ci_lint/01 5절 4 */
    @Test
    void 전체_테스트_job은_제한_시간을_가진다() throws IOException {
        assertThat(fullTestJobHasBoundedTimeout(ciWorkflow()))
                .as("jobs.%s의 timeout-minutes는 1 이상 %d 이하의 숫자", FULL_TEST_JOB, FULL_TEST_MAX_TIMEOUT_MINUTES)
                .isTrue();
    }

    @Test
    void 전체_테스트_job의_제한_시간이_45분을_넘으면_통과하지_못한다() {
        String template = """
                jobs:
                  backend-test:
                    timeout-minutes: %s
                """;

        assertThat(fullTestJobHasBoundedTimeout(template.formatted("45"))).isTrue();
        assertThat(fullTestJobHasBoundedTimeout(template.formatted("46"))).isFalse();
        assertThat(fullTestJobHasBoundedTimeout(template.formatted("0"))).isFalse();
    }

    /** pull_request에는 하위 키가 없고, push는 main 브랜치뿐이며, pull_request_target은 없다. */
    static boolean runsOnEveryPullRequestAndMainPush(String workflowYaml) {
        // SnakeYAML(YAML 1.1)은 on: 키를 Boolean true로 읽는다.
        if (!(workflow(workflowYaml).get(Boolean.TRUE) instanceof Map<?, ?> triggers)) {
            return false;
        }
        Object pullRequest = triggers.get("pull_request");
        return triggers.containsKey("pull_request")
                && (pullRequest == null || Map.of().equals(pullRequest))
                && Map.of("branches", List.of("main")).equals(triggers.get("push"))
                && !triggers.containsKey("pull_request_target");
    }

    /** ADR ci_lint/01 5절 5: 경로 필터가 붙으면 일부 PR에서 테스트가 돌지 않는다. */
    @Test
    void 필터_없이_모든_PR과_main_push에서_돈다() throws IOException {
        assertThat(runsOnEveryPullRequestAndMainPush(ciWorkflow())).as("on").isTrue();
    }

    @Test
    void 트리거에_필터가_붙거나_빠지면_통과하지_못한다() {
        String template = """
                on:
                  %s
                  %s
                """;
        String pullRequest = "pull_request:";
        String mainPush = "push: {branches: [main]}";

        assertThat(runsOnEveryPullRequestAndMainPush(template.formatted(pullRequest, mainPush)))
                .isTrue();
        assertThat(runsOnEveryPullRequestAndMainPush(
                        template.formatted(pullRequest, mainPush) + "  workflow_dispatch:\n"))
                .as("다른 트리거 추가는 허용한다")
                .isTrue();
        for (String filtered : List.of(
                "pull_request: {paths: ['backend/**']}",
                "pull_request: {branches: [main]}",
                "pull_request: {types: [opened]}",
                "pull_request_target:")) {
            assertThat(runsOnEveryPullRequestAndMainPush(template.formatted(filtered, mainPush)))
                    .as(filtered)
                    .isFalse();
        }
        for (String push : List.of(
                "push: {branches: [main], paths: ['backend/**']}",
                "push: {branches: [release]}",
                "workflow_dispatch:")) {
            assertThat(runsOnEveryPullRequestAndMainPush(template.formatted(pullRequest, push)))
                    .as(push)
                    .isFalse();
        }
        assertThat(runsOnEveryPullRequestAndMainPush(
                        template.formatted(pullRequest, mainPush) + "  pull_request_target:\n"))
                .as("pull_request_target을 함께 둔다")
                .isFalse();
    }

    static boolean mainPushRunsAreNeverCancelled(String workflowYaml) {
        Map<?, ?> workflow = workflow(workflowYaml);
        return workflow.get("concurrency") instanceof Map<?, ?> concurrency
                && CONCURRENCY_GROUP.equals(concurrency.get("group"))
                && workflow.get("jobs") instanceof Map<?, ?> jobs
                && jobs.values().stream()
                        .noneMatch(job -> job instanceof Map<?, ?> map && map.containsKey("concurrency"));
    }

    /** ADR ci_lint/01 5절 6: main push는 커밋마다 다른 그룹이라 서로 취소하지 않는다. */
    @Test
    void main_push_실행은_서로_취소하지_않는다() throws IOException {
        assertThat(mainPushRunsAreNeverCancelled(ciWorkflow()))
                .as("concurrency.group은 '%s'이고 job에는 concurrency가 없다", CONCURRENCY_GROUP)
                .isTrue();
    }

    @Test
    void 그룹이_ref_기준이거나_job에_concurrency가_있으면_통과하지_못한다() {
        String template = """
                concurrency:
                  group: %s
                  cancel-in-progress: true
                jobs:
                  backend-test:
                    %s
                """;

        assertThat(mainPushRunsAreNeverCancelled(template.formatted(CONCURRENCY_GROUP, "runs-on: ubuntu-latest")))
                .isTrue();
        assertThat(mainPushRunsAreNeverCancelled(template.formatted(
                        "ci-${{ github.event.pull_request.number || github.ref }}", "runs-on: ubuntu-latest")))
                .as("ref 기준 그룹")
                .isFalse();
        assertThat(mainPushRunsAreNeverCancelled(template.formatted(CONCURRENCY_GROUP, "concurrency: backend")))
                .as("job의 concurrency")
                .isFalse();
    }

    /** 최상위 권한은 contents: read뿐이고, 파싱한 YAML의 문자열 값에서 Actions 표현식이 secrets 컨텍스트를 참조하지 않는다. */
    static boolean forkCodeGetsReadOnlyAccess(String workflowYaml) {
        Map<?, ?> workflow = workflow(workflowYaml);
        return Map.of("contents", "read").equals(workflow.get("permissions")) && !referencesSecrets(workflow);
    }

    private static boolean referencesSecrets(Object node) {
        if (node instanceof Map<?, ?> map) {
            return map.entrySet().stream()
                    .anyMatch(entry -> referencesSecrets(entry.getKey()) || referencesSecrets(entry.getValue()));
        }
        if (node instanceof List<?> list) {
            return list.stream().anyMatch(CiWorkflowTest::referencesSecrets);
        }
        return node instanceof String text
                && expressionsIn(text).stream()
                        .anyMatch(expression ->
                                SECRETS_CONTEXT.matcher(expression).find());
    }

    /** `${{`부터 다음 `}}`까지. `}}`가 없으면 문자열 끝까지 표현식으로 본다. */
    private static List<String> expressionsIn(String text) {
        List<String> expressions = new ArrayList<>();
        int start = text.indexOf("${{");
        while (start >= 0) {
            int end = text.indexOf("}}", start);
            int stop = end < 0 ? text.length() : end;
            expressions.add(text.substring(start, stop));
            start = text.indexOf("${{", stop);
        }
        return expressions;
    }

    /** ADR ci_lint/01 5절 7: 포크 PR의 코드가 돌아도 저장소에 쓰거나 비밀값을 읽을 수 없다. */
    @Test
    void 워크플로는_읽기_권한만_가지고_비밀값을_쓰지_않는다() throws IOException {
        assertThat(forkCodeGetsReadOnlyAccess(ciWorkflow()))
                .as("permissions와 secrets")
                .isTrue();
    }

    @Test
    void 권한을_넓히거나_secrets를_참조하면_통과하지_못한다() {
        String template = """
                permissions: %s
                jobs:
                  backend-test:
                    %s
                """;
        String readOnly = "{contents: read}";
        String runner = "runs-on: ubuntu-latest";

        assertThat(forkCodeGetsReadOnlyAccess(template.formatted(readOnly, runner)))
                .isTrue();
        for (String permissions : List.of("write-all", "{contents: write}", "{contents: read, packages: write}")) {
            assertThat(forkCodeGetsReadOnlyAccess(template.formatted(permissions, runner)))
                    .as(permissions)
                    .isFalse();
        }
        for (String jobKey : List.of(
                "env: {TOKEN: '${{ secrets.TOKEN }}'}",
                "env: {TOKEN: \"${{ SECRETS['TOKEN'] }}\"}",
                "env: {ALL: '${{ toJSON(secrets) }}'}",
                "steps: [{run: 'echo ${{ secrets.X'}]")) {
            assertThat(forkCodeGetsReadOnlyAccess(template.formatted(readOnly, jobKey)))
                    .as(jobKey)
                    .isFalse();
        }
    }

    @Test
    void 주석이나_표현식_밖의_secrets_글자는_통과한다() {
        String workflow = """
                # This workflow uses no secrets
                permissions:
                  contents: read
                jobs:
                  backend-test:
                    runs-on: ubuntu-latest
                    steps:
                      - name: secrets 없음
                        run: echo "no secrets"
                """;

        assertThat(forkCodeGetsReadOnlyAccess(workflow)).isTrue();
    }

    /** 어느 job 하나는 건너뛰거나 실패를 무시할 수 없는 상태로 전체 테스트나 global.logging 테스트를 돌린다. */
    static boolean someJobAlwaysRunsLogSafetyTests(String workflowYaml) {
        return workflow(workflowYaml).get("jobs") instanceof Map<?, ?> jobs
                && jobs.values().stream()
                        .anyMatch(value -> value instanceof Map<?, ?> job
                                && hasNoneOf(job, "if", "needs", "continue-on-error")
                                && Stream.of(FULL_TEST_COMMAND, COMMAND)
                                        .flatMap(command -> stepsRunning(job, command).stream())
                                        .anyMatch(step -> hasNoneOf(step, "if", "continue-on-error")));
    }

    /** ADR ci_lint/01 5절 8: backend-log-safety를 지우거나 되돌려도 로그의 개인정보 검사는 남는다. */
    @Test
    void 로그_안전_테스트를_돌리는_job이_하나는_남는다() throws IOException {
        assertThat(someJobAlwaysRunsLogSafetyTests(ciWorkflow()))
                .as("'%s' 또는 '%s'를 돌리는 job", FULL_TEST_COMMAND, COMMAND)
                .isTrue();
    }

    @Test
    void 로그_안전_테스트를_항상_돌리는_job이_없으면_통과하지_못한다() {
        String template = """
                jobs:
                  any-job:
                    %s
                    steps:
                      - run: %s
                        %s
                """;
        String runner = "runs-on: ubuntu-latest";
        String stepName = "name: 테스트";

        for (String command : List.of(FULL_TEST_COMMAND, COMMAND)) {
            assertThat(someJobAlwaysRunsLogSafetyTests(template.formatted(runner, command, stepName)))
                    .as(command)
                    .isTrue();
        }
        assertThat(someJobAlwaysRunsLogSafetyTests(template.formatted(runner, "./gradlew spotlessCheck", stepName)))
                .as("테스트를 돌리지 않는다")
                .isFalse();
        for (String jobKey : List.of("if: false", "needs: backend-lint", "continue-on-error: true")) {
            assertThat(someJobAlwaysRunsLogSafetyTests(template.formatted(jobKey, COMMAND, stepName)))
                    .as("job의 %s", jobKey)
                    .isFalse();
        }
        for (String stepKey : List.of("if: false", "continue-on-error: true")) {
            assertThat(someJobAlwaysRunsLogSafetyTests(template.formatted(runner, COMMAND, stepKey)))
                    .as("step의 %s", stepKey)
                    .isFalse();
        }
    }

    /** 모든 job과 step이 허용한 키만 쓰고 ubuntu-latest에서 돈다. 모르는 키는 거절한다. */
    static boolean everyJobUsesOnlyAllowedKeys(String workflowYaml) {
        return workflow(workflowYaml).get("jobs") instanceof Map<?, ?> jobs
                && !jobs.isEmpty()
                && jobs.values().stream()
                        .allMatch(value -> value instanceof Map<?, ?> job
                                && Set.of("runs-on", "timeout-minutes", "steps", "defaults")
                                        .containsAll(job.keySet())
                                && "ubuntu-latest".equals(job.get("runs-on"))
                                && (!job.containsKey("defaults") || setsOnlyWorkingDirectory(job.get("defaults")))
                                && job.get("steps") instanceof List<?> steps
                                && steps.stream().allMatch(CiWorkflowTest::stepUsesOnlyAllowedKeys));
    }

    private static boolean setsOnlyWorkingDirectory(Object defaults) {
        return defaults instanceof Map<?, ?> map
                && Set.of("run").containsAll(map.keySet())
                && map.get("run") instanceof Map<?, ?> run
                && Set.of("working-directory").containsAll(run.keySet());
    }

    private static boolean stepUsesOnlyAllowedKeys(Object value) {
        if (!(value instanceof Map<?, ?> step)
                || !Set.of("name", "uses", "with", "run", "working-directory", "if")
                        .containsAll(step.keySet())
                || (step.containsKey("run") && step.containsKey("if"))) {
            return false;
        }
        boolean checkout =
                step.get("uses") instanceof String uses && uses.split("@")[0].equalsIgnoreCase("actions/checkout");
        return !checkout
                || !step.containsKey("with")
                || step.get("with") instanceof Map<?, ?> with
                        && Set.of("fetch-depth").containsAll(with.keySet());
    }

    /** ADR ci_lint/01 5절 3: ci.yml은 PR 검사 전용이다. */
    @Test
    void 모든_job과_step은_허용한_키만_쓴다() throws IOException {
        assertThat(everyJobUsesOnlyAllowedKeys(ciWorkflow()))
                .as("ci.yml의 모든 job과 step. %s", ADD_KEY_GUIDE)
                .isTrue();
    }

    @Test
    void 허용하지_않은_키나_다른_러너나_checkout_ref가_있으면_통과하지_못한다() {
        String template = """
                jobs:
                  first:
                    runs-on: ubuntu-latest
                    steps:
                      - run: ./gradlew spotlessCheck
                  second:
                    runs-on: %s
                    %s
                    steps:
                      - %s
                        %s
                """;
        String runner = "ubuntu-latest";
        String jobName = "timeout-minutes: 10";
        String run = "run: ./gradlew test";
        String stepName = "name: 테스트";

        assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(runner, jobName, run, stepName)))
                .isTrue();
        assertThat(everyJobUsesOnlyAllowedKeys(
                        template.formatted(runner, jobName, "uses: actions/upload-artifact@v7", "if: always()")))
                .as("uses step의 if는 허용한다")
                .isTrue();
        for (String other : List.of("self-hosted", "[self-hosted, ubuntu-latest]")) {
            assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(other, jobName, run, stepName)))
                    .as(other)
                    .isFalse();
        }
        for (String jobKey : List.of(
                "if: false",
                "needs: first",
                "continue-on-error: true",
                "permissions: {contents: write}",
                "env: {BASH_ENV: ./skip.sh}",
                "defaults: {run: {shell: 'true {0}'}}",
                "container: alpine")) {
            assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(runner, jobKey, run, stepName)))
                    .as("job의 %s", jobKey)
                    .isFalse();
        }
        assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(runner, jobName, run, "if: false")))
                .as("run step의 if")
                .isFalse();
        assertThat(everyJobUsesOnlyAllowedKeys(
                        template.formatted(runner, jobName, "uses: actions/checkout@v7", "continue-on-error: true")))
                .as("step의 continue-on-error")
                .isFalse();
        for (String stepKey : List.of("shell: 'true {0}'", "env: {BASH_ENV: ./skip.sh}")) {
            assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(runner, jobName, run, stepKey)))
                    .as("step의 %s", stepKey)
                    .isFalse();
        }
        assertThat(everyJobUsesOnlyAllowedKeys(
                        template.formatted(runner, "defaults: {run: {working-directory: frontend}}", run, stepName)))
                .as("작업 폴더 기본값은 허용한다")
                .isTrue();
        String checkout = "uses: actions/checkout@v7";
        assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(runner, jobName, checkout, "with: {fetch-depth: 0}")))
                .as("checkout의 fetch-depth는 허용한다")
                .isTrue();
        assertThat(everyJobUsesOnlyAllowedKeys(template.formatted(runner, jobName, checkout, "with: {ref: main}")))
                .as("checkout이 다른 커밋을 받는다")
                .isFalse();
    }

    @Test
    void 로그_안전_테스트_job이_PR마다_global_logging_테스트를_돌린다() throws IOException {
        String workflow = ciWorkflow();

        assertThat(jobRunsCommand(workflow))
                .as("jobs.%s의 steps에 '%s'", JOB, COMMAND)
                .isTrue();
        assertThat(workflow).contains("# shortcut:");
    }

    /** 별도 JVM 테스트가 끝나지 않는 자식을 만나도 job이 기본 제한(6시간)까지 붙잡히지 않는다(backend-verify F4). */
    @Test
    void 로그_안전_테스트_job은_제한_시간을_가진다() throws IOException {
        assertThat(jobHasBoundedTimeout(ciWorkflow()))
                .as("jobs.%s의 timeout-minutes는 1 이상 %d 이하의 숫자", JOB, MAX_TIMEOUT_MINUTES)
                .isTrue();
    }

    /** ADR db_timeouts/00: Docker 없이 도는 DB 상한 파일 검사가 PR마다 돌아, 금지 문장이 든 마이그레이션은 머지 전에 실패한다. */
    @Test
    void backend_lint_job이_PR마다_DB_상한_파일_검사를_돌린다() throws IOException {
        assertThat(jobRunsCommand(ciWorkflow(), "backend-lint", LINT_TEST_COMMAND))
                .as("jobs.backend-lint의 steps에 '%s'", LINT_TEST_COMMAND)
                .isTrue();
    }

    /** job 이름이 주석에만 있거나 명령이 다른 job에 있으면 통과하지 못한다(substring 검사의 틈). */
    @Test
    void 다른_job에_있는_명령과_주석의_job_이름은_통과하지_못한다() {
        String workflow = """
                jobs:
                  # backend-log-safety: 아래에서 만든다
                  backend-lint:
                    steps:
                      - run: ./gradlew test --tests 'com.nsu.capstone.global.logging.*'
                  backend-log-safety:
                    timeout-minutes: 20
                    steps:
                      - run: ./gradlew spotlessCheck
                """;

        assertThat(jobRunsCommand(workflow)).isFalse();
    }

    /** 명령 문자열이 run 안에 들어 있기만 하면 통과하던 틈이다. 출력하거나 주석으로 두면 테스트는 돌지 않는다(NSU-162). */
    @Test
    void 명령을_출력하거나_주석으로만_둔_step은_통과하지_못한다() {
        String template = """
                jobs:
                  backend-log-safety:
                    timeout-minutes: 20
                    steps:
                      - run: %s
                """;

        assertThat(jobRunsCommand(
                        template.formatted("echo \"./gradlew test --tests 'com.nsu.capstone.global.logging.*'\"")))
                .isFalse();
        assertThat(jobRunsCommand(template.formatted("""
                        |
                                  # ./gradlew test --tests 'com.nsu.capstone.global.logging.*'
                                  ./gradlew spotlessCheck
                        """))).isFalse();
        // 실패를 삼키는 꼬리가 붙어도 job은 성공으로 끝난다
        assertThat(jobRunsCommand(
                        template.formatted("./gradlew test --tests 'com.nsu.capstone.global.logging.*' || true")))
                .isFalse();
    }

    @Test
    void job이_마지막에_있어도_명령과_제한_시간을_읽는다() {
        String workflow = """
                jobs:
                  backend-log-safety:
                    timeout-minutes: 20
                    steps:
                      - uses: actions/checkout@v7
                      - name: 로그 안전 테스트
                        run: ./gradlew test --tests 'com.nsu.capstone.global.logging.*'
                """;

        assertThat(jobRunsCommand(workflow)).isTrue();
        assertThat(jobHasBoundedTimeout(workflow)).isTrue();
    }

    @Test
    void 제한_시간이_없거나_숫자가_아니거나_상한을_넘으면_통과하지_못한다() {
        String template = """
                jobs:
                  backend-log-safety:
                    %s
                    steps:
                      - run: ./gradlew test --tests 'com.nsu.capstone.global.logging.*'
                """;

        assertThat(jobHasBoundedTimeout(template.formatted("runs-on: ubuntu-latest")))
                .isFalse();
        assertThat(jobHasBoundedTimeout(template.formatted("timeout-minutes: ${{ vars.LOG_SAFETY_TIMEOUT }}")))
                .isFalse();
        assertThat(jobHasBoundedTimeout(template.formatted("timeout-minutes: 360")))
                .isFalse();
        assertThat(jobHasBoundedTimeout(template.formatted("timeout-minutes: 0")))
                .isFalse();
        assertThat(jobHasBoundedTimeout(template.formatted("timeout-minutes: 30")))
                .isTrue();
    }
}
