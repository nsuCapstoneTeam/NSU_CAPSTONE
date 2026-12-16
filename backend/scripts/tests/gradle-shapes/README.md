# gradle-shapes: 발견·실행 기록 실험 프로젝트

이 폴더는 `backend/scripts/ci_test_discovery.init.gradle`이 테스트 모양마다 무엇을 기록하는지 확인하는 작은 Gradle 프로젝트다.
ADR `docs/adr/ci_lint/03_test_discovery_check.md` 5절 6번의 Gradle 확인을 여기서 한다.
init script의 기록 코드(특히 조상을 걷는 줄)를 고치면 아래 명령을 모두 다시 돌린다.
CI는 이 확인을 돌리지 않는다. Maven Central에서 JUnit을 받고 Gradle 빌드를 따로 띄워야 하기 때문이다.

- 테스트 클래스 24개(`src/test/java/p`)는 설계 때 쓴 실험 프로젝트 `shapes2`와 같다.
- 자기 Gradle wrapper가 없다. `backend`의 wrapper에 `-p`로 이 폴더를 준다.
- 명령은 모두 `backend` 폴더에서, `JAVA_HOME`을 JDK 25로 두고 돌린다.
- `-I`의 상대 경로는 이 폴더 기준이다(`../../ci_test_discovery.init.gradle`).
- `build.gradle`의 손잡이는 셋이다. `-PjDry`는 JUnit 설정 시스템 속성으로, `-PpropsDir=props`는 `props/junit-platform.properties`를 classpath에 더해 `test`를 dry-run으로 돌린다. `-Pexcl=<패턴>`은 `test` 필터로 클래스를 뺀다.

## 결과 읽기

`check.py`가 `ci_test_shards.py`의 판정 함수로 `build` 결과를 읽고 문제를 한 줄씩 출력한다.

| 명령 | 판정 |
|---|---|
| `python3 scripts/tests/gradle-shapes/check.py` | 발견 검사(`check_discovery`, D1·D3~D6) |
| `python3 scripts/tests/gradle-shapes/check.py --run` | 발견 검사와 `verify_shard`의 (a)~(c), (e), (f). 클래스 폴더의 바깥 클래스를 모두 배정한 한 묶음으로 본다 |

## 1. 발견

```
./gradlew -p scripts/tests/gradle-shapes testClasses ciDiscoverTests -I ../../ci_test_discovery.init.gradle --rerun
python3 scripts/tests/gradle-shapes/check.py
```

기대 결과는 문제 2건이다.

- D3: classname `Gradle Test Run :ciDiscoverTests` 1건. 클래스 템플릿 `p.ParamClass`가 발견에서 이름을 잃는다(예상된 결과).
- D6 뿌리 밖 이름 2건: `p.ChildOfAbstractNested → p.AbstractParentWithNested$Inner`, `p.ConcreteChild → p.ConcreteParent$In`.
- 같은 바깥의 두 뿌리 `p.Outer$Base$Checks`는 보고되지 않는다. 기록 닫힘 문제는 없다.

## 2. 정상 실행

```
./gradlew -p scripts/tests/gradle-shapes test -I ../../ci_test_discovery.init.gradle --rerun
python3 scripts/tests/gradle-shapes/check.py --run
```

기대 결과는 문제 5건이다. 1번의 D3·D6 두 줄에 아래 세 줄이 더해진다. (c)는 통과한다.

- (f) 실행 기록이 기록 닫힘을 어긴다: 뿌리 `p.Other`.
- (f) 뿌리 집합이 다른 이름은 `p.Other: 실행 {p.Factory, p.Other}, 발견 {p.Other}` 하나다. `p.Factory`의 동적 테스트가 소스 URI `class:p.Other`로 `p.Other`의 이름을 낸다.
- (e) `p.ParamClass`. 실제 실행에서는 템플릿 줄이 클래스 이름을 가져서, D3으로 빠진 발견에 없는 이름이 된다.

## 3. dry-run 세 경로

2번의 `test` 명령 끝에 아래 인자 중 하나를 더해 돌리고 `check.py --run`으로 읽는다.

- `--test-dry-run`
- `-PjDry`
- `-PpropsDir=props`

세 경우 모두 `(c) 실행 기록에 성공하거나 실패한 개별 테스트가 0건이다`로 시작하는 줄이 나온다(문제 6건).
결과 XML에 템플릿 줄 `Gradle Test Run :test`가 남아 (a)·(e)·(f)도 이 이름으로 실패한다.

## 4. 제외 실행

2번의 `test` 명령 끝에 인자 하나를 더한다.

| 인자 | 기대 결과 |
|---|---|
| `'-Pexcl=p.Outer$Base*'` | (f) 뿌리 집합에 `p.Outer$Base$Checks: 실행 {p.Outer}, 발견 {p.Outer, p.Outer$Base}`가 더해진다(2번의 `p.Other`와 함께 2건) |
| `-Pexcl=p.Other` | (f) 뿌리 집합이 `p.Other: 실행 {p.Factory}, 발견 {p.Other}`다. 실행 기록의 기록 닫힘 줄은 없다(문제 4건) |
| `-Pexcl=p.Outer.Base`, `'-Pexcl=p.Outer$Base'` | 아무것도 빼지 않는다. 2번과 같은 5건이다 |

## 5. 실패하는 테스트

사본을 만들고, 사본의 `src/test/java/p/Fails.java`에 아래 클래스를 넣는다.

```
mkdir -p "$TMPDIR/shapes-fail"
cp -R scripts/tests/gradle-shapes/settings.gradle scripts/tests/gradle-shapes/build.gradle scripts/tests/gradle-shapes/src "$TMPDIR/shapes-fail/"
```

```java
package p;

import org.junit.jupiter.api.Test;

class Fails {
    @Test
    void f() {
        throw new AssertionError("boom");
    }
}
```

```
./gradlew -p "$TMPDIR/shapes-fail" test -I "$PWD/scripts/ci_test_discovery.init.gradle"
grep FAILURE "$TMPDIR/shapes-fail/build/ci-shard/run-record.tsv"
```

Gradle은 1로 끝난다. 그래도 실행 기록이 남고, `test leaf FAILURE p.Fails p.Fails` 줄이 있다.

## 6. 기록 지우기

기록 파일만 지우고 같은 명령을 다시 돌린다.

```
./gradlew -p scripts/tests/gradle-shapes test -I ../../ci_test_discovery.init.gradle
rm scripts/tests/gradle-shapes/build/ci-shard/run-record.tsv
./gradlew -p scripts/tests/gradle-shapes test -I ../../ci_test_discovery.init.gradle
```

두 번째 실행의 `test`는 UP-TO-DATE가 아니고 다시 돌아 `run-record.tsv`가 생긴다.
기록이 있는 채로 한 번 더 돌리면 `test`는 UP-TO-DATE다.

옛 기록을 지울 수 없게 한 뒤 다시 돌린다.

```
chmod a-w scripts/tests/gradle-shapes/build/ci-shard
./gradlew -p scripts/tests/gradle-shapes test -I ../../ci_test_discovery.init.gradle --rerun
chmod u+w scripts/tests/gradle-shapes/build/ci-shard
```

`test`가 테스트를 시작하기 전에 `java.nio.file.AccessDeniedException: .../build/ci-shard/run-record.tsv`로 실패한다.
