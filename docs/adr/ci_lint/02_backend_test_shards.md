# ADR: backend 전체 테스트를 5개 묶음으로 나눠 동시에 돌리고, 프론트만 바꾼 PR은 건너뛴다

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-09** (NSU-231 설계 세션)
- 변경: 2026-12-10 첫 CI 실행(4묶음, 11분 59초) 뒤 묶음을 4개에서 5개로 올리고 가중치 표를 갱신했다(Context의 '첫 CI 실행', Rationale의 '묶음 수')
- 변경: 2026-12-11 PR #400 리뷰(강석윤 님)를 반영했다. ruleset이 아직 `backend-test`를 강제하지 않는다는 점을 Decision과 1절 표에 적고, `verify` (b)·(d)가 상속한 테스트를 보게 하고, 전제를 지키는 테스트가 Java 주석을 보지 않게 했다
- 변경: 2026-12-11 [03 test discovery check](03_test_discovery_check.md)이 '테스트가 있는 클래스' 판정을 JUnit 발견 결과 대조로 바꿨다. 바뀐 곳은 1절 YAML의 컴파일 step과 묶음 test step, 3절 4·5번, 4절의 층 표 ① 행·`verify`의 확인 목록·(b)·(c)·(d)·'알려진 한계'·'후속'·'건수', 6절의 요약 표와 가중치 갱신 전 확인, 7절 1번의 `includes`·`verify` 시험과 2번의 명령, Consequences의 거짓 실패 항목, '뺀 것'의 classpath 조상 행, 재사용의 `zipfile`이다. 바뀐 곳에는 `(ADR 03으로 바뀜)`을 달았다.
- 위험도: MEDIUM (CI 구조 변경. 운영 코드, API, DB 변경 없음)
- 관련: NSU-231(GitHub #396), [01 backend full test in CI](01_backend_full_test_in_ci.md)(이 ADR이 01의 1절 job 구성과 5절 단언 일부를 바꾼다), [00 backend lint in CI](00_backend_lint_in_ci.md), NSU-232(테스트 컨테이너 한 번만 띄우기와 DB 메모리 디스크, 후속), NSU-135(ruleset 교체, 별도 결정)

---

## Decision

PR의 `backend-test`(28~32분)를 세 종류의 job으로 나눈다. 머지할 때 보는 검사 이름 `backend-test`는 그대로이고, 테스트는 하나도 빼지 않는다. 지금 ruleset은 `backend-test`를 필수로 걸지 않는다(NSU-135 전). 그래서 묶음이 실패해도 GitHub가 머지를 자동으로 막지 않는다. 그때까지 머지 담당자가 `gh pr checks`에서 `backend-test` 통과를 직접 확인하고, 묶음을 건너뛴 PR은 8절 5번의 네 단계도 따른다(5절). 예상 시간은 약 9분이다(5묶음의 계산값). 실측은 4묶음으로 돈 첫 실행이 11분 59초, 5묶음으로 돈 실행 네 번이 8분 49초, 10분 9초, 9분 37초, 11분 48초였다. 가장 느린 묶음은 늘 `DemoRoundSeedJarIntegrationTest`(한 클래스 279~426초)가 든 묶음이라, 러너가 느리면 10분을 넘는다. 근거는 Context의 '묶음 계산'과 '준비 시간'이다.

| job | 하는 일 | 도는 때 |
|---|---|---|
| `changes` | 이 PR이 `frontend/`만 바꿨는지 판정해 `backend` 값(`true` 또는 `false`)을 낸다 | 항상 |
| `backend-test-shard` | 테스트 클래스를 5묶음으로 나눠 묶음마다 서버 한 대에서 동시에 돌린다 | `backend`가 `true`일 때 |
| `backend-test` | 위 두 job의 결과를 모아 한 번 보고한다. 머지할 때 보는 검사 이름이다(ruleset 필수 지정은 NSU-135 전이라 지금은 머지 담당자가 직접 확인한다) | 항상(`if: always()`) |

결정은 여섯 가지다.

1. `pull_request`에서 바뀐 경로가 모두 `frontend/` 아래이면 묶음을 건너뛰고 `backend-test`는 성공으로 보고한다. 그 밖은 모두 전체를 돈다. 판정이 불확실해도, `main` push여도, 문서만 바꿨어도 전체를 돈다.
2. 묶음은 컴파일된 테스트 클래스를 가중치(실측 초)로 균형 맞춰 나눈다. 새 테스트 클래스는 자동으로 어느 한 묶음에 들어간다.
3. 빠진 테스트가 없음을 세 겹으로 확인한다. 나누는 방식이 구성상 보장하고, 묶음마다 CI가 클래스 건수(중첩 테스트 클래스 포함)를 확인하고, 워크플로 테스트가 matrix 모양을 지킨다.
4. `backend-test`는 정해진 두 경우에만 성공이다. 묶음이 하나라도 실패하거나 취소되면 실패다.
5. `main` push는 항상 전체를 돈다.
6. `backend-lint`, `backend-log-safety`, `frontend-lint`, `concurrency`, 권한은 바꾸지 않는다.

NSU-231의 완료 조건과 이 문서의 대응은 아래와 같다.

| 완료 조건 | 이 문서 |
|---|---|
| 프론트만 바꾼 PR은 테스트를 돌리지 않고 `backend-test`가 통과한다 | 2절, 5절 표의 둘째 줄 |
| 그 밖의 PR은 전체를 돌고, CI가 건수로 누락이 없음을 확인한다 | 3절, 4절. 여기서 건수는 클래스 건수다. 테스트 건수는 보고만 한다(4절) |
| 묶음이 하나라도 실패하거나 취소되면 `backend-test`가 실패한다 | 5절 |
| 첫 실행 시간을 재서 PR 본문에 적는다 | 마지막 절 '첫 CI 실행 기록' |

### 1. job 구성

> (ADR 03으로 바뀜) 묶음 job의 컴파일 step은 이름이 '테스트 클래스 컴파일과 발견'이고, 명령이 `./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle`이다. 묶음 test step의 명령은 `./gradlew test -I scripts/ci_test_shard.init.gradle -I scripts/ci_test_discovery.init.gradle -PshardIncludes=build/ci-shard/includes.txt`이고, 바로 다음 step이 `verify`다([03](03_test_discovery_check.md) 2절). 아래 YAML의 나머지는 그대로다.

```yaml
  changes:
    runs-on: ubuntu-latest
    timeout-minutes: 5
    outputs:
      backend: ${{ steps.detect.outputs.backend }}
    steps:
      - uses: actions/checkout@v7
        with:
          fetch-depth: 2
      - name: backend 테스트가 필요한 변경인지 판정
        id: detect
        run: >-
          python3 backend/scripts/ci_test_shards.py changes
          --event '${{ github.event_name }}'
          --head-sha '${{ github.event.pull_request.head.sha }}'

  backend-test-shard:
    needs: changes
    if: needs.changes.outputs.backend == 'true'
    runs-on: ubuntu-latest
    timeout-minutes: 25
    strategy:
      fail-fast: false
      matrix:
        shard: [1, 2, 3, 4, 5]
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: '25'
      - uses: gradle/actions/setup-gradle@v6
      - name: 테스트 클래스 컴파일
        working-directory: backend
        run: ./gradlew testClasses
      - name: 이 묶음의 테스트 클래스 정하기
        run: python3 backend/scripts/ci_test_shards.py includes --shard ${{ matrix.shard }} --of ${{ strategy.job-total }}
      - name: 백엔드 테스트 묶음 ${{ matrix.shard }}
        working-directory: backend
        run: ./gradlew test -I scripts/ci_test_shard.init.gradle -PshardIncludes=build/ci-shard/includes.txt
      - name: 묶음 검증과 요약
        if: always()
        run: python3 backend/scripts/ci_test_shards.py verify --shard ${{ matrix.shard }} --of ${{ strategy.job-total }}
      - name: 테스트 결과 보관
        if: always()
        # 보관 실패가 테스트 판정을 바꾸지 않게 한다(ADR ci_lint/01 1절).
        continue-on-error: true
        uses: actions/upload-artifact@v7
        with:
          name: backend-test-results-shard-${{ matrix.shard }}-${{ github.run_attempt }}
          path: |
            backend/build/test-results/test
            backend/build/reports/tests/test
            backend/build/ci-shard
          retention-days: 7

  backend-test:
    needs: [changes, backend-test-shard]
    if: always()
    runs-on: ubuntu-latest
    timeout-minutes: 5
    steps:
      - uses: actions/checkout@v7
      - name: 필수 검사 판정
        run: >-
          python3 backend/scripts/ci_test_shards.py gate
          --changes '${{ needs.changes.result }}'
          --backend '${{ needs.changes.outputs.backend }}'
          --shards '${{ needs.backend-test-shard.result }}'
```

| 항목 | 값 | 이유 |
|---|---|---|
| check 이름 | 집계 job의 id가 `backend-test`이고 `name:` 키가 없다 | 01과 같다. NSU-135에서 ruleset이 이 이름을 필수로 걸 예정이다. 그 전에는 머지 담당자가 이 이름의 통과를 직접 확인한다(5절, 8절 5번). 이름이 바뀌면 보고되지 않는 필수 검사가 생긴다 |
| 묶음 job 이름 | `backend-test-shard` (화면에는 `backend-test-shard (1)`부터 `(5)`) | 머지할 때 보는 검사 이름 `backend-test`와 겹치지 않는다 |
| `fail-fast` | `false` | 묶음 하나가 실패해도 나머지가 끝까지 돌아 실패한 테스트를 한 번에 본다. 취소된 묶음은 결과 파일이 없다 |
| 시간 제한 | `changes` 5분, 묶음 25분, `backend-test` 5분 | 묶음은 예상(약 9분)의 2배 이상이다. `backend-test`는 소스 받기가 멈춰도 5분 뒤 끝난다 |
| `concurrency`, 권한 | 01 그대로(PR 번호 단위로 이전 실행 취소, `permissions: contents: read`) | 바꾸지 않는다. PR 파일 목록 API를 쓰지 않으므로 권한을 늘리지 않는다 |
| 결과 보관 | 묶음마다 `backend-test-results-shard-<번호>-<시도>`, 7일. `continue-on-error: true`는 업로드 step에만 | 같은 이름으로 올리면 step이 실패하므로 묶음과 재실행마다 이름을 나눈다. 테스트가 성공했는데 보관 오류로 `backend-test`가 실패하지 않게 한다 |
| 묶음 job의 `defaults` | 두지 않는다. Gradle 명령만 `working-directory: backend`다 | 파이썬 스크립트는 저장소 루트에서 부르고, 기본 경로는 스크립트 위치에서 구한다 |

### 2. 프론트만 바꾼 PR을 알아내는 방법 (`changes`)

`changes`는 `backend=false`를 내는 조건을 하나로 좁히고, 그 밖은 모두 `true`(전체 실행)로 둔다. 판정이 틀렸을 때 잃는 것이 CI 시간뿐이어야 하기 때문이다.

`backend=false`는 아래 세 조건을 모두 만족할 때만 나온다.

1. 이벤트가 `pull_request`다.
2. 체크아웃한 커밋(`HEAD`)의 부모가 정확히 둘이고(`git rev-list --parents -n 1 HEAD`), 두 번째 부모가 `--head-sha`(`github.event.pull_request.head.sha`)와 같다. 이 값이 맞아야 `HEAD`가 방금 push한 PR head와 base를 합친 커밋이라고 볼 수 있다.
3. `git diff --no-renames --name-only -z HEAD^1 HEAD`가 돌려준 경로가 하나 이상이고, 모두 `frontend/`로 시작한다.

- `HEAD^1`은 base다. 그래서 PR이 base 대비 바꾼 파일만 나온다. base에서 움직인 `main`의 다른 변경은 섞이지 않는다.
- `--no-renames`는 `backend/`에서 `frontend/`로 옮긴 파일의 옛 경로가 빠지지 않게 한다. `-z`는 한글 경로가 따옴표로 감싸져 `frontend/`로 시작하지 않는 문자열로 읽히는 일을 막는다.
- 그 밖은 모두 `true`다: `push`(`main`), `pull_request`가 아닌 이벤트, 부모 수나 sha가 기대와 다름, git 명령 오류, 바뀐 파일 없음. 판정 중 예외가 나도 `true`를 내고 이유를 요약에 쓴다. 스크립트 문법 오류나 파이썬 실행 불가는 job 실패로 드러나 `backend-test`가 실패한다.
- 요약(`$GITHUB_STEP_SUMMARY`)에 `backend` 값과 이유(바뀐 파일 수, 첫 `frontend/` 밖 경로 또는 `true`로 둔 사유)를 쓴다.
- 문서만 바꾼 PR은 건너뛰지 않는다. `backend/build.gradle`의 `test` 입력에 `docs/runbook/**`, `.env.example`, `.github/workflows/ci.yml`이 있고 테스트가 `docs/adr`의 파일도 읽는다(01).
- 외부 action과 `gh api`를 쓰지 않는다. `git`과 파이썬 표준 라이브러리뿐이다.

이 건너뛰기는 'backend 테스트가 `frontend/`의 파일을 읽지 않는다'는 전제 위에 있다. 2026-12-09에 `backend/src/main`, `backend/src/test`, `backend/build.gradle`을 검색해 `frontend/` 경로를 읽는 곳이 없음을 확인했다. 이 전제는 테스트 하나로 지킨다(7절 3번).

### 3. 묶음을 나누는 방법

묶음은 최상위 테스트 클래스 단위로 나눈다. 중첩 클래스(`Outer$Inner`, `@Nested`)는 바깥 클래스를 따라간다. 클래스 안의 테스트를 쪼개지 않으므로 클래스 안에서 일부만 빠질 수 없다.

1. **나눌 대상**: `./gradlew testClasses` 뒤 `backend/build/classes/java/test`의 `.class` 파일이다. `build.gradle`이 `test` 작업의 클래스 폴더를 바꾸지 않으므로 Gradle이 실행 후보로 보는 집합과 같다. `module-info`와 `package-info`는 뺀다. 이 폴더에서 `$`가 없는 최상위 클래스의 집합을 U라 부른다(2026-12-09 현재 563개: 테스트가 있는 492개와 보조 클래스 71개). 테스트가 없는 보조 클래스도 함께 나눈다. 상속으로 테스트를 가져오는 클래스를 소스 검색이 놓쳐도 빠지지 않게 하려는 것이다.
2. **무게**: 가중치 파일 `backend/scripts/ci_test_weights.txt`에 있으면 그 초를 쓴다. 없으면 이름 기본값이다(`…IntegrationTest`로 끝나면 2.2초, 아니면 0.5초). 파일에는 반올림 전 10초 이상 걸린 클래스를 `<클래스 전체 이름> <초>`로 둔다(첫 구현 때 22개·합계 1,020초, 첫 CI 실행 뒤 갱신해 31개). 초는 정수로 반올림해 쓴다.
3. **배정**: 무거운 클래스부터 가장 가벼운 묶음에 넣는다(탐욕법). 무게가 같으면 클래스 전체 이름의 문자 코드 순으로 먼저 넣고, 가장 가벼운 묶음이 둘 이상이면 번호가 작은 묶음에 넣는다. 무게는 0.1초 단위 정수로 계산한다(2.2초는 22, 표의 초는 10배). 소수로 계산하면 같은 합의 동률이 계산 순서에 따라 달라질 수 있다. 입력이 같으면 결과가 같으므로 묶음마다 따로 계산해도 같은 표가 나온다.
4. **`includes` 명령**: 먼저 소스에서 독립적으로 찾은 '테스트가 있는 클래스'(4절 (b)의 ① 소스 규칙)가 모두 컴파일 결과 목록 U에 있는지 확인한다(없으면 실패하고 빠진 클래스를 보여 준다). 이 확인이 없으면 클래스를 모으는 코드가 한 클래스를 놓쳤을 때 그 클래스는 어느 묶음에도 배정되지 않고, 4절 (b)는 배정한 클래스만 보므로 아무 확인에도 걸리지 않는다. 그다음 N개 묶음 전체를 계산해 'U의 모든 클래스와 모든 `.class` 파일(중첩 클래스 포함)이 정확히 한 묶음의 패턴에 걸린다'를 확인하고(아니면 실패. 패턴은 Ant식으로 읽는다: `*`는 `/`를 뺀 모든 문자), 이 묶음의 Gradle include 패턴(`<경로>/Foo.class`와 `<경로>/Foo$*.class`)을 `backend/build/ci-shard/includes.txt`에, 배정한 클래스 이름을 `backend/build/ci-shard/assigned.txt`에 쓴다. (ADR 03으로 바뀜: 앞의 소스 확인은 지웠다. 그 자리에서 JUnit 발견 결과를 검사한다(03 3절의 D1·D3~D6). 묶음 계산, 불변식 검사, 두 파일 쓰기는 그대로다.)
5. **init script**: `backend/scripts/ci_test_shard.init.gradle`이 `-PshardIncludes`로 받은 파일의 각 줄을 `Test.include`에 넣는다. 경로는 `project.file()`로 읽어 `backend` 폴더 기준이다. `-PshardIncludes`가 없거나, 파일이 없거나, 비어 있으면 빌드를 실패시킨다(`-I`만 주면 전체가 돌아 묶음마다 중복이 생긴다). `build.gradle`은 고치지 않는다. 같은 init script는 `test` 작업이 시작할 때(`doFirst`) 그 작업의 실행 classpath(순서 그대로, 한 줄에 항목 하나)를 `build/ci-shard/test-classpath.txt`에 쓴다. `verify`가 테스트 클래스 폴더 밖(main 클래스, 라이브러리 jar)의 조상과 합성 주석을 찾을 때 읽는다(4절 (b) ②). (ADR 03으로 바뀜: 적용 대상은 이름이 `test`인 작업뿐이고, classpath 파일은 쓰지 않는다. 묶음 `test`에는 03의 init script도 붙어 실행 기록 `build/ci-shard/run-record.tsv`를 쓴다(03 1절).)

묶음 수 N은 matrix 목록 하나에만 있다. 묶음 명령의 `--of`는 `strategy.job-total`에서 받아 matrix 길이와 항상 같다.

### 4. 빠진 테스트가 없음을 확인하는 세 겹

| 층 | 막는 것 | 확인하는 곳 |
|---|---|---|
| ① 구성 | 어느 묶음에도 없거나 두 묶음에 있는 클래스와 `.class` 파일(중첩 포함), 소스에 테스트가 있는데 컴파일 목록 U에 없는 클래스 (ADR 03으로 바뀜: 이 소스 검사는 지웠다. 클래스를 모으는 코드가 놓친 클래스는 발견 검사 D5가 잡는다(03 3절)) | 파이썬 단위 시험(합집합이 전체와 같고, 서로 겹치지 않고, 같은 입력이면 같은 결과). 실제 클래스 폴더로는 `includes`가 매 실행마다 같은 검사를 한다 |
| ② 묶음 검증 | `-I`나 `-P`가 빠져 전체가 도는 것, 배정했는데 실행되지 않은 클래스와 중첩 테스트 클래스 | `verify`(아래) |
| ③ 워크플로 테스트 | matrix 번호가 빠지거나 `--of`가 matrix 길이와 다른 것, 묶음 명령에 `--tests`나 `-x`가 붙는 것 | `CiWorkflowTest`(7절) |

`verify`는 묶음마다 아래 넷을 확인하고 하나라도 어기면 실패한다. (ADR 03으로 바뀜: 지금은 (a)·(b)·(c)·(e)·(f)와 발견 검사 D1~D6이다. (c)에는 실행 기록에 성공·실패한 개별 테스트가 하나 이상이어야 한다는 조건이 붙었다. (f)는 각 이름을 낸 뿌리 클래스가 발견과 실행에서 같은지 본다. (b)는 JUnit 발견 결과와 실행 결과의 클래스 이름을 `$`까지 대조하고, (d)는 (b)에 합쳐 지웠다(03 3절). 아래 (b)의 ①·②와 (d), 그 뒤 세 문단은 바뀌기 전의 기록이다.)

- (a) 실행한 클래스는 모두 이 묶음에 배정한 클래스다. `-I`가 빠져 전체가 돌면 여기서 실패한다.
- (b) (ADR 03으로 바뀜, 아래 ①·②와 함께 바뀌기 전의 기록) 테스트가 있는 바깥 클래스 중 이 묶음에 배정한 것은 모두 실행됐다. '테스트가 있는 바깥 클래스'는 두 규칙의 합집합이다. ②로 든 클래스는 결과의 `testcase` `classname`에 그 이름이 정확히 있어야 실행된 것으로 본다(같은 바깥 클래스의 중첩 결과로 대신하지 않는다. 2026-12-11 CodeRabbit). ①로만 든 클래스(테스트가 `@Nested` 안에만 있어 바깥 클래스 파일에는 테스트 주석이 없는 클래스)는 결과 이름을 `$` 앞으로 묶어 본다.
  - ① 소스: `backend/src/test/java`의 `.java` 파일 중 줄 머리에 `@Test`, `@ParameterizedTest`, `@RepeatedTest`, `@TestFactory`, `@TestTemplate`가 있는 것. 그중 클래스 파일의 접근 플래그가 추상 클래스나 인터페이스(주석 타입 포함)인 것은 뺀다. 소스 정규식은 `abstract class`만 알아보고 `interface`, `abstract non-sealed class`, 합성 주석 정의는 알아보지 못하기 때문이다(2026-12-11 수정 범위 리뷰). 클래스 파일이 없거나 읽지 못하면 빼지 않는다(크게 실패하는 쪽).
  - ② 컴파일 결과: 추상 클래스도 인터페이스도 아닌 바깥 클래스 중, 자기 클래스 파일이나 조상(부모 클래스와 구현한 인터페이스, 여러 단계)의 클래스 파일에 (d)의 JUnit 테스트 주석 이름이 든 것. 조상이 테스트 클래스 폴더에 없으면 test 실행 classpath(3절 5번의 파일)의 항목을 순서대로 찾는다. main 클래스 폴더나 라이브러리 jar의 부모·인터페이스에서 `@Test`만 상속한 구체 클래스도 결과가 빠지면 실패하게 하려는 것이다(2026-12-11 Codex 문서 리뷰. `micrometer-observation-test`의 TCK 클래스처럼 `@Test`가 든 라이브러리 부모가 실제로 classpath에 있다). classpath 어디에도 없는 조상(JDK 클래스)은 테스트가 없는 것으로 보고 그 사슬을 멈춘다. 그런 클래스가 정말 없으면 JUnit이 클래스를 올리지 못해 크게 실패한다. classpath 파일이 없거나 비었거나, 적힌 jar가 없거나 읽지 못하면 `verify`가 실패한다. 적힌 폴더가 없으면 건너뛴다(Gradle은 `build/resources/test`처럼 없는 폴더도 classpath에 넣는다). JUnit은 추상 부모나 인터페이스의 `@Test`를 상속한 구체 클래스를 실행하므로, ①만으로는 그런 클래스의 결과가 빠져도 잡지 못한다(2026-12-11 PR #400 리뷰). 클래스 파일을 읽지 못하면 `verify`가 실패한다(합성 주석을 찾으려고 테스트 클래스 폴더의 모든 클래스 파일을 읽으므로, 배정과 상관없이 모든 묶음에서 실패한다). 클래스 파일에 이름이 '든다'는 것은 상수 풀의 문자열 중 그 이름과 똑같은 것이 있다는 뜻이다. JUnit 테스트 주석 이름에는 이 이름을 (여러 단계로) 단 주석 타입, 곧 합성 주석(예: `@Test`를 단 `@FastTest`)의 이름도 든다. 합성 주석만 쓴 클래스는 ①의 정규식도 JUnit 다섯 이름도 알아보지 못해, 결과가 빠져도 통과하기 때문이다(2026-12-11 수정 범위 리뷰). 주석 타입은 테스트 클래스 폴더의 클래스 파일과 위에서 찾은 조상의 클래스 파일이 가리키는 이름을 classpath에서 찾는다(라이브러리의 합성 주석과, 라이브러리 조상이 쓰는 합성 주석 포함). 판정은 JUnit Jupiter의 테스트 주석 다섯 이름과 그 합성 주석만 안다. test 실행 classpath의 테스트 엔진은 Jupiter 하나다(2026-12-11 확인). 다른 엔진을 더하는 변경은 이 판정도 함께 넓혀야 한다.
- (c) 실행한 클래스가 0개이면 실패한다. (ADR 03으로 바뀜: 묶음 `test`의 실행 기록에 성공·실패한 개별 테스트가 하나도 없어도 실패한다. 어느 경로의 dry-run이든 여기서 실패한다(03 3절).)
- (d) (ADR 03으로 바뀜, 지웠다. 바뀌기 전의 기록) 이 묶음에 배정한 바깥 클래스에 딸린 중첩 클래스(익명·지역 클래스 제외) 중, 추상 클래스도 인터페이스도 아니고 자기나 조상((b) ②와 같은 규칙)의 컴파일된 클래스 파일에 JUnit 테스트 주석 이름(`Lorg/junit/jupiter/api/Test;`, `Lorg/junit/jupiter/params/ParameterizedTest;`, `Lorg/junit/jupiter/api/RepeatedTest;`, `Lorg/junit/jupiter/api/TestFactory;`, `Lorg/junit/jupiter/api/TestTemplate;`. (b) ②처럼 합성 주석의 이름도 든다)이 든 것은 모두 결과 XML에 `$`가 든 전체 이름 그대로 있다. (b)는 바깥 클래스 단위라서 형제 중첩 클래스 하나가 빠져도 바깥 클래스의 다른 결과가 가려 주기 때문에 따로 둔다.

(b)의 기준은 실제 데이터와 맞는다. 커밋 5ec95600의 소스에서 이 규칙으로 찾은 파일 492개가 결과 XML의 최상위 클래스 492개와 이름까지 같았다(추상 클래스에 `@Test`가 있는 파일 0개). 현재 트리(2015a668)에서도 492개가 같다. 이 값은 ①만으로 잰 것이다. ②를 더한 뒤(3e9a2f15, 2026-12-11) 현재 트리의 컴파일 결과로 다시 재면 ① 532개, ② 531개, 합집합 532개다. ②에만 있는 클래스는 0개다(상속한 테스트만 있는 클래스가 아직 없다). ①에만 있는 1개는 바깥 클래스에 테스트가 없고 중첩 클래스에만 있는 `ConnectionWaitRollbackIntegrationTest`다. 같은 커밋의 CI 실행(run 48739249642)에서 묶음 다섯의 E 합은 532이고 모두 실행됐다. 정확한 이름 규칙을 더한 뒤(eea71f2c) 여섯 번째 실행(run 48748660874)의 결과로 다시 돌리면, ②로 든 531개는 정확한 이름으로, ①에만 있는 1개는 묶은 이름으로 확인되고 다섯 묶음 모두 통과한다.

(d)의 기준도 실제 데이터와 맞는다. 현재 트리의 컴파일 결과에서 이 규칙으로 찾은 중첩 클래스 3개(`AudioUrlApiIntegrationTest$WhenPlaybackIsOff`, `ConnectionWaitRollbackIntegrationTest$ConnectionWaitOnly`, `ConnectionWaitRollbackIntegrationTest$Both`)가 결과 XML의 중첩 클래스 3개와 이름까지 같았다. `ConnectionWaitRollbackIntegrationTest`는 바깥 클래스에 직접 테스트가 없고 중첩 클래스 둘에만 있어, 바깥 클래스 단위의 (b)만으로는 둘 중 하나가 빠져도 알 수 없다.

라이브러리 조상 찾기도 실제 데이터와 맞는다. 2026-12-11 현재 트리의 test 실행 classpath는 항목 265개(jar 259개)다. 테스트 클래스 폴더의 구체 클래스 55개가 폴더 밖의 JDK 아닌 조상 31종(Spring, logback, AWS SDK, main의 `com.nsu.capstone.*` 등)에 닿는다. 그중 30종을 classpath에서 찾았고, 없는 1종은 JDK 모듈의 `com.sun.source.util.TreeScanner`다. 이 조상들을 여러 단계로 따라가면 JDK 아닌 조상 72종이고 그중 테스트 주석이 든 것은 없다. 라이브러리에서 더해진 합성 주석도 0개다. 그래서 일곱 번째 실행(run 48753451552)의 결과로 고친 `verify`를 돌려도 다섯 묶음의 E는 92, 100, 116, 112, 112로 그대로이고 모두 통과한다. `verify` 한 번은 약 0.3초에서 약 1.1초로 늘었다(classpath에 없는 JDK 이름을 찾느라 jar 259개의 항목 목록을 한 번씩 읽는다).

**알려진 한계: 거짓 실패.** `includes`의 소스 검사(① 구성의 '소스에 테스트가 있는데 컴파일 목록 U에 없는 클래스')와 `verify` (b)·(d)의 판정은 JUnit의 발견 규칙을 소스 글자와 클래스 파일만으로 흉내 낸 근사다. 경계는 하나다. 이 근사는 테스트가 빠져도 통과하는 쪽(조용한 누락)만 막고, 근사가 JUnit 발견과 다르면 크게 실패한다(거짓 실패). 곧 JUnit이 돌리지 않는 클래스를 돌려야 한다고 판정하거나, 컴파일 결과에 없는 클래스 이름을 소스에서 읽어 실패한다. 조용한 누락 쪽은 장치로 막고 시험으로 지킨다: 상속은 ②로(라이브러리 조상은 test 실행 classpath에서 찾는다), 소스 규칙이 잘못 넣는 인터페이스·추상 클래스는 클래스 파일 플래그로, 합성 주석은 ②의 이름 확장으로(라이브러리의 합성 주석 포함) 막는다. 아래 표는 이 경계에 드는 알려진 예다. 표에 없는 경우도 같은 경계로 다룬다(빠뜨리지 않고 크게 실패하면 고치지 않고 이 절에 더한다). 2026-12-11 현재 트리에는 모두 0건이다. `includes`의 소스 검사와 (b)·(d)의 실패 메시지는 이 절을 가리킨다. (ADR 03으로 바뀜: 아래 다섯 경우는 03의 판정에서 거짓 실패하지 않는다(03 4절). 03의 새 한계도 03 4절에 있다.)

| 경우 | 왜 실패하나 | 피하는 법 |
|---|---|---|
| 테스트 메서드가 없는 보조 클래스가 테스트 주석 타입(예: `Test`)을 필드나 지역 변수·매개변수의 타입으로 쓴다 | 클래스 파일의 상수 풀에 주석 이름과 똑같은 문자열이 들어가 '테스트 있음'으로 본다(지역 변수·매개변수는 컴파일러가 남기는 변수 표에 들어간다). JUnit은 이 클래스를 돌리지 않는다. 반환형이나 제네릭 타입 인자로만 쓰면 이름이 더 긴 문자열 안에 들어가 잡히지 않는다 | 보조 클래스에서는 주석 타입을 변수 타입으로 쓰지 않는다(`method.isAnnotationPresent(Test.class)`처럼 클래스 리터럴로만 쓴다) |
| 부모의 `@Test` 메서드를 주석 없이 재정의해 끈 하위 클래스(다른 테스트가 없거나, 테스트가 `@Nested` 클래스 안에만 있다) | 조상의 클래스 파일에 주석 이름이 있어 ②로 '테스트 있음'으로 본다. JUnit은 주석 없이 재정의한 메서드를 테스트로 보지 않는다. ②로 든 클래스는 정확한 이름의 결과를 요구하므로 중첩 클래스 결과가 있어도 (b)가 실패한다(2026-12-11 Codex + Open Code Review, 범위 58567d11..c9c20df9) | 하위 클래스에서 끌 때는 재정의한 메서드에 `@Test`와 `@Disabled`를 함께 단다(결과에 '건너뜀'으로 남는다) |
| JUnit이 돌리지 않는 중첩 구조(`@Nested`가 없는 inner 클래스, `private` 중첩 클래스)에 테스트 주석이 있다 | (d)가 그 중첩 클래스의 결과를 요구한다 | `@Nested`를 붙이거나 `static`으로 바꾸고, `private`을 뗀다 |
| 블록 주석이나 텍스트 블록 안의 줄이 `@Test` 같은 테스트 주석 이름으로 시작한다(그 클래스에는 테스트 메서드가 없다) | ① 소스 규칙은 주석과 문자열을 가리지 않고 줄 머리의 글자만 본다. (b)가 그 클래스의 결과를 요구하지만 JUnit은 돌리지 않는다 | 주석 안의 예시 줄은 `*`로 시작하거나 `{@code @Test}`처럼 쓴다 |
| 파일 이름과 다른 최상위 클래스에 테스트가 있다(예: `p/Tests.java` 안의 `class RealTest`) | ① 소스 규칙은 파일 경로로 클래스 이름을 정한다. `p.Tests`의 클래스 파일이 없어 `includes`가 모든 묶음에서 실패한다 | 테스트 클래스마다 파일을 따로 두고 파일 이름을 클래스 이름과 맞춘다 |

같은 종류의 지적(JUnit 발견 규칙과 어긋남)이 PR #400 리뷰에서 거듭 나왔다(상속 누락, 그다음 판정 오차, 그다음 CodeRabbit의 블록 주석·파일 이름 사례). 그래서 판정 장치를 더 넓히지 않고, 조용한 누락만 막은 뒤 남은 거짓 실패를 이 경계로 적었다(2026-12-11 사용자 결정. CodeRabbit 사례 두 건도 같은 날 같은 기준을 적용했다).

후속(이슈 번호는 만들어지면 적음): 돌아야 할 클래스 목록을 JUnit 발견 결과로 바꾸는 것을 검토한다. 그러면 (b)·(d)의 근사에서 오는 거짓 실패(표의 위 네 줄)가 없어진다. 표의 마지막 줄(파일 이름)은 `includes`의 소스 검사(1절 4번)에서 난다. 이 검사는 컴파일 누락(소스에 테스트가 있는데 컴파일 결과에 없는 클래스)을 잡는 장치라 발견 결과로 대신할 수 없다(발견은 컴파일된 클래스만 본다). 그래서 후속에서는 이 검사를 남기되, 클래스 이름을 파일 경로가 아니라 소스의 최상위 선언에서 읽을지 함께 정한다. 발견은 묶음 필터 없이 전체로 한다(묶음 필터로 발견하면 그 필터의 맹점을 물려받는다). 후보는 JUnit Launcher의 `TestPlan`과 Gradle `--test-dry-run` 보고서다. dry-run 보고서에도 파라미터 테스트만 있는 클래스가 나온다. 2026-12-11 로컬 확인(Gradle 9.7.1): `@ParameterizedTest`만 있는 `DeadlineTest`와 `EvidenceFormatTest`의 결과 XML이 생겼고, 파라미터 메서드마다 '건너뜀' 한 줄이었다(`DeadlineTest`는 실제 실행 8건, dry-run 2줄). 그래서 dry-run 보고서는 클래스 목록에는 쓸 수 있고 테스트 건수에는 쓸 수 없다. 지금 트리에서 파라미터 테스트만 있는 테스트 파일은 11개다. `@TestFactory`만 있는 클래스는 지금 없어 확인하지 않았다. (ADR 03으로 바뀜: 이 후속이 [03](03_test_discovery_check.md)이다. 03은 `includes`의 소스 검사도 지웠다. 컴파일되지 않은 소스는 묶기 전에도 돌지 않았고, 클래스를 모으는 코드가 놓친 클래스는 발견 검사 D5가 잡기 때문이다(03 4절).)

'건수'는 클래스 건수다. 요약에는 전체 클래스 수 U, 모든 묶음 크기의 합(U와 같아야 한다), 이 묶음에 배정한 클래스 수 A, 그중 테스트가 있는 바깥 클래스 수 E((b)의 ①과 ②의 합집합), 실제로 실행한 클래스 수 X, 배정한 바깥 클래스에 딸린 중첩 테스트 클래스 수와 그중 실행된 수, 테스트 건수를 쓴다. (a)와 (b)가 맞으면 E ⊆ X이고, X의 이름마다 그 바깥 클래스가 A에 있다. X에는 `Outer$Inner` 같은 중첩 이름이 들 수 있어 X ⊆ A라고 쓰지 않는다. A에는 테스트가 없는 보조 클래스도 있어 A와 X는 다를 수 있다. 테스트 건수는 보고만 한다. JUnit 발견만 돌려 테스트 건수를 미리 세는 방법(dry-run)은 파라미터 테스트 건수가 실제 실행과 달라질 수 있어 거짓 실패 위험이 있으므로 쓰지 않는다. 클래스 목록으로 쓰는 것은 위 후속에서 본다. (ADR 03으로 바뀜: E는 JUnit 발견 결과에서 구하고, 요약에 발견 수 D를 더한다(03 3절). 테스트 건수를 dry-run으로 세지 않는 것은 그대로다.)

### 5. `backend-test`가 성공하는 조건

`backend-test`는 `gate` 명령이 판정한다. 성공은 아래 두 경우뿐이고, 그 밖의 모든 조합은 실패다.

| `changes` 결과 | `backend` 값 | `backend-test-shard` 결과 | 판정 | 뜻 |
|---|---|---|---|---|
| `success` | `'true'` | `success` | 성공 | 전체를 돌았고 모든 묶음이 통과했다 |
| `success` | `'false'` | `skipped` | 성공 | 프론트만 바꾼 PR이라 묶음을 건너뛰었다 |
| 위 두 줄이 아닌 모든 조합 | | | 실패 | 아래 예 |

- 실패하는 예: 묶음이 `failure`나 `cancelled`, `backend`가 `'true'`인데 묶음이 `skipped`, `backend`가 `'false'`인데 묶음이 돌았음, `changes`가 `failure`·`cancelled`·`skipped`, `backend` 값이 비었거나 알 수 없는 값.
- 건너뛴 것으로 보는 값은 정확히 문자열 `'false'`다. `'true'`가 아니면 건너뛴 것으로 보지 않는다.
- `if: always()`인 이유: GitHub는 조건으로 건너뛴 job을 Success로 보고하고, 앞 job이 실패해서 건너뛴 job은 머지를 막지 못할 수 있다. 문서는 이런 필수 검사에 `always()`와 `needs`를 함께 쓰라고 한다.
  - 문서가 일반적으로 권하는 `!cancelled()`는 쓰지 않는다. 취소된 실행에서 이 job이 건너뛰어지면 Success로 보일 수 있고, 취소된 실행이 어떻게 보고되는지는 문서에 없어 확인하지 못했다.
  - 문서는 소스 받기 같은 작업에 `always()`를 쓰면 취소 때 멈출 수 있다고 경고한다. `timeout-minutes: 5`로 상한을 둔다.
- `changes`와 `backend-test`의 `run`에 넣는 `${{ }}` 값은 모두 GitHub가 만든 짧은 값(이벤트 이름, 커밋 sha, `success` 같은 결과)과 `changes`가 쓴 `true`·`false`뿐이다. 브랜치 이름이나 PR 제목처럼 작성자가 정하는 글은 넣지 않으므로 명령에 끼어들 수 없다.
- 판정 코드는 `ci_test_shards.py gate`로 떼어 모든 조합을 단위 시험한다.
- 지금 ruleset의 필수 검사는 `backend-lint`, `frontend-lint`, `backend-log-safety`이고 `backend-test`는 아직 아니다(2026-12-09 조회, 01 4절, NSU-135). 지정하기 전에는 머지하는 쪽이 `gh pr checks`에서 `backend-test`의 통과를 직접 확인하고, 지정한 뒤에는 ruleset이 확인한다. 어느 쪽이든 읽는 이름은 `backend-test` 하나이고 판정 규칙은 같다.

### 6. 결과 보고와 가중치 갱신

- `verify`가 묶음 요약(`$GITHUB_STEP_SUMMARY`)에 표를 쓴다: 묶음 번호, 전체 클래스 수 U, 묶음 크기의 합, 배정·실행 클래스 수, 테스트 건수(통과·실패·건너뜀), 예측 초, 실측 초, 실측÷예측. 실패한 테스트는 `클래스 > 이름`으로 모아 쓴다. (ADR 03으로 바뀜: 발견 수 D와 돌았어야 할 클래스 수 E를 더한다(03 3절).)
- 실측÷예측이 1.3을 넘거나 0.7 밑이면 `::warning::`을 낸다. 가중치 표에 있으나 클래스가 없는 항목(이름 변경, 삭제)은 `includes`가 `::warning::`으로 알린다. 둘 다 가중치가 낡았다는 신호이고, 정확성에는 영향이 없다.
- 가중치는 `ci_test_shards.py weights --results <결과 XML 폴더>`로 다시 만든다. 입력은 가장 최근 `main` 실행의 묶음 artifact를 묶음 수만큼(지금 5개) 모두 받아 결과 XML을 한 폴더에 모은 것이다. 갱신하기 전에 받은 artifact 수가 그 실행의 묶음 수와 같은지, 묶음마다 결과 XML이 있는 바깥 클래스 수가 그 묶음 요약의 실행 클래스 수 X와 같은지 확인한다. (ADR 03으로 바뀜: X는 중첩 이름을 따로 센 이름 수라서, 바깥 클래스 수가 아니라 결과 XML의 고유 `testcase` `classname` 수를 X와 비교한다(03 3절).) 결과 보관은 실패해도 묶음 job이 성공하고(1절 표 '결과 보관'), `weights`는 받은 결과만으로 표를 만들기 때문이다. 빠진 묶음을 모르고 갱신하면 그 묶음의 느린 클래스가 표에서 빠진다. 표에 넣지 않은 클래스의 평균(통합 테스트, 그 밖)도 주석으로 함께 출력해 이름 기본값이 낡았는지 보게 한다. 10초 이상인지와 정렬은 반올림 전의 초로 정한다(9.99초는 뺀다). 큰 순서로 쓰고 같으면 이름순이다(33.17초와 32.94초는 둘 다 33으로 쓰이지만 앞의 것이 먼저다).
- 다시 만드는 때: 경고가 두 번 연속 보이면 작은 PR로 갱신한다. 첫 실행의 묶음 요약에 경고가 있으면 이 이슈(NSU-231)가 그 실행의 결과로 한 번 갱신하고, 없으면 갱신하지 않는다. 그 뒤 정기 갱신을 맡을 사람은 정하지 않았다(결정 필요). 갱신이 늦어져도 테스트가 빠지지는 않는다.

### 7. 테스트로 강제한다

1. **파이썬 단위 시험** `backend/scripts/tests/test_ci_test_shards.py`: `backend-lint`의 `python3 -m unittest discover backend/scripts/tests`가 PR마다 돌린다(필수 검사). 다룰 것은 아래와 같다.
   - `changes`: 모두 `frontend/` 아래이면 `false`. 한 경로라도 밖이면 `true`. 바뀐 파일 없음, `pull_request`가 아닌 이벤트(`push`, `merge_group`, 빈 값), 부모 수나 sha 불일치, git 오류, `backend/`에서 `frontend/`로 옮긴 파일, 한글 경로, 이름만 비슷한 경로(`frontend-old/…`, `frontend` 파일), 저장소 루트 파일은 각각 정해진 값(`true` 또는 `false`)을 낸다. 시험이 만드는 임시 git 저장소는 사용자·시스템 git 설정(`user.name`, `commit.gpgsign` 등)에 기대지 않는다. GitHub 러너에는 전역 설정이 없고 개발자 로컬에는 있기 때문이다. 호출자의 저장소 지정 변수(`GIT_DIR` 등 `git rev-parse --local-env-vars`의 변수)도 물려받지 않는다. git hook 안처럼 그 변수가 잡힌 곳에서 돌려도 결과가 같다.
   - `gate`: 모든 조합. 성공은 위 표의 두 줄뿐이다.
   - CLI를 부르는 시험은 호출자의 `GITHUB_STEP_SUMMARY`·`GITHUB_OUTPUT`에 쓰지 않는다(`backend-lint`의 요약에 시험용 판정이 붙지 않게).
   - 묶음 배정: 합집합이 전체와 같고, 서로 겹치지 않고, 같은 입력이면 같은 결과이고, 중첩 클래스가 바깥 클래스를 따라가고, 새 클래스가 이름 기본값으로 배정되고, 가중치 표의 클래스는 실측 초를 쓴다.
   - `includes`: 패턴 모양(`Foo.class`와 `Foo$*.class`), 모든 `.class` 파일(중첩 클래스, 이름이 비슷한 클래스 포함)이 정확히 한 묶음의 패턴에 걸림, 불변식이 깨지면 실패, 묶음이 비면 실패, 소스에 테스트가 있는데 컴파일 목록에 없는 클래스(실제 테스트 클래스 하나를 목록에서 뺀 입력)는 실패(실패 문장이 4절의 알려진 한계를 가리킴), 가중치 표에만 있고 클래스가 없는 항목은 경고. (ADR 03으로 바뀜: 소스 검사 시험은 발견 검사 시험으로 바뀐다(03 5절).)
   - `verify`: (a), (b), (c), (d)를 각각 어기는 입력(형제 중첩 클래스 둘 중 하나의 결과만 있는 입력, 추상 부모나 인터페이스의 `@Test`만 상속한 구체 클래스의 결과가 빠진 입력, 조상이 두 단계인 입력, 합성 주석(두 단계 합성 포함)만 쓴 바깥 클래스와 중첩 클래스의 결과가 빠진 입력, 라이브러리 jar의 추상 부모·인터페이스에서만 `@Test`를 상속한 바깥 클래스와 중첩 클래스, jar의 합성 주석(두 단계, 다른 jar를 거친 것, 서로를 단 순환 포함)만 쓴 클래스, jar 부모가 jar 합성 주석만 쓰는 경우의 결과가 빠진 입력 포함), 추상 클래스와 인터페이스 자신은 실행을 요구하지 않음(소스 규칙 ①로 잡힌 인터페이스, 정규식이 모르는 추상 선언, 합성 주석 정의 포함), 테스트 주석 이름을 담은 보통 클래스(주석 타입이 아님)를 쓰는 클래스는 요구하지 않음, 소스에만 테스트가 있거나 클래스 파일이 없는 클래스는 요구함, 읽지 못하는 클래스 파일은 실패, 테스트 주석이 없는 jar 부모를 상속한 보조 클래스와 classpath에 없는 조상은 요구하지 않음, classpath 파일이 없거나 비었거나 적힌 jar가 디스크에 없거나 깨졌거나 jar 안 클래스 파일이 잘리면 실패, 적힌 폴더가 없으면 건너뜀, ②로 든 바깥 클래스는 중첩 클래스 결과만 있으면 (b) 실패(①로만 든 바깥 클래스는 중첩 결과로 통과), `testcase`가 없는 결과 파일만 있는 배정 클래스는 (b) 실패(그 파일뿐이면 (c)도 실패), (b)·(d)의 실패 문장이 4절의 알려진 한계를 가리킴, 결과 XML에서 클래스 이름 읽기(`testsuite`의 `name`은 `@DisplayName`이라 쓰지 않는다), 요약과 경고. (ADR 03으로 바뀜: (b)·(d)와 소스·클래스 파일·jar·classpath 판정의 시험은 03 5절의 시험으로 바뀐다. (a), 결과 XML 읽기, 요약과 경고의 시험은 그대로다. (c)의 시험에는 03 5절의 실행 기록 조건이 더해진다.)
   - `weights`: 반올림 전 10초 이상만 표에 넣는다(9.99초는 뺀다). 반올림 전 초의 큰 순서로 쓰고 같으면 이름순이다(33.17초가 32.94초보다 앞이다). 초는 정수로 반올림해 쓴다.
2. **`CiWorkflowTest`**: 01 5절의 단언을 새 구조에 맞게 바꾼다. 같은 위협을 막는 단언은 지우지 않고 바꾼다.
   - 허용하는 키: 01은 모든 job의 `needs`, `if`, `strategy`를 막았다. 이름이 정해진 job에만 정확한 값으로 푼다.
     - `changes`: `outputs`(위 YAML의 값)만 더한다. `needs`, `if`, `strategy`는 없다.
     - `backend-test-shard`: `needs: changes`, `if: needs.changes.outputs.backend == 'true'`, `strategy`는 `fail-fast: false`와 `matrix.shard`(1부터 N까지 빠짐없는 정수)뿐이다. job 단위 `defaults`는 없다. `working-directory: backend`는 Gradle step에만 둔다. 파이썬 스크립트는 저장소 루트에서 부르기 때문이다.
     - `backend-test`: `needs`는 정확히 `changes`와 `backend-test-shard`이고 `if`는 `always()`다. 두 job의 `needs`와 `if`는 빠져도 실패한다. 집계 job의 `if`가 빠지면 묶음이 실패할 때 `backend-test`가 건너뜀이 되고, 필수 검사에서 건너뛴 job은 통과로 읽히기 때문이다.
     - 다른 job은 01 그대로다. 모든 job에서 job 단위 `continue-on-error`(묶음의 실패가 `needs.*.result`에서 성공으로 읽힌다), `name`, `ubuntu-latest`가 아닌 러너를 막고, step의 `env`와 `shell`도 계속 막는다.
   - 명령: 01의 '`./gradlew test` 그대로'는 묶음 job의 정확한 명령으로 바꾼다. `./gradlew testClasses`, `includes`, `./gradlew test -I scripts/ci_test_shard.init.gradle -PshardIncludes=build/ci-shard/includes.txt`, `verify`(`if: always()`)를 이 순서로 돈다. `--tests`, `-x`, `|| true`를 붙이면 통과하지 못한다. `--of`는 `${{ strategy.job-total }}`다. (ADR 03으로 바뀜: 첫 명령은 `./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle`이고, 묶음 test 명령에 `-I scripts/ci_test_discovery.init.gradle`이 더해진다. 묶음 test step 바로 다음 step이 `verify`임도 단언한다(03 2절·5절 2번).)
   - `changes`는 `fetch-depth: 2`로 checkout한 뒤 위 YAML의 `changes` 명령을 돌고, `backend-test`는 checkout한 뒤 위 `gate` 명령을 돈다.
   - 시간 제한: `changes`와 `backend-test`는 5분, 묶음은 25분 이하다(01의 45분 상한은 묶음 상한으로 바꾼다).
   - 로그 안전(01 5절 7번): 단언은 '어느 job 하나가 `./gradlew test` 전체나 `global.logging` 필터를 정확히 그 명령으로 돌린다'였다. 묶음 job은 명령이 위 형태로 바뀌어 첫째 갈래를 채우지 못한다. 그래서 첫째 갈래를 '`backend-test-shard`가 위 명령, 위 matrix, `verify` step을 가진다'로 바꾸고 둘째 갈래(`backend-log-safety`의 `global.logging` 필터)는 그대로 둔다. 묶음들이 모든 클래스를 한 번씩 돈다는 근거는 3절과 4절이다.
   - 그대로인 것: 트리거(`pull_request`는 하위 키 없음, `push`는 `branches: [main]`), `concurrency`, 권한과 비밀값, 업로드 step의 `continue-on-error`.
   - 기존 시험의 입력: job 이름 `backend-test`, `changes`, `backend-test-shard`를 입력으로 쓰는 기존 시험은 새 규칙에 맞게 입력을 고친다. 예를 들어 `판정에_영향이_없는_키와_정리용_step은_통과한다`는 `runs-on`과 `steps`만 있는 `backend-test`를 통과로 보는데, 집계 job이 `needs`와 `if`를 요구하면 이 시험이 의도와 무관하게 실패한다. 입력의 job 이름을 임의 이름으로 바꾸거나 `backend-test` 입력에 `needs`와 `if`를 채우되, 시험이 막으려던 위협은 그대로 시험한다.
3. **전제를 지키는 테스트**(`global.codestyle`): `backend/src/main/java`, `backend/src/test/java`, `backend/build.gradle`이 `frontend/` 폴더를 가리키는 경로(`../frontend` 등)를 담지 않는다. `backend-lint`가 PR마다 돌린다. 경로 문자열만 본다.
   - Java 파일은 주석(`//`, `/* */`, Javadoc)을 빼고 본다. 실제 파일 접근이 없는 설명 주석이 CI를 실패시키지 않게 하려는 것이다(2026-12-10 run 48446798385에서 클래스 설명의 `frontend/` 한 단어로 `backend-lint`와 묶음 1이 실패했다).
   - 문자열 리터럴(텍스트 블록 포함)과 문자 리터럴 안의 `//`, `/*`는 주석으로 보지 않는다. 그래서 주석 옆이나 뒤의 실제 경로 사용은 계속 잡힌다.
   - `../` 사이에 `./`가 섞인 상대 경로(`.././frontend/`, `./../frontend`)도 잡는다. 경로 호출의 인자 범위를 찾을 때 문자열·텍스트 블록·문자 리터럴(`build.gradle`은 작은따옴표 문자열 포함) 안의 괄호는 세지 않는다(`Path.of("reports(")` 뒤의 다른 호출을 인자로 읽지 않게. 2026-12-11 CodeRabbit).
   - 경로 끝의 `frontend` 뒤에 이름 글자(영문, 숫자, `_`, `.`, `-`)가 이어지면 다른 폴더로 본다(`../frontend-old/`, `../frontend.bak`). 경로 호출의 `frontend` 리터럴은 큰따옴표와 작은따옴표(`build.gradle`의 `new File('..', 'frontend')`)를 모두 본다(2026-12-11 CodeRabbit).
   - 경계: 이 테스트는 경로 문자열을 정규식으로 보는 근사다. 근사가 다른 폴더 이름을 잡아 크게 실패하는 경우는 찾는 대로 이 절에 더하고, 이 테스트가 못 보는 표기(조립한 경로, 역슬래시 경로, Groovy의 슬래시 문자열 등)는 `main` push 실행이 잡는다(Consequences '알려진 한계').
   - `build.gradle`은 주석도 본다. Groovy는 슬래시 문자열 등 문자열 문법이 달라 주석을 가려내지 않는다.
   - 경로를 조립해 읽는 코드는 못 잡으며, 놓친 것은 `main` push 실행이 잡는다.

경계: 이 테스트들은 `ci.yml`과 스크립트의 모양과 판정만 본다. PR의 코드가 `ci.yml`, 스크립트, 테스트를 함께 바꾸는 우회는 PR 리뷰가 본다(01 5절의 경계와 같다). `main` push가 전체를 돌아 마지막으로 잡는다.

### 8. 넘어가는 순서

1. 이 PR이 `main`에 들어가면 열린 PR은 다음 push(merge commit 갱신)부터 새 워크플로를 쓴다. 이미 끝난 실행은 옛 구조의 결과이고 `backend-test` 이름이 같아 머지 판단에 쓸 수 있다.
2. `gh pr checks` 목록에 `changes`와 `backend-test-shard (1)`부터 `(5)`가 늘어난다. 프론트만 바꾼 PR에서는 `backend-test`가 성공이다. 건너뛴 matrix job은 번호별로 펼쳐지지 않고 이름 틀 하나(`backend-test-shard`, `skipping`)로 보인다(임시 draft PR #401로 2026-12-10에 확인했다). 머지 규칙(`AGENTS.md`)은 `gh pr checks`에 실패했거나 진행 중인 검사가 없는지만 보므로 이름이 늘어나도 그대로 쓴다. 저장소에서 `backend-test`를 이름으로 읽는 코드는 `CiWorkflowTest`뿐이다(2026-12-10 검색). 이름이 그대로라 `backend-test`를 언급한 다른 문서는 고치지 않는다.
3. ruleset은 바꾸지 않는다. `backend-test`를 필수로 지정하는 일은 01 4절과 NSU-135를 따른다. 필수로 지정할 이름은 그때도 `backend-test` 하나다.
4. 이 PR은 `.github/`와 `backend/`를 바꾸므로 PR의 CI는 전체 실행(`backend=true`) 경로만 보여 준다. 프론트만 바꾼 PR의 경로(`backend=false`)는 머지 전에 임시 draft PR 하나로 확인한다. base를 이 브랜치로 하고 `frontend/`에 **새 파일 하나**(예: `frontend/ci-probe-nsu231.txt`)만 더한 PR을 열어 `changes`의 요약, 건너뛴 묶음, 성공으로 보고된 `backend-test`를 확인한 뒤 닫고 브랜치를 지운다. 이 PR은 머지하지 않는다. 기존 프론트 파일은 건드리지 않는다. 프론트 코드는 프론트 담당이 고치고, 다른 프론트 PR과 겹치지 않게 하려는 것이다.
5. 머지 규칙(`AGENTS.md`)의 '`main`을 합쳐 `backend-test`를 다시 통과' 조건과의 관계: 프론트만 바꾼 PR에 `main`을 합쳐 push하면 병합 커밋의 첫 부모(`HEAD^1`)가 최신 `main`이므로 바뀐 경로는 여전히 `frontend/`뿐이다. `changes`가 `backend=false`를 내고 `backend-test`는 건너뛴 채 성공한다. 프론트만 바꾼 변경은 backend 테스트에 영향을 주지 않는다는 전제(2절)가 있으므로, 이 성공을 'PR의 변경이 backend 테스트를 깨지 않는다'는 확인으로 본다. 다만 이 성공은 합쳐 들어온 `main` 자체의 backend 상태를 말해 주지 않는다. 그 `main` 커밋의 push 실행이 아직 돌고 있거나 곧 실패할 수 있고, 그 사이에 건너뛴 PR이 머지되면 `main`의 실패가 드러나기 전에 다음 머지가 나갈 수 있다. 예전 구조에서는 PR의 전체 테스트(약 30분)가 이 틈을 우연히 메웠다. 이것은 `AGENTS.md`의 '머지 뒤 `main` CI가 실패하면 다음 머지를 멈춘다'를 이 경우에 한해 머지 앞으로 당긴 것이다. 그래서 `backend-test`가 건너뛴 PR은 머지 직전 확인을 아래 순서로 한다. 규칙은 하나다. **머지는 판정에 쓴 `main` SHA가 머지하는 순간의 원격 `main` tip과 같을 때만 한다.** 기다리는 동안 `main`이 움직이면 이전 SHA의 성공은 쓰지 않고 새 tip으로 처음부터 판정한다.
   1. `git ls-remote origin refs/heads/main`으로 원격 `main` tip M을 읽는다.
   2. ADR 01 4절의 조회(PR head에 없는 `main` 커밋 중 `frontend/` 밖을 바꾼 것)를 돌린다. 비어 있어야 한다. 한 줄이라도 있으면 `main`을 합치고 새 `backend-test`를 기다린 뒤 1번부터 다시 한다.
   3. M의 push 실행(`CI` 워크플로, `ci.yml`)을 조회한다. 예: `gh run list --workflow ci.yml --branch main --commit <M> --json status,conclusion,url`(같은 SHA의 실행이 여럿이면 가장 최근 것). 4번으로 넘어가는 조건은 하나다. `status`가 `completed`이고 `conclusion`이 `success`일 때다. 실행이 없거나(아직 시작 전) `queued`·`in_progress`이면 끝날 때까지 기다린 뒤 같은 실행의 최종 결과를 다시 읽어 이 3번을 처음부터 다시 판정한다(기다린 뒤에도 `success`일 때만 4번으로 간다). `failure`·`cancelled`·`timed_out` 등 `success`가 아닌 결론으로 끝났으면 머지하지 않는다.
   4. 원격 `main` tip을 다시 읽는다. M과 같으면 곧바로 머지한다. 다르면(기다리는 사이 다른 PR이 머지됨) 새 tip을 M으로 삼아 1번부터 다시 한다.
   이 절차는 ADR 01의 '재조회 뒤 머지' 규칙을 '건너뛴 PR은 `main` tip의 push 실행 성공까지'로 넓힌 것이다. 4번과 머지 사이(몇 초)에 들어오는 커밋은 ADR 01 4절과 같이 막지 못하고 `main`의 push 실행이 잡는다. `main`에 머지가 계속 몰리면 4번에서 되돌아가 기다림이 길어질 수 있다(한 회전은 `main` 실행 한 번, 약 9분). 이것은 ADR 01 Consequences의 'PR이 몰릴수록 대기가 길어진다'와 같은 종류다. 이 절차는 CI가 강제하지 못한다. `AGENTS.md`는 저장소에 올리지 않는 로컬 지시 파일이라 이 PR은 바꾸지 않고, 머지 뒤 지휘 세션이 사용자 승인을 받아 로컬 머지 규칙에 반영한다. 반영하기 전까지 지휘 세션이 이 네 단계를 직접 따른다.
6. PR 본문 '검증 상세'의 `backend-test` 건수는 그 실행의 묶음 요약 전부(묶음 수만큼, 지금 5개. 각 묶음의 클래스·테스트 건수)의 합으로 쓴다. 건너뛴 PR은 '건너뜀'과 `changes` 요약을 쓴다. 걸린 시간은 push부터 `backend-test`가 끝날 때까지다.

---

## Context

- 2026-12-09 `main` 실행 48259972129(커밋 5ec95600): 테스트 5,025건, 최상위 클래스 492개(결과 파일 494개), 클래스 시간의 합 27분 35초, Gradle 테스트 step 28분 22초. 같은 날 `main` push 실행 7건은 24분 50초~33분 18초 걸렸다. 통합 테스트(`…IntegrationTest`) 254클래스가 23.7분(86%)이다. NSU-231 이슈 본문은 이 값을 '239클래스·23.2분(84%)'이라 적었다. 이 문서는 결과 파일 이름(`TEST-<클래스 전체 이름>.xml`)으로 분류해 다시 센 값을 쓴다. 이슈 쪽 분류 기준은 확인하지 못했다. 이슈의 '28~32분'은 이슈의 표현이고, 실제 범위는 위 `main` 실행 7건이다.
- 느린 클래스 셋이 10분(36%)이다: `DemoRoundSeedJarIntegrationTest` 339초, `ProfileRegionMigrationIntegrationTest` 164초, `IdentitySeedJarIntegrationTest` 101초. 가장 느린 클래스가 5.6분이라 묶음을 몇 개로 나눠도 테스트 단계는 5.6분 밑으로 내려가지 않는다. 이 셋을 고치는 일은 이 ADR의 범위 밖이다.
- 프론트만 바꾼 PR #383(프론트 12파일)에서도 `backend-test`가 30분 돌았다(NSU-231 이슈의 확인). 최근 `main` 커밋 80개 중 23개(약 29%)가 `frontend/`만 바꿨다(01, 2026-12-08 조회).
- 묶음 계산: 현재 트리(2015a668)의 컴파일 결과 최상위 클래스 563개를 22개 표와 이름 기본값으로 탐욕 배정하고, 5ec95600 실행의 클래스별 실측 초를 묶음별로 더한 테스트 단계 시간이다. 563개는 테스트가 있는 492개와 보조 클래스 71개이고, 보조 클래스는 이름 기본값 0.5초를 받지만 실측은 0초다. 소스 스캔의 492개는 5ec95600 결과 XML의 바깥 클래스 492개와 이름까지 같다. 결과: 2묶음 최대 14.0분, 3묶음 9.6분(9.3·8.7·9.6), 4묶음 7.0분(6.9·7.0·6.8·6.9), 5묶음 5.7분, 6묶음 이상 5.6분이다(가장 큰 클래스가 바닥이다). 같은 무게의 클래스는 이름순으로 배정한다(3절). 동률을 처리하는 방식만 바꿔도 값이 달라진다. 이름 전체 순, 단순 이름 순, 대소문자 무시, 경로 형태의 이름 순, 이름 역순, 가벼운 묶음이 같을 때 번호가 큰 쪽, 소수 계산의 7가지로 바꿔 보면 22개 표가 있는 4묶음의 최대는 7.0~7.5분이었고, 표가 없으면 9.0~11.0분으로 크게 벌어졌다. 위 숫자는 3절의 순서로 계산한 값이다.
- 준비 시간(같은 실행에서 잰 값): `backend-test` job은 28분 40초이고 Gradle 테스트 step은 28분 22초다. 클래스 시간의 합이 27분 35초(1,655초)이므로, Gradle 시작·컴파일·jar·테스트 엔진 시작이 약 47초, 러너 준비·checkout·JDK·결과 올리기·정리가 약 18초다. 묶음마다 이 약 1분이 반복된다.
- 예상 시간: 4묶음은 7.0분에 준비 1.1분을 더한 8.1분이다. 클래스 시간에는 Spring 컨텍스트와 테스트 컨테이너를 처음 만드는 시간이 들어 있다. 묶음으로 나누면 이것을 묶음마다 다시 만드는 만큼 늘 수 있다. 이 늘어나는 양은 재지 못했고 1~2분으로 추정한다. 그래서 예상은 8~10분이다. 이슈를 시작할 때의 '약 10분'은 준비를 2.5~3분으로 짐작한 값이다. 이 문서는 같은 실행에서 잰 준비 1.1분을 쓴다. 결과(8~10분)는 사용자에게 안내된 '4묶음 약 8~10분'과 같은 범위다.
- 첫 CI 실행(2026-12-09, PR #400의 run 48348922909, 4묶음): 실행 생성부터 `backend-test` 완료까지 11분 59초이고 묶음 job은 8분 04초·11분 40초·10분 37초·9분 05초였다(옛 구조 `main` 실행 48344991278은 35분 14초). 위 예상(8~10분)에 못 미친 이유는 셋이다. (1) 가중치 표가 낡았다. 묶음 2의 실측÷예측이 1.43이었다. `ProfileRegionMigrationIntegrationTest`가 표에 164초인데 261초였고, 5ec95600 뒤 `main`에 들어온 느린 클래스(`ProfileImageUploadIntegrationTest` 37초 등)는 표에 없었다. (2) 묶음 job 시간에서 클래스 시간의 합을 뺀 값(준비와 컨텍스트 중복)이 묶음마다 70~100초였다. 설계 때 추정한 준비 1.1분과 중복 1~2분의 합보다는 작았다. (3) 같은 클래스도 러너마다 시간이 크게 다르다(`DemoRoundSeedJarIntegrationTest` 279초, 옛 구조 실행에서는 418초). 첫 실행의 결과 XML 531개로 표를 31줄로 갱신하고 같은 데이터로 다시 배정하면 가장 느린 묶음의 테스트 시간이 4묶음은 546초, 5묶음은 425초다(옛 구조 실행의 XML로 다시 채점하면 611초와 512초). 준비 약 110초를 더한 예상 시간은 4묶음 약 11분, 5묶음 약 9분이다. 그래서 묶음을 5개로 올렸다(2026-12-10).
- 두 번째 CI 실행(2026-12-09, PR #400의 run 48355353640, 5묶음, 갱신한 가중치): 실행 전체 8분 49초이고 묶음 job은 8분 26초·7분 11초·6분 50초·6분 37초·6분 14초였다. 묶음별 실측÷예측은 0.74~1.10이라 경고가 없었고, 묶음 job 시간에서 클래스 시간의 합을 뺀 값은 57~74초였다. 건수는 첫 실행과 같은 5,441건이다. 모든 job이 만들어진 지 2~3초 안에 시작했다(대기 없음). 코드가 같고 문서만 바뀐 커밋으로 다시 돈 세 번째 실행(run 48444935250)은 10분 9초였다. 묶음 job은 9분 17초·8분 21초·8분 19초·8분 26초·5분 50초이고 실측÷예측은 0.72~1.22(경고 없음), 건수는 같은 5,441건이다. 같은 코드와 같은 배정으로 80초 느려졌다. 묶음 1~4의 클래스 시간 합이 11~28% 늘었고 묶음 5는 2% 줄었다(가장 큰 클래스 `DemoRoundSeedJarIntegrationTest`는 317초에서 324초로 거의 같다). 원인은 러너 속도 차이로 추정하며, 같은 구조의 실행 시간이 8분 49초~10분 9초로 흔들린다고 읽는다. 목표(10분 안쪽)는 4묶음 첫 실행(11분 59초)보다 두 번 모두 가까워졌고, 두 번째 실행은 맞췄고 세 번째 실행은 9초 넘겼다.
- 네 번째와 다섯 번째 CI 실행(2026-12-10~11, 5묶음): 네 번째(run 48448567800, head f1cff785)는 9분 37초이고 묶음 job은 9분 18초·8분 28초·7분 6초·8분 27초·7분 23초, 실측÷예측은 0.92~1.24(경고 없음), 건수는 같은 5,441건이다. 다섯 번째(run 48739249642, head 3e9a2f15, `main` ddae121e를 합친 뒤)는 11분 48초이고 묶음 job은 11분 33초·8분 50초·7분 59초·8분 13초·7분 6초다. 묶음 1의 실측÷예측이 1.55라 경고가 났다. 원인은 `DemoRoundSeedJarIntegrationTest` 한 클래스가 426초 걸린 것이다(앞 실행 317~336초). 합친 `main` 변경은 이 클래스를 건드리지 않아 러너 속도 차이로 추정한다. 건수는 5,481건이다(늘어난 40건은 이 PR의 새 시험 5건과 합친 `main`의 시험 35건이다). 10분을 넘었지만 묶음 수와 가중치는 바꾸지 않는다. 가중치는 6절대로 `main` 실행에서 경고가 두 번 연속일 때 갱신한다. 묶음을 6개로 올려도 가장 큰 클래스가 바닥이라 약 50초만 줄어든다(아래 '묶음 수'). 같은 구조의 5묶음 실행 시간은 8분 49초~11분 48초로 읽는다.
- Gradle 묶음 실험(2026-12-09, Gradle 9.7.1, JDK 25): init script가 `Test.include`에 클래스 파일 경로를 넣게 하고 `./gradlew test -I <init> -PshardIncludes=<파일>`로 돌리자, 결과 XML이 `CiWorkflowTest`, `AudioUrlApiIntegrationTest`, `AudioUrlApiIntegrationTest$WhenPlaybackIsOff` 세 개뿐이었다. 목록에 넣은 클래스와 그 `@Nested`만 실행된 것이다. `build.gradle`에는 `useJUnitPlatform()`만 있고 `include`, `exclude`, `filter`, `maxParallelForks`가 없다.
- 결과 XML의 `testsuite`의 `name` 속성은 `@DisplayName`이다(예: 'CI 워크플로'). 실행한 클래스 이름은 `testcase`의 `classname`에서만 읽는다. `testcase`가 없는 결과 파일은 실행 증거로 치지 않는다(빈 파일만 있어도 (b)·(c)가 통과하던 빈틈, 2026-12-11 CodeRabbit). 2026-12-11 확인(Gradle 9.7.1, JUnit 6.0.3): 클래스 단위 `@Disabled` 클래스는 메서드마다 '건너뜀' `testcase`를 남기고, 빈 스트림을 돌려주는 `@TestFactory`도 `testcase` 한 줄을 남긴다. 중첩 클래스는 `Outer$Inner`로 따로 파일이 생기므로 `$` 앞의 바깥 클래스로 묶는다.
- GitHub 문서([Troubleshooting required status checks](https://docs.github.com/en/pull-requests/how-tos/merge-and-close-pull-requests/troubleshooting-required-status-checks), [Contexts](https://docs.github.com/en/actions/reference/workflows-and-actions/contexts), [Expressions](https://docs.github.com/en/actions/reference/workflows-and-actions/expressions)):
  - 조건으로 건너뛴 job은 Success로 보고되고, 앞 job이 실패해 건너뛴 job은 머지를 막지 못할 수 있다. 필수 검사에는 `always()`와 `needs`를 쓴다.
  - 워크플로 경로 필터나 브랜치 필터로 건너뛴 필수 검사는 Pending으로 남아 머지를 막는다.
  - `needs.<job_id>.result`는 `success`, `failure`, `cancelled`, `skipped` 중 하나다. `strategy.job-total`은 matrix의 전체 job 수다(0부터 세지 않는다). `fail-fast`의 기본값은 `true`다.
  - `pull_request` 실행은 PR head와 base를 합친 커밋에서 돈다(01 Context).
- 제약: 저장소는 공개라 표준 러너가 무료이고 조직은 Free 요금제라 동시 job 한도가 20개다. 한 실행은 동시에 최대 8개(묶음 5개, `backend-lint`, `backend-log-safety`, `frontend-lint`)를 쓰고, `backend-test`는 묶음이 끝난 뒤에 돈다. `backend/**`를 바꾼 PR과 `main` push는 `backend-image.yml`의 `image` job 1개가 더해 9개다. 그래서 두 실행(18개)은 함께 돌지만 세 번째 실행(PR이든 `main` push든)부터는 일부 job이 기다린다.

---

## Rationale

### 묶음을 나누는 방법

| 관점 | 컴파일 결과 + 가중치 탐욕(선택) | 컴파일 결과 + 이름 해시 | 소스 스캔으로 만든 목록 | `--tests` 목록 |
|---|---|---|---|---|
| 정확성(빠진 테스트) | 컴파일된 클래스 파일을 전부 한 묶음씩에 넣는다. 빠지거나 겹치는 클래스가 구성상 없다 | 같다(같은 클래스 집합에서 나눈다) | 소스에 `@Test`가 없는 상속 테스트가 모든 묶음에서 빠질 수 있다 | 맞는 이름이 하나라도 있으면 맞지 않는 패턴은 오류 없이 무시된다. 이름 변경이나 오타로 클래스가 빠질 수 있다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(묶음 균형) | 4묶음 최대 7.0분(6.9·7.0·6.8·6.9) | 최대 9.3분(4.7·9.3·8.6·4.9). 느린 클래스 둘(164초, 101초)이 한 묶음에 몰린다 | 균형은 맞출 수 있으나 목록을 사람이 관리한다 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(테스트가 늘 때) | 새 클래스는 이름 기본값으로 자동 배정된다. 가중치가 낡으면 균형만 나빠진다 | 자동 배정된다. 느린 클래스가 늘어도 균형을 못 맞춘다 | 목록에 넣지 않은 새 클래스가 빠진다 | 같다 |
| 운영 부담 | 가중치 파일을 가끔 다시 만든다 | 없음 | 목록을 계속 맞춘다 | 같다 |
| 사용자 경험 | 묶음별 예측·실측 표와 경고가 요약에 나온다 | 같은 요약을 쓸 수 있다 | 목록이 틀리면 빠진 이유를 찾기 어렵다 | 같다 |
| 구현량 | 가장 크다(스크립트, init script, 가중치 파일, 시험) | 중간(가중치 파일 없음) | 중간 | 작다 |

권장안이 이기는 관점: 정확성(누락이 구성상 없다), 성능(균형), 확장성. 지는 관점: 구현량, 운영 부담(가중치 파일).

이 표의 균형 숫자는 설계 때 4묶음으로 계산한 값이다. 5묶음으로 올린 뒤의 값은 '묶음 수' 절에 있다.

가중치 표의 크기는 4묶음의 균형으로 정했다(테스트 단계 묶음별 시간, 분).

| 가중치 표 | 묶음별 시간 | 최대 |
|---|---|---|
| 없음(이름 기본값만) | 8.2 · 9.0 · 6.7 · 3.7 | 9.0 |
| 30초 이상 7개 | 5.8 · 6.0 · 7.4 · 8.4 | 8.4 |
| 10초 이상 22개(선택) | 6.9 · 7.0 · 6.8 · 6.9 | 7.0 |
| 참고: 이름순으로 번갈아 | 4.3 · 4.2 · 5.3 · 13.7 | 13.7 |

모든 묶음이 같은 시간이면 6.9분이다. 22개 표는 파일 22줄이고 그 이상값에 가장 가깝다. 표가 없으면 느린 클래스 셋이 모두 이름 기본값(2.2초)을 받아 이름 순서대로 흩어지므로, 균형이 우연에 좌우된다. 첫 실행 뒤에 같은 기준(반올림 전 10초 이상)으로 다시 만든 표는 31줄이다(느린 클래스가 늘었다).

### 프론트만 바꾼 PR을 건너뛰는 방법

| 관점 | 같은 job 안의 `git diff`(선택) | `gh api`로 PR 파일 목록 | 외부 action(`dorny/paths-filter` 등) | 워크플로 경로 필터(`paths-ignore`) |
|---|---|---|---|---|
| 정확성 | 부모와 sha가 기대와 다르면 전체를 돈다. 판정 코드를 단위 시험한다 | API 응답에 의존한다. 실패하면 전체를 돌게 만들 수 있고 파일 목록이 여러 쪽이면 모두 읽어야 한다 | 외부 코드가 판정한다. 우리 규칙(모르면 전체)을 시험할 수 없다 | 필터에 걸린 필수 검사가 Pending으로 남아 머지가 막힌다(GitHub 문서) |
| 보안 | 새 권한과 외부 코드가 없다 | 토큰 권한을 늘려야 할 수 있다(`pull-requests: read`) | 서드파티 코드가 PR 코드와 같은 job에서 돈다 | 차이 없음 |
| 성능 | 얕은 clone(깊이 2)과 diff 한 번, 수 초 | API 호출 지연과 호출 한도 | action을 내려받아 실행한다, 수 초 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(변경 파일이 많을 때) | Git이 계산한다 | 쪽 수만큼 호출이 늘어난다 | 같다 | 차이 없음 |
| 운영 부담 | 우리 코드 하나 | 권한과 한도 관리 | action 버전 감시 | 없음 |
| 사용자 경험 | 판정 이유를 요약에 쓴다 | 같다 | 같다 | 필수 검사 대기로 머지할 수 없다 |
| 구현량 | 작은 함수 하나와 시험 | 비슷하다 | 가장 작다 | 가장 작다 |

권장안이 이기는 관점: 정확성(Pending 없음, 모르면 전체), 보안(새 권한과 서드파티 없음), 운영 부담. 지는 관점: 구현량(action이 더 작다).

### 묶음 수

| 관점 | 3묶음 | 4묶음 | 5묶음(선택) |
|---|---|---|---|
| 정확성 | 차이 없음(같은 방식, 같은 확인) | 차이 없음 | 차이 없음 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능(테스트 단계 최대, 계산값) | 9.6분. 준비 1.1분을 더하면 10.7분이고, 컨텍스트 중복을 더하면 12~13분 | 7.0분. 준비를 더하면 8.1분이고, 중복을 더하면 9~10분. 첫 실행 실측은 11분 59초였다(표가 낡았다) | 5.7분(가장 큰 클래스가 바닥에 가깝다). 준비를 더하면 6.8분이고, 중복을 더하면 8~9분. 갱신한 표로 다시 배정하면 가장 느린 묶음이 7.1분(425초)이고 준비 약 110초를 더해 약 9분이다. 5묶음 실행 네 번의 실측은 8분 49초~11분 48초였다(가장 느린 실행은 가장 큰 클래스가 426초 걸렸다) |
| 메모리 | 차이 없음(묶음마다 러너 한 대) | 차이 없음 | 차이 없음 |
| 확장성(동시 job 한도 20, `backend-image.yml`의 `image` 1개 포함) | 한 실행이 동시에 최대 7개. 두 실행(14개)까지 한도 안이고 세 번째부터 일부가 기다린다 | 최대 8개. 두 실행(16개)까지 한도 안이고 세 번째부터 일부가 기다린다 | 최대 9개. 두 실행(18개)까지 한도 안이고 세 번째부터 일부가 기다린다 |
| 운영 부담 | matrix 값 하나. 묶음이 늘면 준비 시간이 반복되어 러너 총 시간이 늘지만 무료다 | 같다 | 같다. 한 묶음에는 느린 클래스 하나(339초)만 들어가 그 묶음의 나머지 시간은 남는다 |
| 사용자 경험 | 목표(10분 안쪽)를 넘길 수 있다 | 계산은 목표 안쪽이었으나 첫 실행은 넘겼다(11분 59초). 표를 갱신해도 약 11분이다 | 계산은 목표 안쪽이다(갱신한 표 기준으로 4묶음보다 약 2분 빠르다). 실측 네 번은 8분 49초, 10분 9초, 9분 37초, 11분 48초였다. 러너가 느리면 가장 큰 클래스 하나 때문에 목표를 넘는다 |
| 구현량 | 같다 | 같다 | 같다 |

권장안이 이기는 관점: 성능(10분 안쪽)과 확장성의 균형. 설계 때는 4묶음을 골랐으나 첫 CI 실행(4묶음)이 11분 59초로 목표를 넘겨 5묶음으로 올렸다. 5묶음은 4묶음보다 약 2분 빠르지만 동시 job 한도 여유가 줄고(두 실행이 18개) 준비 시간 중복이 늘어난다. 6묶음 이상은 가장 큰 클래스가 바닥이라(갱신한 표 기준 6묶음 378초) 5묶음(425초)보다 약 50초 빠를 뿐이라 올리지 않는다. 같은 코드로 돈 두 번째(8분 49초)와 세 번째(10분 9초) 실행이 4묶음 첫 실행(11분 59초)보다 모두 빨라 5묶음으로 확정한다. 그 뒤 다섯 번째 실행은 느린 러너에서 11분 48초였다. 이때도 가장 느린 묶음은 가장 큰 클래스(426초) 하나가 정했다. 같은 러너라면 4묶음은 그 묶음에 다른 클래스가 더 들어가 더 느리다(가장 느린 묶음의 계산값 546초 대 425초). 그래서 5묶음을 유지한다. 묶음 수는 matrix 목록 하나라서 나중에 또 바꿀 수 있다.

### `backend-test`를 모으는 방법

| 관점 | `always()` + 진리표(선택) | `needs`만(기본 조건) | `!cancelled()` + 진리표 |
|---|---|---|---|
| 정확성 | 앞 job이 실패하거나 취소돼도 이 job이 돌아 실패로 보고한다 | 묶음이 실패하면 이 job이 건너뛰어져 문서상 Success로 보고된다. 필수 검사가 통과하는 구멍이다 | 실패는 잡는다. 취소된 실행에서 이 job이 건너뛰어지면 Success로 보일 수 있고, 문서에 이 경우가 없어 확인하지 못했다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 취소된 실행에서도 이 job이 수 초 돈다 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 소스 받기가 취소 때 멈출 수 있다는 문서의 경고가 있다. `timeout-minutes: 5`로 막는다 | 없음 | 문서의 일반 권장 방식이다 |
| 사용자 경험 | 취소하면 `backend-test`가 실패로 보인다(의도) | 실패한 묶음 옆에서 `backend-test`가 건너뜀·성공으로 보인다 | 취소하면 건너뜀으로 보인다 |
| 구현량 | 판정 함수와 시험이 든다 | 가장 작다 | `always()`와 같다 |

권장안이 이기는 관점: 정확성(확인하지 못한 구멍을 열어 두지 않는다). 지는 관점: 운영 부담(문서의 경고)이고 `timeout-minutes`로 줄인다.

### `main` push

| 관점 | 항상 전체(선택) | PR과 같은 판정 |
|---|---|---|
| 정확성 | 판정이 틀려도 `main`에서 잡는다. 머지 뒤 마지막 안전망이다 | 판정이 틀리면 잡을 곳이 없다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | `main` push마다 러너 시간이 약 35분(5묶음 합계, 두 번째 실행 실측. 첫 실행의 4묶음 합계는 약 39분)이 든다. 기다리는 사람은 없다 | frontend만 바꾼 머지에서 시간을 아낀다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 머지가 몰리면 동시 job 한도를 PR 실행과 나눠 쓴다 | 차이가 작다 |
| 운영 부담 | 이벤트 검사 한 줄 | 없음 |
| 사용자 경험 | 머지 뒤 `main` 실행은 그대로 다음 머지의 안전 확인에 쓴다 | 같다 |
| 구현량 | 같다 | 같다 |

권장안이 이기는 관점: 정확성. 지는 관점: 성능(러너 시간, 무료이고 기다리는 사람이 없다).

---

## Consequences

좋아지는 것:

- backend를 바꾼 PR의 `backend-test`가 28~32분에서 약 9분이 된다(5묶음 계산값. 실측은 4묶음 첫 실행이 11분 59초, 5묶음 실행 네 번이 8분 49초~11분 48초였다).
- 프론트만 바꾼 PR(최근 커밋의 약 29%)은 `backend-test`를 기다리지 않는다.
- 비용은 0원이다(공개 저장소의 표준 러너).
- 실패한 테스트가 묶음 요약에 `클래스 > 이름`으로 모여 보인다.

나빠지거나 주의할 것:

- 준비 시간(checkout, JDK, Gradle, 컴파일, jar, 약 1분)이 묶음마다 반복된다. 러너 총 시간이 약 29분에서 약 35분으로 늘지만 무료다(두 번째 실행의 5묶음 합계 실측. 첫 실행의 4묶음 합계는 약 39분).
- 묶음마다 JVM, Spring 컨텍스트, 테스트 컨테이너를 새로 만든다. 한 번 만들어 나눠 쓰던 것을 묶음마다 다시 만들므로 테스트 단계 합계가 27.6분보다 늘 수 있다. 묶음 job 시간에서 클래스 시간의 합을 뺀 값은 첫 실행(4묶음)에서 묶음마다 70~100초, 두 번째 실행(5묶음)에서 57~74초였다.
- 동시 job 한도 20개: 한 실행이 동시에 최대 8개(묶음 5개, `backend-lint`, `backend-log-safety`, `frontend-lint`)를 쓴다. `backend-test`는 묶음이 끝난 뒤에 돈다. 세 번째 실행부터 일부 job이 기다린다(backend를 바꾼 PR과 `main` push는 `backend-image.yml`의 `image` job이 더해 한 실행이 9개). PR이 몰리면 시간이 늘 수 있다.
- 클래스 사이의 실행 순서나 공유 상태에 기대는 테스트가 있으면 묶음에서 처음 드러날 수 있다. 그런 테스트는 원래 결함이다. 드러나면 목록과 메시지를 보고하고 따로 고친다.
- 간헐 실패 후보: NSU-135의 2026-11-29 댓글(강석윤 님)은 `SignupSendRedisFailureIntegrationTest`의 `deadline` 경우(실제 Redis에 400ms 제한)가 부하가 걸리면 실패할 수 있다고 적었다. 첫 실행에서 묶음이 실패하면 이 시험을 먼저 의심한다. 자동 재시도는 하지 않는다(뺀 것).
- 가중치 파일을 가끔 갱신해야 한다. 늦어져도 테스트가 빠지지는 않고 균형만 나빠진다.
- 가장 큰 클래스(실행마다 4.7~7.0분)가 하한이다. 더 줄이려면 느린 클래스 셋을 손봐야 한다(범위 밖).
- `gh pr checks`의 목록이 늘어난다(8절 2번).
- 건너뛴 프론트 PR을 머지하려면 현재 `main` tip의 push 실행이 끝나기를 기다려야 할 수 있다(8절 5번). `main`에 머지가 몰리면 프론트 PR도 앞선 `main` 실행(약 9분)을 기다리고, 기다리는 사이 `main`이 또 바뀌면 새 tip의 실행을 다시 기다린다.

알려진 한계:

- `backend-log-safety`는 바꾸지 않는다. 필수 검사를 `needs` 뒤로 옮기면 '앞 job 실패, 건너뜀, 성공' 구멍이 다시 생기기 때문이다. 그래서 프론트만 바꾼 PR도 이 job(약 4~5분)은 기다린다. 01 4절 4단계로 이 job을 지우면 사라진다.
- 프론트 전용 건너뛰기는 'backend 테스트가 `frontend/`를 읽지 않는다'는 전제 위에 있다. 경로 문자열만 검사하는 테스트가 지키고, 놓친 것은 `main` push 실행이 잡는다.
- PR의 코드가 판정 스크립트와 `ci.yml`을 함께 바꿀 수 있다. PR 리뷰가 보고, `main` push 실행이 마지막으로 잡는다(01 5절의 경계와 같다).
- 테스트 건수는 보고만 하고, CI가 확인하는 것은 클래스 건수다. 묶음이 클래스 단위로만 나뉘므로 클래스 안의 일부만 빠질 수는 없다.
- `includes`의 소스 검사와 `verify`의 (b)·(d)는 JUnit 발견 규칙을 소스 글자와 클래스 파일로 흉내 낸 근사라, 근사가 JUnit 발견과 다르면 거짓 실패한다(4절 '알려진 한계'). 알려진 예는 다섯이다: 테스트 주석 타입을 변수 타입으로만 쓰는 보조 클래스, 부모의 테스트를 주석 없이 재정의해 끈 하위 클래스, JUnit이 돌리지 않는 중첩 구조, 주석·텍스트 블록 안에서 줄 머리에 온 테스트 주석 이름, 파일 이름과 다른 테스트 클래스. 조용한 누락 쪽은 장치로 막았다(라이브러리의 조상과 합성 주석은 test 실행 classpath에서 찾는다. 4절 (b) ②). 후속에서 판정을 JUnit 발견 결과로 바꾸는 것을 검토한다. (ADR 03으로 바뀜: 03이 판정을 JUnit 발견 결과로 바꿔 이 다섯 경우는 거짓 실패하지 않는다. 03의 새 한계는 03 4절에 있다.)
- 테스트 소스에 `@Disabled`, `@EnabledIf`, `@DisabledIf`, `@Tag`가 하나도 없다(2026-12-09 검색). 클래스 전체를 `@Disabled`로 끄면 메서드마다 '건너뜀' `testcase`가 남아 (b)를 통과한다(2026-12-11 확인, Gradle 9.7.1·JUnit 6.0.3, Context). 01대로 `@Disabled`로 덮는 변경은 PR 리뷰가 먼저 본다.
- 실제 Actions에서만 확인되는 것이 있다: `strategy.job-total`과 `needs.*.result`의 값, `fetch-depth: 2`로 받은 병합 커밋의 부모, 건너뛴 matrix job이 `gh pr checks`와 PR 화면에 어떻게 보이는지, 묶음이 끝나고 `backend-test`가 시작하기 전에 합산 상태가 잠깐 Pending으로 보이는지. 문서와 지역 실험으로 확인할 수 없어 첫 실행에서 확인한다(아래 기록).
- 건너뛴 프론트 PR의 성공은 합쳐 들어온 `main`의 backend 상태를 말해 주지 않는다. 이 틈은 CI가 아니라 머지 절차가 메운다(8절 5번: `main` tip을 읽고, 그 tip의 push 실행 성공을 확인하고, 머지 직전에 tip이 그대로인지 다시 읽는다). 그 절차는 로컬 머지 규칙에 반영되기 전까지 지휘 세션이 직접 따라야 하는 사람 절차다.
- 첫 CI 실행 전까지 시간은 계산값이다.

## 뺀 것

| 뺀 것 | 이유 | 다시 볼 시점 |
|---|---|---|
| JUnit 병렬 실행(`maxParallelForks`, `junit.jupiter.execution.parallel`) | 한 서버 안에서 컨테이너와 DB 상태를 나눠 쓰는 테스트가 서로 영향을 줄 수 있다. 서버 여러 대 방식을 택했다 | NSU-232 뒤 측정 |
| PR에서 일부 테스트만 돌리기 | 테스트를 하나도 빼지 않는 것이 조건이다 | 없음 |
| 자동 재시도 | 간헐 실패를 숨긴다 | 없음 |
| 유료 러너 | 비용 0원이 조건이다 | 없음 |
| 테스트 컨테이너 한 번만 띄우기, DB 메모리 디스크 | NSU-232 범위다 | NSU-232 |
| `merge_group` 트리거, merge queue 켜기 | 범위 밖이다. `merge_group:`를 지금 넣어도 해는 없다(`changes`가 `pull_request`가 아닌 이벤트를 전체 실행으로 처리한다). 그래도 merge queue를 켜기 전에는 한 번도 실행되지 않는 설정이고, 트리거 단언(`CiWorkflowTest`, 01 5절)을 함께 바꿔야 한다. `merge_group`에서는 프론트 전용 건너뛰기도 적용되지 않는다. merge queue를 켜면 `backend-image.yml` 등 필수 검사 워크플로 전부가 `merge_group`을 받아야 하므로 그 이슈에서 함께 넣는다 | merge queue를 켤 때. `changes`에 `base_sha..head_sha`를 비교하는 갈래를 더할지 그때 정한다 |
| 느린 클래스 셋 고치기 | 범위 밖이다. 6묶음 이상이 의미를 가지려면 먼저 필요하다 | 첫 실행 뒤 |
| `backend-log-safety` 중복 제거 | 01 4절 4단계가 맡는다 | 01의 후속 PR |
| ruleset 교체 | NSU-135가 맡는다 | NSU-135 |
| 테스트 클래스 폴더 밖 조상이 있으면 `verify` 실패 | 보조 클래스 55개(Spring, logback 등을 상속)가 거짓 실패한다. 대신 classpath에서 조상을 찾아 테스트 주석이 있을 때만 결과를 요구한다(4절 (b) ②). (ADR 03으로 바뀜: classpath 조상 찾기도 지웠다. 03은 JUnit 발견 결과를 쓴다) | 없음 |
| `plan` job이 묶음을 정해 matrix로 넘기기 | 컴파일을 한 번 더 하거나 클래스를 artifact로 나눠야 한다. 묶음이 같은 입력에 같은 규칙을 적용해 같은 결과를 얻으므로 필요 없다 | 묶음 계산이 느려질 때 |
| 문서만 바꾼 PR 건너뛰기 | 테스트가 `docs/runbook` 등을 읽는다 | 없음 |
| `backend-test`가 묶음 결과를 내려받아 합산 | `actions/download-artifact`가 필요하고 실패 지점이 늘어난다. 묶음 안에서 클래스 건수를 확인한다 | 없음 |

## 재사용

- Gradle `Test.include`와 init script(`-I`), `git diff`, 파이썬 표준 라이브러리(`argparse`, `subprocess`, `xml.etree`, `zipfile`, `unittest`). (ADR 03으로 바뀜: `zipfile`은 더 쓰지 않는다.)
- `backend-lint`의 `python3 -m unittest discover backend/scripts/tests`(새 시험 파일이 자동으로 돈다), `CiWorkflowTest`의 YAML 읽기와 표현식 읽기 helper, 공식 `actions/upload-artifact`, 01의 `concurrency`와 권한. 새 action은 없다.
- 새로 쓰는 것: 묶음 나누기와 판정 스크립트. `backend/scripts`, `.github/workflows`, `backend/build.gradle`을 검색했으나 묶음, 가중치, 바뀐 파일 판정 기능이 없다. Gradle `--tests`와 JUnit 병렬은 위 비교의 이유로, 서드파티 action은 보안과 권한 이유로 쓰지 않는다.

## 되돌리기

`backend-test` 이름이 그대로라 어느 경우에도 ruleset은 바꾸지 않는다.

| 되돌리는 범위 | 방법 |
|---|---|
| 전부(job 하나로 복귀) | 이 PR을 되돌린다. 스크립트, 가중치 파일, init script, 새 단언도 함께 되돌아간다 |
| 프론트 전용 건너뛰기만 끄기 | `changes`의 판정이 항상 `true`를 내게 고친다(단위 시험 수정). 묶음은 그대로 돈다 |
| 묶음 병렬만 끄기 | matrix를 `[1]`로 줄인다. `--of`가 `strategy.job-total`이라 한 묶음이 전체를 돈다. 묶음 시간 제한과 그 단언을 45분으로 함께 올린다 |
| 묶음 수 조정 | matrix 목록을 `1`부터 N까지 빠짐없는 정수로 바꾼다(예: 4묶음은 `[1, 2, 3, 4]`). `--of`는 목록 길이를 따라온다. 중간 번호만 빼면(`[1, 2, 4, 5]`) `--of`는 4가 되지만 `--shard 5`를 `includes`가 거부하고, `CiWorkflowTest`도 그 목록을 거부한다 |

## 첫 CI 실행 기록(PR 본문에 적는다)

- 묶음별 클래스·테스트 건수와 시간(요약 표). 묶음 결과 XML의 클래스 이름(중첩 클래스 포함)과 건수의 합을, 이 PR의 base에 가장 가까운 옛 구조 `main` push 실행(전체 직렬 실행)의 목록과 대조한 결과. 차이는 이 PR이 더하거나 바꾼 시험과 정확히 같아야 한다.
- push부터 `backend-test`가 끝날 때까지의 시간과 28~32분과의 비교.
- 묶음별 실측÷예측과 `::warning::`. 경고가 있으면 가중치를 갱신할지(6절)와 그 이유.
- 10분을 넘으면 원인(준비 시간, 묶음 불균형, 컨텍스트와 컨테이너 중복)을 적고 묶음 수나 가중치를 조정한다.
- 가중치 갱신과 5묶음 뒤의 두 번째 실행도 같은 항목(시간, 묶음별 실측÷예측, 건수의 합)을 적는다. 첫 실행(4묶음, 11분 59초)과 두 번째 실행(5묶음, 8분 49초), 같은 코드의 세 번째 실행(10분 9초)의 결과는 Context에 있다. 네 번째(9분 37초)와 다섯 번째(11분 48초, 묶음 1 경고) 실행의 결과도 Context에 있다.
- 프론트 전용 경로(`backend=false`)를 확인한 임시 PR의 결과(8절 4번). 건너뛴 묶음이 `gh pr checks`와 PR 화면에서 어떻게 보였는지도 적는다.
- 위 '실제 Actions에서만 확인되는 것'을 하나씩 확인한 결과(`changes` 요약과 `gate` 요약, `gh pr checks`).
