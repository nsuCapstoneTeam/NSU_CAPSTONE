# ADR: 검색 문구 매핑의 검증 범위 — AI 담당이 검증한 선택지로만 AI를 부른다

- 상태: **Accepted** (2026-12-10). 서버 협의 022가 시연 범위에 한해 Accepted다. AI 담당이 2026-12-10 시연 범위에 한해 승인했다(Backend 김동엽이 직접 확인해 2026-12-11에 기록했다. Slack 스레드에 승인 답글은 없다).
- 결정일: **2026-12-07** (NSU-159 설계 세션). 표현 방식은 2026-12-03 사용자 결정, 범위 값은 2026-12-07 AI 담당 회신이다.
- 바꾸는 결정: [00](./00_canonical_keyphrase.md) 결정 6(검증 여부를 매핑 버전 번호 하나로 판정). 버전 비교는 그대로 두고 검증 범위를 더한다.
- 후속 변경: [02](./02_widen_verified_scope_to_all_choices.md)(NSU-259, 2026-12-15)가 v1의 검증 범위를 모든 선택지로 넓혔다(시연용 제한 사용). 이 문서의 결정 2 표, 결정 5의 범위 표현, 결정 6의 근거 행 형식, 결정 8의 "범위 확대는 넣지 않는다"는 02가 대신한다. 판정 규칙(결정 1·3·4·7)과 매핑 v1의 문장은 그대로다. Context·Consequences·표가 "범위 밖은 `503`"이나 시연 시드 행사의 `503`을 말하는 곳은 이 PR(2026-12-10~12-14) 시점의 설명이다. 지금 범위는 02가 정한다. 화면의 "준비 중" 표시(`NOT_READY`)와 행사 등록 화면의 안내(결정 8의 B3)는 화면 PR #467이 없앤다.
- 관련: 서버 협의 016·017·[022](https://linear.app/nsu-capstone/document/022-검색-문구-매핑의-검증-범위시연용-제한-사용-705f81259883)(Accepted 2026-12-10, 시연 범위 한정), SSOT `AI-MATCH-050`(v1.20 초안 "Spring은 AI 담당이 검증한 매핑 버전으로만 AI를 부른다"), [02 추천 API §1.0·§5·§7·§8.4](../../api/02_recommendation_trust_and_new_artist.md#10-검색-문구), [recommendation_generation/01](../recommendation_generation/01_instant_recommendation.md) 결정 7·8.2절·9절, [AI 담당 회신 스레드(2026-12-07)](https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1796096977262739), [NSU-159 1단계 대조(2026-12-03)](https://linear.app/nsu-capstone/issue/NSU-159/%EA%B2%80%EC%83%89-%EB%AC%B8%EA%B5%AC-%EB%A7%A4%ED%95%91-ai-%EA%B2%80%EC%A6%9D-%EA%B2%B0%EA%B3%BC-%EB%B0%98%EC%98%81#comment-f7db2c8d), NSUAI-54, NSU-159, NSU-63, NSU-122, NSU-126

---

## Decision

1. **검증은 (매핑 버전, 검증 범위)의 짝이다.** `Keyphrase.mappingVerified()`는 아래 두 조건을 모두 만족할 때만 `true`다. `false`면 AI를 부르지 않는다(00 결정 6, `MappingGate`).
   - 문장을 만든 매핑 버전이 검증된 매핑 버전(`VERIFIED_MAPPING_VERSION`)과 같다. 0은 검증된 버전이 없다는 뜻이다(00 결정 6 그대로).
   - 고른 값이 모두 그 버전의 검증 범위 안이다. 검증 범위는 축(행사 종류·장르·분위기·템포·보컬)마다 AI 담당이 검증한 선택지 코드 목록이다. 고르지 않은 축과 행사 종류 `OTHER`는 문장에 들어가지 않으므로 보지 않는다(서버 협의 022 결정 2. AI 담당이 2026-12-07 시연 범위에 한해 동의했다([Slack 답글](https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1796635351177949?thread_ts=1796096977.262739&cid=C0C6ZQCHBV0))).
2. **v1의 검증 범위는 아래 표다.** 이 PR에서 `VERIFIED_MAPPING_VERSION`은 `1`이 된다(AI 담당 회신 3/5, 2026-12-07).
   - 2026-12-15 후속 변경: 아래 표는 이 PR 시점의 시연 범위다. 지금의 범위는 [02](./02_widen_verified_scope_to_all_choices.md)가 정한다.

   | 축 | 범위 안 | 범위 밖 |
   |---|---|---|
   | 행사 종류 | `WEDDING`, `CONCERT`, `SMALL_VENUE` | `UNIVERSITY_FESTIVAL`, `CAMPUS_EVENT`, `LOCAL_FESTIVAL`, `CORPORATE_EVENT` (`OTHER`는 보지 않는다) |
   | 장르 | `JAZZ`, `CLASSICAL` | `POP`, `BALLAD`, `ROCK`, `HIPHOP`, `ELECTRONIC`, `ACOUSTIC`, `TROT`(HOLD), `RNB_SOUL`(HOLD) |
   | 분위기 | `CALM`, `GRAND` | `ENERGETIC`, `CHEERFUL`, `EMOTIONAL`, `ROMANTIC` |
   | 템포 | 없음 | `SLOW`, `MEDIUM`, `FAST` (모두 HOLD) |
   | 보컬 | `INSTRUMENTAL` | `WITH_VOCALS`, `MALE_VOCALS`, `FEMALE_VOCALS` |

   - 범위의 근거는 AI 담당이 MSCLAP으로 검색해 본 baseline 문장(NSUAI-54) 가운데 템포가 없는 다섯 문장이다. 범위는 이 다섯 문장에 나온 코드의 합집합과 같다.

     | 근거 | 고른 값 | 문장 |
     |---|---|---|
     | G01-0 | 분위기 `GRAND` | `grand music` |
     | G02-0 | `CONCERT`, `CLASSICAL`, `GRAND`, `INSTRUMENTAL` | `grand instrumental classical music for a concert` |
     | V01-0 | 행사 종류 `SMALL_VENUE` | `music for a small cafe performance` |
     | J01-0 | `WEDDING`, `JAZZ`, `CALM`, `INSTRUMENTAL` | `calm instrumental jazz music for a wedding` |
     | J01-1 | `WEDDING`, `CALM`, `INSTRUMENTAL` | `calm instrumental music for a wedding` |

   - O01-0(`calm slow-tempo instrumental jazz music for a wedding`)은 템포 `SLOW`가 HOLD라 근거에서 뺀다.
   - 다섯 문장은 그 선택으로 `Keyphrase.of()`가 만든 문장과 글자 단위로 같다(1단계 대조). 고른 값은 문장에서 거꾸로 구했다. v1에서 각 문장을 만드는 선택은 하나뿐이다(`OTHER`는 고르지 않은 것과 같은 문장).
   - AI 담당 설명: 이 범위는 범위 안 모든 조합을 검증한 것이 아니고, 검색 품질을 보증하지도 않는다. "시연을 위한 제한된 매핑 사용"이며 "전체 운영 매핑 검증 완료"와 다르다(022 배경).
   - 범위 안 선택으로 만들 수 있는 서로 다른 문장은 95개다. 범위를 정한 근거는 위 다섯 문장이다. 95개 전체는 2026-12-07 AI 담당이 Spring `KeyphraseVocabulary`(main `317095a`)로 만들어 실제 MSCLAP과 일회용 PostgreSQL에서 기술 검증했다(95 통과, 0 실패, [Slack 답글](https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1796635351177949?thread_ts=1796096977.262739&cid=C0C6ZQCHBV0)). 기술 검증은 검색이 오류 없이 돌았다는 뜻이고 검색 품질 판정이 아니다. 이 기술 검증은 범위 안 문장이 오류 없이 돈다는 근거다. `VERIFIED_MAPPING_VERSION`을 1로 올리는 확정은 022 Accepted(2026-12-10, AI 담당 승인)가 맡는다.
3. **범위 밖이면 미검증과 같이 처리한다.** AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다. 행사 기준 추천(NSU-63)과 검색창 즉시 추천(NSU-122)이 같다.
   - `ErrorCode`, 응답 본문, 요청 검증(`400`)은 바꾸지 않는다. 화면이 할 일이 미검증 `503`과 같기 때문이다(recommendation_generation/01 결정 7).
   - 결과를 저장하지 않으므로 행사 기준 추천의 생성 횟수(02 §5.2)에 들지 않는다. 계정별 요청 한도(02 §5.3·§8.5)는 지금의 미검증 `503`처럼 1건을 쓴다.
   - 후보 곡이 없으면 매핑을 보기 전에 빈 목록이다(행사 기준 `201`, 즉시 추천 `200`, 02 §1).
   - 화면은 검색창에서 범위 밖 선택지를 "준비 중"으로 비활성 표시한다. 행사 등록·수정 화면은 선택을 허용하고 추천 버튼 옆에 안내한다(2026-12-03 사용자 결정). 화면 요청은 2026-12-07 Slack `#dev`로 보냈다.
4. **범위 판정은 `Keyphrase.of(conditions)`에서 한 번 하고, 결과를 `Keyphrase`에 담는다.** 선택 코드를 가진 곳이 여기뿐이다. 문장에서 코드를 되살리지 않는다(recommendation_generation/01 9절 NSU-159 행).
   - `Keyphrase`의 공개 메서드(`of`, `text`, `mappingVersion`, `mappingVerified`)와 `mappingVerified()`의 뜻("이 문장으로 AI를 불러도 되는가")은 그대로다. 새 공개 타입을 만들지 않는다.
   - `MappingGate`의 판정과 호출 모양, `SearchQuery`, `Recommendations`, AI 요청 본문(017)은 그대로다. 경로별 스위치를 만들지 않는다(recommendation_generation/01 8.2절).
5. **판정 규칙은 `KeyphraseVocabulary` 한 곳에 둔다.** 검증된 매핑 버전, 축별 범위 상수, 판정 메서드 하나다. AI 담당이 범위의 정의를 다르게 답하면(예: "검증한 문장 조합만") 이 파일의 범위 표현과 판정 메서드만 바꾼다(Rationale "정의가 다를 때의 모양").
6. **근거 없이 범위를 넓힐 수 없다. 테스트로 강제한다.**
   - 범위 안 코드는 모두 근거 선택 가운데 하나에 나온다. 근거 선택은 모두 범위 안이다.
   - 모든 유효한 조합에서 판정이 근거 표로 따로 구한 기대값과 같다. 범위의 경계를 예시 몇 개가 아니라 판정 규칙 전체로 묶는다.
   - 근거 문장은 그 선택으로 `Keyphrase.of()`가 글자 그대로 만든다.
   - 근거 표는 검증된 매핑 버전별로 둔다. `VERIFIED_MAPPING_VERSION`이 0이 아닌데 그 버전의 근거가 없으면 실패한다.
   - 범위만 바꿀 때는 매핑 버전을 올리지 않는다. 문장이 바뀌지 않기 때문이다(022 결정 5). 범위를 바꾸는 PR은 근거 표에 AI 담당의 새 근거(문장, Slack·Linear 링크)를 더한다.
   - 문장이 바뀌면 00 결정 6대로 매핑 버전을 올린다. 그 순간 두 버전이 달라져 범위와 관계없이 검증되지 않은 것이 된다. 새 버전은 빈 범위에서 시작하고, AI 담당 검증 뒤 `VERIFIED_MAPPING_VERSION`·범위·근거를 함께 바꾼다(022 결정 6).
7. **`MappingGate`의 `WARN`에 검색 문구를 더한다.** 예: `검증되지 않은 매핑이거나 검증 범위 밖 선택이라 AI를 부르지 않았다: mappingVersion {}, text {}`.
   - 운영자는 문장으로 사유를 가른다. 예를 들어 `slow-tempo`가 보이면 템포가 범위 밖이다. 버전만 찍으면 "버전 미검증"과 "범위 밖"을 구분하지 못한다(design-nsu-63 지적, 2026-12-03).
   - 문장은 매핑표 조각만 이은 값이다. 사용자가 입력한 문자열과 개인정보가 들어가지 않는다(00 결정 5, [logging/00](../logging/00_structured_logs_and_request_id.md) 결정 7). 로그 정적 검사(`LogSafetyChecker`)의 민감 단어에도 걸리지 않는다.
   - `Keyphrase`에 거절 사유를 더하지 않는다.
8. **이번 범위는 "범위 안만 연다"까지다.** 매핑 v2, `SMALL_VENUE` 문구 변경(`for a small venue performance` 검토), 범위 확대, 화면 선택지 API는 넣지 않는다. 필요하면 후속 이슈로 낸다(범위 확대는 2026-12-15에 [02](./02_widen_verified_scope_to_all_choices.md)로 했다).

### 022 Accepted (시연 범위 한정)

- 범위의 정의(결정 1의 둘째 조건): 축마다 목록이고, 고른 값이 모두 목록 안이면 조합도 연다. 고르지 않은 축과 `OTHER`는 보지 않는다. 서버 협의 022 결정 2다. AI 담당이 2026-12-07 18:22 시연 범위에 한해 동의했고, 범위 안 95문장을 기술 검증했다(95 통과, 0 실패, [Slack 답글](https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1796635351177949?thread_ts=1796096977.262739&cid=C0C6ZQCHBV0)).
- 022 상태: 2026-12-10 시연 범위에 한해 Accepted다. AI 담당이 시연 범위에 한해 승인했다(Backend 김동엽이 직접 확인해 2026-12-11에 기록했다. Slack 스레드에 승인 답글은 없다). 2026-12-09에 올린 [기한 공지](https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1796791844010149?thread_ts=1796096977.262739&cid=C0C6ZQCHBV0)의 기한(12-10 12:00)까지 이의도 없었다.
- 운영 안내: 문제가 생기면 `VERIFIED_MAPPING_VERSION`을 0으로 되돌린다. 그러면 이 PR 전처럼 두 경로가 모두 `503`으로 돌아간다.
- 검색 품질: 이 ADR과 022가 여는 것은 "매핑 v1 문장을 시연 범위 안에서 AI에 보내도 된다"까지다. 전체 운영 검증 완료(022 결정 7)와 개별 문구의 검색 품질 판정은 들지 않는다. AI 담당도 이 동의를 정식 품질 검증 완료로 보지 않는다고 했다.

### 결정 출처

| 결정 | 정한 곳 |
|---|---|
| 표현 방식(매핑 버전 + 검증 범위), 범위 밖 `503`, 화면 표시 | 2026-12-03 사용자 결정(지휘 세션 경유), 022 결정 1~7(2026-12-10 Accepted, 시연 범위 한정) |
| 범위 값 | AI 담당 회신 3/5(2026-12-07) |
| 시연 추천 장면은 검색창만, 시드 행사 값은 그대로 | 2026-12-07 사용자 결정 |
| `WARN`에 검색 문구 | 2026-12-03 설계 세션(design-nsu-63 지적 반영) |
| 판정 위치, 코드 모양, 근거 테스트 | 이 설계 세션(기술 판단, Rationale의 비교표) |

### NSU-159가 하는 일과 하지 않는 일

| 한다 (NSU-159) | 하지 않는다 |
|---|---|
| `KeyphraseVocabulary`의 검증 범위와 판정, `VERIFIED_MAPPING_VERSION = 1` | 매핑 v2, 문구 변경, 범위 확대 |
| `Keyphrase`가 `of()`에서 판정 결과를 담는다 | `MappingGate`의 판정·호출 모양, `Recommendations` |
| `MappingGate`의 `WARN` 문구 | 화면(`frontend/`): Slack `#dev`로 이성범 님께 요청했다 |
| 근거 테스트, 실제 `MappingGate` 통합 테스트(새 테스트 클래스) | 기존 통합 테스트의 이름 정리(NSU-87 머지 뒤) |
| 02 §1·§1.0·§5·§7·§8.4의 문장, 이 ADR, 00 결정 6의 한 줄 | 02 §2.0·§2.5, recommendation_generation/01, runbook(NSU-87이 고친다) |

## Context

- 00 결정 6은 검증 여부를 검증된 매핑 버전 번호(`VERIFIED_MAPPING_VERSION`, 지금 `0`) 하나로 판정한다. 그래서 "v1의 일부 선택지만 검증"을 표현할 수 없다. 번호를 1로 올리면 HOLD 선택지(템포, `TROT`, `RNB_SOUL`)까지 모두 AI로 간다.
- AI 담당의 답:
  - 2026-11-27: `MAPPING_VERSION = 1`, `VERIFIED_MAPPING_VERSION = 0` 유지를 권했다. 템포·`TROT`·`RNB_SOUL` 표현 비교는 HOLD다.
  - 2026-12-03: Spring 대조가 끝났다는 이유만으로 1로 바꾸기 어렵다고 했다. "시연을 위한 제한된 매핑 사용"과 "전체 운영 매핑 검증 완료"를 나눠 협의하자고 했다.
  - 2026-12-07(회신 3/5): 결정 2의 범위 값을 줬다. 근거는 NSUAI-54의 문장 질의이며, 범위 안 모든 조합을 검증한 것도 품질 보증도 아니라고 했다.
- 2026-12-03 사용자 결정(지휘 세션 경유): 표현 방식은 "매핑 버전 + 검증 범위"다(아래 비교표의 A2). 범위 밖 선택지는 검색창에서 "준비 중"으로 비활성 표시하고, 행사 화면은 선택을 허용하고 안내한다.
- 2026-12-07 사용자 결정: 시연 추천 장면은 검색창만 보여 준다. 시연 시드 행사의 값(`CAMPUS_EVENT`, `POP`·`BALLAD`)은 바꾸지 않는다. 이 행사는 범위 밖이라 행사 기준 추천이 `503`이다.
- 12-12 공개 조건: 외부 EVENT_PARTNER 계정이 검색창에서 실제 곡 카드를 1장 이상 받는다(recommendation_generation/01 8.2절). 그래서 범위 안에서는 실제로 AI를 불러야 한다.
- 1단계 대조(2026-12-03): baseline 여섯 문장(G01-0, G02-0, V01-0, J01-0, J01-1, O01-0)이 `Keyphrase.of()` 출력과 글자 단위로 같다. 행사 API는 행사 종류가 필수이고 장르가 1~3개라 G01-0·V01-0·J01-1의 선택을 받지 않는다(`400`). 이 세 선택은 즉시 추천으로만 보낼 수 있다.
- 지금 코드(main `317095aa`): `MappingGate.admit(Keyphrase)`가 `mappingVerified()`를 본다. `false`면 매핑 버전만 담은 `WARN` 한 줄을 남기고 빈 값을 돌려준다. 두 경로(`Recommendations`)는 `Keyphrase.of(conditions)`를 만들어 이 관문만 지난다. `SearchQuery`는 관문만 만든다(소스 검사 테스트).

## Rationale

### 사용하는 쪽에서 본 모양

호출하는 코드는 바뀌지 않는다.

```java
// 행사 기준 추천(NSU-63)과 즉시 추천(NSU-122): 지금 코드 그대로
Keyphrase keyphrase = Keyphrase.of(conditions);               // 문장, 매핑 버전, 검증 판정을 한 번에 만든다
Optional<SearchQuery> query = mappingGate.admit(keyphrase);   // 검증되지 않았으면 WARN 한 줄과 빈 값 → 503
```

| 고른 값 | 검색 문구 | `mappingVerified()` | 결과 |
|---|---|---|---|
| `WEDDING`, `JAZZ`, `CALM`, `INSTRUMENTAL` | `calm instrumental jazz music for a wedding` | `true`(근거 J01-0) | AI를 부른다 |
| `CONCERT`, `JAZZ`·`CLASSICAL`, `GRAND` | `grand jazz or classical music for a concert` | `true`(결정 1의 정의, AI 확인 전) | AI를 부른다 |
| `OTHER`, `JAZZ` | `jazz music` | `true`(`OTHER`는 보지 않는다) | AI를 부른다 |
| `WEDDING`, `JAZZ`, `CALM`, `SLOW`, `INSTRUMENTAL` | `calm slow-tempo instrumental jazz music for a wedding` | `false`(템포가 범위 밖) | `503` |
| `CAMPUS_EVENT`, `POP`·`BALLAD`(시연 시드 행사) | `pop or ballad music for a campus event` | `false` | `503` |

### 타입 스케치

```java
public final class Keyphrase {                    // 공개 메서드는 그대로. 생성자는 계속 닫아 둔다(문장·버전·판정이 같은 조건에서 함께 나온다)
    private final String text;
    private final int mappingVersion;
    private final boolean mappingVerified;        // of()에서 한 번 판정한 결과

    public static Keyphrase of(MusicConditions conditions) {
        return new Keyphrase(
                KeyphraseVocabulary.sentence(conditions),
                KeyphraseVocabulary.MAPPING_VERSION,
                KeyphraseVocabulary.isVerified(
                        KeyphraseVocabulary.MAPPING_VERSION, KeyphraseVocabulary.VERIFIED_MAPPING_VERSION, conditions));
    }

    public String text();
    public int mappingVersion();
    /** 검증된 매핑 버전으로, 그 버전의 검증 범위 안 선택만으로 만든 문장일 때만 true다. false면 AI를 부르지 않는다. */
    public boolean mappingVerified();
}

final class KeyphraseVocabulary {                 // package-private
    static final int MAPPING_VERSION = 1;
    static final int VERIFIED_MAPPING_VERSION = 1;   // 서버 협의 022, AI 담당 회신 2026-12-07. 근거 표는 테스트에 있다

    // VERIFIED_MAPPING_VERSION의 검증 범위. 바꿀 수 없는 집합으로 둔다
    private static final Set<EventType> VERIFIED_EVENT_TYPES = …;  // WEDDING, CONCERT, SMALL_VENUE
    private static final Set<Genre> VERIFIED_GENRES = …;           // JAZZ, CLASSICAL
    private static final Set<Mood> VERIFIED_MOODS = …;             // CALM, GRAND
    private static final Set<Tempo> VERIFIED_TEMPOS = …;           // 없음
    private static final Set<Vocal> VERIFIED_VOCALS = …;           // INSTRUMENTAL

    /**
     * 판정 규칙 한 곳. 버전이 같고(0은 검증 없음) 고른 값이 모두 범위 안일 때만 true다.
     * 고르지 않은 축과 OTHER는 보지 않는다. 지금의 isVerified(int, int)를 대신한다.
     */
    static boolean isVerified(int mappingVersion, int verifiedMappingVersion, MusicConditions conditions);
}
```

- 범위 상수는 `private`로 둔다. 테스트는 값 하나만 고른 조건으로 판정 메서드를 불러 범위를 확인한다. 상수를 테스트에 열지 않아도 된다.
- 판정 메서드가 두 버전을 인자로 받는 이유는 지금의 `isVerified(int, int)`와 같다. 상수를 바꾸지 않고 "버전이 다르면 범위 안이어도 `false`"를 테스트한다.

### 표현 방식: 매핑 버전 + 검증 범위 (2026-12-03 사용자 결정)

| 안 | 내용 |
|---|---|
| A1 v1 전체 검증 | `VERIFIED_MAPPING_VERSION = 1`만 바꾼다 |
| **A2 검증 범위 (채택)** | 버전에 축별 검증 범위를 붙인다. 고른 값이 모두 범위 안일 때만 AI를 부른다 |
| A3 v2에서 HOLD 조각 빼기 | 매핑 v2가 HOLD 값의 문구를 문장에서 뺀다. v2 전체를 검증한다 |
| A4 요청에서 거절 | HOLD 값을 행사·즉시 추천 요청에서 `400`으로 거절한다 |

| 관점 | A1 전체 검증 | **A2 검증 범위 (채택)** | A3 v2에서 조각 빼기 | A4 요청에서 거절 |
|---|---|---|---|---|
| 정확성 | AI 담당이 v1 전체를 승인해야 맞다. 12-03 답("1로 바꾸기 어렵다")과 어긋난다 | 검증된 값으로 만든 문장만 AI로 간다 | 고른 템포·장르가 문장에서 조용히 빠진다. `TROT`만 고르면 장르 없는 검색이 된다 | 범위와 정확히 맞는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 요청마다 집합 조회 7번 이하(무시할 수준) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 상수 집합 5개 | 차이 없음 | 차이 없음 |
| 확장성 | 전체 검증 뒤의 최종 상태다 | 범위를 넓히다 보면 A1과 같아진다. v2는 빈 범위에서 시작한다 | 검증이 끝나면 v3으로 조각을 되살려 버전과 출력 지문이 또 바뀐다 | 시연 뒤 거절을 풀어야 하고, 그동안 저장된 행사와 화면이 어긋난다 |
| 운영 부담 | 가장 적다 | 범위와 근거를 함께 고친다(테스트가 묶는다) | 버전 변경 2번, AI 재검증 2번 | 계약 03, NSU-122 검증, 화면을 바꾸고 되돌린다 |
| 사용자 경험 | 모든 선택이 결과를 낸다 | 범위 밖을 고르면 `503`이다. 검색창은 범위 밖을 "준비 중"으로 막는다 | 결과는 나오지만 고른 조건과 다른 곡일 수 있다 | 범위 밖은 `400`이다. 이미 템포를 저장한 행사는 추천을 받지 못한다 |
| 구현량 | 상수 한 줄 | `event.domain` 2파일과 테스트. 공개 인터페이스 변경 없음 | 매핑, 출력 지문, ADR, 017 문구 | API 계약 2곳과 화면 |
| 서버 간 협의 | 017 그대로 | 새 협의 022(Proposed) | 017 문구 변경 | 없음 |

- A2를 고른 이유: AI 담당 답("제한된 사용"과 "전체 검증 완료"를 나눈다)을 그대로 코드 규칙으로 옮긴다. 판정은 지금처럼 `Keyphrase.mappingVerified()` 하나이고 두 경로가 같은 규칙을 쓴다. 범위가 모든 선택지가 되면 A1과 같아진다(022 결정 7).

### 판정 위치: `Keyphrase.of()`에서 판정해 담는다

| 관점 | **`of()`에서 판정해 필드로 (채택)** | `MappingGate`가 음악 조건을 받아 판정 | 문장에서 코드를 되살려 판정 |
|---|---|---|---|
| 정확성 | 문장과 판정이 같은 입력(`MusicConditions`)에서 한 번에 나온다 | 관문에 조건과 문장을 따로 넘겨 둘이 어긋날 수 있다 | 매핑표를 거꾸로 한 번 더 구현한다. 둘이 어긋나면 판정이 틀린다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 문자열 해석이 더 든다(무시할 수준) |
| 메모리 | `Keyphrase`마다 boolean 하나 | 차이 없음 | 차이 없음 |
| 확장성 | 정의가 바뀌어도 `KeyphraseVocabulary`만 고친다 | 판정이 `recommendation` 모듈로 새어 매핑표와 두 곳에 갈린다 | 문구를 바꿀 때마다 역변환도 고친다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 역변환 테스트를 따로 지킨다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | `event.domain` 2파일 | `MappingGate`, `Recommendations`(NSU-87이 고치는 파일)와 테스트 | 역변환 코드와 테스트 |

### 정의가 다를 때의 모양 ("검증한 문장 조합만"이라는 답이면)

- 축별 집합 대신 검증한 문장 목록을 `KeyphraseVocabulary`에 둔다. 판정은 "버전이 같고, 만든 문장이 목록에 있다"다.

  ```java
  private static final Set<String> VERIFIED_SENTENCES = Set.of(
          "grand music",                                         // G01-0
          "grand instrumental classical music for a concert",    // G02-0
          "music for a small cafe performance",                  // V01-0
          "calm instrumental jazz music for a wedding",          // J01-0
          "calm instrumental music for a wedding");              // J01-1

  static boolean isVerified(int mappingVersion, int verifiedMappingVersion, MusicConditions conditions) {
      return verifiedMappingVersion != 0
              && mappingVersion == verifiedMappingVersion
              && VERIFIED_SENTENCES.contains(sentence(conditions));
  }
  ```

- 만든 문장을 목록과 비교할 뿐 문장에서 코드를 되살리지 않는다. `OTHER`와 "고르지 않음"은 같은 문장이라 따로 다루지 않아도 된다.
- 바뀌는 곳은 `KeyphraseVocabulary`와 그 단위 테스트, 이 ADR과 022의 정의 문장이다. 모든 조합 테스트(테스트할 동작 3)의 기대값도 "만든 문장이 근거 문장 가운데 하나"로 바뀐다. `Keyphrase`, `MappingGate`, 02 §1.0의 "고른 음악 조건이 그 버전의 검증 범위 안일 때만"은 그대로 맞다.
- 화면 영향: 검색창의 "준비 중"은 축마다 값을 막을 뿐 조합을 막지 못한다. 그래서 열린 값끼리 고른 검증 안 된 조합(예: `JAZZ`와 `GRAND`)이 `503`이 된다. 이때 화면 표시는 사람이 다시 정한다.

### 근거를 테스트로 묶는 이유

- 범위 값은 서버 간 결정이고, 넓히려면 AI 담당의 검증이 있어야 한다. 코드 상수만 바꾸면 근거 없이 넓어질 수 있다.
- 그래서 근거 표(근거 이름, 고른 값, 문장, 출처 링크)를 테스트에 두고 범위와 근거가 서로 맞는지 확인한다. 근거 문장이 `Keyphrase.of()` 출력과 같은지도 확인한다. 1단계에서 손으로 한 대조를 회귀 테스트로 남기는 것이다.
- 출력 지문 테스트(00 결정 6)는 문구 변경을 잡지만, 어떤 문장이 AI 검증 근거인지는 말하지 않는다. 두 테스트는 서로를 대신하지 않는다.

## 테스트할 동작

동작 하나에 테스트 하나다. 구현 세션은 동작마다 실패를 확인한 뒤 구현한다.

단위(`event.domain`, Docker 없음)

1. 범위 안 값만 고르면 `mappingVerified()`가 `true`다(예: J01-0의 선택).
2. 범위 안 선택(J01-0)에서 한 축만 범위 밖 값으로 바꾸면 `false`다. 행사 `CAMPUS_EVENT`, 장르 `POP`, 분위기 `ENERGETIC`, 템포 `SLOW`(더함), 보컬 `WITH_VOCALS`로 축마다 하나씩 본다.
3. 판정 규칙 전체를 모든 조합으로 확인한다. `MusicConditions`로 만들 수 있는 모든 조합(행사 종류 고르지 않음·8개, 장르 0~3개 176가지, 분위기·템포·보컬 각각 고르지 않음 포함. 약 22만 개)에서 `mappingVerified()`가 기대값과 같아야 한다. 기대값은 "고른 값(`OTHER` 제외)이 모두 근거 표에서 축별로 모은 코드 집합 안"이다. 범위 상수가 아니라 근거 표에서 따로 구한다. 예시 하나(`JAZZ`와 `TROT`)나 코드 하나씩의 검사로는 "장르 중 마지막 값만 보는" 식의 잘못된 구현을 놓치기 때문이다(설계 리뷰 2026-12-07: `POP`과 `JAZZ`). 1·2·5·6은 실패 메시지를 읽기 쉽게 하려고 따로 둔다.
4. 버전이 다르면 범위 안이어도 `false`다: (매핑 2, 검증 1), (매핑 1, 검증 0), (0, 0).
5. 고르지 않은 축은 보지 않는다. 장르 `JAZZ`만 고르면 `true`다.
6. 행사 종류 `OTHER`는 보지 않는다. `OTHER`와 `JAZZ`를 고르면 `true`다.
7. 범위 안 코드는 모두 근거 선택 가운데 하나에 나온다. `OTHER`를 뺀 모든 코드를 하나씩만 고른 조건으로 판정해, `true`인 코드가 근거 표에 없으면 실패한다.
8. 근거 선택은 모두 범위 안이다(`true`).
9. 근거 문장 다섯 개를 그 선택으로 `Keyphrase.of()`가 글자 그대로 만든다.
10. `VERIFIED_MAPPING_VERSION`이 0이 아니면 근거 표에 그 버전의 줄이 있다.

검증 대기 상태(`VERIFIED_MAPPING_VERSION`이 0이거나 `MAPPING_VERSION`과 다름)에서도 위 단위 테스트는 맞게 돈다(PR #369 리뷰, 2026-12-08). 문구를 바꿔 매핑 버전만 올린 커밋(결정 6)이나 검증 버전을 0으로 둔 커밋을 이 테스트가 실패로 판정하면 안 되기 때문이다.

- 3의 기대값은 상태에 따라 갈린다. 검증 대기 상태면 모든 조합이 `false`다. 두 버전이 같고 0이 아닐 때만 근거 표로 구한다.
- 근거 표에 검증 버전의 줄이 없으면 근거 코드는 빈 집합이다. `NullPointerException`을 내지 않는다. 7은 상태와 관계없이 돈다.
- 1·5·6·8·9는 두 버전이 같고 0이 아닐 때만 돈다. 아니면 JUnit `Assumptions`로 건너뛰고 이유를 남긴다. 예시와 근거는 검증된 버전의 문장 규칙에 대한 것이라 대기 상태에는 기대값이 없다. 대기 상태의 판정은 3이 모든 조합으로 본다. 2·4·10은 그대로다.
- 확인 방법: 운영 상수를 `Edit`으로 (매핑 2, 검증 1)과 (매핑 1, 검증 0)으로 잠시 바꿔 이 테스트 클래스만 돌리고 되돌린다. 고치기 전(`1477f99`)에는 앞의 것에서 3이 실패하고 뒤의 것에서 `NullPointerException`이 났다. 고친 뒤(`cc7144a`)에는 두 경우 모두 실패 없이 통과하고, 1·5·6·8·9 다섯 개가 건너뛰어진다.
- 통합 테스트(`VerifiedMappingScopeApiIntegrationTest`)의 범위 안 두 테스트(AI를 부르고 `200`·`201`)도 같은 이유로 검증 상태에서만 돈다(`Keyphrase.mappingVerified()`가 `false`면 JUnit `Assumptions`로 건너뛴다). 문제가 생겨 `VERIFIED_MAPPING_VERSION`을 0으로 되돌리는 커밋도 CI `backend-test`를 통과해야 하기 때문이다(PR #369 CodeRabbit 리뷰, 2026-12-11). 범위 밖 `503` 테스트는 상태와 관계없이 돈다.
11. 기존 `versionOneIsNotVerifiedYet`(`WEDDING`·`JAZZ`·`CALM` → `false`)는 지운다. 1과 2가 대신한다. `verifiedVersionNeverExceedsTheMappingVersion`과 출력 지문 테스트는 고치지 않고 그대로 통과한다(문장이 바뀌지 않는다).

`MappingGate` 단위

12. 거절할 때 `WARN` 한 줄에 매핑 버전과 검색 문구가 함께 남는다(`MappingGateTest`의 기대 문구를 바꾼다).

통합(새 테스트 클래스. 실제 `MappingGate`를 쓰고 spy·mock을 쓰지 않는다. 후보 곡 1곡 이상, AI는 테스트용 가짜 서버)

13. 즉시 추천에 범위 안 선택을 보내면 AI를 1번 부르고 `200`과 곡 1건 이상이다.
14. 즉시 추천에 범위 밖 코드가 하나 섞인 선택(예: 템포 `SLOW`)을 보내면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다.
15. 범위 안 값으로 등록한 행사로 추천을 만들면 AI를 1번 부르고 `201`과 곡 1건 이상이다.
16. 범위 밖 코드가 하나 섞인 행사로 추천을 만들면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이며 결과를 저장하지 않는다.

- 기존 `InstantRecommendationApiIntegrationTest`·`RecommendationApiIntegrationTest`는 고치지 않는다. "미검증 → `503`" 두 건은 요청 값(`POP`+`ENERGETIC`, `ROCK`·`POP`+`FAST` 등)이 범위 밖이라 그대로 통과한다. 이름이 옛 뜻(버전 미검증)이므로 NSU-87 머지 뒤 후속으로 정리한다. 관문을 spy로 여는 다른 시험도 그대로다.
- recommendation_generation/01 10절의 36번("범위 밖 코드가 하나 섞인 요청은 AI를 부르지 않고 `503`")은 14가 맡는다.

## Consequences

- 범위 안 선택으로 두 경로가 실제로 AI를 부른다. 12-12 공개 조건(검색창의 곡 카드)이 이 PR에 달려 있다.
- 범위 밖 선택은 `503`이다. 검색창이 범위 밖을 보내지 않으면 사용자는 이 응답을 만나지 않는다. 행사 기준 추천은 범위 밖 값을 저장한 행사(시연 시드 행사 포함)가 `503`이다. 시연은 검색창만 보여 준다(2026-12-07 사용자 결정).
- 범위 밖 요청도 계정별 요청 한도 1건을 쓴다(02 §5.3·§8.5). 지금의 미검증 `503`과 같다. 행사 화면의 안내가 같은 요청의 반복을 줄인다.
- 검색창의 "준비 중" 목록(`frontend/src/features/matching/music-conditions.js`의 `NOT_READY`)과 서버 범위가 두 곳에 있다. 어긋나도 안전한 쪽으로 실패한다. 화면이 더 열면 그 선택이 `503`이고, 화면이 더 막으면 고를 수 있는 값이 줄 뿐이다. 범위를 바꿀 때 화면 요청을 함께 보낸다. 화면 선택지를 내려주는 API는 후속 제안이다(00 "하지 않는다" 표).
- 추천 결과에는 매핑 버전만 저장한다. 같은 버전 안에서 범위가 넓어지기 전과 뒤의 결과를 저장 값으로 구분할 수 없다. 문장이 같으므로 AI 검색 결과도 같다(022 알려진 한계). 범위가 바뀐 시점은 PR과 022 기록으로 추적한다.
- 범위 밖 요청마다 `WARN`이 한 줄 남는다. 서버 경보(`ERROR`)가 아니다. 이 줄이 늘면 검색창의 "준비 중" 목록이 서버 범위와 어긋났는지 먼저 본다.
- recommendation_generation/01 8.2절은 `MappingGate`를 "그대로"라고 적었다. 이 ADR도 판정과 호출 모양은 그대로 두고 `WARN` 문구만 바꾼다. 그 문서는 NSU-87이 고치고 있어 이 PR에서 고치지 않는다.
- runbook(`docs/runbook/demo_deployment.md` 347행)은 2026-12-03 상태(`VERIFIED_MAPPING_VERSION = 0`, 범위 값은 12-08 답 뒤)를 적었다. NSU-87이 같은 파일을 고치므로, 두 PR이 머지된 뒤 범위 값과 이 ADR 링크로 고친다(후속).
- 후속:
  - AI 담당 답이 결정 1의 정의와 다르면 결정 5대로 고친다.
  - `SMALL_VENUE` 문구(`for a small venue performance`), 매핑 v2: AI 담당 검증과 함께 별도 이슈로 낸다. 범위 확대는 2026-12-15에 [02](./02_widen_verified_scope_to_all_choices.md)로 했다.
  - 화면 선택지 API: 범위가 자주 바뀌면 별도 이슈로 낸다.
  - 기존 통합 테스트 두 건의 이름 정리: NSU-87 머지 뒤.
  - runbook 347행 갱신: NSU-87과 NSU-159가 머지된 뒤.
  - [recommendation_generation/00](../recommendation_generation/00_recommendation_generation.md) 319·322·566·717행 갱신: `VERIFIED_MAPPING_VERSION = 0`, 옛 `WARN` 문구, "`MappingGate`는 바꾸지 않는다"를 이 ADR 링크로 바꾼다. NSU-87·NSU-221이 같은 파일을 고치므로 세 PR이 머지된 뒤.
  - [demo_environment/03](../demo_environment/03_demo_seed.md) 202행 갱신: "범위 값은 12-08 답 뒤"를 이 ADR의 범위와 2026-12-07 사용자 결정(시드 값 유지, 시연은 검색창만)으로 바꾼다. NSU-159 머지 뒤.

## Reused

- `Keyphrase.mappingVerified()`와 `MappingGate`(#321): 판정 자리와 `503` 경로를 그대로 쓴다. 새 오류 코드는 없다.
- 00 결정 6의 버전 비교와 출력 지문 테스트: 문장이 바뀌면 범위와 관계없이 검증되지 않게 하는 장치를 그대로 쓴다.
- JDK `EnumSet`을 바꿀 수 없게 감싼 집합: 축별 범위. 새 의존성은 없다.
- 테스트의 가짜 AI 서버(`FakeAiServer`)와 기존 통합 테스트의 준비 방식(후보 곡 대역, 행사 등록 도우미).
- 새로 만드는 것은 범위 상수와 판정 메서드 하나다. 레포에 "선택지 일부만 허용"하는 장치가 없다(`KeyphraseVocabulary`, `MappingGate`, `MusicChoice`를 `git grep`으로 확인).

## Rejected Alternatives

- **A1·A3·A4**: 위 표현 방식 비교표.
- **`MappingGate`에서 판정, 문장에서 코드를 되살려 판정**: 위 판정 위치 비교표.
- **경로별 스위치(즉시 추천만 연다 등)**: 두 경로가 다른 규칙을 쓰게 된다. recommendation_generation/01 합성의 "경로별 스위치를 만들지 않는다"와 어긋난다.
- **범위 밖을 `200`과 빈 목록으로**: 검색하지 못한 것을 "추천 0건"으로 감춘다(02 §5, 서버 협의 010).
- **범위 밖에 새 오류 코드**: 화면이 할 일이 미검증 `503`과 같고, 공유 파일 `ErrorCode`를 고쳐야 한다(recommendation_generation/01 결정 7).
- **`Keyphrase`에 거절 사유를 공개**: 공개 인터페이스가 늘고 호출자가 사유에 따라 갈리게 된다. 운영자 구분은 `WARN` 문장으로 충분하다.
- **범위를 설정값이나 DB에 두기**: 근거 테스트로 묶을 수 없고, 배포 설정만으로 근거 없이 넓힐 수 있다. 범위는 서버 간 결정이라 자주 바뀌지 않으므로 코드 상수와 PR 리뷰가 맞다.
- **범위를 바꿀 때 매핑 버전도 올리기**: 매핑 버전은 문장 규칙을 가리킨다(00 결정 6). 문장이 같으면 AI 검색 결과도 같으므로 결과를 나눌 이유가 없다(022 결정 5).

## 외부 공개 API 검토

- 해당 없음(N/A). 검증 범위는 AI 담당 실험 결과를 서버 간 협의로 받는 값이고, 외부 데이터·서비스를 쓰지 않는다. 그래서 `public-api-scout`를 돌리지 않았다.
