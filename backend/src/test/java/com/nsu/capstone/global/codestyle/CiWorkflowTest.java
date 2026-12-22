package com.nsu.capstone.global.codestyle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * ADR logging/00 Decision 9, ci_lint/01 5절, ci_lint/02 7절: 로그 안전 테스트는 모든 PR마다, 백엔드 전체 테스트(5묶음)는
 * 프론트엔드 폴더만 바꾼 PR을 뺀 모든 PR마다 CI에서 돈다. 워크플로에서 job이 조용히 빠지면 실패한다.
 */
@DisplayName("CI 워크플로")
class CiWorkflowTest {

    private static final String JOB = "backend-log-safety";
    private static final String COMMAND = "./gradlew test --tests 'com.nsu.capstone.global.logging.*'";

    private static final String LINT_TEST_COMMAND = "./gradlew test --tests 'com.nsu.capstone.global.codestyle.*'"
            + " --tests 'com.nsu.capstone.global.config.DatabaseTimeoutOrderTest'"
            + " --tests 'com.nsu.capstone.global.config.DatabaseConnectionWaitBudgetTest'";

    /** 별도 JVM 테스트가 끝나지 않는 자식을 만나도 job이 기본 제한(6시간) 근처까지 붙잡히지 않는 상한(분) */
    private static final int MAX_TIMEOUT_MINUTES = 30;

    private static final String CHANGES_JOB = "changes";
    private static final String SHARD_JOB = "backend-test-shard";
    private static final String GATE_JOB = "backend-test";
    private static final String COMPILE_COMMAND =
            "./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle";
    private static final String INCLUDES_COMMAND =
            "python3 backend/scripts/ci_test_shards.py includes --shard ${{ matrix.shard }} --of ${{ strategy.job-total }}";
    private static final String SHARD_TEST_COMMAND =
            "./gradlew test -I scripts/ci_test_shard.init.gradle -I scripts/ci_test_discovery.init.gradle"
                    + " -PshardIncludes=build/ci-shard/includes.txt";
    private static final String VERIFY_COMMAND =
            "python3 backend/scripts/ci_test_shards.py verify --shard ${{ matrix.shard }} --of ${{ strategy.job-total }}";
    private static final String CHANGES_COMMAND = "python3 backend/scripts/ci_test_shards.py changes"
            + " --event '${{ github.event_name }}' --head-sha '${{ github.event.pull_request.head.sha }}'";
    private static final String GATE_COMMAND = "python3 backend/scripts/ci_test_shards.py gate"
            + " --changes '${{ needs.changes.result }}' --backend '${{ needs.changes.outputs.backend }}'"
            + " --shards '${{ needs.backend-test-shard.result }}'";
    private static final String SHARD_CONDITION = "needs.changes.outputs.backend == 'true'";
    private static final String BACKEND_OUTPUT = "${{ steps.detect.outputs.backend }}";

    /** 묶음 job은 예상(8~10분)의 2배 이상으로 잡는다. 나머지 두 job은 소스 받기가 멈춰도 5분 뒤 끝난다. */
    private static final int SHARD_MAX_TIMEOUT_MINUTES = 25;

    private static final int LIGHT_JOB_MAX_TIMEOUT_MINUTES = 5;
    private static final String ADD_KEY_GUIDE = "새 키를 쓰려면 CiWorkflowTest와 ADR ci_lint/02 7절 2번을 함께 고친다";
    private static final Set<String> STEP_KEYS = Set.of(
            "name", "id", "uses", "with", "run", "working-directory", "timeout-minutes", "if", "continue-on-error");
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

    /** step 하나가 이 명령만 돌고(작업 폴더와 if도 정확히 맞고) from 이후에 있으면 그 위치를, 없으면 -1을 돌려준다. */
    private static int stepIndex(List<?> steps, int from, String command, String workingDirectory, boolean always) {
        return indexOfStep(
                steps,
                from,
                step -> step.get("run") instanceof String script
                        && script.strip().equals(command)
                        && Objects.equals(workingDirectory, step.get("working-directory"))
                        && (always ? runsAlways(step.get("if")) : step.get("if") == null));
    }

    private static int indexOfStep(List<?> steps, int from, Predicate<Map<?, ?>> condition) {
        for (int i = from; i < steps.size(); i++) {
            if (steps.get(i) instanceof Map<?, ?> step && condition.test(step)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isCheckout(Map<?, ?> step) {
        return step.get("uses") instanceof String uses && uses.startsWith("actions/checkout@");
    }

    /**
     * jobs.backend-test-shard가 컴파일과 발견, includes, 묶음 테스트, verify(if: always())를 이 순서로 정확히 그 명령으로 돈다. verify는
     * 묶음 테스트 바로 다음 step이다(ADR ci_lint/03 2절).
     */
    static boolean shardJobRunsItsCommandsInOrder(String workflowYaml) {
        if (!(job(workflowYaml, SHARD_JOB).get("steps") instanceof List<?> steps)) {
            return false;
        }
        int compile = stepIndex(steps, 0, COMPILE_COMMAND, "backend", false);
        int includes = compile < 0 ? -1 : stepIndex(steps, compile + 1, INCLUDES_COMMAND, null, false);
        int test = includes < 0 ? -1 : stepIndex(steps, includes + 1, SHARD_TEST_COMMAND, "backend", false);
        return test >= 0 && stepIndex(steps, test + 1, VERIFY_COMMAND, null, true) == test + 1;
    }

    private static String step(String command, String workingDirectory, String condition) {
        return "      - run: " + command + "\n"
                + (workingDirectory == null ? "" : "        working-directory: " + workingDirectory + "\n")
                + (condition == null ? "" : "        if: " + condition + "\n");
    }

    private static String shardJobYaml(String shardList, String... steps) {
        return "jobs:\n  backend-test-shard:\n    strategy:\n      fail-fast: false\n      matrix:\n        shard: "
                + shardList + "\n    steps:\n" + String.join("", steps);
    }

    private static String validShardJobYaml() {
        return shardJobYaml(
                "[1, 2, 3, 4, 5]",
                step(COMPILE_COMMAND, "backend", null),
                step(INCLUDES_COMMAND, null, null),
                step(SHARD_TEST_COMMAND, "backend", null),
                step(VERIFY_COMMAND, null, "always()"));
    }

    /** ADR ci_lint/03 2절: 묶음 테스트와 verify 사이의 step이 실행 기록이나 결과를 바꿀 수 없게 verify를 바로 다음에 둔다. */
    @Test
    void 묶음_테스트와_verify_사이에_step을_넣으면_통과하지_못한다() {
        assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(SHARD_TEST_COMMAND, "backend", null),
                        step("rm -f build/ci-shard/run-record.tsv", "backend", "always()"),
                        step(VERIFY_COMMAND, null, "always()"))))
                .isFalse();
    }

    /** ADR ci_lint/02 7절 2번(명령): 01의 './gradlew test 그대로'를 묶음 job의 정확한 명령으로 바꿨다. */
    @Test
    void 묶음_job이_컴파일_includes_묶음_테스트_verify를_이_순서로_돈다() throws IOException {
        assertThat(shardJobRunsItsCommandsInOrder(ciWorkflow()))
                .as(
                        "jobs.%s의 steps: '%s', '%s', '%s', '%s'(if: always())",
                        SHARD_JOB, COMPILE_COMMAND, INCLUDES_COMMAND, SHARD_TEST_COMMAND, VERIFY_COMMAND)
                .isTrue();
    }

    @Test
    void 묶음_명령을_좁히거나_바꾸거나_순서를_어기면_통과하지_못한다() {
        assertThat(shardJobRunsItsCommandsInOrder(validShardJobYaml())).isTrue();

        for (String test : List.of(
                SHARD_TEST_COMMAND + " --tests 'com.nsu.capstone.global.logging.*'",
                SHARD_TEST_COMMAND + " -x test",
                SHARD_TEST_COMMAND + " || true",
                "./gradlew test",
                "./gradlew test -PshardIncludes=build/ci-shard/includes.txt")) {
            assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                            "[1, 2]",
                            step(COMPILE_COMMAND, "backend", null),
                            step(INCLUDES_COMMAND, null, null),
                            step(test, "backend", null),
                            step(VERIFY_COMMAND, null, "always()"))))
                    .as(test)
                    .isFalse();
        }
        for (String includes :
                List.of(INCLUDES_COMMAND.replace("${{ strategy.job-total }}", "4"), INCLUDES_COMMAND + " || true")) {
            assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                            "[1, 2]",
                            step(COMPILE_COMMAND, "backend", null),
                            step(includes, null, null),
                            step(SHARD_TEST_COMMAND, "backend", null),
                            step(VERIFY_COMMAND, null, "always()"))))
                    .as(includes)
                    .isFalse();
        }
        assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "frontend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(SHARD_TEST_COMMAND, "backend", null),
                        step(VERIFY_COMMAND, null, "always()"))))
                .as("다른 폴더의 컴파일")
                .isFalse();
        assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, "backend", null),
                        step(SHARD_TEST_COMMAND, "backend", null),
                        step(VERIFY_COMMAND, null, "always()"))))
                .as("파이썬 스크립트는 저장소 루트에서 부른다")
                .isFalse();
        for (String condition : new String[] {null, "success()", "always() && false"}) {
            assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                            "[1, 2]",
                            step(COMPILE_COMMAND, "backend", null),
                            step(INCLUDES_COMMAND, null, null),
                            step(SHARD_TEST_COMMAND, "backend", null),
                            step(VERIFY_COMMAND, null, condition))))
                    .as("verify의 if: %s", condition)
                    .isFalse();
        }
        assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(VERIFY_COMMAND, null, "always()"),
                        step(SHARD_TEST_COMMAND, "backend", null))))
                .as("verify가 테스트보다 앞")
                .isFalse();
        assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(SHARD_TEST_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(VERIFY_COMMAND, null, "always()"))))
                .as("includes가 테스트보다 뒤")
                .isFalse();
        assertThat(shardJobRunsItsCommandsInOrder(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(SHARD_TEST_COMMAND, "backend", null))))
                .as("verify 없음")
                .isFalse();
    }

    /** matrix.shard가 1부터 N까지 빠짐없고 겹치지 않는 정수이고, strategy에는 fail-fast: false와 matrix.shard만 있다. */
    static boolean shardMatrixIsContiguous(String workflowYaml) {
        return job(workflowYaml, SHARD_JOB).get("strategy") instanceof Map<?, ?> strategy
                && shardStrategyHasOnlyAllowedKeys(strategy)
                && strategy.get("matrix") instanceof Map<?, ?> matrix
                && matrix.get("shard") instanceof List<?> shards
                && !shards.isEmpty()
                && IntStream.rangeClosed(1, shards.size()).boxed().toList().equals(shards);
    }

    private static boolean shardStrategyHasOnlyAllowedKeys(Object strategyValue) {
        return strategyValue instanceof Map<?, ?> strategy
                && Set.of("fail-fast", "matrix").equals(strategy.keySet())
                && Boolean.FALSE.equals(strategy.get("fail-fast"))
                && strategy.get("matrix") instanceof Map<?, ?> matrix
                && Set.of("shard").equals(matrix.keySet());
    }

    /** ADR ci_lint/02 7절 2번(허용하는 키): 묶음 번호가 빠지면 그 묶음의 테스트가 돌지 않는다. */
    @Test
    void 묶음_번호는_1부터_빠짐없이_겹치지_않는_정수다() throws IOException {
        assertThat(shardMatrixIsContiguous(ciWorkflow()))
                .as("jobs.%s.strategy는 fail-fast: false와 matrix.shard(1부터 N까지)", SHARD_JOB)
                .isTrue();
    }

    @Test
    void 묶음_번호가_빠지거나_겹치거나_정수가_아니면_통과하지_못한다() {
        String template = """
                jobs:
                  backend-test-shard:
                    strategy:
                      %s
                      matrix:
                        %s
                """;
        String failFast = "fail-fast: false";
        assertThat(shardMatrixIsContiguous(template.formatted(failFast, "shard: [1, 2, 3, 4]")))
                .isTrue();
        assertThat(shardMatrixIsContiguous(template.formatted(failFast, "shard: [1]")))
                .as("한 묶음")
                .isTrue();
        for (String shard : List.of(
                "shard: [1, 2, 4]",
                "shard: [1, 1, 2]",
                "shard: [2, 3]",
                "shard: [0, 1]",
                "shard: [1, 3, 2]",
                "shard: ['1', '2']",
                "shard: []",
                "shard: 4",
                "shard: [1, 2]\n        java: [25]",
                "shard: [1, 2]\n        include: [{shard: 3}]",
                "shard: ${{ fromJSON(vars.SHARDS) }}")) {
            assertThat(shardMatrixIsContiguous(template.formatted(failFast, shard)))
                    .as(shard)
                    .isFalse();
        }
        for (String strategyKey : List.of("fail-fast: true", "max-parallel: 2", "name: x")) {
            assertThat(shardMatrixIsContiguous(template.formatted(strategyKey, "shard: [1, 2]")))
                    .as(strategyKey)
                    .isFalse();
        }
        assertThat(shardMatrixIsContiguous(
                        template.formatted("max-parallel: 2\n      fail-fast: false", "shard: [1, 2]")))
                .as("strategy에 다른 키를 더함")
                .isFalse();
    }

    private static boolean hasNoneOf(Map<?, ?> map, String... keys) {
        return Arrays.stream(keys).noneMatch(map::containsKey);
    }

    /** changes와 backend-test는 5분 이하, 묶음 job은 25분 이하의 숫자 제한 시간을 가진다. */
    static boolean newJobsHaveBoundedTimeouts(String workflowYaml) {
        return jobHasBoundedTimeout(workflowYaml, CHANGES_JOB, LIGHT_JOB_MAX_TIMEOUT_MINUTES)
                && jobHasBoundedTimeout(workflowYaml, GATE_JOB, LIGHT_JOB_MAX_TIMEOUT_MINUTES)
                && jobHasBoundedTimeout(workflowYaml, SHARD_JOB, SHARD_MAX_TIMEOUT_MINUTES);
    }

    /** ADR ci_lint/02 7절 2번(시간 제한): 01의 45분 상한은 묶음 상한으로 바꿨다. */
    @Test
    void 새_job은_제한_시간을_가진다() throws IOException {
        assertThat(newJobsHaveBoundedTimeouts(ciWorkflow()))
                .as(
                        "%s와 %s는 1 이상 %d 이하, %s는 1 이상 %d 이하의 숫자",
                        CHANGES_JOB, GATE_JOB, LIGHT_JOB_MAX_TIMEOUT_MINUTES, SHARD_JOB, SHARD_MAX_TIMEOUT_MINUTES)
                .isTrue();
    }

    @Test
    void 제한_시간이_상한을_넘거나_없거나_0이면_통과하지_못한다() {
        String template = """
                jobs:
                  changes:
                    %s
                  backend-test-shard:
                    %s
                  backend-test:
                    %s
                """;
        String light = "timeout-minutes: 5";
        String shard = "timeout-minutes: 25";

        assertThat(newJobsHaveBoundedTimeouts(template.formatted(light, shard, light)))
                .isTrue();
        assertThat(newJobsHaveBoundedTimeouts(template.formatted("timeout-minutes: 6", shard, light)))
                .as("changes 6분")
                .isFalse();
        assertThat(newJobsHaveBoundedTimeouts(template.formatted(light, shard, "timeout-minutes: 6")))
                .as("backend-test 6분")
                .isFalse();
        assertThat(newJobsHaveBoundedTimeouts(template.formatted(light, "timeout-minutes: 26", light)))
                .as("묶음 26분")
                .isFalse();
        assertThat(newJobsHaveBoundedTimeouts(template.formatted(light, "timeout-minutes: 0", light)))
                .as("묶음 0분")
                .isFalse();
        assertThat(newJobsHaveBoundedTimeouts(template.formatted(light, "runs-on: ubuntu-latest", light)))
                .as("묶음 제한 없음")
                .isFalse();
    }

    private static String checkoutStep(String fetchDepth) {
        return "      - uses: actions/checkout@v7\n"
                + (fetchDepth == null ? "" : "        with:\n          fetch-depth: " + fetchDepth + "\n");
    }

    private static String changesJobYaml(String outputs, String... steps) {
        return "jobs:\n  changes:\n    outputs:\n      backend: " + outputs + "\n    steps:\n" + String.join("", steps);
    }

    private static String detectStep(String command) {
        return "      - id: detect\n        run: " + command + "\n";
    }

    /** changes가 fetch-depth: 2로 checkout한 뒤 ADR의 판정 명령(id: detect)을 돌고 backend 값을 outputs로 낸다. */
    static boolean changesJobDetectsFrontendOnlyPullRequests(String workflowYaml) {
        Map<?, ?> job = job(workflowYaml, CHANGES_JOB);
        if (!Map.of("backend", BACKEND_OUTPUT).equals(job.get("outputs"))
                || !(job.get("steps") instanceof List<?> steps)) {
            return false;
        }
        int checkout = indexOfStep(
                steps, 0, step -> isCheckout(step) && Map.of("fetch-depth", 2).equals(step.get("with")));
        return checkout >= 0
                && indexOfStep(
                                steps,
                                checkout + 1,
                                step -> "detect".equals(step.get("id"))
                                        && step.get("run") instanceof String script
                                        && script.strip().equals(CHANGES_COMMAND))
                        >= 0;
    }

    /** ADR ci_lint/02 7절 2번(새 단언): changes의 얕은 clone 깊이와 판정 명령 */
    @Test
    void changes_job이_깊이_2로_받아_판정_명령을_돈다() throws IOException {
        assertThat(changesJobDetectsFrontendOnlyPullRequests(ciWorkflow()))
                .as("jobs.%s: fetch-depth 2 checkout, id detect, '%s', outputs.backend", CHANGES_JOB, CHANGES_COMMAND)
                .isTrue();
    }

    @Test
    void changes_job의_깊이나_명령이나_출력이_다르면_통과하지_못한다() {
        assertThat(changesJobDetectsFrontendOnlyPullRequests(
                        changesJobYaml(BACKEND_OUTPUT, checkoutStep("2"), detectStep(CHANGES_COMMAND))))
                .isTrue();
        for (String depth : new String[] {null, "1", "0"}) {
            assertThat(changesJobDetectsFrontendOnlyPullRequests(
                            changesJobYaml(BACKEND_OUTPUT, checkoutStep(depth), detectStep(CHANGES_COMMAND))))
                    .as("fetch-depth %s", depth)
                    .isFalse();
        }
        for (String command : List.of(
                CHANGES_COMMAND + " || true",
                CHANGES_COMMAND.replace(" --head-sha '${{ github.event.pull_request.head.sha }}'", ""),
                CHANGES_COMMAND + " --title '${{ github.event.pull_request.title }}'",
                "python3 backend/scripts/ci_test_shards.py gate")) {
            assertThat(changesJobDetectsFrontendOnlyPullRequests(
                            changesJobYaml(BACKEND_OUTPUT, checkoutStep("2"), detectStep(command))))
                    .as(command)
                    .isFalse();
        }
        assertThat(changesJobDetectsFrontendOnlyPullRequests(
                        changesJobYaml(BACKEND_OUTPUT, detectStep(CHANGES_COMMAND), checkoutStep("2"))))
                .as("판정이 checkout보다 앞")
                .isFalse();
        assertThat(changesJobDetectsFrontendOnlyPullRequests(
                        changesJobYaml("'true'", checkoutStep("2"), detectStep(CHANGES_COMMAND))))
                .as("출력이 고정값")
                .isFalse();
        assertThat(changesJobDetectsFrontendOnlyPullRequests(
                        changesJobYaml(BACKEND_OUTPUT, checkoutStep("2"), "      - run: " + CHANGES_COMMAND + "\n")))
                .as("id detect 없음")
                .isFalse();
    }

    private static String gateJobYaml(String needs, String condition, String... steps) {
        return "jobs:\n  backend-test:\n"
                + (needs == null ? "" : "    needs: " + needs + "\n")
                + (condition == null ? "" : "    if: " + condition + "\n")
                + "    steps:\n"
                + String.join("", steps);
    }

    /** backend-test가 changes와 backend-test-shard를 needs로 받고 if: always()로, checkout한 뒤 gate 명령을 돈다. */
    static boolean gateJobAggregatesShardResults(String workflowYaml) {
        Map<?, ?> job = job(workflowYaml, GATE_JOB);
        if (!(job.get("needs") instanceof List<?> needs)
                || needs.size() != 2
                || !Set.copyOf(needs).equals(Set.of(CHANGES_JOB, SHARD_JOB))
                || !(job.get("if") instanceof String condition)
                || !condition.strip().equals("always()")
                || !(job.get("steps") instanceof List<?> steps)) {
            return false;
        }
        int checkout = indexOfStep(steps, 0, CiWorkflowTest::isCheckout);
        return checkout >= 0
                && indexOfStep(
                                steps,
                                checkout + 1,
                                step -> step.get("run") instanceof String script
                                        && script.strip().equals(GATE_COMMAND))
                        >= 0;
    }

    /** ADR ci_lint/02 7절 2번(새 단언): 집계 job은 묶음이 실패·취소돼도 돌아 실패로 보고한다. */
    @Test
    void 집계_job이_always로_돌아_gate_명령을_돈다() throws IOException {
        assertThat(gateJobAggregatesShardResults(ciWorkflow()))
                .as(
                        "jobs.%s: needs [%s, %s], if always(), checkout 뒤 '%s'",
                        GATE_JOB, CHANGES_JOB, SHARD_JOB, GATE_COMMAND)
                .isTrue();
    }

    @Test
    void 집계_job의_needs나_if나_명령이_다르면_통과하지_못한다() {
        String needs = "[changes, backend-test-shard]";
        String gate = "      - run: " + GATE_COMMAND + "\n";
        assertThat(gateJobAggregatesShardResults(gateJobYaml(needs, "always()", checkoutStep(null), gate)))
                .isTrue();
        assertThat(gateJobAggregatesShardResults(
                        gateJobYaml("[backend-test-shard, changes]", "always()", checkoutStep(null), gate)))
                .as("needs 순서는 상관없다")
                .isTrue();
        for (String wrongNeeds : new String[] {
            null,
            "changes",
            "[changes]",
            "[backend-test-shard]",
            "[changes, other]",
            "[changes, backend-test-shard, backend-lint]"
        }) {
            assertThat(gateJobAggregatesShardResults(gateJobYaml(wrongNeeds, "always()", checkoutStep(null), gate)))
                    .as("needs %s", wrongNeeds)
                    .isFalse();
        }
        for (String condition : new String[] {null, "success()", "'!cancelled()'", "always() && false", "failure()"}) {
            assertThat(gateJobAggregatesShardResults(gateJobYaml(needs, condition, checkoutStep(null), gate)))
                    .as("if %s", condition)
                    .isFalse();
        }
        for (String command : List.of(
                GATE_COMMAND + " || true",
                GATE_COMMAND.replace(" --shards '${{ needs.backend-test-shard.result }}'", ""),
                "echo '" + GATE_COMMAND + "'")) {
            assertThat(gateJobAggregatesShardResults(
                            gateJobYaml(needs, "always()", checkoutStep(null), "      - run: " + command + "\n")))
                    .as(command)
                    .isFalse();
        }
        assertThat(gateJobAggregatesShardResults(gateJobYaml(needs, "always()", gate, checkoutStep(null))))
                .as("gate가 checkout보다 앞")
                .isFalse();
        assertThat(gateJobAggregatesShardResults(gateJobYaml(needs, "always()", gate)))
                .as("checkout 없음")
                .isFalse();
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

    /** ADR ci_lint/01 5절 4: 경로 필터가 붙으면 일부 PR에서 테스트가 돌지 않는다. */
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

    /** ADR ci_lint/01 5절 5: main push는 커밋마다 다른 그룹이라 서로 취소하지 않는다. */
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

    /** if 값은 `${{ }}` 없이 쓰는 맨 문자열도 표현식으로 평가되므로 전체를 본다. */
    private static boolean referencesSecrets(Object node) {
        if (node instanceof Map<?, ?> map) {
            return map.entrySet().stream()
                    .anyMatch(entry -> referencesSecrets(entry.getKey())
                            || ("if".equals(entry.getKey()) && entry.getValue() instanceof String condition
                                    ? SECRETS_CONTEXT.matcher(condition).find()
                                    : referencesSecrets(entry.getValue())));
        }
        if (node instanceof List<?> list) {
            return list.stream().anyMatch(CiWorkflowTest::referencesSecrets);
        }
        return node instanceof String text
                && expressionsIn(text).stream()
                        .anyMatch(expression ->
                                SECRETS_CONTEXT.matcher(expression).find());
    }

    /** `${{`부터 다음 `}}`까지(작은따옴표 리터럴 안의 `}}`는 건너뜀). `}}`가 없으면 문자열 끝까지 표현식으로 본다. */
    private static int expressionEnd(String text, int from) {
        boolean inLiteral = false;
        for (int i = from; i < text.length(); i++) {
            if (text.charAt(i) == '\'') {
                inLiteral = !inLiteral;
            } else if (!inLiteral && text.startsWith("}}", i)) {
                return i;
            }
        }
        return text.length();
    }

    private static List<String> expressionsIn(String text) {
        List<String> expressions = new ArrayList<>();
        int start = text.indexOf("${{");
        while (start >= 0) {
            int stop = expressionEnd(text, start + 3);
            expressions.add(text.substring(start, stop));
            start = text.indexOf("${{", stop);
        }
        return expressions;
    }

    /** ADR ci_lint/01 5절 6: 포크 PR의 코드가 돌아도 저장소에 쓰거나 비밀값을 읽을 수 없다. */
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
                "steps: [{run: 'echo ${{ secrets.X'}]",
                "steps: [{uses: some/action@v1, if: \"secrets.X == 'a'\"}]",
                "steps: [{uses: some/action@v1, with: {x: \"${{ '}}' && secrets.X }}\"}}]")) {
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

    /** 묶음 job이 위 명령·matrix·verify step을 가졌거나, 어느 job 하나가 global.logging 테스트를 정확히 그 명령으로 돈다. 건너뜀·실패 무시는 허용한 키 규칙이 막는다. */
    static boolean someJobRunsLogSafetyTests(String workflowYaml) {
        return shardJobRunsItsCommandsInOrder(workflowYaml) && shardMatrixIsContiguous(workflowYaml)
                || workflow(workflowYaml).get("jobs") instanceof Map<?, ?> jobs
                        && jobs.values().stream()
                                .anyMatch(value -> value instanceof Map<?, ?> job
                                        && !stepsRunning(job, COMMAND).isEmpty());
    }

    /** 모든 job의 actions/upload-artifact step은 continue-on-error: true를 가진다. 업로드 step이 없으면 통과한다. */
    static boolean uploadStepsNeverChangeVerdict(String workflowYaml) {
        return workflow(workflowYaml).get("jobs") instanceof Map<?, ?> jobs
                && jobs.values().stream()
                        .filter(Map.class::isInstance)
                        .map(job -> ((Map<?, ?>) job).get("steps"))
                        .filter(List.class::isInstance)
                        .flatMap(steps -> ((List<?>) steps).stream())
                        .filter(step -> step instanceof Map<?, ?> map
                                && map.get("uses") instanceof String uses
                                && uses.split("@")[0].equalsIgnoreCase("actions/upload-artifact"))
                        .allMatch(step -> Boolean.TRUE.equals(((Map<?, ?>) step).get("continue-on-error")));
    }

    /** ADR ci_lint/01 5절 8: 테스트 결과 보관이 실패해도 job 판정은 테스트 결과로만 정해진다. */
    @Test
    void 결과_업로드_실패는_job_판정을_바꾸지_않는다() throws IOException {
        assertThat(uploadStepsNeverChangeVerdict(ciWorkflow()))
                .as("모든 actions/upload-artifact step은 continue-on-error: true")
                .isTrue();
    }

    @Test
    void 업로드_step이_continue_on_error_없이_있으면_통과하지_못한다() {
        String template = """
                jobs:
                  backend-test:
                    runs-on: ubuntu-latest
                    steps:
                      - run: ./gradlew test
                      - uses: actions/upload-artifact@v7
                        %s
                """;

        assertThat(uploadStepsNeverChangeVerdict(template.formatted("continue-on-error: true")))
                .isTrue();
        for (String key : List.of("name: 보관", "continue-on-error: false", "if: always()")) {
            assertThat(uploadStepsNeverChangeVerdict(template.formatted(key)))
                    .as(key)
                    .isFalse();
        }
        assertThat(uploadStepsNeverChangeVerdict("jobs:\n  a:\n    steps:\n      - run: ./gradlew test\n"))
                .as("업로드 step이 없으면 통과한다")
                .isTrue();
    }

    /** ADR ci_lint/01 5절 7, ci_lint/02 7절 2번: backend-log-safety를 지우거나 되돌려도 로그의 개인정보 검사는 남는다. */
    @Test
    void 로그_안전_테스트를_돌리는_job이_하나는_남는다() throws IOException {
        assertThat(someJobRunsLogSafetyTests(ciWorkflow()))
                .as("%s의 묶음 명령·matrix·verify step 또는 '%s'를 돌리는 job", SHARD_JOB, COMMAND)
                .isTrue();
    }

    @Test
    void 로그_안전_테스트를_돌리는_job이_없으면_통과하지_못한다() {
        String template = """
                jobs:
                  any-job:
                    runs-on: ubuntu-latest
                    steps:
                      - run: %s
                """;

        assertThat(someJobRunsLogSafetyTests(template.formatted(COMMAND)))
                .as(COMMAND)
                .isTrue();
        assertThat(someJobRunsLogSafetyTests(validShardJobYaml())).as("묶음 job").isTrue();
        for (String command : List.of(
                "./gradlew spotlessCheck",
                "./gradlew test -x test",
                COMMAND + " || true",
                "echo \"" + COMMAND + "\"")) {
            assertThat(someJobRunsLogSafetyTests(template.formatted(command)))
                    .as(command)
                    .isFalse();
        }
        assertThat(someJobRunsLogSafetyTests(shardJobYaml(
                        "[1, 2]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(SHARD_TEST_COMMAND + " --tests 'x.*'", "backend", null),
                        step(VERIFY_COMMAND, null, "always()"))))
                .as("묶음 테스트 명령을 좁힘")
                .isFalse();
        assertThat(someJobRunsLogSafetyTests(shardJobYaml(
                        "[1, 3]",
                        step(COMPILE_COMMAND, "backend", null),
                        step(INCLUDES_COMMAND, null, null),
                        step(SHARD_TEST_COMMAND, "backend", null),
                        step(VERIFY_COMMAND, null, "always()"))))
                .as("묶음 번호가 빠짐")
                .isFalse();
    }

    /**
     * 모든 job과 step이 허용한 키만 쓰고 ubuntu-latest에서 돈다. 모르는 키는 거절한다.
     * changes, backend-test-shard, backend-test만 이름으로 정해진 키(needs, if, strategy, outputs)를 정확한 값으로 쓸 수 있다.
     * backend-test-shard와 backend-test의 needs와 if는 빠져도 안 된다(strategy는 shardMatrixIsContiguous가 요구한다).
     */
    static boolean ciWorkflowUsesOnlyAllowedShape(String workflowYaml) {
        Map<?, ?> workflow = workflow(workflowYaml);
        return hasNoneOf(workflow, "defaults", "env")
                && workflow.get("jobs") instanceof Map<?, ?> jobs
                && !jobs.isEmpty()
                && jobs.entrySet().stream()
                        .allMatch(entry -> entry.getValue() instanceof Map<?, ?> job
                                && jobUsesOnlyAllowedKeys(String.valueOf(entry.getKey()), job)
                                && "ubuntu-latest".equals(job.get("runs-on"))
                                && job.get("steps") instanceof List<?> steps
                                && steps.stream().allMatch(CiWorkflowTest::stepUsesOnlyAllowedKeys));
    }

    private static boolean jobUsesOnlyAllowedKeys(String name, Map<?, ?> job) {
        Set<String> allowed = new HashSet<>(Set.of("runs-on", "timeout-minutes", "steps"));
        switch (name) {
            case CHANGES_JOB -> allowed.add("outputs");
            case SHARD_JOB -> allowed.addAll(Set.of("needs", "if", "strategy"));
            case GATE_JOB -> allowed.addAll(Set.of("needs", "if"));
            default -> allowed.add("defaults");
        }
        return allowed.containsAll(job.keySet())
                && (!job.containsKey("defaults") || setsOnlyWorkingDirectory(job.get("defaults")))
                && (!job.containsKey("outputs")
                        || Map.of("backend", BACKEND_OUTPUT).equals(job.get("outputs")))
                && (!name.equals(SHARD_JOB) || shardJobKeysAreExact(job))
                && (!name.equals(GATE_JOB) || gateJobKeysAreExact(job));
    }

    private static boolean shardJobKeysAreExact(Map<?, ?> job) {
        return CHANGES_JOB.equals(job.get("needs"))
                && job.get("if") instanceof String condition
                && condition.strip().equals(SHARD_CONDITION)
                && (!job.containsKey("strategy") || shardStrategyHasOnlyAllowedKeys(job.get("strategy")));
    }

    private static boolean gateJobKeysAreExact(Map<?, ?> job) {
        return job.get("needs") instanceof List<?> needs
                && needs.size() == 2
                && Set.copyOf(needs).equals(Set.of(CHANGES_JOB, SHARD_JOB))
                && job.get("if") instanceof String condition
                && condition.strip().equals("always()");
    }

    private static boolean setsOnlyWorkingDirectory(Object defaults) {
        return defaults instanceof Map<?, ?> map
                && Set.of("run").containsAll(map.keySet())
                && map.get("run") instanceof Map<?, ?> run
                && Set.of("working-directory").containsAll(run.keySet());
    }

    private static boolean stepUsesOnlyAllowedKeys(Object value) {
        if (!(value instanceof Map<?, ?> step) || !STEP_KEYS.containsAll(step.keySet())) {
            return false;
        }
        String action = step.get("uses") instanceof String uses ? uses.split("@")[0].toLowerCase() : "";
        return (!step.containsKey("run") || !step.containsKey("if") || runsAlways(step.get("if")))
                && (!step.containsKey("continue-on-error") || action.equals("actions/upload-artifact"))
                && (!action.equals("actions/checkout")
                        || !step.containsKey("with")
                        || step.get("with") instanceof Map<?, ?> with
                                && Set.of("fetch-depth").containsAll(with.keySet()));
    }

    /** run step의 if는 정리용 always()만 허용한다. 다른 값은 테스트 step을 건너뛰게 할 수 있다. */
    private static boolean runsAlways(Object condition) {
        return condition instanceof String text
                && (text.strip().equals("always()") || text.strip().equals("${{ always() }}"));
    }

    /** ADR ci_lint/01 5절 2: ci.yml은 PR 검사 전용이고, 허용 목록이라 키를 더하려면 이 단언과 ADR을 함께 고친다. */
    @Test
    void 모든_job과_step은_허용한_키만_쓴다() throws IOException {
        assertThat(ciWorkflowUsesOnlyAllowedShape(ciWorkflow()))
                .as("ci.yml의 모든 job과 step. %s", ADD_KEY_GUIDE)
                .isTrue();
    }

    @Test
    void 판정을_바꾸는_키나_다른_러너나_checkout_ref가_있으면_통과하지_못한다() {
        String template = """
                %s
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
        String none = "#";
        String runner = "ubuntu-latest";
        String jobName = "timeout-minutes: 10";
        String run = "run: ./gradlew test";
        String stepName = "name: 테스트";

        assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(none, runner, jobName, run, stepName)))
                .isTrue();
        for (String top : List.of("defaults: {run: {shell: 'true {0}'}}", "env: {GRADLE_OPTS: -Dx}")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(top, runner, jobName, run, stepName)))
                    .as("최상위 %s", top)
                    .isFalse();
        }
        for (String other : List.of("self-hosted", "[self-hosted, ubuntu-latest]")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(none, other, jobName, run, stepName)))
                    .as(other)
                    .isFalse();
        }
        for (String jobKey : List.of(
                "if: false",
                "needs: first",
                "continue-on-error: true",
                "name: 백엔드 테스트",
                "strategy: {matrix: {java: [25]}}",
                "permissions: {contents: write}",
                "env: {BASH_ENV: ./skip.sh}",
                "defaults: {run: {shell: 'true {0}'}}",
                "container: alpine")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(none, runner, jobKey, run, stepName)))
                    .as("job의 %s", jobKey)
                    .isFalse();
        }
        for (String stepKey : List.of(
                "if: false",
                "if: failure()",
                "if: always() && false",
                "continue-on-error: true",
                "shell: 'true {0}'",
                "env: {BASH_ENV: ./skip.sh}")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(none, runner, jobName, run, stepKey)))
                    .as("run step의 %s", stepKey)
                    .isFalse();
        }
        assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(
                        none, runner, jobName, "uses: actions/checkout@v7", "continue-on-error: true")))
                .as("업로드가 아닌 action의 continue-on-error")
                .isFalse();
        String checkout = "uses: actions/checkout@v7";
        assertThat(ciWorkflowUsesOnlyAllowedShape(
                        template.formatted(none, runner, jobName, checkout, "with: {fetch-depth: 0}")))
                .as("checkout의 fetch-depth는 허용한다")
                .isTrue();
        assertThat(ciWorkflowUsesOnlyAllowedShape(
                        template.formatted(none, runner, jobName, checkout, "with: {ref: main}")))
                .as("checkout이 다른 커밋을 받는다")
                .isFalse();
        assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(
                        none, runner, "defaults: {run: {working-directory: frontend}}", run, stepName)))
                .as("작업 폴더 기본값은 허용한다")
                .isTrue();
    }

    @Test
    void 판정에_영향이_없는_키와_정리용_step은_통과한다() {
        String template = """
                jobs:
                  backend-test:
                    needs: [changes, backend-test-shard]
                    if: always()
                    runs-on: ubuntu-latest
                    steps:
                      %s
                      - uses: actions/checkout@v7
                      %s
                """;

        for (String step : List.of(
                "- {run: ./cleanup.sh, if: always()}",
                "- {run: ./cleanup.sh, if: '${{ always() }}'}",
                "- {run: ./cleanup.sh}",
                "- {uses: some/action@v1, if: failure()}",
                "- {uses: actions/upload-artifact@v7, continue-on-error: true}",
                "- {run: ./gradlew test, id: tests, timeout-minutes: 30}")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(template.formatted(step, step)))
                    .as(step)
                    .isTrue();
        }
    }

    private static String namedJobWorkflow(String name, String... extraLines) {
        return "jobs:\n  " + name + ":\n    runs-on: ubuntu-latest\n"
                + Arrays.stream(extraLines).map(line -> "    " + line + "\n").collect(Collectors.joining())
                + "    steps:\n      - run: echo ok\n";
    }

    /** ADR ci_lint/02 7절 2번(허용하는 키): 이름이 정해진 job에만 정확한 값으로 푼다. */
    @Test
    void 묶음_job은_정해진_needs_if_strategy만_정확한_값으로_쓸_수_있다() {
        String needs = "needs: changes";
        String condition = "if: needs.changes.outputs.backend == 'true'";
        String strategy = "strategy: {fail-fast: false, matrix: {shard: [1, 2]}}";

        assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(SHARD_JOB, needs, condition, strategy)))
                .isTrue();
        for (String extra : List.of(
                "continue-on-error: true",
                "name: 묶음",
                "defaults: {run: {working-directory: backend}}",
                "env: {A: b}",
                "container: alpine",
                "outputs: {backend: x}",
                "permissions: {contents: write}")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(SHARD_JOB, needs, condition, strategy, extra)))
                    .as(extra)
                    .isFalse();
        }
        for (String wrong : List.of(
                "needs: [changes, backend-lint]",
                "needs: backend-lint",
                "if: always()",
                "if: needs.changes.outputs.backend != 'false'",
                "if: needs.changes.outputs.backend == 'true' || true",
                "strategy: {fail-fast: true, matrix: {shard: [1, 2]}}",
                "strategy: {fail-fast: false, max-parallel: 1, matrix: {shard: [1, 2]}}",
                "strategy: {fail-fast: false, matrix: {shard: [1, 2], include: [{shard: 3}]}}")) {
            String key = wrong.substring(0, wrong.indexOf(':'));
            String[] others = List.of(needs, condition, strategy).stream()
                    .filter(line -> !line.startsWith(key + ":"))
                    .toArray(String[]::new);
            String[] lines =
                    Stream.concat(Arrays.stream(others), Stream.of(wrong)).toArray(String[]::new);
            assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(SHARD_JOB, lines)))
                    .as(wrong)
                    .isFalse();
        }
    }

    @Test
    void changes_job은_정해진_outputs만_쓰고_집계_job은_정해진_needs_if만_쓸_수_있다() {
        String outputs = "outputs: {backend: '${{ steps.detect.outputs.backend }}'}";

        assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(CHANGES_JOB, outputs)))
                .isTrue();
        for (String wrong : List.of(
                "outputs: {backend: 'true'}",
                "outputs: {backend: '${{ steps.detect.outputs.backend }}', other: x}",
                "needs: backend-lint",
                "if: always()",
                "strategy: {matrix: {shard: [1]}}",
                "continue-on-error: true")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(CHANGES_JOB, wrong)))
                    .as(wrong)
                    .isFalse();
        }

        String needs = "needs: [changes, backend-test-shard]";
        String condition = "if: always()";
        assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(GATE_JOB, needs, condition)))
                .isTrue();
        for (String wrong : List.of(
                "needs: [changes]",
                "needs: [changes, backend-test-shard, backend-lint]",
                "needs: changes",
                "if: success()",
                "if: always() && false")) {
            String key = wrong.substring(0, wrong.indexOf(':'));
            String other = key.equals("needs") ? condition : needs;
            assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(GATE_JOB, other, wrong)))
                    .as(wrong)
                    .isFalse();
        }
        for (String extra : List.of(
                "continue-on-error: true",
                "name: 백엔드 테스트",
                "strategy: {matrix: {shard: [1]}}",
                "outputs: {backend: x}")) {
            assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow(GATE_JOB, needs, condition, extra)))
                    .as(extra)
                    .isFalse();
        }
        assertThat(ciWorkflowUsesOnlyAllowedShape(namedJobWorkflow("other-job", needs)))
                .as("다른 이름의 job은 needs를 쓸 수 없다")
                .isFalse();
    }

    /** ADR ci_lint/02 7절 2번: 집계 job의 if가 빠지면 묶음이 실패할 때 건너뜀이 되고, 필수 검사는 건너뜀을 통과로 읽는다. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "  backend-test-shard:\n    needs: changes\n",
                "    if: needs.changes.outputs.backend == 'true'\n",
                "  backend-test:\n    needs: [changes, backend-test-shard]\n",
                "  backend-test:\n    needs: [changes, backend-test-shard]\n    if: always()\n"
            })
    void 묶음_job과_집계_job의_needs나_if가_빠지면_통과하지_못한다(String removed) throws IOException {
        String workflow = ciWorkflow();
        String kept = removed.substring(0, removed.lastIndexOf("\n    ") + 1);
        assertThat(workflow).as("ci.yml에 지울 줄이 있다").contains(removed);

        assertThat(ciWorkflowUsesOnlyAllowedShape(workflow.replace(removed, kept)))
                .as("지운 줄: %s", removed.substring(kept.length()).strip())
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
