# ADR: CI 묶음 검사가 JUnit이 발견한 테스트 클래스 목록으로 빠진 테스트를 확인한다

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-11** (NSU-231 후속 설계 세션)
- 위험도: MEDIUM (CI 검사 변경. 운영 코드, API, DB 변경 없음)
- 관련: NSU-231(GitHub #396), [02 backend test shards](02_backend_test_shards.md)(이 ADR이 02의 1절 YAML의 컴파일 step, 3절 4·5번, 4절의 층 표 ① 행·`verify`의 확인 목록·(b)·(d)·'알려진 한계'·'후속'·'건수', 6절의 요약 표, 7절 1번의 `includes`·`verify` 시험과 2번의 명령, Consequences의 거짓 실패 항목, '뺀 것'의 classpath 조상 행, 재사용의 `zipfile`을 바꾼다. 02의 바뀐 곳에는 `(ADR 03으로 바뀜)`을 달았다). Linear 이슈는 무료 한도 때문에 아직 없다(만들어지면 적는다).

---

## Decision

묶음 job이 "이 묶음에서 돌았어야 할 테스트 클래스"를 JUnit의 발견 결과로 정한다. 컴파일 step에서 Gradle dry-run으로 묶음 필터 없이 테스트 클래스를 발견하고, `verify`는 발견한 클래스 이름과 실제 실행 결과의 클래스 이름을 `$`까지 똑같이 대조한다. 소스 정규식과 클래스 파일·jar 스캔으로 JUnit의 발견 규칙을 흉내 내던 판정(02 4절 (b)·(d))과 `includes`의 소스 검사는 지운다.

- 테스트를 하나도 빼지 않는다는 보장은 그대로다. 테스트가 있는 클래스가 어느 묶음에서도 돌지 않으면 CI가 실패한다(파라미터 테스트만 있는 클래스 포함).
- 02 4절의 알려진 거짓 실패 다섯 가지는 없어진다(4절).
- 새 거짓 실패는 다섯 경우이고, 모두 조용히 빠지지 않고 크게 실패한다(4절). 테스트 모양에서 오는 것은 셋이다. 부모 클래스에서 상속한 `@Nested`, 클래스 템플릿(`@ParameterizedClass`, `@ClassTemplate`), 다른 클래스를 가리키는 소스 URI를 준 동적 테스트다. 2026-12-11 저장소와 열린 PR 8개에 셋 모두 0건이다. 나머지 둘은 `test`에 필터를 더할 때와 Gradle을 올려 `dryRun` 동작이 바뀔 때다.
- 늘어나는 시간은 묶음마다 dry-run 한 번이다. 로컬에서 2.3초였고 CI 실측은 7절에 적는다.

결정은 다섯 가지다.

1. 새 init script `backend/scripts/ci_test_discovery.init.gradle`이 dry-run 전용 Test 작업 `ciDiscoverTests`를 등록한다(1절).
2. 묶음 job의 컴파일 step이 `./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle`을 돈다. 발견을 위한 job은 따로 만들지 않는다(2절).
3. `verify`는 (a)·(c)를 그대로 두고, (b)를 발견 대조로 바꾸고, (d)를 (b)에 합쳐 지우고, (e)와 발견 검사 D1~D5를 더한다. `includes`는 소스 검사 대신 발견 검사를 테스트 전에 한다(3절).
4. 대조하는 이름은 결과 XML `testcase`의 `classname`이다. 발견 쪽은 dry-run 결과 XML에서, 실행 쪽은 실제 결과 XML에서 읽는다. 테스트 이벤트로 클래스를 묶음에 귀속하는 방법은 쓰지 않는다(Rationale '대조 단위').
5. 지우는 것: 소스 정규식(`scan_test_sources`), 클래스 파일·jar·classpath를 읽어 테스트 주석을 찾는 코드, init script의 classpath 파일 쓰기, `includes`·`verify`의 `--sources-dir`·`--classpath` 인자, 그 시험들(5절).

### 1. 발견 작업 `ciDiscoverTests`

| 설정 | 값 | 이유 |
|---|---|---|
| `testClassesDirs`, `classpath`, `javaLauncher` | `test` 작업의 값을 그대로 복사한다 | 실제 실행과 같은 클래스 폴더, 라이브러리, JDK로 발견한다 |
| `useJUnitPlatform()` | 필터 없이 새로 건다 | `build.gradle`의 `test`에는 태그·엔진·이름 필터가 없다(2026-12-11 확인). 묶음 필터(`include`)도 물려받지 않는다 |
| `dryRun` | `true` | JUnit이 테스트를 실행하지 않고 '건너뜀'으로 보고한다 |
| JUnit XML 결과 | `build/ci-shard/discovered` | 실제 결과 폴더(`build/test-results/test`)와 섞이지 않는다. 묶음 artifact(`build/ci-shard`)에 함께 올라간다 |
| HTML 보고서 | 끈다 | 쓰지 않는다 |
| binary 결과 | 정하지 않는다(Gradle 기본값은 작업 이름별 폴더다) | `test`의 폴더와 겹치지 않는다 |

- `build.gradle`은 고치지 않는다. `test`의 `dependsOn bootJar, seedJar`, 시스템 속성, 환경 변수는 테스트를 실행할 때만 필요하므로 복사하지 않는다.
- 입력(클래스 폴더, classpath)이 같으면 Gradle이 작업을 건너뛸 수 있다(UP-TO-DATE). 그래도 결과 XML은 작업의 출력이라 그대로 남고, 입력이 같으므로 발견 결과도 같다. CI의 묶음 job은 빈 작업 폴더에서 시작하므로 매번 돈다.
- 묶음용 `ci_test_shard.init.gradle`은 적용 대상을 이름이 `test`인 작업으로 좁힌다. 두 init script를 함께 써도 발견 작업이 묶음 필터를 물려받지 않게 하려는 것이다. classpath 파일(`build/ci-shard/test-classpath.txt`) 쓰기는 지운다. `-PshardIncludes`가 없거나, 파일이 없거나, 비면 실패하는 동작은 그대로다.

### 2. 어디서 돌리나

묶음 job마다 컴파일 step에서 돈다.

```yaml
      - name: 테스트 클래스 컴파일과 발견
        working-directory: backend
        run: ./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle
```

- `includes`와 `verify`의 명령 글자는 바뀌지 않는다. 두 명령에 더하는 인자 `--discovered-dir`의 기본값이 `backend/build/ci-shard/discovered`다.
- 다섯 묶음이 같은 입력으로 같은 발견을 다섯 번 한다. 묶음은 동시에 돌므로 벽시계 시간은 한 번 값이다.
- `includes`가 테스트 전에 발견 검사를 한다. 발견이 깨졌으면 테스트 step(run 48766143288에서 묶음마다 6~10.5분)을 기다리지 않고 실패한다.

### 3. 대조 규칙

기호:

- U: 클래스 폴더의 최상위 클래스 이름 집합(02 3절 1번, 그대로).
- A: 이 묶음에 배정한 최상위 클래스 이름 집합(`assigned.txt`).
- D: 발견 결과 XML의 `testcase` `classname` 집합. D3에 걸린 줄은 뺀다. 중첩 클래스는 `Outer$Inner`로 들어 있다.
- X: 이 묶음의 실제 결과 XML의 `testcase` `classname` 집합(02와 같다. `testcase`가 없는 결과 파일은 실행 증거로 치지 않는다).
- 바깥(c): 이름 c의 첫 `$` 앞부분.
- E: D 중 바깥이 A에 있는 이름. 이 묶음에서 돌았어야 할 클래스다.

`verify`는 묶음마다 아래를 확인하고 하나라도 어기면 실패한다.

| 기호 | 규칙 | 막는 것 | 02와의 관계 |
|---|---|---|---|
| (a) | X의 바깥은 모두 A에 있다 | `-I`가 빠져 전체가 도는 것, 다른 묶음의 클래스가 도는 것 | 그대로 |
| (b) | E의 이름은 모두 X에 똑같이(`$` 포함) 있다 | 배정했는데 돌지 않은 테스트 클래스와 중첩 테스트 클래스 | 02의 (b)·(d)를 대신한다 |
| (c) | X가 비지 않았다 | 아무것도 돌지 않은 묶음 | 그대로 |
| (e) | X의 이름은 모두 D에 있다 | 발견이 실제 실행보다 작아 (b)가 덜 요구하는 것(발견 설정이 실제와 다르거나 발견이 깨졌다) | 새로 더한다 |

(a)·(b)·(e)가 모두 맞으면 E와 X는 같은 집합이다.

발견 검사 D1~D5는 한 함수로 둔다. `includes`는 테스트 전에(D2 제외), `verify`는 대조 직전에 같은 함수를 부른다.

| 기호 | 실패 조건 | 뜻 |
|---|---|---|
| D1 | 발견 폴더가 없거나, `TEST-*.xml`이 없거나, `testcase`가 0개다 | 발견이 돌지 않았거나 깨졌다 |
| D2 | 발견 폴더와 결과 폴더가 같은 경로다(`verify`만. 실제 경로로 비교한다) | dry-run 결과를 실제 결과로 읽으면 (b)가 공허하게 통과한다 |
| D3 | `classname`이 비었거나 공백이 든 줄이 있다(예: `Gradle Test Run :ciDiscoverTests`) | 발견이 클래스 이름을 잃었다. 알려진 원인은 클래스 템플릿이다(4절). D4·D5보다 먼저 보고하고, 이 줄은 D4·D5와 D에서 뺀다 |
| D4 | '건너뜀'이 아닌 `testcase`가 있다 | 발견 결과가 dry-run 결과가 아니다 |
| D5 | 바깥이 U에 없는 발견 이름이 있다 | 클래스를 모으는 코드(`list_classes`)가 놓친 클래스다. 그 클래스는 어느 묶음에도 배정되지 않아 (b)가 보지 못한다 |

(b)가 빠진 테스트를 모두 잡는 근거는 다섯 단계다.

1. D는 Gradle과 JUnit이 묶음 필터 없이 돌릴 클래스의 이름이다. 실제 실행과 같은 엔진, 클래스 폴더, classpath로 얻는다.
2. D5가 맞으면 D의 모든 이름의 바깥이 U에 있다. U의 모든 클래스는 정확히 한 묶음에 배정된다(02 4절 ① 구성).
3. 그래서 D의 모든 이름은 정확히 한 묶음의 E에 들고, 그 묶음의 (b)가 실행을 요구한다.
4. 조용히 빠질 수 있는 것은 발견과 실제 실행이 함께 놓친 클래스뿐이다. 그런 클래스는 묶기 전(한 job의 전체 실행)에도 돌지 않았으므로 묶음 검사의 범위가 아니다.
5. 발견이 실제보다 작아지는 사고는 (e)가 크게 실패시킨다.

실패 문장은 이 ADR을 가리킨다.

- (a)에서 묶음 밖 바깥 클래스가 모두 중첩 이름(`$` 포함)에서 왔으면, 상속한 `@Nested`일 수 있다고 4절을 가리킨다.
- (b)·(e)·D3은 4절의 알려진 한계를 가리킨다.

요약(02 4절 '건수'와 6절의 표)에는 U, 묶음 크기의 합, A, D(모든 묶음에서 같아야 한다), E와 그중 중첩 이름 수, X와 그중 중첩 이름 수, 테스트 건수, 예측 초, 실측 초, 실측÷예측을 쓴다. 분할이 겹치지도 빠지지도 않으므로 다섯 묶음의 E 합은 D와 같다.

### 4. 없어지는 한계와 새 한계

**없어지는 것.** 02 4절 표의 다섯 경우에 02가 요구하던 클래스 이름은 발견 결과에 나오지 않는다. 그래서 (b)가 그 실행을 요구하지 않는다. 모양 실험(Context)에서 그 이름들은 dry-run 발견에도 실제 실행에도 없었다. 다섯째 경우의 실제 테스트 클래스(`p.RealTest`)는 둘 다에 있다.

| 02 4절의 경우 | 02에서 실패하던 곳 | 이 ADR에서 |
|---|---|---|
| 테스트 주석 타입을 변수 타입으로만 쓰는 보조 클래스 | (b) ② | 발견에 없어 요구하지 않는다 |
| 부모의 `@Test`를 주석 없이 재정의해 끈 하위 클래스 | (b) ② | 같다 |
| JUnit이 돌리지 않는 중첩 구조(`@Nested` 없는 inner 클래스, `private` 중첩 클래스) | (d) | 같다. JUnit은 발견 경고를 표준 오류에 남긴다(Context 모양 실험) |
| 블록 주석·텍스트 블록 안에서 줄 머리에 온 테스트 주석 이름 | (b) ① | 소스를 읽지 않는다 |
| 파일 이름과 다른 테스트 클래스(`p/Tests.java` 안의 `class RealTest`) | `includes`의 소스 검사 | 소스를 읽지 않는다. `p.RealTest`는 발견되고 실행된다 |

`includes`의 소스 검사를 지우는 근거는 셋이다(비교는 Rationale '`includes`의 소스 검사'). 02 4절 '후속'은 이 검사를 "컴파일 누락을 잡는 장치라 발견 결과로 대신할 수 없다"며 남기려 했고, 이 ADR은 그 판단을 바꾼다.

- 묶음 검사가 지키는 것은 "묶기 전 한 job의 전체 실행이 돌렸을 테스트를 묶음이 빠뜨리지 않는다"이다. 컴파일되지 않은 소스는 묶기 전에도 돌지 않았다. 컴파일 오류는 컴파일 step이 먼저 실패시킨다.
- 이 검사의 다른 목적(클래스를 모으는 코드가 놓친 클래스 잡기)은 D5가 JUnit 기준으로 대신한다.
- 그래서 클래스 이름을 소스 선언에서 읽는 방법(클래스 파일의 `SourceFile` 속성 등)도 필요 없다('뺀 것').

**새 한계: 거짓 실패.** 경계는 02 4절과 같다. 조용한 누락은 장치로 막고, 크게 실패하는 경우는 이 표에 적는다. 표에 없는 경우도 같은 경계로 다룬다. 2026-12-11 현재 저장소와 열린 PR 8개(#384, #388, #389, #419, #420, #421, #423, #424)에 모두 0건이다.

| 경우 | 어디서 어떻게 실패하나 | 피하는 법 |
|---|---|---|
| 부모 클래스에 선언한 `@Nested` 클래스를 하위 클래스가 상속해 돌린다 | 결과 이름은 부모의 중첩 이름(`Parent$Inner`)이라 바깥이 부모다. 부모와 하위 클래스가 다른 묶음이면 하위 클래스의 묶음에서 (a)가 실패한다. 부모가 추상 클래스면 부모의 묶음에서도 (b)가 실패한다(그 묶음에서는 그 중첩 클래스가 돌지 않는다). 같은 묶음이면 통과한다. 묶음 배정은 가중치가 정해 개발자가 고를 수 없다 | `@Nested` 클래스를 실제로 도는 구체 클래스 안에 선언한다. 필요해지면 '뺀 것'의 이벤트 귀속을 다시 본다 |
| 클래스 템플릿(`@ParameterizedClass`, `@ClassTemplate`) | dry-run에서 클래스 이름을 잃어 발견 결과에 `classname`이 `Gradle Test Run :ciDiscoverTests`인 줄이 생긴다. 모든 묶음에서 D3이, 그 클래스의 묶음에서 (e)가 실패한다 | 메서드 단위 `@ParameterizedTest`로 쓴다. 필요해지면 '뺀 것'의 이벤트 귀속이나 Launcher `TestPlan`을 다시 본다 |
| `build.gradle`의 `test`에 태그·엔진·이름 필터를 더한다 | 발견 작업은 필터 없이 발견하므로, 필터로 뺀 클래스를 (b)가 요구한다 | 같은 필터를 발견 작업(init script)에도 넣는다 |
| Gradle을 올리며 `dryRun`(`@Incubating`)의 동작이 바뀐다 | 결과를 만들지 않으면 D1이, 테스트를 실제로 실행하면 D4가 실패한다 | 동작을 확인하고 init script를 고친다 |
| 동적 테스트(`@TestFactory`)에 다른 클래스를 가리키는 소스 URI를 준다 | dry-run은 팩토리를 부르지 않아 발견에는 팩토리 클래스의 한 줄만 있다. 실제 실행의 결과 이름이 그 다른 클래스가 되면 (e)가 실패한다(실험하지 않았다. 지금 저장소에 `@TestFactory`가 없다) | 동적 테스트에 소스 URI를 주지 않는다 |

위 표의 첫 두 줄은 두 묶음으로 나눠 돌린 실험(Context '묶음 실험')에서 확인했다.

### 5. 테스트로 강제한다

1. **파이썬 단위 시험** `backend/scripts/tests/test_ci_test_shards.py`(`backend-lint`가 PR마다 돌린다).
   - 발견 결과 읽기: `classname`과 '건너뜀' 여부를 읽고, D3 줄을 가려낸다.
   - 발견 검사: D1~D5를 각각 어기는 입력은 실패한다. 클래스 템플릿 줄(`classname` `Gradle Test Run :ciDiscoverTests`, '건너뜀' 아님)은 D3 문장만 내고 D4로 보고하지 않는다.
   - `verify` (b): 파라미터 테스트만 있는 클래스(발견에 '건너뜀' 한 줄)의 결과가 없으면 실패한다. 형제 중첩 클래스 둘 중 하나의 결과만 있으면 실패한다. 자기 테스트가 있는 바깥 클래스는 중첩 클래스 결과만 있으면 실패한다. 테스트가 `@Nested` 안에만 있는 바깥 클래스(발견에 `Outer$Inner`만 있다)는 중첩 클래스 결과로 통과한다.
   - `verify` (e): 결과에만 있는 이름은 실패한다.
   - `verify` (a)·(c): 02와 같다. (a)의 묶음 밖 이름이 모두 중첩 이름이면 실패 문장이 이 ADR 4절을 가리킨다.
   - 02의 거짓 실패 다섯 경우는 통과한다. 클래스 폴더에 그 클래스 파일이 있고(상수 풀에 주석 이름이 든 것 포함) 소스에 줄 머리 `@Test`가 있어도, 발견에 없으면 요구하지 않는다.
   - `includes`: 발견 검사(D1, D3, D4, D5)를 어기면 패턴 파일을 쓰기 전에 실패한다. 소스를 읽지 않으므로 소스에만 있는 클래스로 실패하지 않는다.
   - 실패 문장이 이 ADR을 가리킨다. 요약에 D, E, X가 나온다.
   - init script 글자: 발견용은 `ciDiscoverTests`를 등록하고 `dryRun`과 `ci-shard/discovered`를 담으며 `include`를 담지 않는다. 묶음용은 이름이 `test`인 작업에만 적용되고 `test-classpath.txt`를 쓰지 않는다.
   - 지우는 시험: 소스 스캔, 클래스 파일·상수 풀·jar·classpath 읽기, 상속·합성 주석 판정, `includes`의 소스 검사.
2. **`CiWorkflowTest`**: 컴파일 명령 단언을 `./gradlew testClasses ciDiscoverTests -I scripts/ci_test_discovery.init.gradle`로 바꾼다. 나머지(묶음 명령, `includes`·`verify` 명령, `verify`의 `if: always()`, `--tests`·`-x`·`|| true` 금지)는 그대로다.
3. **코드 변이**: 구현 세션이 코드를 `Edit`으로 깨고, 시험이 실패하는지 보고, `Edit`으로 되돌린다. 깰 곳은 여덟이다: (b)를 바깥 이름으로 비교, (e) 끄기, D1 끄기, D2 끄기, D3을 D4 뒤로 옮기기, D4 끄기, D5 끄기, `includes`의 발견 검사 끄기.
4. **실제 데이터 변이**: 이 PR의 첫 CI 실행의 묶음 artifact로 로컬에서 `verify`를 돌린다. 파라미터 테스트만 있는 클래스 하나(예: `com.nsu.capstone.music.DeadlineTest`)와 중첩 클래스 하나(`ConnectionWaitRollbackIntegrationTest$Both`)의 결과 XML을 지우면 (b)가 실패해야 한다. 한 클래스의 발견 XML을 지우면 (e)가 실패해야 한다. 되돌리면 통과해야 한다. 설계 때 같은 변이를 run 48766143288의 artifact에 scratch 스크립트로 해 보았다(Context).
5. **실제 CI 한 번**: 다섯 묶음의 D가 같고, E 합이 D와 같고, 모든 묶음에서 E와 X가 같은지 본다(PR 본문).

### 6. 넘어가는 순서

1. `pull_request` 실행은 PR 병합 커밋의 `ci.yml`과 스크립트를 함께 쓴다(02 8절 1번). 이 PR이 머지되면 열린 PR은 다음 실행부터 새 검사를 받는다. 이미 끝난 실행의 결과는 옛 검사의 결과로 그대로 쓸 수 있다.
2. 검사 이름과 job 구성은 바뀌지 않는다. `gh pr checks`의 목록도 같다.
3. 열린 PR 8개(2026-12-11)에 클래스 템플릿이나 상속한 `@Nested`를 더하는 PR은 없다. `@Nested`를 더하는 PR은 #389 하나이고, 그 `@Nested`는 상속되지 않는 구체 클래스 안에 있다. 따로 할 일은 없다.

### 7. 늘어나는 CI 시간

- 로컬(2026-12-11, Gradle 데몬 재사용): 컴파일 뒤 발견 작업만 2.3초였다.
- CI: 이 PR의 첫 실행에서 묶음 job의 컴파일 step 시간을 run 48766143288(#400 머지 커밋 414f879e의 `main` 실행, 같은 step이 `./gradlew testClasses`)의 33~42초와 비교해 이 절과 PR 본문에 적는다.
- `verify`는 jar 259개를 읽지 않으므로 02의 약 1.1초보다 짧아질 것으로 본다. run 48766143288의 `verify` step은 1~2초였다. 실측은 같은 실행에서 적는다.

---

## Context

- Gradle 문서(Context7, 2026-12-11): `Test.dryRun`(`Property<Boolean>`, 기본 `false`, 명령줄 `--test-dry-run`과 같다)은 Gradle 8.3부터 있고 `@Incubating`이다. JUnit 4·5는 실행했을 테스트를 '건너뜀'으로 보고하고, 보고서는 그대로 만든다. `reports.junitXml.outputLocation`은 작업마다 바꿀 수 있다. 사용자 정의 Test 작업은 `testClassesDirs`와 `classpath`를 직접 정한다.
- JUnit 문서(Context7, Launcher API): dry-run 모드(`junit.platform.execution.dryRun.enabled`)에서 Launcher는 테스트를 실행하지 않고, 모든 테스트는 건너뛰고 컨테이너는 성공한 것처럼 listener에 알린다. 템플릿(파라미터·반복 테스트, 테스트 팩토리)의 호출은 실행할 때 만들어지므로, 모양 실험에서 템플릿 하나는 '건너뜀' 한 줄로 나왔다.
- 현재 트리 동등성 실험(2026-12-11, 414f879e, 로컬 Gradle 9.7.1, JUnit 6.0.3, JDK temurin-25.0.4.1): 1절과 같은 설정(결과 폴더 위치만 다르다)의 발견 작업을 돌렸다. 결과 XML 534개, `testcase` 3,600개가 모두 '건너뜀'이었다(실제 실행은 약 5,490건). U는 607개다. 발견한 이름 534개는 바깥 클래스 531개와 중첩 클래스 3개이고, 바깥으로 묶으면 532개다. 02의 판정(① 소스 ∪ ② 클래스 파일, classpath 조상과 합성 주석 포함)을 U 전체에 돌린 값과 차이가 0이다. 바깥은 532개로 같고, 중첩은 3개(`ConnectionWaitRollbackIntegrationTest$Both`·`$ConnectionWaitOnly`, `AudioUrlApiIntegrationTest$WhenPlaybackIsOff`)로 같다. ②로 든 이름은 모두 발견 이름에 있고, 발견의 바깥은 모두 U에 있다. 같은 커밋의 `main` 실행(run 48766143288, 다섯 묶음)의 결과 XML도 534개이고(`testcase` 5,490건), 클래스 이름 534개가 발견 이름과 정확히 같다(양쪽 차이 0).
- 새 규칙을 실제 실행에 적용(같은 날, scratch 스크립트): run 48766143288의 다섯 묶음 artifact(배정 목록과 결과 XML)와 위 발견 결과로 3절의 규칙을 돌렸다. D3·D4·D5는 0건이다. 묶음 1~5의 E는 92, 100, 117, 112, 113이고 모두 X와 같아 (a)·(b)·(e)가 0건이다(E 합 534가 D와 같다). 결과 XML 하나를 지운 사본으로 다시 돌리면, 파라미터 테스트만 있는 `com.nsu.capstone.music.DeadlineTest`(`@ParameterizedTest` 둘)와 중첩 클래스 `ConnectionWaitRollbackIntegrationTest$Both`가 각각 묶음 3의 (b)로 실패한다.
- 모양 실험(같은 날, 같은 Gradle·JUnit, 저장소 밖의 실험 프로젝트): dry-run 발견과 실제 실행의 결과 이름을 모양별로 비교했다.

| 모양 | dry-run 발견 | 실제 실행 |
|---|---|---|
| 테스트 주석 타입을 필드·지역 변수 타입으로만 쓰는 보조 클래스(`FieldTypeHelper`) | 없음 | 없음 |
| 부모 `@Test`를 주석 없이 재정의한 하위 클래스(`DisabledByOverride`) | 없음 | 없음 |
| `@Nested` 없는 inner 클래스, `private static` 중첩 클래스의 `@Test` | 없음(JUnit이 발견 경고를 표준 오류에 남김) | 없음 |
| 블록 주석 안 줄 머리 `@Test`인 보조 클래스(`BlockCommentHelper`) | 없음 | 없음 |
| `Tests.java` 안의 `class RealTest` | `p.RealTest` 1줄 | `p.RealTest` 통과 1 |
| `@TestFactory`만 | '건너뜀' 1줄 | 동적 테스트 2건 통과 |
| `@RepeatedTest`만, `@ParameterizedTest`만 | 각 1줄 | 3건씩 통과 |
| `@Nested`에만 테스트(`NestedOnly$Inner`) | `$Inner` 1줄 | `$Inner` 통과 |
| 클래스 `@Disabled` | '건너뜀' 2줄 | '건너뜀' 2줄 |
| 추상 부모·인터페이스 `@Test` 상속, 합성 주석(`@FastTest`) | 있음 | 있음 |
| `static` 중첩 클래스(`@Nested` 없음)의 `@Test` | `Outer$StaticNested` | 같음 |
| **`@ParameterizedClass`(클래스 템플릿)** | **classname이 `Gradle Test Run :ciDiscoverTests`, name이 `ParamClass`인 줄 하나('건너뜀' 아님)** | `p.ParamClass` 통과 2 |

- 묶음 실험(같은 날, 같은 실험 프로젝트): 02의 `ci_test_shard.init.gradle`로 두 묶음을 실제로 돌리고 3절의 규칙을 적용했다. 묶음 X에는 부모 `ConcreteParent`, 추상 부모 `AbstractParentWithNested`와 나머지를, 묶음 Y에는 하위 클래스 `ConcreteChild`, `ChildOfAbstractNested`를 넣었다.
  - X: (b)가 `p.AbstractParentWithNested$Inner`로 실패했다. 추상 부모의 중첩 클래스는 X에서 돌지 않는다. `p.ConcreteParent$In`은 X에서도 돌았다.
  - Y: (a)가 실패했다. 묶음 밖 바깥 클래스 `p.AbstractParentWithNested`, `p.ConcreteParent`는 결과 이름 `p.AbstractParentWithNested$Inner`, `p.ConcreteParent$In`에서 왔다.
  - 클래스 템플릿 `p.ParamClass`: 발견 결과 파일 `TEST-Gradle-Test-Run--ciDiscoverTests.xml`에 `classname` `Gradle Test Run :ciDiscoverTests`, 이름 `ParamClass`, '건너뜀' 아님인 줄이 생겼다. 두 묶음 모두 D3에 걸렸고, X에서는 실행한 `p.ParamClass`가 발견에 없어 (e)도 실패했다.
- 이벤트 귀속 실험(같은 날): Gradle `TestListener`로 테스트와 묶음(suite) 이벤트마다 (가장 바깥 클래스, 클래스) 짝을 모았다. 실험 프로젝트의 모든 모양에서 dry-run과 실제 실행의 짝 집합이 같았다(클래스 템플릿과 상속한 `@Nested` 포함). 현재 트리의 dry-run에서는 짝 535개, 가장 바깥 클래스 532개였고, 바깥이 서로 다른 짝(상속한 `@Nested`)은 0개였다. 같은 일을 하는 `afterTest`·`afterSuite` 클로저는 deprecated이고 Gradle 10에서 지운다는 경고가 났다(`addTestListener(TestListener)`로 바꾼다). 발견 작업이 UP-TO-DATE로 건너뛰어지자 listener가 돌지 않아 짝 파일이 생기지 않았다.
- 02의 판정 코드 범위: `scan_test_sources`(① 소스 정규식, `includes`와 `verify`), `read_class_header`·`Classpath`·`annotation_descriptors`·`lineage_headers`·`junit_test_classes`(② 클래스 파일·jar 스캔), init script의 `test-classpath.txt` 쓰기다. `verify` 한 번은 약 1.1초였다(02 4절).
- 열린 PR 8개(2026-12-11)의 diff에 `@ParameterizedClass`, `@ClassTemplate`, `@TestFactory`, `@TestTemplate`는 없다. 새 추상 부모 `PerformanceVideoLinkIntegrationTestBase`(#420)와 `SavedArtistIntegrationTestBase`(#421)가 생기지만 `@Nested`는 없다. `@Nested`를 더하는 PR은 #389 하나다.

---

## Rationale

### 발견 목록을 얻는 방법

| 관점 | 전용 dry-run 작업(선택) | `test --test-dry-run` | JUnit Launcher `TestPlan` 프로그램 | ConsoleLauncher |
|---|---|---|---|---|
| 정확성 | 실제 실행과 같은 Gradle·JUnit 경로다(같은 클래스 폴더, classpath, JDK, Gradle의 클래스 선택). 현재 트리에서 02 판정과 차이 0이고, 모양 실험에서 다섯 거짓 실패 모양이 발견에 없다 | 같은 경로이고 `test`에 필터가 생기면 함께 물려받는다. 대신 결과가 실제 결과 폴더(`build/test-results/test`)에 써진다. 실제 실행 전에 옮기지 않으면 지워지고, 옮기다 섞이면 dry-run 결과를 실제 결과로 읽어 (b)가 공허하게 통과한다 | JUnit의 발견은 같지만 클래스를 고르는 경로가 Gradle과 다르다(Gradle은 클래스 파일을 스캔해 inner 클래스를 빼고 JUnit에 넘긴다). 같게 맞추는 코드를 따로 써야 한다 | 자체 클래스 선택 옵션(클래스 이름 필터 등)을 Gradle과 같게 맞춰야 한다. 어긋나면 발견이 실제와 달라진다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 컴파일 뒤 2.3초(로컬), 테스트 JVM 한 번 | dry-run은 같다. `test`의 `dependsOn bootJar, seedJar`가 따라와 jar 만들기가 컴파일 step으로 옮겨 온다. 결과를 옮기는 step이 더해진다 | JVM 한 번. Gradle에서 classpath를 꺼내 넘기는 단계가 더 있다 | JVM 한 번. 새 jar를 내려받는다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 클래스 수가 늘어도 같다. 클래스 템플릿은 이름을 잃는다(4절) | 같다 | 클래스 템플릿도 `TestIdentifier`의 소스(`ClassSource`)로 클래스 이름을 얻을 수 있다(실험하지 않았다) | 확인하지 않았다 |
| 운영 부담 | init script 하나(Groovy 20줄 안팎). `dryRun`이 `@Incubating`이라 Gradle을 올릴 때 바뀔 수 있다(D1·D4가 크게 실패시킨다) | 결과를 옮기는 step과 그 단언이 는다. `@Incubating`은 같다 | 저장소에 없던 Java 프로그램과 classpath 전달을 관리한다. 파이썬 시험이 닿지 않는다 | 새 의존성(`junit-platform-console-standalone`)의 버전을 JUnit과 맞춘다 |
| 사용자 경험(개발자) | 같은 명령으로 로컬에서 재현된다 | 로컬에서 재현하면 `test`의 결과 폴더를 덮는다 | 재현하려면 classpath를 따로 꺼내야 한다 | 재현에 새 jar가 든다 |
| 구현량 | init script와 파이썬 | 위에 더해 결과를 옮기는 step | Java 프로그램, 파이썬, 시험하기 어려운 연결 | 의존성과 파이썬 |

권장안이 이기는 관점: 정확성(실제 실행과 같은 경로이고 결과 폴더가 섞이지 않는다), 운영 부담, 사용자 경험, 구현량. 지는 관점은 확장성(클래스 템플릿)이다. `--test-dry-run`만 `test`의 필터를 저절로 물려받는다. 지금은 필터가 없고, 필터를 더하면 (b)가 크게 실패해 알려 준다(4절).

### 어디서 돌리나

| 관점 | 묶음마다 컴파일 step(선택) | 별도 job 하나 | 집계 job(`backend-test`) |
|---|---|---|---|
| 정확성 | 묶음마다 같은 커밋, 같은 컴파일 결과로 발견한다. 묶음의 클래스 폴더와 발견의 클래스 폴더가 같다 | 다른 job의 컴파일 결과로 발견해 넘긴다. 두 컴파일 결과가 같다는 가정이 하나 는다 | 모든 묶음 결과를 한곳에서 대조한다. 정확성은 같다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 묶음마다 dry-run 한 번(로컬 2.3초). 다섯 묶음이 동시에 돌아 벽시계 시간은 한 번 값이다 | 묶음이 그 job을 기다리면(`needs`) 컴파일 한 번(약 1분)만큼 늦어진다 | 묶음이 끝난 뒤 artifact 다섯 개를 내려받는 시간이 는다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 묶음 수와 상관없다 | 한 실행의 동시 job이 9개에서 10개가 되어 두 실행이 한도 20을 채운다(02 Context) | 묶음이 늘면 내려받을 양이 는다 |
| 운영 부담 | step 하나의 명령만 바뀐다 | `actions/download-artifact`(02가 뺀 것), job 하나, 그 단언이 는다 | `download-artifact`가 필요하고 머지 판정 job의 실패 지점이 는다 |
| 사용자 경험(개발자) | 실패가 그 묶음 요약에 보인다. 발견이 깨지면 `includes`가 테스트 전에 실패한다 | 발견 실패가 다른 job에 보인다 | 실패가 모든 묶음이 끝난 뒤에 보인다 |
| 구현량 | 가장 적다 | 중간 | 많다 |

권장안이 이기는 관점: 성능, 확장성, 운영 부담, 사용자 경험, 구현량.

### 대조 단위

| 관점 | 결과 XML의 `classname`(선택) | 이벤트 짝(발견과 실행 모두) | 혼합(클래스 집합은 XML, 귀속만 이벤트) |
|---|---|---|---|
| 정확성 | 발견(dry-run XML)과 실행(실제 XML)이 서로 다른 실행의 Gradle 보고서다. 한쪽이 깨지면 다른 쪽과 어긋나 크게 실패한다. 상속한 `@Nested`와 클래스 템플릿은 크게 실패한다(4절) | 귀속이 정확하다(실험에서 모든 모양의 짝이 dry-run과 실제에서 같았다). 다만 두 쪽이 같은 listener 코드에서 나온다. listener가 어떤 모양을 놓치면 같은 클래스가 두 쪽에서 함께 빠져 조용히 통과한다 | 클래스 집합은 XML이 정해 공통 원인 누락이 없다. 짝이 없는 XML 이름과 짝 파일이 없는 경우를 실패로 해야 한다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음(이벤트 수천 건을 집합에 넣는다) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 상속한 `@Nested`나 클래스 템플릿을 쓰기 시작하면 이 결정을 다시 본다(지금 0건, 열린 PR 8개도 0건) | 두 모양도 그대로 된다 | 두 모양도 된다 |
| 운영 부담 | Gradle이 만든 XML과 파이썬 규칙만 본다. 규칙은 파이썬 시험과 변이로 지킨다 | `TestListener`를 묶음용 `test` 작업에도 붙인다. listener의 판단에는 파이썬 시험이 닿지 않는다(글자 단언뿐). 작업이 UP-TO-DATE로 건너뛰어지면 짝 파일이 없어(실험) `doNotTrackState`로 매번 돌려야 한다 | listener와 XML을 함께 관리한다 |
| 사용자 경험(개발자) | 지금 0건인 두 모양을 쓰면 크게 실패하고, 실패 문장이 4절을 가리킨다 | 두 모양에서도 거짓 실패가 없다 | 같다 |
| 구현량 | 가장 적다 | listener 30줄 안팎, 짝 파일 둘, 파이썬 | 가장 많다 |

권장안이 이기는 관점: 정확성(조용한 누락을 막는 보장이 Gradle의 보고서와, 시험이 닿는 파이썬 규칙에만 기댄다), 운영 부담, 구현량. 지는 관점은 확장성과 사용자 경험(지금 0건인 두 모양의 거짓 실패)이다. 경계는 02 4절과 같다. 조용한 누락은 장치로 막고, 크게 실패하는 경우는 한계로 적는다.

### `includes`의 소스 검사

| 관점 | 지운다(선택) | 남긴다(02 그대로) | 클래스 파일의 `SourceFile` 속성으로 소스와 클래스를 맞춘다 |
|---|---|---|---|
| 정확성 | 이 검사의 다른 목적(클래스를 모으는 코드가 놓친 클래스 잡기)은 D5가 JUnit 기준으로 대신한다. 컴파일되지 않은 테스트 소스는 더 알려 주지 않는다. 그런 소스는 묶기 전에도 돌지 않았다(4절) | 02 4절의 다섯째 거짓 실패(파일 이름과 다른 테스트 클래스)가 남는다. 정규식이 클래스 선언을 읽지 않고 파일 경로로 이름을 만들기 때문이다 | 다섯째 거짓 실패는 없어진다. '테스트가 있는 소스'는 여전히 정규식으로 정한다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 파일을 읽지 않는다 | 테스트 소스 전체를 읽는다 | 테스트 소스와 클래스 파일을 모두 읽는다. 셋 다 컴파일 step에 비해 작다(측정하지 않았다) |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | JUnit 발견을 따른다 | 새 소스 모양(한 파일에 여러 최상위 클래스 등)마다 정규식을 고친다 | 정규식에 더해 클래스 파일 형식이 바뀔 때 해석 코드를 고친다 |
| 운영 부담 | 정규식과 그 시험이 빠진다 | 정규식과 그 시험을 계속 관리한다 | 이 ADR이 지우는 상수 풀 해석보다 넓은 해석 코드(필드·메서드 다음의 속성 영역)를 새로 관리한다 |
| 사용자 경험(개발자) | 소스 모양 때문에 테스트 전에 실패하는 일이 없다 | 파일 이름과 다른 테스트 클래스를 쓰면 `includes`가 테스트 전에 실패한다 | 거짓 실패는 없다 |
| 구현량 | 지우기만 한다 | 바꾸지 않는다 | 가장 많다 |

권장안이 이기는 관점: 정확성(거짓 실패 하나가 없어지고 놓친 클래스는 D5가 잡는다), 확장성, 운영 부담, 사용자 경험, 구현량. 잃는 것은 컴파일되지 않은 테스트 소스를 알려 주던 신호다. 그런 소스는 묶기 전 한 job의 전체 실행도 돌리지 않았으므로 묶음 검사가 지키는 범위 밖이다.

---

## Consequences

좋아지는 것:

- 02 4절의 알려진 거짓 실패 다섯 가지가 없어진다.
- 판정이 JUnit 자신의 발견을 따른다. 상속, 합성 주석, 라이브러리 조상처럼 02가 하나씩 더하던 규칙을 더 넓히지 않아도 된다(클래스 이름을 잃는 모양은 제외).
- `ci_test_shards.py`에서 클래스 파일·jar 해석 코드와 그 시험이 빠진다.
- `includes`가 테스트 전에 발견 검사를 해서, 발견이 깨지면 테스트를 기다리지 않고 실패한다.

나빠지거나 주의할 것:

- 묶음마다 dry-run 한 번(로컬 2.3초)이 는다. 다섯 묶음이 동시에 돌아 벽시계 시간은 한 번 값이다.
- 판정이 Gradle `dryRun`(`@Incubating`)에 기댄다. Gradle을 올릴 때 D1이나 D4가 실패하면 init script를 고친다.
- 발견 작업은 `test`의 JUnit 설정을 복사하지 않고 필터 없이 새로 건다. `test`에 필터를 더하면 발견 작업도 같이 고쳐야 한다(4절).

알려진 한계:

- 4절의 새 한계 다섯(상속한 `@Nested`, 클래스 템플릿, `test`의 필터, `dryRun`의 변화, 동적 테스트의 소스 URI). 모두 크게 실패하고, 2026-12-11 현재 0건이다.
- 테스트 건수는 02처럼 보고만 한다. dry-run은 템플릿 하나를 한 줄로 보고하므로 발견으로 건수를 확인하지 않는다.

## 뺀 것

| 뺀 것 | 이유 | 다시 볼 시점 |
|---|---|---|
| 테스트 이벤트로 (가장 바깥 클래스, 클래스) 짝을 모아 발견과 실행 모두 대조 | 두 쪽이 같은 listener 코드에서 나와, listener가 어떤 모양을 놓치면 같은 클래스가 두 쪽에서 함께 빠져 조용히 통과한다. 판단이 파이썬 시험이 닿지 않는 Groovy에 있고, 묶음용 `test` 작업에도 listener를 붙여야 한다. 이 방법만 고치는 두 모양은 지금 0건이다 | 상속한 `@Nested`나 클래스 템플릿이 필요해질 때. 그때는 클래스 집합을 XML에서 읽고 이벤트는 귀속에만 쓴다. 짝이 없는 XML 이름과 짝 파일이 없는 경우는 실패로 하고, 작업은 `doNotTrackState`로 매번 돌린다 |
| `test --test-dry-run` | 결과가 실제 결과 폴더에 써져 옮기는 step이 들고, 섞이면 (b)가 공허하게 통과한다(Rationale) | 없음 |
| JUnit Launcher `TestPlan` 프로그램 | Gradle의 클래스 선택을 따로 맞춰야 하고 새 Java 프로그램을 관리한다 | 클래스 템플릿이 필요할 때 |
| ConsoleLauncher | 새 의존성이고 클래스 선택 옵션을 Gradle과 맞춰야 한다 | 없음 |
| 발견을 별도 job 하나에서 | `download-artifact`와 job이 늘고 동시 job 한도에 가까워진다(Rationale) | 없음 |
| 집계 job(`backend-test`)에서 대조 | 02의 '묶음 결과를 내려받아 합산'과 같은 이유 | 없음 |
| 클래스 파일의 `SourceFile` 속성으로 소스 파일 이름 확인 | 소스 검사를 지우므로 필요 없다(4절) | 없음 |
| 발견으로 테스트 건수 확인 | dry-run은 템플릿 하나를 한 줄로 보고해 건수가 실제와 다르다 | 없음 |

## 재사용

- Gradle `Test.dryRun`, init script(`-I`), Gradle의 JUnit XML 보고서.
- `ci_test_shards.py`의 `list_classes`, `outer_class`, `gradle_patterns`, `check_partition`, `read_results`, `describe_names`, 요약·경고 코드, 가중치 코드.
- `backend-lint`의 `python3 -m unittest discover backend/scripts/tests`, `CiWorkflowTest`의 명령 단언.
- 새로 쓰는 것: 발견 결과 읽기('건너뜀' 여부와 D3 줄이 필요해 `read_results`를 그대로 쓸 수 없다), 발견 검사 함수, 발견용 init script. `backend/scripts`, `.github/workflows`, `backend/build.gradle`을 검색했으나 발견 결과를 읽는 코드는 없다.

## 되돌리기

이 PR을 되돌린다. 02의 판정(소스·클래스 파일 스캔), init script의 classpath 파일 쓰기, 그 시험이 함께 돌아온다. `backend-test` 이름과 job 구성이 그대로라 ruleset은 바꾸지 않는다.

## 첫 CI 실행 기록(PR 본문에 적는다)

- 7절의 시간: 묶음 job의 컴파일 step 시간을 run 48766143288과 비교한 값, `verify` 시간.
- 5절 5번: 다섯 묶음의 D가 같은지, E 합이 D와 같은지, 모든 묶음에서 E와 X가 같은지.
- 5절 4번의 실제 데이터 변이 결과.
- 묶음 취소 표시: 이 PR의 실행에서 묶음이 시작된 뒤 그 실행을 취소해 `backend-test`의 결론을 읽는다(02 Consequences '실제 Actions에서만 확인되는 것'). 결과는 이 절에도 적는다.
