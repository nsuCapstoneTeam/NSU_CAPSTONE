# ADR: PR마다 백엔드 전체 테스트를 CI에서 돌린다

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-08** (NSU-135 설계 세션)
- 관련: NSU-135, [00 backend lint in CI](00_backend_lint_in_ci.md), [logging/00](../logging/00_structured_logs_and_request_id.md) Decision 9, [backend_code_style/00](../backend_code_style/00_lombok_usage.md), [ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md)
- 변경: 2026-12-09(NSU-231)에 [02 backend test shards](02_backend_test_shards.md)가 Decision 첫 문단, 1절의 job 구성(머리 인용문과 표의 명령·`if`·`needs`·`continue-on-error`·`timeout-minutes`·checkout·결과 보관 행), 4절의 재조회 이유와 머지 직전 한계, 5절의 1·2·3·7번 단언, Consequences의 첫 항목, "뺀 것"의 두 행, 되돌리기의 마지막 항목을 바꿨다. 바뀐 곳에는 `(NSU-231로 바뀜)`을 달았다.

---

## Decision

PR과 `main` push마다 `.github/workflows/ci.yml`의 새 job `backend-test`가 `cd backend && ./gradlew test` 전체를 돌린다. 이 job을 머지 필수 검사로 지정하는 일은 `main`에서 통과를 확인한 뒤 저장소 ruleset에서 한다. (NSU-231로 바뀜) `backend-test`는 묶음 job들의 결과를 모으는 집계 job이고, 전체 테스트는 `backend-test-shard` 5개가 나눠 돈다(묶음 수는 02 1절의 matrix 목록이 정한다). 구성은 [02](02_backend_test_shards.md) 1절이 정한다.

### 1. job 구성

> (NSU-231로 바뀜) 아래 YAML은 job 하나였을 때의 구성이다. 지금 구성은 [02](02_backend_test_shards.md) 1절이다. 표에서 `(NSU-231로 바뀜)`이 붙은 행은 02를 따른다. 나머지 행(러너, 시간대, 권한·비밀값, 결과 보관의 근거)은 묶음 job에도 그대로 적용된다.

```yaml
  backend-test:
    runs-on: ubuntu-latest
    timeout-minutes: 45
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: '25'
      - uses: gradle/actions/setup-gradle@v6
      - name: 백엔드 전체 테스트
        working-directory: backend
        run: ./gradlew test
      - name: 테스트 결과 보관
        if: always()
        # 보관 실패가 테스트 판정을 바꾸지 않게 한다(ADR ci_lint/01 1절).
        continue-on-error: true
        uses: actions/upload-artifact@v7
        with:
          name: backend-test-results-${{ github.run_attempt }}
          path: |
            backend/build/test-results/test
            backend/build/reports/tests/test
          retention-days: 7
```

| 항목 | 값 | 이유 |
|---|---|---|
| check 이름 | job id `backend-test`. `name:` 키를 두지 않는다 | ruleset이 이 이름을 건다. 이름이 바뀌면 보고되지 않는 필수 검사가 생겨 모든 PR이 막힌다 |
| 명령 | (NSU-231로 바뀜) 묶음 job의 명령은 02 1절의 `./gradlew test -I scripts/ci_test_shard.init.gradle -PshardIncludes=…`다. 묶음 전체가 모든 클래스를 돈다(02 3·4절) | 묶음 명령에도 그대로다: `--tests`·`-x`·`\|\| true`를 붙이면 범위가 좁아지거나 실패가 숨는다 |
| `if`·`needs`·`continue-on-error` | (NSU-231로 바뀜) `continue-on-error`는 여전히 job에 두지 않는다. `needs`와 `if`는 02 1절이 정한 `changes`·`backend-test-shard`·`backend-test`에만 정확한 값으로 둔다. 집계 job `backend-test`는 `if: always()`와 `needs`로 묶음의 실패·취소·건너뜀을 모두 판정한다 | GitHub는 건너뛴 job을 성공으로 보고한다. `needs`를 걸면 앞 job이 실패할 때 이 검사가 건너뛰어져 통과가 된다 |
| `timeout-minutes` | (NSU-231로 바뀜) 묶음 job 25, `changes`·`backend-test` 5. 45는 묶음 하나가 전체를 도는 되돌리기(02 되돌리기)에서만 쓴다 | 로컬 전체 테스트는 20분 35초다(4803건, 2026-12-08). 첫 CI 실행 시간을 보고 조정하되 45를 넘기지 않는다. 기본값은 360분이다. (NSU-231로 바뀜: 묶음은 예상 8~10분의 2배 이상이라 25분이고, `changes`와 `backend-test`는 소스 받기가 멈춰도 5분 뒤 끝난다. 02 1절) |
| checkout | 얕은 clone(기본값). (NSU-231로 바뀜: `changes` job만 `fetch-depth: 2`다. 묶음과 `backend-test`는 기본값 그대로다.) | git 이력을 읽는 테스트가 없다 |
| 러너 | `ubuntu-latest` | public 저장소의 표준 러너는 4 vCPU, 16 GB RAM, 14 GB SSD이고 무료다. Docker가 있어 Testcontainers가 돈다 |
| 러너 시간대 | 바꾸지 않는다(UTC) | 시간대를 맞추면 시간대 결함이 숨는다 |
| 권한·비밀값 | 지금의 `permissions: contents: read`, secret 없음 | 포크 PR의 코드가 돌아도 저장소에 쓰거나 비밀값을 읽을 수 없다 |
| 결과 보관 | 항상 올림, 7일, 이름에 `run_attempt`. (NSU-231로 바뀜: 묶음마다 올리고 이름에 묶음 번호도 넣는다.) 업로드 step에만 `continue-on-error: true` | 통과한 실행의 건너뜀 건수까지 확인할 수 있다. 같은 이름으로 다시 올리면 step이 실패하므로 재실행마다 이름을 나눈다. 업로드 실패는 경고로만 남고 job 판정을 바꾸지 않는다. 테스트가 성공했는데 보관 오류로 필수 검사가 실패하면 머지가 불필요하게 막힌다 |

### 2. `main` push 실행은 취소하지 않는다

`concurrency.group`을 `ci-${{ github.event.pull_request.number || github.sha }}`로 바꾼다. `cancel-in-progress: true`는 그대로 둔다.

- 같은 PR에 push를 이어서 하면 지금처럼 이전 실행이 취소된다.
- `main` push는 커밋마다 다른 그룹이라 서로 취소하지 않는다.
- 지금 그룹은 `main` push가 모두 `refs/heads/main` 하나다. 전체 테스트처럼 긴 job은 연달아 머지하면 앞 커밋의 실행이 취소된다.

### 3. 기존 job

- `backend-lint`의 파일 검사 단계는 남긴다. Docker 없이 2분 안에 실패를 알려 준다([backend_code_style/00](../backend_code_style/00_lombok_usage.md#pr-검사ci)).
- `backend-log-safety`는 `backend-test`에 합친다([logging/00](../logging/00_structured_logs_and_request_id.md) Decision 9). 다만 이 job은 지금 머지 필수 검사라서 아래 순서를 따른다.

### 4. 머지 보호 전환 순서

저장소 ruleset "main lint required"의 필수 검사는 지금 `backend-lint`, `frontend-lint`, `backend-log-safety`다(2026-12-08 조회, bypass 없음).

1. **이 PR**: `backend-test` job을 더하고 `concurrency` 그룹을 바꾸고 `CiWorkflowTest`에 단언을 더한다. 기존 job 3개는 그대로 둔다.
2. `main`의 push 실행에서 `backend-test` 통과를 확인한다. 3단계 전에는 이 검사가 필수가 아니므로, 머지하는 쪽이 PR의 `backend-test` 통과를 직접 확인하고 머지한다. 통과를 확인한 뒤에는 머지 직전에 `main`을 한 번 더 조회한다("두 PR이 합쳐져 깨지는 것을 무엇으로 막는가" 끝의 명령).
3. **ruleset 변경**(설정 권한이 있는 사람): 필수 검사에 `backend-test`를 더하고 `backend-log-safety`를 뺀다. "머지 전에 브랜치가 최신이어야 함"은 켜지 않는다(아래 비교).
   - `backend-test`를 한 번도 받지 않은 열린 PR은 `main`을 합쳐 다시 push해야 머지할 수 있다.
   - 바꾸는 사람과 시점은 2단계 뒤에 정한다. 2026-12-12 시연 전에 바꾸면 열려 있는 시연 PR이 막히므로 시연 뒤를 권장한다.
4. **후속 PR**: `backend-log-safety` job, 그 단언, `shortcut:` 주석을 지운다. 3단계 뒤에 `main`의 `backend-test` 실행을 지켜본 다음에 만든다. 지우기 전까지는 기존 job을 유지하고, 지운 뒤에 전체 테스트가 계속 실패하면 "되돌리기"의 세 번째 행으로 복구한다.

`backend-test`가 이 PR에서 실패하면 머지하지 않는다. 실패한 테스트와 메시지를 보고하고, 이 PR에서 고칠지 다른 이슈에서 먼저 고칠지 정한다. 자동 재시도나 `@Disabled`로 덮지 않는다.

### 5. 테스트로 강제한다

`CiWorkflowTest`(`global.codestyle`)에 아래 단언을 더한다. 이 테스트는 필수 검사인 `backend-lint`에서도 돌아, ruleset을 바꾸기 전에도 `backend-test`의 판정을 건너뛰거나 바꾸는 모양이 되면 머지가 막힌다. `backend-lint` 자체가 건너뛰어지는 것은 `backend-test`가 잡는다(필수 지정 전에는 4절 2단계의 직접 확인이 막는다).

1. (NSU-231로 바뀜) `backend-test-shard`의 step들이 02 7절 2번의 명령을 정해진 순서로 돌린다(`./gradlew testClasses`, `includes`, `-I`와 `-PshardIncludes`가 붙은 `./gradlew test`, `verify`). 묶음 명령에 `--tests`, `-x`, `|| true`를 붙이면 통과하지 못한다. 바뀌기 전의 단언은 `backend-test`의 한 step이 `working-directory: backend`에서 정확히 `./gradlew test`를 돌리는 것이었다.
2. `ci.yml`의 모든 job과 step은 CI 판정과 권한에 영향을 주는 키를 쓰지 않는다. 허용 목록이라 키를 더하려면 이 단언과 ADR을 함께 고친다. `ci.yml`은 PR 검사 전용이고, 권한이 필요한 이미지 게시는 [ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md)대로 `backend-image.yml`에 둔다.
   - 최상위에 `defaults`·`env`가 없다.
   - job의 키는 `runs-on`·`timeout-minutes`·`steps`·`defaults`(`run.working-directory`만)뿐이다. check 이름을 바꾸는 `name`, `if`, `needs`, `continue-on-error`, `env`, `permissions`, `container`, `strategy`는 쓰지 않는다. `runs-on`은 `ubuntu-latest`다(self-hosted면 포크 PR의 코드가 팀 장비에서 돈다). (NSU-231로 바뀜: `outputs`(`changes`), `needs`·`if`·`strategy`(`backend-test-shard`), `needs`·`if`(`backend-test`)는 02 7절 2번이 정한 job에 정확한 값으로만 쓴다. `name`, `continue-on-error`, `env`, `permissions`, `container`와 그 밖의 job의 `if`·`needs`·`strategy`는 그대로 막는다.)
   - step의 키는 `name`·`id`·`uses`·`with`·`run`·`working-directory`·`timeout-minutes`·`if`·`continue-on-error`뿐이다. `shell`과 `env`는 쓰지 않는다.
   - `if`는 `uses` step에는 어떤 값이든 쓸 수 있다. `run` step에는 `always()`(또는 `${{ always() }}`)만 쓴다. 그 밖의 값은 테스트를 건너뛰게 할 수 있다.
   - `continue-on-error`는 `actions/upload-artifact` step만 쓴다. `run` step과 다른 action은 쓰지 않는다.
   - `actions/checkout`의 `with`는 `fetch-depth`만 쓴다. `ref`는 다른 커밋을 검사하게 한다.
3. (NSU-231로 바뀜) `timeout-minutes`가 숫자이고 `changes`·`backend-test`는 1 이상 5 이하, `backend-test-shard`는 1 이상 25 이하다.
4. `pull_request`에는 하위 키가 없고(`paths`·`branches`·`types` 등), `push`는 `branches: [main]`뿐이며, `pull_request_target`은 없다. 경로 필터가 붙으면 일부 PR에서 테스트가 돌지 않는다.
5. 최상위 `concurrency.group`이 위 2절의 문자열이고, 어느 job에도 자체 `concurrency`가 없다.
6. 최상위 `permissions`는 `contents: read`뿐이고, 파싱한 YAML의 문자열 값에서 Actions 표현식(`${{`부터 다음 `}}`까지, 작은따옴표 문자열 안의 `}}`는 건너뛰고, `}}`가 없으면 문자열 끝까지) 안에 `secrets` 컨텍스트 참조가 없다. `if` 값은 `${{ }}` 없이도 표현식이라 전체를 본다. YAML 주석과 표현식 밖의 글자(`run: echo "no secrets"`)는 보지 않는다.
7. 어느 job 하나가 `./gradlew test` 전체나 `global.logging` 필터를 정확히 그 명령으로 돌린다. 건너뜀·실패 무시는 2번이 모든 job에 이미 막는다. 로그의 개인정보 검사가 사라지지 않게 하는 단언이라 4절 4단계와 ruleset을 바꾼 뒤의 되돌리기에서도 남긴다. (NSU-231로 바뀜: '`./gradlew test` 전체' 갈래는 '`backend-test-shard`가 02 7절 2번의 명령, matrix, `verify` step을 가진다'로 바뀐다. `global.logging` 필터 갈래는 그대로다.)
8. 모든 `actions/upload-artifact` step은 `continue-on-error: true`를 가진다(업로드 step이 없으면 통과). 결과 보관이 실패해도 `backend-test`의 판정은 테스트 결과로만 정해진다.

경계: 이 단언은 workflow 파일의 키 모양과 필수 명령(전체 테스트, 파일 검사 테스트, 로그 안전 테스트)만 본다. `backend-test` 앞이나 다른 job에 `run` step을 더하는 것도 그 명령이 판정을 바꾸는지는 PR 리뷰가 본다. 다른 step의 명령을 바꾸거나 더하는 것(`$GITHUB_ENV` 조작 포함)과 이 테스트 자체를 고치는 것도 PR 리뷰가 본다. 이런 우회는 형태가 끝없고 테스트를 고치면 그만이라 단언을 더 늘리지 않는다. 이 테스트를 돌리는 job이 모두 아무것도 실행하지 않게 되면(예: 최상위 `defaults.run.shell` 바꾸기) 테스트 자체가 돌지 않으므로, 그런 변경도 PR 리뷰가 본다. ruleset 설정, `build.gradle`의 `test` 설정(필터, `ignoreFailures`), 테스트의 `@Disabled`로 범위가 줄어드는 것은 PR 리뷰가 본다. 지금은 Gradle build cache를 켜지 않아 CI가 매번 테스트를 실행한다. 켜는 PR은 지난 결과를 재사용해 테스트가 빠지지 않는지 함께 본다.

구현 주의: 테스트가 쓰는 SnakeYAML은 `on:` 키를 문자열이 아니라 Boolean `true`로 읽는다.

### 6. 함께 고칠 문서

- 설계 커밋: [00](00_backend_lint_in_ci.md)의 `concurrency` 행과 "뺀 것" 표.
- 구현 커밋: "PR마다 자동으로 돌리는 CI가 없다(NSU-135)"라고 적은 `event_partner_profile/00`, `event_management/01`, `docs/api/05_event_partner_profile.md`, `ProfileRegionMigrationIntegrationTest`의 javadoc. 전체 테스트 CI를 "Todo"라고 적은 `backend_code_style/00`.
- 후속 PR: 같은 문장이 있는 `docs/api/09_artist_profile.md`, `logging/00`의 Decision 9, `backend/README.md`의 CI 설명. 2026-12-08에 열린 PR(#362, #371, #372)이 이 파일들을 고치고 있다. `docs/runbook/demo_deployment.md`의 CI 설명(2026-12-03 기준)도 같다.
- `backend-log-safety`를 지우는 후속 PR: 그 job 이름을 적은 `logging/01`과 `ServerErrorExceptionLogTest`의 javadoc.

## Context

- 머지 직전의 전체 테스트를 개발자 컴퓨터에서 순번을 정해 돌린다. 1회 15~21분이라 대기 PR이 5개면 1시간 30분이 넘는다.
- 같은 컴퓨터의 다른 프로세스가 `127.0.0.1` 포트를 잡으면 테스트 컨테이너 접속을 가로채 거짓 실패가 난다(NSU-204).
- 2026-12-08 사용자가 전체 테스트를 CI에서 돌리기로 확정했다.
- 지금 CI의 backend job은 `backend-lint`(약 1.5분, 파일 검사 테스트)와 `backend-log-safety`(약 4.5분, `global.logging` 테스트)뿐이다.
- `pull_request` 실행은 PR head와 base를 합친 커밋에서 돈다. base가 움직여도 PR에 push가 없으면 다시 돌지 않는다. 재실행도 처음과 같은 커밋을 검사한다([GitHub 문서](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs)).
- 각자 통과한 두 PR이 합쳐져 `main`이 깨진 사례가 있었다(NSU-132: 문서 테스트와 새 컨트롤러가 같은 날 따로 머지됨).
- CI에서 결과가 달라질 수 있는 곳(첫 실행에서 확인한다)
  - 시간 단언: `CommentConcurrencyIntegrationTest`의 3초 뒤 503, `SignupSendRedisFailureIntegrationTest`의 400ms 마감, `RecommendationApiIntegrationTest`의 격리 수준 2건
  - 러너가 UTC이고 코어가 4개다.
  - 시드 jar 테스트의 가짜 터미널(`pty`)은 macOS와 Linux의 동작이 다를 수 있다.
  - 비밀값과 `.env`는 필요 없다. 테스트가 필요한 환경 변수를 스스로 넣는다.

## Rationale

### `backend-log-safety`를 언제 합치는가

| 관점 | 두 단계(선택) | 이 PR에서 삭제하고 머지 순간에 ruleset 교체 | 대표 job으로 남김(`needs: backend-test` 결과를 전달) |
|---|---|---|---|
| 정확성 | 필수 검사가 끊기지 않는다 | 교체와 머지의 순서가 어긋나면 모든 PR이 막히거나 검사가 필수에서 빠진다 | 이름은 로그 안전인데 전체 테스트를 대표한다 |
| 보안 | 로그의 개인정보 검사가 계속 필수다 | 교체 틈에 필수에서 빠질 수 있다 | 계속 필수다 |
| 성능(CI 시간) | 로그 테스트가 한 번 더 돈다. 병렬 job이라 전체 대기는 늘지 않고 비용은 없다 | 중복이 없다 | 중복이 없다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 후속 PR이 하나 늘어난다 | 설정 변경과 머지를 같은 순간에 맞춰야 한다 | 대표 job을 나중에 정리해야 한다 |
| 사용자 경험 | 열린 PR이 바로 막히지 않는다 | 열린 PR이 모두 새 검사를 받아야 한다 | 전체 테스트가 안정되기 전에 필수가 되어 간헐 실패가 머지를 막는다 |
| 구현량 | 작다 + 후속 PR | 작다 | 작다 |

### `main` push의 `concurrency`

| 관점 | SHA별 그룹(선택) | PR만 취소(`cancel-in-progress`에 식) | 지금대로 |
|---|---|---|---|
| 정확성 | `main`의 모든 커밋을 검사한다 | 대기 중인 실행은 새 실행이 대체해 중간 커밋이 빠진다 | 연달아 머지하면 앞 커밋의 검사가 취소된다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 커밋마다 바로 시작한다 | 앞 실행이 끝나야 시작한다 | 실행 수가 가장 적다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(머지가 잦을 때) | 지연이 없다 | 대기열이 밀린다 | 검사가 더 많이 취소된다 |
| 운영 부담 | 한 줄 | 한 줄 | 없음 |
| 사용자 경험 | 어느 머지가 깨뜨렸는지 바로 보인다 | 일부만 보인다 | 일부만 보인다 |
| 구현량 | 같다 | 같다 | 없음 |

### 두 PR이 합쳐져 깨지는 것을 무엇으로 막는가

| 관점 | 필요할 때만 `main`을 합치고 `main` 실행을 확인(선택) | ruleset "최신 브랜치 요구" | merge queue |
|---|---|---|---|
| 정확성 | 머지하는 쪽이 절차를 지키면 머지 전에 잡는다. 놓치면 `main` 실행이 잡는다 | 머지 전에 항상 잡는다 | 머지 전에 항상 잡는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(머지 대기) | `main`에 `frontend/` 밖의 새 커밋이 없으면 대기가 없다 | 머지할 때마다 다른 PR을 갱신해 하나씩 다시 검사한다 | 대기열이 합친 상태를 자동으로 검사한다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(PR이 많을 때) | backend PR이 몰리면 머지가 하나씩 이어진다 | PR 수만큼 직렬이 된다 | 가장 좋다 |
| 운영 부담 | 절차를 지켜야 한다 | 설정 한 번 | `merge_group` 트리거와 설정을 더하고 머지 방법이 바뀐다 |
| 사용자 경험 | 팀원 PR을 갱신하라고 강제하지 않는다 | 팀원이 머지마다 브랜치를 갱신한다 | 팀원이 새 흐름을 익혀야 한다 |
| 구현량 | 없음 | 설정 | 설정 + workflow |

"필요할 때"는 PR head에 없는 `main` 커밋 중에 `frontend/` 밖을 바꾼 것이 있는 경우다. 아래 명령이 한 줄이라도 내면 `main`을 PR에 합치고, 새 head의 `backend-test` 통과를 확인한 뒤 머지한다. 이 조회는 두 번 한다. PR을 처음 검사하기 전, 그리고 `backend-test` 통과를 확인한 직후(머지 직전)다.

```bash
git fetch origin
git log --oneline <PR head>..origin/main -- ':/' ':(top,exclude)frontend'
```

- 머지 직전에 다시 조회하는 이유: 검사 1회가 약 32분이라 그 사이 다른 PR이 먼저 머지될 수 있다. ruleset이 "머지 전에 브랜치가 최신이어야 함"을 요구하지 않으므로, 앞서 `main`을 합쳐 받은 통과 결과만으로도 머지 조건이 채워진다. 통과를 확인한 직후 같은 명령을 다시 돌려 비어 있을 때만 머지한다. 한 줄이라도 있으면 `main`을 합치고 새 통과를 기다린 뒤 또 조회한다. (NSU-231로 바뀜) backend를 바꾼 PR의 검사 1회는 묶음 병렬로 8~10분이 될 것으로 예상한다(02, 계산값). 시간이 줄어도 재조회 규칙은 그대로다.
- 이 재조회와 머지 사이(몇 초)에 들어오는 커밋은 막지 못한다. 그것은 `main`의 push 실행이 잡는다. (NSU-231로 바뀜) `backend-test`가 건너뛰어진 프론트 PR은 이 재조회를 [02 backend test shards](02_backend_test_shards.md) 8절 5번의 마지막 단계로 둔다. 거기서는 `main` tip의 push 실행 성공을 기다린 뒤 원격 `main`을 다시 읽고, 판정에 쓴 SHA와 같을 때만 머지한다.
- CI 실행 시각을 기준으로 삼지 않는다. 재실행은 처음과 같은 커밋을 검사하므로, 방금 통과한 실행도 그 뒤의 `main` 변경을 보지 않았을 수 있다.
- 테스트가 읽는 파일을 목록으로 관리하지 않고 `frontend/`만 뺀다. 테스트는 `backend/` 밖의 `docs/runbook/`, `docs/adr/artist_trust_architecture/09_reliability_decay_gamma.md`, `.github/workflows/ci.yml`도 읽는다. `frontend/`를 읽는 backend 테스트와 `backend/scripts` 테스트는 없다.
- 2026-12-08 기준 최근 `main` 커밋 80개 중 23개가 `frontend/`만 바꿨고 7개가 문서·루트 파일만 바꿨다. `frontend/`는 빼는 효과가 크고, 문서까지 목록으로 가려 얻는 효과는 작다.
- 이 조건이 놓친 것은 `main`의 push 실행이 잡는다. 그 실행이 실패하면 다음 머지를 멈추고 먼저 고친다.

merge queue는 organization의 public 저장소에서 쓸 수 있다. 머지가 계속 잦거나 합친 뒤 깨지는 일이 생기면 다시 본다.

### 테스트 결과 보관

| 관점 | 항상 올림(선택) | 실패할 때만 올리고 건수 요약 step 추가 |
|---|---|---|
| 정확성 | 통과한 실행의 건너뜀 건수도 확인할 수 있다 | 요약 step이 건수를 보여 준다 |
| 보안 | 비밀값 없는 job의 가짜 데이터만 담긴다. 공개 저장소라 로그인한 누구나 받을 수 있다 | 같은 내용이고 노출 횟수가 적다 |
| 성능 | 실행마다 업로드 시간이 든다 | 거의 없다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 테스트가 늘면 파일이 커진다(7일 뒤 삭제) | 영향이 작다 |
| 운영 부담 | 스크립트가 없다 | 요약 스크립트가 깨지면 필수 검사가 실패한다 |
| 사용자 경험 | 파일을 내려받아 `index.html`을 연다 | 실행 화면에서 바로 본다 |
| 구현량 | 작다 | 조금 크다 |

## Consequences

- (NSU-231로 바뀜) `frontend/`만 바꾼 PR은 전체 테스트를 건너뛴다(02). 문서만 바꾼 PR에는 전체 테스트가 돈다. 검사가 끝나기를 기다리는 머지 절차에서는 그런 PR이 늦어진다.
- NSU-135의 "실패한 PR은 머지할 수 없다"는 4절 3단계 뒤에 충족된다. 이슈는 4단계 후속 PR(`backend-log-safety` 삭제와 6절의 남은 문서)까지 끝난 뒤 닫는다.
- `backend-test`가 `main`에서 통과하면 개발자 컴퓨터의 전체 테스트 순번은 없앤다.
- backend를 바꾼 PR이 여러 개 대기하면 머지는 여전히 하나씩 이어지고, PR마다 CI 1회를 기다린다. 없어지는 것은 개발자 컴퓨터의 점유와 거짓 실패다.
- 머지 직전에 `main`을 다시 조회하므로, 통과를 기다리는 사이 다른 PR이 먼저 머지되면 합치고 검사를 한 번 더 기다린다. PR이 몰릴수록 대기가 길어진다.
- `backend-log-safety` job을 지운 뒤 전체 테스트가 계속 실패하면 복구에 설정 권한자의 ruleset 편집이 필요하다("되돌리기"). 그래서 삭제는 ruleset을 바꾼 뒤 `main` 실행을 지켜본 다음으로 미룬다.

## 뺀 것

| 뺀 것 | 이유 | 다시 볼 시점 |
|---|---|---|
| 경로 필터(문서·frontend만 바뀐 PR 건너뛰기) | 이슈 AC가 "PR마다"다. 테스트가 `docs/runbook`을 읽는다. 필터에 걸린 필수 검사는 대기로 남아 머지를 막는다. (NSU-231로 바뀜) `frontend/`만 바꾼 PR은 job 안의 판정으로 건너뛴다(02 2절). 워크플로 경로 필터와 문서만 바꾼 PR 건너뛰기는 그대로 뺀다 | NSU-231에서 frontend 전용만 풀었다 |
| 자동 재시도 | 간헐 실패를 숨긴다 | 없음 |
| 테스트 병렬 실행·job 분할 | CI 실행 시간을 아직 재지 않았다. `build.gradle`은 열린 PR(#371)이 고치고 있다. (NSU-231로 바뀜) 첫 실행이 28~32분이라 02가 job 분할을 했다. 한 JVM 안의 병렬 실행은 02의 "뺀 것"에 있다 | 02가 적용했다 |
| Docker 이미지 캐시 | 이미지 받는 시간을 아직 재지 않았다 | 받는 시간이 크게 나올 때 |
| merge queue·"최신 브랜치 요구" | 위 비교 | 2026-12-12 시연 뒤 |
| 검사한 base SHA를 실행 로그에서 읽어 비교 | 합치는 횟수는 줄지만, 로그의 `Merge <head> into <base>` 문장 형식에 의존한다 | 재검사 대기가 실제로 잦을 때 |
| 이미지 빌드·배포 workflow(ADR-006) | NSU-150·151·152의 범위다 | 해당 이슈 |

## 재사용

- job의 앞 3 step은 `backend-log-safety`와 같다. 새 action은 공식 `actions/upload-artifact` 하나다.
- `CiWorkflowTest`의 YAML 읽기와 `jobRunsCommand`를 그대로 쓴다.

## 되돌리기

어느 단계에서 되돌려도 `global.logging` 테스트를 돌리는 필수 검사가 하나는 남아야 한다. 이 테스트는 로그에 개인정보가 새지 않는지 본다.

| 되돌리는 시점 | 순서 |
|---|---|
| ruleset 변경 전(4절 3단계 전) | 이 PR을 되돌린다. 기존 `backend-log-safety` job, 단언, 필수 검사가 그대로다 |
| ruleset 변경 뒤, `backend-log-safety` job이 남아 있을 때 | ① ruleset 편집 한 번으로 `backend-log-safety`를 넣고 `backend-test`를 뺀다 ② `backend-test` job과 그 단언을 지운다 |
| `backend-log-safety` job을 지운 뒤 | 전체 테스트가 모든 PR에서 계속 실패하면 복구 PR도 필수 검사 `backend-test`를 통과하지 못한다. 그래서 설정 권한자가 필수 검사를 먼저 바꾸는 순서로 한다. ① `backend-log-safety` job과 그 단언을 되살리는 복구 PR을 연다. 이 PR에서 `backend-log-safety`가 통과한 것을 확인한다(`backend-test`는 실패해도 된다) ② 설정 권한자가 ruleset 편집 한 번으로 `backend-log-safety`를 넣고 `backend-test`를 뺀다 ③ 복구 PR을 머지하고 `main`에서 통과를 확인한다. 복구가 `main`에 들어가기 전에는 다른 열린 PR에 `backend-log-safety` 결과가 없어 머지할 수 없다. 머지한 뒤 각 PR이 `main`을 합친다 ④ 전체 테스트 실패를 고친 뒤 4절 3단계부터 다시 한다. 이 결정을 접으려면 `backend-test` job과 그 단언을 지운다 |

- ruleset에서 빼기 전에 job을 지우면 보고되지 않는 검사 때문에 모든 PR이 막힌다.
- ruleset을 바꾼 뒤의 되돌리기에서는 5절 7번 단언을 지우지 않는다.
- `concurrency` 그룹을 `github.ref`로 되돌리고, 머지 절차를 이미 바꿨으면 로컬 전체 테스트로 돌아간다.
- (NSU-231로 바뀜) 위 표의 "`backend-test` job과 그 단언을 지운다"는 `changes`, `backend-test-shard`, `backend-test` 세 종류의 job과 02의 스크립트·단언을 함께 지운다는 뜻이다. job 하나로 돌아가는 방법은 02 "되돌리기"에 있다.
