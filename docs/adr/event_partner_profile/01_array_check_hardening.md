# ADR: EVENT_PARTNER 프로필 배열 CHECK 보강

- 상태: **Proposed** (설계 리뷰와 사람 승인을 거쳐 PR에서 확정)
- 결정일: **2026-12-02** (NSU-166 설계 세션, 김동엽)
- 관련: [ADR event_partner_profile/00](./00_event_partner_profile_api.md), [05 EVENT_PARTNER 프로필 API §5·§6](../../api/05_event_partner_profile.md), [ADR artist_profile/00](../artist_profile/00_artist_profile_api.md) Rationale F2·Consequences "V7의 같은 허점", [ADR event_management/05](../event_management/05_event_music_conditions.md)(V14 `ck_events_genres_distinct`), [09 아티스트 프로필 API §9](../../api/09_artist_profile.md), NSU-166(GitHub #252), NSU-119, NSU-121

---

## Decision

새 Flyway 마이그레이션 하나로 `event_partner_profiles`의 배열 `CHECK`를 보강한다. 앱 코드와 공개 API는 바꾸지 않는다.

1. **지역 `CHECK` 교체**: `ck_event_partner_profiles_region_codes`를 같은 이름으로 다시 만든다. V7의 조건에 아래 두 조건을 더해 V11의 `ck_artist_profiles_region_codes`와 같은 조건을 갖춘다.
   - `COALESCE(array_lower(region_codes, 1), 1) = 1`: 하한이 1이 아닌 배열(`'[0:1]={11,26}'`)을 거절한다.
   - `array_position(region_codes, NULL) IS NULL`: `null` 원소가 있는 배열(`ARRAY['11,26', NULL]`)을 거절한다.
   - 차원 검사는 `CASE`로 먼저 평가한다. 1차원(또는 빈 배열)이면 나머지 조건을 `THEN` 분기에서 보고, 아니면 `FALSE`를 돌려준다. `array_position`은 다차원 배열에서 `0A000` 오류를 내고, PostgreSQL은 `AND`로 이은 조건의 평가 순서를 보장하지 않기 때문이다(문서 4.2.14 Expression Evaluation Rules). 그래서 2차원 배열은 언제나 `23514`로 거절된다. V11은 `AND`로 이은 식 그대로다(Consequences).
2. **행사 종류 중복 `CHECK` 추가**: 새 제약 `ck_event_partner_profiles_event_types_distinct`가 하한 1과 원소끼리 서로 다름을 본다. 허용 값·개수·차원을 보는 V7의 `ck_event_partner_profiles_event_types`는 그대로 둔다.
3. **한 문장, 바로 검증**: `SET LOCAL lock_timeout = '3s'` 뒤 `ALTER TABLE` 한 문장으로 지역 `CHECK`를 지우고 다시 만들며 중복 `CHECK`를 더한다. `NOT VALID`는 쓰지 않는다. 기존 행은 이 문장 안에서 한 번 훑어 검사한다.
4. **기존 행은 고치지 않는다**: 새 조건을 어기는 행이 있으면 마이그레이션이 실패하고 아무것도 바뀌지 않는다. 데이터가 있는 DB(시연 서버 등)에 배포하기 전에 확인 쿼리(Consequences)로 어기는 행이 없는지 본다.
5. **지역 원소의 중복·정렬은 `CHECK`로 보지 않는다**: 정규형은 지금처럼 서버 정규화와 점검 함수 `check_event_partner_profile_regions()`가 맡는다. V11도 같다.
6. **파일**: 작성 시점 이름은 `V17__harden_event_partner_profile_array_checks.sql`이다. 작성 시점 main의 최대 번호는 V15이고, V16은 열린 PR #301(NSU-128)이 쓰고 있어 V17로 썼다. 번호는 미리 예약하지 않고 머지 직전에 main 최대 번호 + 1로 맞춘다(ADR event_management/05와 같은 규칙). 테스트는 번호가 아니라 설명(`harden event partner profile array checks`)으로 이 마이그레이션을 찾는다.

```sql
SET LOCAL lock_timeout = '3s';

ALTER TABLE event_partner_profiles
    DROP CONSTRAINT ck_event_partner_profiles_region_codes,
    ADD CONSTRAINT ck_event_partner_profiles_region_codes CHECK (
        CASE
            WHEN COALESCE(array_ndims(region_codes), 1) = 1 THEN
                COALESCE(array_lower(region_codes, 1), 1) = 1
                AND cardinality(region_codes) <= 3
                AND array_position(region_codes, NULL) IS NULL
                AND array_to_string(region_codes, ',') ~ '^(([0-9]{2}|[0-9]{5})(,([0-9]{2}|[0-9]{5}))*)?$'
                AND cardinality(string_to_array(array_to_string(region_codes, ','), ','))
                    = cardinality(region_codes)
            ELSE FALSE
        END
    ),
    ADD CONSTRAINT ck_event_partner_profiles_event_types_distinct CHECK (
        COALESCE(array_lower(event_types, 1), 1) = 1
        AND (cardinality(event_types) < 2 OR event_types[1] <> event_types[2])
        AND (cardinality(event_types) < 3 OR (event_types[1] <> event_types[3]
                                               AND event_types[2] <> event_types[3]))
    );
```

## Context

V7(NSU-50)이 만든 두 배열 `CHECK`는 아래 값을 거절하지 못한다. API로는 이런 값이 들어오지 않는다. 그래서 직접 쓴 SQL과 마이그레이션 실수를 막는 마지막 방어선이 비어 있다.

| 값 | 열 | V7의 결과 | V11(아티스트 프로필)의 결과 |
|---|---|---|---|
| `ARRAY['11,26', NULL]` | 지역 | 통과 | 거절 |
| `'[0:1]={11,26}'` | 지역 | 통과 | 거절 |
| `'[0:0]={CONCERT}'` | 행사 종류 | 통과 | 공연 형태·장르의 같은 모양은 거절 |
| `{CONCERT,CONCERT}` | 행사 종류 | 통과 | 공연 형태·장르의 같은 모양은 거절 |

- **지역의 원인**: V7은 배열을 `array_to_string`으로 이어 붙여 형식을 본다. `array_to_string`은 `null` 원소를 건너뛴다. 쉼표가 든 원소 `'11,26'`(5자라 `VARCHAR(5)`에 들어간다)이 다시 나눈 개수를 하나 늘린다. 그래서 개수 비교(2 = 2)가 맞고 식 전체가 TRUE가 된다. 하한(`array_lower`) 검사는 처음부터 없다.
- **지역의 한계**: 원소가 5자 이하라 원소마다 쉼표는 하나뿐이다. `null` 원소 하나마다 쉼표 원소가 하나 있어야 통과한다. `ARRAY['11', NULL]`과 `ARRAY[NULL]`은 개수가 어긋나 V7도 거절한다.
- **행사 종류**: V7은 개수·허용 값·차원만 본다. NSU-121이 `events.genres`에서 찾은 허점(하한, 중복)과 같다. V14가 그 열에 `ck_events_genres_distinct`를 더해 막았다. `null` 원소는 허용 값 검사(`<@`)가 이미 거절한다.
- **앱 경로**: 요청 DTO가 행사 종류 중복을 `VALIDATION_ERROR`로 거절한다. 서버가 지역을 검증·정규화한다. 저장소는 Java 배열로 바인딩하므로 하한이 늘 1이다. 이 표에 쓰는 운영 코드는 이 저장소뿐이고 시드 스크립트는 없다.
- **어긴 행의 영향**: 저장소는 배열을 `List.of`로 읽는다. 직접 넣은 `null` 원소 행이 있으면 그 사용자의 조회가 `500`이 된다.
- **고칠 곳**: V7은 이미 적용되었다. 적용된 파일을 고치면 Flyway가 체크섬 불일치로 기동을 막고, 적용된 DB에는 반영되지도 않는다. 그래서 새 마이그레이션으로 바꾼다.
- **다른 배열 열**: main(V15 기준)의 배열 열은 `events.genres`(V5·V14), 아티스트 프로필의 세 열(V11), 이 표의 두 열뿐이다. 앞의 둘은 이미 막혀 있다.
- **근거**: NSU-166 AC("`event_partner_profiles`에 NULL 원소를 가진 지역 배열을 직접 INSERT하면 `CHECK`가 거절한다"), ADR artist_profile/00 Rationale F2와 Consequences "V7의 같은 허점".
- 공개 API(엔드포인트, 요청·응답, 오류 코드)는 바뀌지 않는다. 05에서 바뀌는 곳은 §5의 저장 제약 설명과 §6의 테스트 기준이다.
- 외부 데이터·서비스가 필요한 일이 아니므로 `public-api-scout`는 쓰지 않았다.

## Rationale

### 1. 행사 종류의 하한·중복을 어디서 막을지

| 관점 | **별도 제약 추가 (채택)** | 허용 값 `CHECK`에 합쳐 교체 | 이번에는 지역만 고침 |
|---|---|---|---|
| 정확성 | API 규칙(중복 없음)을 DB도 보장한다 | 같음 | 직접 쓴 SQL의 중복·하한 이동이 남는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 지역 `CHECK`와 같은 `ALTER`의 훑기 한 번에 검사한다. 행마다 비교 몇 번이 는다 | 같음 | 기준 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | `EventType` 값을 더하는 마이그레이션은 허용 값 `CHECK`만 바꾼다(V14와 같은 나눔) | 값을 더할 때마다 하한·중복 조건까지 다시 적어야 한다 | 차이 없음 |
| 운영 부담 | 제약이 하나 는다 | 차이 없음 | 같은 허점을 고치는 마이그레이션이 나중에 또 필요하다 |
| 사용자 경험 | 차이 없음(API로는 들어오지 않는 값) | 차이 없음 | 차이 없음 |
| 구현량 | `ADD CONSTRAINT` 하나와 테스트 | 같음 | 가장 작음 |

AC는 지역만 말한다. 행사 종류도 같은 잠금과 같은 훑기 안에서 끝나므로 함께 고친다(범위는 2026-12-02 지휘 세션과 맞췄다).

중복 `CHECK`는 차원을 다시 보지 않는다. V7의 허용 값 `CHECK`가 이미 1차원만 받기 때문이다(V5에는 차원 검사가 없어 V14는 차원도 넣었다). 하한 검사는 중복 `CHECK`에 둔다. 쌍 비교(`event_types[1]` 등)가 하한 1을 전제로 하기 때문이다.

### 2. 잠금과 적용 방식

| 관점 | **한 `ALTER`, 바로 검증 (채택)** | 같은 마이그레이션에서 `NOT VALID` 뒤 `VALIDATE` | 마이그레이션 둘로 나눔(`NOT VALID` → 다음 파일에서 `VALIDATE`) |
|---|---|---|---|
| 정확성 | 커밋할 때 모든 행이 새 조건을 만족한다 | 같음 | 두 파일 사이에는 검증되지 않은 제약이 있다. 둘째 파일이 실패하면 `NOT VALID`로 남는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 훑기 동안 `ACCESS EXCLUSIVE`를 쥔다. 10만 행(17MB)에서 약 64ms | `ACCESS EXCLUSIVE`가 커밋까지 남아 `VALIDATE`도 그 잠금 아래서 돈다. 잠금 이득이 없다(실측) | `ACCESS EXCLUSIVE`는 훑기 없이 짧다. 훑기는 `SHARE UPDATE EXCLUSIVE`라 읽기·쓰기를 막지 않는다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 잠금 시간이 행 수에 비례한다. 이 표는 EVENT_PARTNER 한 명당 한 행이다 | 채택안과 같음 | 행 수와 무관하게 쓰기를 막지 않는다 |
| 운영 부담 | 잠금을 3초 안에 못 얻으면 실패하고 다시 배포한다 | 채택안과 같음 | 번호 두 개를 맞추고 중간 상태(`NOT VALID`)를 테스트·문서로 다뤄야 한다 |
| 사용자 경험 | 잠금 경합이 없으면 10만 행이어도 프로필 읽기·쓰기가 0.1초 안쪽으로 기다린다(로컬 실측). 다른 트랜잭션이 표를 잡고 있으면 잠금을 얻기까지의 대기(최대 3초)가 더해진다 | 채택안과 같음 | 기다림이 가장 짧다. 다만 `NOT VALID` 추가도 `ACCESS EXCLUSIVE`라 잠금 대기는 같다 |
| 구현량 | 문장 하나 | 문장 넷(새 이름으로 추가, 검증, 옛 제약 삭제, 이름 바꾸기) | 파일 둘 |

이 크기의 표에서는 나눠서 얻는 것이 없다. V14도 한 `ALTER`로 더하고 바로 검증했다.

`lock_timeout`은 V6~V15와 같은 이유로 둔다. 다른 트랜잭션이 표를 잡고 있을 때 `ACCESS EXCLUSIVE` 요청이 대기열에 서면, 그 뒤에 온 이 표의 읽기·쓰기도 함께 기다린다. 3초 뒤 실패하면 이 대기가 풀린다.

### 3. 새 조건을 어기는 기존 행

| 관점 | **고치지 않고 실패 (채택)** | 뜻이 같은 정리만 함(V14 방식) | `NOT VALID`로 새 행만 막음 |
|---|---|---|---|
| 정확성 | 데이터를 바꾸지 않는다. 어기는 행이 있으면 마이그레이션 전체가 롤백된다 | 하한 이동과 행사 종류 중복은 같은 집합으로 다시 쓴다. `null` 원소 행은 뜻을 알 수 없어 채택안처럼 실패한다 | 어기는 옛 행이 남는다. 그 행의 다른 열만 바꾸는 UPDATE도 실패한다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 훑기 한 번 | 어기는 행을 찾는 UPDATE 훑기가 한 번 더 | 훑기 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 어기는 행이 있으면 그 배포가 한 번 실패한다. 이 마이그레이션의 변경은 롤백되므로, 마지막으로 커밋된 버전에 맞는 이미지로 되돌린다(Consequences). 배포 전 확인 쿼리로 미리 막는다 | `null` 원소 행이 있으면 채택안과 같다. 바뀐 행을 알리지 않는다 | 검증되지 않은 제약이 남고 언젠가 `VALIDATE`가 따로 필요하다 |
| 사용자 경험 | 어기는 행이 있는데 확인 없이 배포하면 새 버전이 뜨지 않는다. 배포 방식에 따라 이전 이미지로 되돌릴 때까지 서비스가 멈춘다 | `null` 원소 행이 있으면 채택안과 같다 | 배포는 멈추지 않는다. `null` 원소가 남은 행은 그 사용자의 조회가 `500`이 된다 |
| 구현량 | 가장 작음 | UPDATE 한 문장과 정리 테스트 | 가장 작음. 다만 "모든 제약 검증 완료" 테스트의 예외가 된다 |

어기는 행은 직접 쓴 SQL로만 생긴다(Context의 앱 경로). `null` 원소 행은 바르게 고칠 방법이 없어 어느 안이든 사람이 봐야 한다. 뜻이 같은 정리는 이 실패 경로를 없애지 못하면서, 드문 두 경우를 위해 UPDATE와 테스트를 더한다.

V14가 행을 고친 것과 다른 점이 여기다. V14가 막은 경우(중복, 2차원, 하한 이동)는 모두 뜻이 같게 고칠 수 있어 실패 경로가 남지 않았다. 그래서 여기서는 행을 고치지 않고, 배포 전 확인 쿼리로 실패를 미리 막는다.

### 4. 지역 원소의 중복·정렬

| 관점 | **`CHECK`로 보지 않음 (채택, V11과 같음)** | 중복 없음을 `CHECK`에 더함 | 오름차순까지 `CHECK`에 더함 |
|---|---|---|---|
| 정확성 | 정규형은 서버 정규화와 점검 함수가 본다. 직접 쓴 SQL의 중복은 DB가 바로 막지 않는다 | 중복은 막는다. 정규형의 나머지(시·도와 그 안의 시·군·구 공존, 시·군·구가 하나뿐인 시·도)는 지역 목록이 있어야 알 수 있어 `CHECK`로 볼 수 없다 | 정렬도 막는다. 나머지는 왼쪽과 같다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음(원소 3개 이하) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 개편 마이그레이션을 "코드 이전 → 다시 정규화 → 점검 함수" 순서로 쓸 수 있다(ADR 00 Consequences) | 이전 UPDATE가 중간에 같은 코드 두 개를 만들면(예: `29`·`46` → `12`) `CHECK`가 그 UPDATE를 막는다. 이전과 정규화를 한 UPDATE로 써야 한다 | 왼쪽과 같고, 정렬까지 한 UPDATE에 넣어야 한다 |
| 운영 부담 | 정규형 규칙이 점검 함수 한 곳에 있다 | 정규형 규칙이 `CHECK`와 점검 함수 두 곳에 나뉜다 | 왼쪽과 같음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 없음 | 쌍 비교 셋 | 비교가 더 는다 |

### 실행으로 확인한 것

PostgreSQL 18.6 일회용 컨테이너(`pgvector/pgvector:0.8.6-pg18`, 테스트·로컬과 같은 이미지)에 저장소의 V1~V15를 적용해 확인했다.

| 확인한 것 | 결과 |
|---|---|
| V7에 `ARRAY['11,26', NULL]`, `'[0:1]={11,26}'` 넣기 | 통과한다(재현). 아티스트 프로필 표는 둘 다 `23514`로 거절한다 |
| V7 지역 식을 그 값으로 직접 평가 | TRUE다. `NULL`이 되어 통과한 것이 아니다 |
| `ARRAY['11,26,27', NULL, NULL]` | `22001`(`VARCHAR(5)` 초과). 원소마다 쉼표는 하나뿐이다 |
| 새 지역 `CHECK` | `['11,26',NULL]`, `['11','22,33',NULL]`, `'[0:1]={11,26}'`, `'[0:0]={11}'`, `'[2:2]={11}'`, 2차원을 모두 `23514`로 거절한다. `['11','11680','36']`과 `[]`는 통과한다 |
| 새 중복 `CHECK`와 V7 허용 값 `CHECK` | `'[0:0]={CONCERT}'`, `{CONCERT,CONCERT}`, `{CONCERT,WEDDING,CONCERT}`, `{WEDDING,CONCERT,CONCERT}`, 2차원, `{CONCERT,NULL}`을 모두 `23514`로 거절한다. `{CONCERT,WEDDING,OTHER}`와 `{WEDDING,CONCERT}`는 통과한다 |
| 정상 행이 있는 표에 적용 | 행이 그대로이고 표의 `CHECK`가 모두 `convalidated = true`다 |
| 어기는 행이 있는 표에 적용 | `check constraint "ck_event_partner_profiles_region_codes" of relation "event_partner_profiles" is violated by some row`로 실패하고 아무것도 바뀌지 않는다 |
| 다른 트랜잭션이 표를 `ROW EXCLUSIVE`로 잡고 있을 때 | 3초 뒤 `canceling statement due to lock timeout`으로 실패한다 |
| 잠금 | 한 트랜잭션의 `ADD CHECK`는 `AccessExclusiveLock`이다. 같은 트랜잭션의 `NOT VALID` + `VALIDATE`는 `AccessExclusiveLock`과 `ShareUpdateExclusiveLock`을 함께 쥔다. 트랜잭션을 나누면 `VALIDATE`는 `ShareUpdateExclusiveLock`만 쥔다 |
| 걸리는 시간(이 기기 Docker) | 10만 행(17MB)에서 위 `ALTER` 한 문장이 63~64ms다. 지역 `CHECK`만 바꾸면 57~59ms, 따로 한 `VALIDATE`는 55~61ms다 |

## Consequences

- **롤백**: 앱 코드가 바뀌지 않으므로 이전 이미지로 앱만 되돌려도 된다. 이전 앱은 이 마이그레이션이 적용된 DB로도 뜬다(Flyway 기본 `ignoreMigrationPatterns=*:future`). 이전 앱의 쓰기도 새 조건을 만족한다. 제약까지 되돌려야 하면 forward 마이그레이션으로 `ck_event_partner_profiles_event_types_distinct`를 지우고 지역 `CHECK`를 V7 정의로 다시 만든다. 데이터를 바꾸지 않으므로 잃는 것이 없다.
- **배포 전 확인 쿼리**: 데이터가 있는 DB에 배포하기 전에 아래 쿼리가 0행인지 본다. PR 설명에도 적는다.

  ```sql
  SELECT user_id
  FROM event_partner_profiles
  WHERE array_position(region_codes, NULL) IS NOT NULL
     OR COALESCE(array_lower(region_codes, 1), 1) <> 1
     OR COALESCE(array_lower(event_types, 1), 1) <> 1
     OR cardinality(event_types) <> (SELECT count(DISTINCT t) FROM unnest(event_types) AS t);
  ```

  - V7의 지역 `CHECK`가 1차원만 받으므로 이 쿼리의 `array_position`은 오류를 내지 않는다.
  - 행이 나오면 배포하지 않는다. 사람이 그 행을 보고 고친 뒤 배포한다.
- **확인 없이 배포했는데 어기는 행이 있으면**: 이 마이그레이션의 트랜잭션이 롤백된다. 이 마이그레이션의 제약과 `flyway_schema_history` 행은 남지 않는다. 새 앱은 뜨지 않으므로 아래 순서로 복구한다.
  1. `flyway_schema_history`에서 마지막으로 성공한 버전을 확인한다. Flyway는 파일마다 커밋하므로, 한 배포에 여러 버전이 함께 적용되면 이 마이그레이션 앞의 파일은 이미 커밋되어 있다.
  2. 그 버전의 스키마와 맞는 이미지로 되돌린다. 이 마이그레이션만 남은 배포(DB가 바로 앞 버전)라면 직전 이미지다. 앞 파일이 데이터를 바꿨다면(예: V8의 이메일 소문자화) 그 파일이 있는 이미지여야 한다.
  3. 위 쿼리로 행을 찾아 고치고 다시 배포한다.
  - 배포 전에는 DB의 현재 버전과 이 배포가 함께 적용할 파일을 확인하고, 확인 쿼리를 그 배포 전에 돌린다.
  - ADR 00이 버린 "기동마다 점검하는 콜백"과는 다르다. 그 콜백은 어긋난 한 행 때문에 이전 버전으로 되돌려도 기동하지 못한다. 이 마이그레이션은 한 번만 돌고, 실패해도 자기 변경을 남기지 않는다.
- **행사 종류 값을 더하는 마이그레이션**: 허용 값 `CHECK`(`ck_event_partner_profiles_event_types`)만 `DROP` + `ADD`로 바꾼다. 중복 `CHECK`는 값과 무관해 그대로 둔다. ADR 00 Consequences의 "두 `CHECK`를 같은 마이그레이션에서 고친다"는 `ck_events_event_type`과 이 허용 값 `CHECK`를 말한다.
- **개수 상한과의 묶임**: 중복 `CHECK`는 원소 3개까지를 쌍으로 비교한다. 상한(허용 값 `CHECK`의 `cardinality(event_types) <= 3`)을 올리는 마이그레이션은 중복 `CHECK`도 함께 바꾼다. V14의 `ck_events_genres_distinct`도 같다.
- **조건의 평가 순서(`CASE`)**: PostgreSQL 문서는 `AND`로 이은 조건의 평가 순서를 보장하지 않고, 순서를 정해야 하면 `CASE`를 쓰라고 한다. 그래서 지역 `CHECK`는 차원 검사를 `CASE`의 조건에 두고 `array_position`을 `THEN` 분기에 둔다(PR #318 강석윤 님 리뷰 반영, 2026-12-03). `CASE`도 상수 식은 계획 단계에서 미리 계산할 수 있지만, 이 분기의 식은 모두 열 값을 읽으므로 해당하지 않는다. 스키마 테스트는 2차원 배열이 SQLSTATE `23514`와 이 제약 이름으로 거절되는지, 제약 정의에서 `array_position`이 `CASE`의 차원 검사 뒤 분기에 있는지 확인한다(05 §6).
  - V11 `ck_artist_profiles_region_codes`는 `AND`로 이은 식 그대로 둔다. 이 이슈의 범위(이 표의 배열 `CHECK`) 밖이고, 지금 PostgreSQL 18.6에서는 적힌 순서대로 평가되어 2차원 배열을 `23514`로 거절한다. 순서가 바뀌면 아티스트 프로필의 2차원 배열 스키마 테스트가 실패해 드러난다. 같은 `CASE`로 바꿀지는 후속 이슈로 정한다.
- **거절 이유 확인**: `VARCHAR(5)`를 넘는 값의 `22001`도 Spring에서 같은 `DataIntegrityViolationException`이 된다. 그래서 새로 더하는 거절 테스트는 거절한 제약 이름까지 확인한다(05 §6).
- **V15 롤백 테스트(구현 범위)**: `IdentityVerificationRollbackIntegrationTest`는 DB를 최신 버전까지 올린 뒤, 이전 앱을 흉내 내려고 V15 파일만 뺀다. V15 뒤에 파일이 생기면 이전 앱에도 V15보다 높은 버전이 남고, Flyway는 빠진 V15를 `Missing`으로 보아 기본 무시 패턴(`*:future`)으로도 검증을 통과하지 못한다. 이전 앱의 파일을 V14 이하만 두게 고친다. DB도 V15까지만 올리고, 무시 패턴을 끈 검증이 V15 때문에 실패하는지 확인한다(DB를 최신까지 올리면 뒤 버전 때문에도 실패해 V15 경계를 증명하지 못한다). 그러면 뒤에 버전이 더해져도 같은 롤백 경계를 검증한다. PR #301(NSU-128, V16)이 파일 필터를 같은 방식(`version(f) < 15`)으로 이미 고친다. DB를 V15에서 멈추는 수정은 이 PR에만 있으므로, 뒤에 머지되는 쪽이 병합할 때 이 수정을 남긴다. 그 PR이 먼저 머지되면 main을 병합해 따르고, 아니면 이 PR이 같은 수정을 넣는다. 어느 쪽이든 구현 세션은 이 테스트를 새 마이그레이션과 함께 돌린다.
- **개편 마이그레이션 테스트**: `ProfileRegionMigrationIntegrationTest`는 V11 뒤의 버전마다 정규형 행을 넣고 한 버전씩 적용하므로 이 마이그레이션도 거친다. 그 시드(행사 종류는 빈 배열, 지역은 정규형)는 새 조건을 만족한다.
- **아티스트 프로필 테스트 한 줄**: `ArtistProfileSchemaIntegrationTest`의 지역 거절 값에 `ARRAY['11,26', NULL]`을 더한다. 지금 값 `ARRAY['11', NULL]`은 V7의 식도 거절하므로, F2가 막은 허점이 다시 생겨도 잡지 못한다. 09 §9의 "DB 제약" 행은 이미 이 값을 적고 있다.

## Excluded

| 뺀 것 | 이유 | 이어서 할 곳 |
|---|---|---|
| 지역 원소의 중복·정렬 `CHECK` | Rationale 4 | 없음(점검 함수) |
| 어기는 기존 행 자동 정리 | Rationale 3 | 없음(배포 전 확인 쿼리) |
| 앱 코드·API 계약 변경 | 앱 경로는 이미 막는다. 빈 곳은 DB 방어선뿐이다 | 없음 |

## Reused

- V11 `ck_artist_profiles_region_codes`의 조건(차원 검사만 `CASE`로 감쌌다)
- V14 `ck_events_genres_distinct`의 하한 검사와 쌍 비교. 허용 값 `CHECK`와 따로 두는 나눔도 같다
- V6~V15의 `SET LOCAL lock_timeout = '3s'`
- 마이그레이션 테스트의 모양: `EventMusicConditionsMigrationIntegrationTest`(설명으로 버전 찾기, 같은 컨테이너의 별도 데이터베이스, `lock timeout`까지 걸린 시간 측정, 실패 뒤 `flyway_schema_history` 확인)
- 기존 스키마 테스트 `EventPartnerProfileSchemaIntegrationTest`와 개편 마이그레이션 테스트 `ProfileRegionMigrationIntegrationTest`
- 새 의존성은 없다

## Rejected Alternatives

- **V7 파일 수정**: Flyway가 체크섬 불일치로 기동을 막고, 이미 적용된 DB에는 반영되지 않는다.
- **같은 마이그레이션에서 `NOT VALID` 뒤 `VALIDATE`**, **마이그레이션 둘로 나눔**: Rationale 2. 이 크기의 표에서는 얻는 것이 없다.
- **뜻이 같은 정리만 하는 UPDATE(V14 방식)**, **`NOT VALID`로 새 행만 막기**: Rationale 3.
- **`null` 원소까지 자동으로 고침**: `'11,26'`이 두 코드를 뜻하는지 오타인지 알 수 없다. 나눈 결과가 지역 목록과 정규형을 만족한다는 보장도 없다.
- **지역 하한·`null` 검사를 별도 제약으로**: 지역 `CHECK`에는 값 목록이 없어, 값을 더하는 마이그레이션이 이 제약을 바꿀 일이 없다. V11처럼 한 제약에 두는 편이 읽기 쉽다.
- **`AND` 순서에 맡김(V11과 같은 식 모양)**: 처음에는 V11과 모양을 맞추려고 골랐다. PostgreSQL이 평가 순서를 보장하지 않아, 순서가 바뀌면 2차원 배열이 `23514` 대신 `0A000`으로 실패할 수 있다. PR #318 리뷰에서 `CASE`로 바꿨다(Consequences).
- **지역 정규형을 `CHECK`로**: Rationale 4.
