# 추천 응답: 음악 유사도 순위와 신뢰 정보

추천 API의 경로·권한·저장과 다시 보기, 추천 결과(최대 100곡) 응답의 틀, 곡별 `matching`·`eligibility`·`trustProfile`, 장애·동시 요청 응답의 계약이다.

- 구현 이슈: NSU-48·NSU-63 (Spring↔AI 연동), NSU-122 (검색창 즉시 추천), NSU-70 (Trust Profile 조합), NSU-86·87·88·89 (다시 보기·재생·생성 제한·업로드 검사), NSUAI-28 (옛 NSU-16, AI 팀으로 이동)
- 관련 이슈: NSU-28, NSU-90 (화면), NSU-71 (취소), NSUAI-9, NSUAI-10, NSUAI-12, NSUAI-15, NSUAI-16, NSUAI-25
- 요구사항: SSOT v1.16(2026-10-18 문서 전체 최종 승인) `AI-MATCH-050`·`051`·`052`·`053`·`054`, `AI-031`·`AI-034`, `STORAGE-103`, `SEC-119`, `TRUST-151`·`153`. `AI-MATCH-155`는 v1.9에서 폐지했다. §2.5의 업로드 길이와 권리 신고 때 재생 차단은 SSOT v1.17(2026-11-05 승인) `AI-033`·`RIGHTS-161`을 따른다. 검색 문구(§1.0)와 지문(§4.3)은 SSOT v1.17 `AI-MATCH-050`·`EVT-042`를 따른다
- 서버 협의(Linear): [012. CLAP 음악 유사도 기반 곡 추천 흐름](https://linear.app/nsu-capstone/document/012-clap-음악-유사도-기반-곡-추천-흐름-c7c809f92cba)(Accepted, 2026-10-10), [014. 추천 생성 잠금·재생 동의 확인·행사 snapshot](https://linear.app/nsu-capstone/document/014-추천-생성-잠금재생-동의-확인행사-snapshot-f9e2dfcf426f)(Accepted, 2026-10-15), [016. Spring canonical 검색 입력 생성 및 AI 입력 책임 분리](https://linear.app/nsu-capstone/document/016-spring-canonical-검색-입력-생성-및-ai-입력-책임-분리-29ac49c33ada)(Accepted, 2026-11-05), [017. Spring canonical 검색 입력 기반 AI Recommend Server 요청·응답 계약](https://linear.app/nsu-capstone/document/017-spring-canonical-검색-입력-기반-ai-recommend-server-요청응답-계약-f96a57425124)(Accepted, 2026-11-10), [007. 추천 단위는 곡](https://linear.app/nsu-capstone/document/007-추천-단위는-곡-69137a45b2c6), [010. AI 곡 검색 실패·시간 초과 시 추천 API 응답](https://linear.app/nsu-capstone/document/010-ai-곡-검색-실패시간-초과-시-추천-api-응답-46a63dece138)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)
- 공통 규칙: [00_conventions.md](./00_conventions.md), Trust Profile 스키마: [01_trust_profile.md](./01_trust_profile.md), 행사: [03_events.md](./03_events.md), 곡 업로드·권리: [04_music.md](./04_music.md)
- Eligibility 판정식: [recommendation_eligibility/00](../adr/recommendation_eligibility/00_eligibility_rules.md) (2026-10-20 NSU-48 설계 세션)
- 생성 흐름·결과 저장·AI 호출: [recommendation_generation/00](../adr/recommendation_generation/00_recommendation_generation.md) (2026-12-02 NSU-63 설계 세션)
- 생성 잠금: [recommendation_generation/02](../adr/recommendation_generation/02_generation_lock.md) (2026-12-03 NSU-88 설계 세션)
- 행사 추천 곡 재생 주소(§2.5): [recommendation_generation/03](../adr/recommendation_generation/03_event_recommendation_playback.md) (2026-12-07 NSU-87 설계 세션)
- 즉시 추천 곡 재생 주소(§8.6): [recommendation_generation/04](../adr/recommendation_generation/04_instant_recommendation_playback.md) (2026-12-13 NSU-219 설계 세션). 원본을 받는 사람을 즉시 추천으로 곡을 받은 행사 관계자까지 넓히는 SSOT `STORAGE-103`·`SEC-119` 다음 리비전은 초안이다. 시연 서버의 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)은 확정(2026-12-13·12-14 사용자 결정)이고, 그 밖은 팀 확인 전이다(ADR 04 D12)

## 0. 범위

**추천 순위는 음악 유사도 하나로 정하며, 순위는 AI 서버가 정한다**(서버 협의 012). 추천의 단위는 곡이다(서버 협의 007). 추천 결과는 최대 100곡이고, 화면은 상위 10곡을 먼저 보여 준 뒤 더보기로 나머지를 펼친다. 각 곡에는 그 곡 아티스트의 Trust Profile을 싣는다. 화면에서 아티스트 프로필을 누르면 아티스트 프로필(마이페이지) 화면으로 이동한다.

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 추천 API와 다시 보기 API의 경로, 호출 권한과 거부 시 상태 코드, 저장, 다시 보기 범위, 동시 생성 제한(§0.1) | 추천 요청의 입력(요청 본문 없음)과 행사 상태(취소·시작·삭제)에 따른 처리. [03 §5.2·§8](./03_events.md#8-추천-요청과의-연동-nsu-58)이 정한다 |
| 추천 결과를 만드는 순서와 AI 응답 검사(§1), 검색 문구(§1.0) | AI 곡 검색 API의 경로·필드 이름(서버 협의 017), 상세 정보의 형식(AI 담당이 Linear P-NSU-3 문서에 기록 예정) |
| `recommendations[]` 원소의 틀, `matching`, `eligibility`, `isNewArtist`, `availability`(§2·§3) | `matching.details`의 하위 필드(위 AI 문서가 나온 뒤 정함) |
| 저장하는 값, 다시 볼 때 계산하는 값과 빼는 곡(§4) | |
| 곡 재생 주소 API와 요청 제한(§2.5) | |
| 검색창 즉시 추천의 경로·입력·응답·오류·요청 한도(§8) | |
| 장애·동시 요청 응답(§5) | timeout 값과 재시도를 포함한 전체 시간 한도(서버 협의 010, 측정 뒤 정함), AI가 처리하는 최대 후보 곡 수(AI가 공개) |

> **결정 근거:** 메인 SSOT v1.9·v1.12는 2026-10-07 승인됐다. 2026-10-08 김동엽이 AI 질문 1~8의 답안을 확정했고, 영향받는 요구사항은 v1.13으로 반영했다. [질문 스레드](https://nsu-capstone.slack.com/archives/C0C6ZQCHBV0/p1791363821671779)의 답변에 따라 AI 담당이 2026-10-10 서버 협의 012를 Accepted로 동기화했다. 013은 AI 지원 검증 전이라 Proposed이며, 이 문서가 검증 완료를 대신 선언하지 않는다. 2026-10-07 Codex 설계 리뷰의 지적 3건(동시 요청의 한도 우회, 동의 철회 뒤 재생, 생성 중 행사 변경)은 SSOT v1.14, 서버 협의 014(2026-10-15 Accepted), §1·§2.5·§4·§5에 반영했다.

### 0.1 추천 API

| 항목 | 결정 |
|---|---|
| 생성 | `POST /api/v1/events/{eventId}/recommendations` → `201 Created`, 본문은 §2 |
| 다시 보기 | `GET /api/v1/events/{eventId}/recommendations/latest` → `200 OK`, 본문은 §2 |
| 입력 | 등록된 행사의 저장된 정보(SSOT `AI-MATCH-050`). 요청 본문은 없다([03 §8](./03_events.md#8-추천-요청과의-연동-nsu-58)) |
| 호출 권한 | 그 행사를 등록한 EVENT_PARTNER만 (생성·다시 보기 모두). 다른 사용자는 PUBLIC 행사면 `403`, PRIVATE 행사면 03 §4의 조건에 맞아도 `404`(§5) |
| 행사 상태 | 취소한 행사는 `409 EVENT_CANCELLED`, 시작 시각이 지난 행사는 `409 EVENT_ALREADY_STARTED`로 생성을 거절한다. 다시 보기와 재생 주소는 허용한다([03 §5.2](./03_events.md#52-시작-시각-기준-잠금)) |
| 결과 | 저장한다. 같은 행사의 추천 결과를 다시 볼 수 있다(§4) |
| 다시 보기 범위 | 그 행사의 가장 최근 추천 결과만 조회한다 |
| 동시 생성 | 사용자당 1건. 생성하는 중에 같은 사용자가 다시 요청하면 행사가 달라도 `409`(§5.1) |
| 생성 횟수 제한 | 같은 행사는 직전 생성 후 1분 안에 다시 만들 수 없고, 사용자당 하루 5회까지다. 넘으면 `429`(§5.2) |
| 계정별 요청 한도 | 생성 요청은 계정마다 연달아 5건, 그 뒤 3분마다 1건이다. 재생 주소 요청은 즉시 추천의 재생 주소(§8.6)와 합쳐 연달아 30건, 그 뒤 2초마다 1건이다. 넘으면 `429`(§5.3) |
| 곡 재생 주소 | `GET /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url` → `200 OK`, 본문은 §2.5. 서버의 재생 스위치가 꺼져 있으면 `503 PLAYBACK_UNAVAILABLE` |

- 행사 없이 음악 조건만으로 받는 검색창 즉시 추천(`POST /api/v1/instant-recommendations`)은 §8이다. 결과를 저장하지 않으며, 이 표의 다시 보기·동시 생성·생성 횟수 제한을 쓰지 않는다. 곡 재생 주소는 이 표의 경로 대신 즉시 추천의 경로(§8.6)를 쓴다.
- 생성이 끝난 뒤의 재요청은 허용한다. 새 결과가 하나 더 저장된다.
- 이전 결과도 지우지 않고 저장해 둔다. 이전 결과를 보는 목록 API는 화면에 필요해질 때 추가하며, 그때 페이지네이션 규칙(00 §5)을 정한다. 데이터가 남아 있으므로 하위 호환을 깨지 않고 추가할 수 있다.
- 다시 보기 경로를 `latest` 하위 경로로 둔 이유: 나중에 이력 목록(`GET .../recommendations`)이나 개별 조회(`GET .../recommendations/{id}`)를 추가해도 경로가 충돌하지 않는다.
- 근거: #ai-recommend AI 협의 7/9에 대한 Seokyun Kang의 답을 2026-10-05 김동엽이 받아들였다. 동시 생성 제한은 서버 협의 012 결정 8.2이며, 잠금 단위와 Redis 장애 처리는 서버 협의 014(2026-10-15 Accepted)로 바꿨다.

## 1. 추천 결과 만들기

```text
0. 행사 정보를 한 번 읽어 고정한다 (snapshot, §4.3)
1. 후보 곡 모으기: AI_RECOMMENDATION_ENABLED(SSOT AI-031)인 아티스트의 ACTIVE (music_id, audioRevision) 쌍
   → Eligibility Filter (Spring, AI-MATCH-051)가 0의 snapshot으로 거름
   → 필터를 통과한 쌍 전부
2. AI 곡 검색 1회: 1의 쌍 전부 + 0의 음악 조건으로 만든 검색 문구(§1.0)
   → 음악 유사도 순 상위 100곡, 곡별 상세 정보
3. AI 응답 검사 (§1.2)
4. 저장: 호출 중 삭제·revision 변경된 곡 제외 → rank를 1부터 다시 매김 → 0의 행사 지문과 함께 저장
5. 응답 조립 (§4.1의 규칙): Trust Profile 일괄 조회 (아티스트 중복 제거, 01 §7), 곡별 추천 이유 템플릿 생성 (§2.4)
```

- 1의 `AI_RECOMMENDATION_ENABLED` 정의와 저장은 [13 AI 추천 설정 API](./13_ai_recommendation_settings.md) §6을 따른다. 후보 조회는 DB 뷰 `ai_recommendation_enabled_artists`를 같은 읽기 트랜잭션 안에서 읽는다.
- 1~5는 사용자 잠금과 생성 횟수 제한(§5.1·§5.2)을 통과한 뒤에 실행한다. 사용자 잠금(§5.1)이 같은 사용자의 동시 요청을 막고, 잠금이 사라진 경우의 저장 건수는 저장 트랜잭션의 횟수 재확인(§5.2)이 지킨다. 0은 권한·행사 상태 검사(§5)와 같은 읽기라 잠금보다 먼저다.
- Trust Profile과 추천 이유는 저장한 결과로 만든다(5, §4.1). 그래서 응답 조립에서 실패하면(예: Trust Profile 조합 실패 `500`, §5) 결과는 이미 저장되어 있고 생성 횟수(§5.2)에 든다.
- 생성하는 동안 행사가 취소·삭제되거나 시작 시각이 지나도 결과는 저장한다. 응답은 저장 시점의 행사 상태를 따른다([03 §8.4](./03_events.md#84-생성하는-동안-행사가-바뀔-때)). 예외로, 저장 직전 횟수 재확인(§5.2)에서 한도를 넘으면 행사 상태와 관계없이 저장하지 않고 `429`다.
- 추천 1회당 AI 곡 검색은 1번이다. 1의 쌍은 나눠 보내지 않는다(서버 협의 012).
- `retryable` 오류로 같은 요청을 다시 보내는 것(최대 1회, §5)은 같은 검색의 재시도다. 그래서 AI에 보내는 요청은 최대 2번이다(서버 협의 010).
- 입력 후보 수의 상한은 반환 상한 100곡과 별개다. AI가 실제 성능·메모리·동시 요청을 측정한 뒤 NSUAI-15에 측정 환경과 함께 공개한다. Spring이 임의로 후보를 잘라 보내지 않는다. 상한 초과 시의 실패 응답은 §5를 따른다.
- 1의 쌍이 없으면 AI를 호출하지 않고 `recommendations: []`로 응답한다. 이 빈 결과도 저장하고 생성 횟수(§5.2)에 든다. 다시 보기가 가장 최근 결과를 보여 주기 때문이다(§0.1). 검색 문구의 매핑이 검증되지 않았거나 고른 음악 조건이 검증 범위 밖이어도 같다(§1.0).
- 곡을 아티스트로 묶지 않는다. 같은 아티스트의 곡이 여러 개 들어갈 수 있으며, 곡 수를 제한하지 않는다(서버 협의 007).
- `trustProfile`, `eligibility`, `isNewArtist`, `matching.details`는 순위에 쓰지 않는다(`TRUST-153`).

### 1.0 검색 문구

Spring은 0의 snapshot에 담긴 음악 조건(행사 종류·장르·분위기·템포·보컬, [03 §3.3](./03_events.md#33-분류-값))으로 짧은 영문 검색 문구를 만들어 AI에 보낸다. AI는 이 문구를 그대로 CLAP 검색 입력으로 쓰고, 번역하거나 다시 해석하지 않는다(서버 협의 016, [ADR recommendation_search_input/00](../adr/recommendation_search_input/00_canonical_keyphrase.md)).

- 행사 설명은 검색 문구에 넣지 않는다(SSOT `EVT-042` v1.17).
- 문장 꼴과 매핑표는 위 ADR을 따른다. 예: `energetic fast-tempo electronic music with vocals for a university festival`.
- 검색 문구와 그 문구를 만든 매핑 버전을 추천 결과와 함께 저장한다(§4.1). 매핑 버전은 AI 요청에 넣지 않고 `resultVersion`과 따로 둔다. 둘 다 추천 응답에는 내보내지 않는다. 문구는 AI 검증 결과에 따라 바뀌는 내부 값이라, 화면이 기대지 않게 하기 위해서다.
- 검증된 매핑 버전으로, 고른 음악 조건이 그 버전의 검증 범위 안일 때만 AI를 부른다. 검증 범위와 판정 규칙은 [ADR recommendation_search_input/01](../adr/recommendation_search_input/01_verified_mapping_scope.md)(서버 협의 022)을 따르고, 지금의 범위 값은 [ADR recommendation_search_input/02](../adr/recommendation_search_input/02_widen_verified_scope_to_all_choices.md)가 정한다. 검증되지 않은 매핑이거나 검증 범위 밖이면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`로 응답한다. 결과를 저장하지 않으므로 생성 횟수(§5.2)에 들지 않는다. 검색하지 못한 것을 "추천 0건"으로 돌려주지 않기 위해서다(§5, 서버 협의 010). 1의 쌍이 없으면 매핑을 보지 않고 `recommendations: []`다(§1).
- 요청 템포는 사용자가 고른 템포다. 고르지 않았으면 요청 템포가 없고, 일치·불일치 설명을 만들지 않는다. 근거 없이 정밀 수치(예: `135 BPM`)를 만들지 않는다.
- 일정·예산·지역 등 Eligibility는 Spring의 Event 데이터로 판정한다. 검색 문구가 하드필터 입력을 바꾸지 않는다.

### 1.1 순위

- `rank`는 AI가 준 순서를 따른다. Spring은 다시 정렬하지 않는다.
- AI는 음악 유사도 내림차순으로 최대 100곡을 준다. 후보가 100곡보다 적으면 모두 준다. 최소 음악 유사도 기준은 없다. 100은 코드 상수가 아니라 설정값이다. 이 값은 서버 협의 017의 결과 상한 정책이라 AI와 함께만 바꾼다. 017 요청에는 상한 필드가 없어서, Spring 설정만 바꾸면 정상 응답도 곡 수 검사(§1.2)에 걸려 `503`이 된다.
- AI는 원본 cosine 유사도로 순위를 정한 뒤, 후보 집합과 무관한 고정 변환으로 0~100 음악 유사도를 만든다(서버 협의 012 결정 4.3).
- 변환의 끝 구간에서 여러 곡이 같은 음악 유사도(예: 100)를 가질 수 있다. 이때 순서는 AI의 원본 유사도 순서다. Spring이 표시값으로 다시 정렬하거나 동점 순서를 바꾸지 않는다.
- 음악 유사도의 청취 평가·calibration 실험은 ai-recommend-server가 수행한다(NSUAI-12). 구체 함수·threshold·breakpoint·계수는 실험 후 정한다. 구간별 선형 변환은 예시이며 확정된 방식이 아니다.
- 같은 결과 버전에서 같은 cosine은 같은 표시값으로 변환하며, cosine이 증가할 때 표시값이 감소하지 않아야 한다. 변환의 threshold는 calibration 기준이며 후보를 제외하는 최소 유사도 기준이 아니다.
- 향후 신뢰도순·리스크순 표시 정렬은 AI가 선정한 결과 안에서의 별도 화면 기능으로 검토한다. 이 API의 `rank`는 음악 순위로 유지한다. 정렬 파라미터·null 처리·리스크 비교 규칙은 이번 계약에서 추가하지 않는다.
- 매핑 버전이나 AI의 `resultVersion`이 바뀌면 같은 행사도 순위가 달라질 수 있다. 저장한 결과는 저장 시점의 순서를 그대로 보여 준다(§4).

v1.8 계약의 정렬 규칙(반올림 전 종합 적합도 → 반올림 전 의미 점수 → `musicId`)은 종합 적합도가 없어져 폐지했다.

### 1.2 AI 응답 검사

Spring은 AI 응답을 저장하기 전에 검사한다. AI가 반환한 순서를 최종 음악 순위로 따른다. raw cosine은 이번 응답 계약에 추가하지 않는다.

표시용 음악 유사도 검사는 형식과 계약의 일관성을 확인하는 검사다. 동점 구간의 raw cosine 정렬을 증명하지 않는다. 원본 cosine 정렬의 정확성은 AI의 구현·테스트 책임이다.

| 검사 | 위반 시 |
|---|---|
| 모든 곡이 1에서 보낸 `(music_id, audioRevision)` 쌍 안에 있다 | AI 오류로 보고 `503 RECOMMENDATION_UNAVAILABLE` |
| 같은 곡이 두 번 나오지 않는다 | 같음 |
| 곡 수가 보낸 쌍 수와 100(설정값) 중 작은 값과 같다. 후보가 100곡보다 적으면 모두 돌려주기로 했기 때문이다(서버 협의 012 결정 2.2) | 같음 |
| AI가 제공하는 순위 정보가 1부터 빈틈없이 이어지고 배열 순서와 일치한다 | 같음 |
| 음악 유사도가 유한한 0~100 숫자다 | 같음 |
| 음악 유사도가 내림차순이다. 같은 값끼리의 순서는 검사하지 않는다 | 같음 |
| `resultVersion`이 서버 협의 017의 문자열 형식이다("2026-12-01 확정 내용" 4) | 같음 |
| 곡마다 `details` 키가 있고 값이 `null`이다. 상세 정보 형식이 정해지기 전의 표현이다(서버 협의 017 "2026-12-01 확정 내용" 3) | 같음 |

- 위 검사는 AI 응답 그대로에 대해 한다. 호출 중 바뀐 곡을 빼는 일은 검사를 통과한 뒤에 한다(2026-10-12 Codex 리뷰).
- AI를 호출하는 동안 삭제되거나 ACTIVE revision이 바뀐 곡은 뺀다. 남은 곡은 AI의 순서를 유지하고 `rank`를 1부터 다시 매긴다.
- "호출하는 동안"은 저장 트랜잭션 안에서 INSERT 직전에 곡 상태를 한 번 읽는 시점까지다. 그 뒤 커밋 전에 바뀐 곡은 저장에 남고, 응답할 때 §4.2의 규칙으로 빠지거나 `MUSIC_REVISED`가 된다.
- 그 결과 남은 곡이 없으면 `recommendations: []`로 응답한다.

## 2. 응답 스키마

```json
{
  "recommendationId": "0192f3c8-5d6e-7f80-9a1b-2c3d4e5f6a7b",
  "createdAt": "2026-10-06T14:00:00+09:00",
  "isEventChanged": false,
  "excludedCount": 0,
  "isPlaybackEnabled": true,
  "recommendations": [
    {
      "rank": 1,
      "musicId": "0192f3d1-2b3c-7d4e-9f50-6a7b8c9d0e1f",
      "music": { "title": "곡 제목" },
      "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
      "artist": { "name": "활동명", "profileImageUrl": "https://..." },
      "isNewArtist": false,
      "availability": "AVAILABLE",
      "matching": {
        "musicSimilarity": 86,
        "details": { },
        "reasons": [
          { "item": "MUSIC_SIMILARITY", "text": "요청한 분위기와 음악적으로 가장 가까운 곡입니다." },
          { "item": "TEMPO", "text": "BPM 98로 요청한 빠른 템포보다 느립니다." },
          { "item": "ELIGIBILITY", "text": "일정·지역·예산 조건을 모두 통과했습니다." }
        ]
      },
      "eligibility": {
        "passedConditions": [
          "ACCOUNT_ACTIVE",
          "COPYRIGHT_SATISFIED",
          "SCHEDULE_AVAILABLE",
          "REGION_REACHABLE",
          "BUDGET_WITHIN_RANGE"
        ]
      },
      "trustProfile": { }
    }
  ]
}
```

`matching`의 규칙은 §2.4다. `trustProfile`은 [01_trust_profile.md §4](./01_trust_profile.md#4-응답-본문-200)와 같은 스키마다. `details`의 하위 필드는 아직 정하지 않았다(§0). 추천 이유 문장은 예시다.

### 2.0 최상위 필드

| 필드 | 타입 | 설명 |
|---|---|---|
| `recommendationId` | UUID 문자열 | 이 추천 결과의 ID. 결과를 저장할 때 정하며, 같은 결과를 다시 볼 때도 같은 값이다. 재생 주소를 요청할 때 경로에 넣는다(§2.5) |
| `createdAt` | 시각 문자열 (00 §4) | 이 추천 결과를 만든 시각. 다시 볼 때도 저장 시점의 값이다 |
| `isEventChanged` | boolean | 추천에 쓴 행사 정보(생성을 시작할 때의 snapshot)가 응답 시점의 행사와 다른지(§4.3). AI를 기다리는 동안 행사가 바뀌면 생성 응답에서도 `true`다 |
| `excludedCount` | 정수 0 이상 | 응답 시점에 섭외하거나 들을 수 없게 되어 목록에서 뺀 곡 수(§4.2) |
| `isPlaybackEnabled` | boolean | 이 서버가 곡 재생 주소(§2.5)를 발급하는지. `false`면 화면은 재생 버튼을 숨기거나 비활성으로 두고, §2.5를 부르면 `503 PLAYBACK_UNAVAILABLE`이다. 결과마다 저장하는 값이 아니라 응답 시점의 서버 상태다. 즉시 추천 응답(§8.3)에도 같은 이름·뜻의 필드가 있다 |
| `recommendations` | 배열 | 추천 곡 목록 (§2.1) |

- 생성(`POST`)과 다시 보기(`GET .../latest`)는 같은 본문 형식이다. 응답할 때 계산하는 값(§4.1)도 두 응답이 같은 규칙으로 계산한다.
- 검색창 즉시 추천(§8.3)의 응답에는 `isPlaybackEnabled`와 `recommendations`만 있다. 나머지 네 필드는 값이 `null`인 것이 아니라 그 응답의 스키마에 없다. 즉시 추천의 원소는 §2.1 원소에 `playbackToken`을 더한다(§8.3).

### 2.1 `recommendations[]`

| 필드 | 타입 | 설명 |
|---|---|---|
| `rank` | 정수 1~100 | 음악 유사도 순위. AI가 준 순서다. 다시 볼 때 뺀 곡이 있으면 남은 곡끼리 다시 매긴다(§4.2) |
| `musicId` | UUID 문자열 | 추천 곡의 식별자. [04 곡 API](./04_music.md)의 `musicId`(UUIDv7, 서버 협의 015)다 |
| `music.title` | 문자열 | 곡 제목 |
| `artistId` | UUID 문자열 | 곡 아티스트의 `users.id`. 화면은 이 값으로 아티스트 프로필을 연결한다 |
| `artist.name` | 문자열 | 곡 아티스트의 활동명(SSOT `ART-027`) |
| `artist.profileImageUrl` | 문자열 또는 `null` | 곡 아티스트의 프로필 이미지 서명 주소. 주소의 모양·유효 시간·`null`이 되는 경우는 [16 프로필 이미지 API](./16_profile_image.md) §5가 정한다. 이미지가 없거나 주소를 만들지 못하면 `null`이고, 나머지 응답은 그대로다 |
| `isNewArtist` | boolean | 응답 시점에 곡 아티스트가 신규 아티스트인지(§3). 순위에 쓰지 않는다 |
| `availability` | enum | 응답 시점에 이 곡을 섭외·재생할 수 있는지(§4.2) |
| `matching` | 객체 | 매칭 정보 (§2.4) |
| `eligibility.passedConditions` | enum 배열 | 곡과 곡 아티스트가 통과한 필수 조건 (§2.3) |
| `trustProfile` | 객체 | 곡 아티스트의 Trust Profile. 순위에 쓰지 않는다 |

- 길이는 0~100이다. 후보 곡이 100개보다 적으면 있는 만큼만 담고, 후보가 없으면 `[]`이다.
- `rank` 오름차순으로 정렬하며 `rank`는 1부터 빈틈없이 이어진다.
- `rank`가 커질수록 `matching.musicSimilarity`는 같거나 작아진다.
- 생성 응답의 `availability`도 §4.2의 규칙으로 계산한다.
- 같은 아티스트의 곡이 여러 개면 같은 `trustProfile`이 여러 번 실린다.
- 음원 버전(`audioRevision`)은 서버 사이에서만 쓰고 이 응답에는 내보내지 않는다. 즉시 추천의 `playbackToken`(§8.3)은 서버가 음원 버전을 담아 서명한 값이지만, 화면이 해석하지 않는 문자열이라 음원 버전을 필드로 내보내는 것이 아니다.
- `music`·`artist`는 화면이 추가 호출 없이 추천 카드를 그리기 위한 요약이다.
- `artist.profileImageUrl`을 불러오지 못하면 화면은 기본 이미지를 보여 준다. 새 주소가 필요하면 추천을 다시 요청하지 않고 그 아티스트의 프로필(`GET /api/v1/artists/{artistId}/profile`, [09](./09_artist_profile.md))만 다시 받는다(16 §5).
- 화면은 상위 10곡을 먼저 그리고, 더보기를 누르면 나머지를 펼친다. 더보기는 서버를 다시 호출하지 않는다. 추천 결과는 크기가 정책으로 고정된 응답이므로 페이지네이션하지 않는다(00 §5).

### 2.2 `matching.details`

AI가 준 곡별 상세 정보(BPM·리듬 등)를 화면용 이름으로 옮긴 값이다.

- 순위에 쓰지 않는 설명용 정보다(서버 협의 012).
- 하위 필드는 Linear P-NSU-3 문서에 AI 상세 정보 형식이 기록된 뒤 정한다. Spring은 AI 필드 이름을 그대로 내보내지 않고 화면용 이름으로 옮긴다.
- 측정값·요청 조건·비교 결과를 구분한다. 예: 곡 BPM은 분석됐지만 요청 템포가 없다면 BPM은 표시할 수 있고, 요청과 일치한다는 문장은 만들지 않는다.
- AI가 분석하지 못한 항목은 값 대신 `null`과 사유로 온다. 화면용 필드에서도 `null`로 둔다. 분석 실패와 요청 조건 없음을 구분한다.
- BPM·리듬의 0~100 항목 점수는 만들지 않는다. 상세 분석 실패만으로 음악 순위나 추천 곡을 제외하지 않는다.
- 요청 템포와 곡 BPM을 비교하는 기준(템포별 구간)은 AI가 버전으로 관리하는 검증된 기준이어야 한다(SSOT `AI-MATCH-050`). 검증된 기준이 없으면 비교 결과와 일치 문장을 만들지 않는다. 기준과 결과의 형식은 NSU-63에서 AI 담당과 정한다. 구체 필드·enum·실패 사유 형식은 AI 문서에 기록 예정이며, 이 문서에서 임의로 정하지 않는다.
- 비교 결과는 어느 서버가 만들든 생성 당시 값을 저장하고(§4.1), 다시 볼 때 현재 기준으로 다시 계산하지 않는다. 템포 구간을 바꿔도 이미 저장한 추천의 판정이 뒤집히지 않게 하기 위해서다.

### 2.3 `eligibility.passedConditions`

SSOT `AI-MATCH-051`의 필수 조건을 따른다. 저작권 조건은 곡에 대한 조건이고, 나머지는 곡 아티스트에 대한 조건이다(2026-10-20 결정). 응답에 실리는 곡은 모두 필터를 통과했으므로 실패 조건은 나타나지 않는다.

| 값 | `AI-MATCH-051` 조건 | 통과 기준 |
|---|---|---|
| `ACCOUNT_ACTIVE` | Artist 계정/인증 상태 | 역할이 ARTIST이고 계정이 `ACTIVE`다. 활동 정지(`SUSPENDED`)·탈퇴(`WITHDRAWN`)는 여기서 걸러진다 |
| `COPYRIGHT_SATISFIED` | 저작권 조건 충족 | 곡의 권리 근거가 보증(`DECLARED`) 또는 검증(`VERIFIED`)이고, 권리 신고로 중단되지 않았다([04 §1.1](./04_music.md#11-곡-응답-본문)) |
| `SCHEDULE_AVAILABLE` | 행사 시간대 공연 가능 | 행사 시간대 전체를 아티스트의 `AVAILABLE` 일정이 덮고, 겹치는 `HOLD`·`BOOKED`·`UNAVAILABLE` 일정이 없다 |
| `REGION_REACHABLE` | 행사 지역 이동 가능 | 행사의 시·군·구 코드나 그 시·도가 아티스트의 공연 가능지역에 있다 |
| `BUDGET_WITHIN_RANGE` | 예산 범위 충족 | 아티스트 출연료의 최소가 행사 예산의 최대 이하다 |
| `PERFORMANCE_TYPE_MATCHED` | 행사가 지정한 희망 공연 형태와 일치 | 행사의 공연 형태가 아티스트가 고른 공연 형태 목록에 있다 |

- 순서는 위 표 순서로 고정한다.
- 판정식과 경계값은 [recommendation_eligibility/00](../adr/recommendation_eligibility/00_eligibility_rules.md)에 있다. 판정에 쓰는 아티스트 정보(일정, 공연 가능지역, 출연료, 공연 형태)가 없으면 그 조건을 통과하지 못한다. 그래서 아티스트 프로필·일정 기능(NSU-12·34)이 생기기 전에는 모든 곡이 빠진다.
- `ACCOUNT_ACTIVE`는 2026-10-20 `ARTIST_VERIFIED`에서 이름을 바꿨다. 이 조건은 기본 가입을 마친 계정 상태(활성화)를 보는데, 용어집은 활성화를 "인증 완료"로 부르지 않는다. 아직 구현 전이라 하위 호환 문제가 없다.
- 활동 정지 여부는 필터에서 평가하지만 표시하지 않는다. 모든 후보에게 참이고, 표시하면 제재 개념이 화면 계약에 들어온다.
- 예산 금액, 출연료 등 근거 수치는 `matching`의 추천 이유에서 다룬다.
- `PERFORMANCE_TYPE_MATCHED`는 행사가 희망 공연 형태(밴드·솔로·DJ 등)를 지정했을 때만 나타난다. "상관없음"이면 평가하지 않으므로 나타나지 않는다(서버 협의 009).
- 저장 시점의 값이다. 다시 볼 때 Eligibility를 다시 검사하지 않는다(§4).
- 검색창 즉시 추천(§8.3)은 행사 조건을 평가하지 않으므로 늘 `ACCOUNT_ACTIVE`, `COPYRIGHT_SATISFIED`만 실린다.

### 2.4 `matching`

| 필드 | 타입 | 설명 |
|---|---|---|
| `musicSimilarity` | 정수 0~100 | 음악 유사도의 표시값. Spring이 반올림한다 |
| `details` | 객체 | 상세 정보 (§2.2) |
| `reasons` | 배열 | 곡별 추천 이유. Spring이 템플릿으로 만든다 |
| `reasons[].item` | enum | 이유의 항목. `MUSIC_SIMILARITY`(음악 유사도), `TEMPO`(템포·BPM), `RHYTHM`(리듬), `ELIGIBILITY`(필수 조건 통과) |
| `reasons[].text` | 문자열 | 추천 이유 문장 |

- 화면은 `musicSimilarity`에 `%`를 붙이지 않는다. "일치율"로 읽히거나 Artist Reliability(`ratePercent`)와 같은 종류의 숫자로 보이지 않게 하기 위해서다.
- AI는 반올림하지 않은 0~100 소수를 준다. Spring은 소수를 그대로 저장하고 응답에서만 정수로 반올림한다(서버 협의 012 결정 4.3).
- 지금의 0~100 변환은 AI의 임시 기준이며, ai-recommend-server의 청취 평가·실험으로 고정 변환 v1을 정한다. 기준이 바뀌면 결과 버전이 바뀐다.
- Spring은 AI가 준 `resultVersion` 1개를 결과와 함께 저장한다. AI는 모델/checkpoint·Embedding 생성·전처리·유사도 변환·상세 분석 버전을 필요에 따라 별도로 추적한다. Spring의 매핑 버전(§1.0)은 `resultVersion`과 따로 저장한다.
- AI는 각 `resultVersion`과 당시 세부 기준의 대응 관계를 보존한다. 결과에 영향을 주는 기준이 바뀌면 새 버전을 발급하며 기존 버전의 뜻을 덮어쓰지 않는다. `audioRevision`·Embedding 생성 버전을 `resultVersion`으로 대체하지 않는다(서버 협의 001).
- 추천 이유의 재료는 `details`, 음악 조건(§1.0), 템포 비교 결과(§2.2), `eligibility.passedConditions`다. 음악 조건은 저장하지만 이 응답에는 내보내지 않는다.
- 템플릿은 실제로 있는 값만 쓴다. 값이 `null`인 상세 정보 항목은 문장에서 뺀다(SSOT `AI-MATCH-054` 임의 평가 금지).
- 추천 이유는 항목별로 나눠 만든다. 2026-09-17 회의(지도교수 피드백)의 "왜 추천됐는지 항목별로 설명하는 구조"를 따르기 위해서다(2026-10-07 결정).
- 순서는 `MUSIC_SIMILARITY` → `TEMPO` → `RHYTHM` → `ELIGIBILITY`로 고정하고, 항목마다 최대 1개다.
- `MUSIC_SIMILARITY`와 `ELIGIBILITY`는 항상 있다. `TEMPO`·`RHYTHM`은 해당 상세 정보가 있을 때만 있다.
- 검색창 즉시 추천(§8.3)의 `ELIGIBILITY` 문장은 평가한 조건(계정·저작권)만 말하고, 확인하지 않은 행사 조건(일정·지역·예산)을 밝힌다.
- enum 값은 v1 안에서 추가될 수 있다(00 §3).
- `reasons[].text`는 바뀔 수 있는 문장이므로 클라이언트가 파싱하지 않는다.
- 후보 간 비교 설명 필드는 없다. 화면은 `rank`, `musicSimilarity`, `details`로 곡을 비교한다(SSOT `AI-MATCH-054`).

### 2.5 곡 재생 주소 (`audio-url`)

추천 목록에서 곡을 바로 들을 수 있게, 재생 버튼을 누를 때 그 곡 원본의 재생 주소(Signed URL)를 발급한다.

```http
GET /api/v1/events/{eventId}/recommendations/{recommendationId}/music/{musicId}/audio-url
Authorization: Bearer {accessToken}
```

```json
{
  "url": "https://storage.example/private/ai-samples/...?X-Amz-Signature=...",
  "expiresAt": "2026-10-07T14:10:00+09:00",
  "availability": "AVAILABLE"
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `url` | 문자열 | 업로드한 원본 파일의 Signed URL. 화면은 이 값을 `<audio>`에 넣어 재생한다. 형식이 정해지지 않은 문자열이라 화면은 그 안을 해석하지 않고 저장하지 않는다 |
| `expiresAt` | 시각 문자열 (00 §4) | 화면이 주소를 써도 되는 마지막 시각. 발급 시각(초 아래를 버림) + 10분(설정값, 10분 이하)이다. 서버의 자격 증명이 바뀌지 않으면 이 시각까지 쓸 수 있고, 바뀌면 일찍 끊길 수 있다. 이 시각이 지나면 화면은 주소를 다시 받는다 |
| `availability` | enum | 발급 시점에 판정한 곡 상태(§4.2). `MUSIC_REVISED`면 추천 당시와 다른 현재 음원의 주소다 |

- 원본 파일은 Artist가 업로드한 56~60초 곡(SSOT v1.17 `AI-033`, [04 §2.2](./04_music.md#22-검사))이며 MP3·M4A(AAC), 10MiB(10,485,760바이트) 이하다. 지금은 MP3만 받고, M4A는 NSU-190 뒤에 받는다(04 §2.1). 별도 미리듣기 파일을 만들지 않고 원본을 그대로 재생한다(SSOT v1.12 `STORAGE-103`·`SEC-119`, 2026-10-07 승인).
- 형식 선택의 근거는 2026-10-07 그릴링의 "브라우저에서 재생 가능한 형식만 업로드하고 원본을 그대로 듣기" 결정이다. MP3·M4A(AAC)로 허용 목록을 좁혀 별도 Preview 인코딩·보관 단계를 줄이고, 10MiB 제한으로 업로드·전송 부담을 제한한다. WAV로 작업한 Artist는 허용 형식으로 변환해 올려야 한다.
- MP3는 폭넓은 브라우저 재생 호환성을 고려한 선택이다. M4A는 컨테이너이며 AAC codec과 브라우저·OS의 실제 지원을 확인해야 한다. 모든 환경의 재생을 보장한다고 쓰지 않는다([MDN 오디오 codec 안내](https://developer.mozilla.org/en-US/docs/Web/Media/Guides/Formats/Audio_codecs)).
- AI 담당이 실제 Docker 환경에서 MP3·M4A(AAC) 디코딩 → 길이 검증 → 기존 Audio Highlight 전처리 → MSCLAP Embedding 생성과 압축 영향을 검증한 뒤 013에 최종 동의한다. 그전까지 013은 Proposed다. 업로드 형식의 제품 선택과 AI 지원 검증 완료는 별개다. 서비스의 대상 브라우저·OS에서도 원본 재생을 확인해야 한다.
- Audio Highlight는 Artist가 선택한 업로드 구간이다. AI는 업로드 시 임베딩을 만들며, 처음 56초에서 7초×8개 non-overlap Chunk를 사용한다(SSOT `AI-033`). AI가 다른 Highlight 구간을 자동 선정하는 변경은 이번 결정에 포함하지 않는다. 재생은 업로드한 56~60초 원본 전체다.
- Artist는 AI 추천을 활성화할 때 받는 AI 분석 동의에서 재생에도 동의한다(SSOT `AI-031` v1.12).
- 주소를 발급할 때마다 곡 아티스트의 현재 상태를 확인한다(`AI_RECOMMENDATION_ENABLED` 판정은 [13](./13_ai_recommendation_settings.md) §6). 추천을 받은 뒤 아티스트가 `AI_RECOMMENDATION_ENABLED`가 아니게 됐으면(AI 추천을 껐거나 AI 분석 동의를 철회한 경우 등) 그 곡은 다시 보기에서 빠지는 곡(§4.2)이므로 `404 MUSIC_NOT_FOUND`다. 추천 당시의 동의를 지금의 재생 권한으로 보지 않는다(2026-10-07 결정, Codex 설계 리뷰).
- 곡이 저작권 조건(SSOT `AI-MATCH-051`의 `COPYRIGHT_SATISFIED`)을 더 이상 충족하지 않아도 같다. 권리 신고로 재생이 중단된 곡(NSU-104)이 여기에 든다. 재생은 원본을 내보내는 일이므로, 권리 문제가 생긴 곡은 다시 보기 목록에서 빼고 주소도 발급하지 않는다(2026-10-14 결정, 보안 리뷰. 2026-10-20 곡 단위로 바꿈).
- 이미 발급한 주소는 만료 시각(최대 10분)까지 쓸 수 있다. Signed URL은 발급한 뒤 회수할 수 없으므로, 철회 뒤의 노출은 짧은 만료로 제한한다.
- 예외: 권리 신고로 곡이 중단되면(NSU-104) 이미 발급한 주소도 만료 시각을 기다리지 않고 바로 쓸 수 없어야 한다(2026-11-05 결정, [ADR music_upload/02](../adr/music_upload/02_music_rights_documents.md) 6절). 저작권법 제103조의 중단 요구는 즉시 따라야 하기 때문이다. 끊는 방법(예: 원본을 격리 경로로 옮김)은 NSU-104에서 정한다. 이용 기간 만료·철회를 알려 온 때도 같다.
- 인증이 `Authorization` 헤더 방식이라 `<audio>` 요소는 토큰을 보낼 수 없다. 그래서 프론트가 이 API로 주소를 받은 뒤 `<audio>`에 넣는다.
- 추천 응답에 주소를 미리 넣지 않는다. 실제로 들은 곡만 주소가 나가도록 해 원본을 한꺼번에 내려받기 어렵게 하고, 재생 기록과 요청 제한(`SEC-118` Audit Log·Rate Limiting)을 적용하기 위해서다.
- 경로에 `rank` 대신 `musicId`를 쓴다. 다시 볼 때 순위 번호가 바뀔 수 있기 때문이다(§4.2).
- 경로의 `recommendationId`는 화면에 보이는 추천 결과의 ID(§2.0)다. 그 행사의 최신 추천 결과가 아니면 주소를 발급하지 않고 `409 RECOMMENDATION_OUTDATED`로 응답한다(2026-10-12 결정, Codex 리뷰).
- 이유: 다른 탭이나 기기에서 새 추천을 만들면 최신 결과가 바뀐다. 이전 목록에서 재생할 때 최신 결과로 판정하면 `availability`와 `404`가 화면에 보이지 않는 결과를 기준으로 하게 된다.
- 화면은 `409 RECOMMENDATION_OUTDATED`를 받으면 다시 보기(`GET .../latest`)로 목록을 새로 불러온다.
- 재생 중 만료 오류로 끊기면(`expiresAt` 전이어도) 프론트가 이 API를 다시 불러 이어서 재생한다. 서버는 IAM 역할의 임시 자격 증명으로 서명하므로, 자격 증명이 바뀌면 주소가 `expiresAt` 전에 끊길 수 있다([ADR recommendation_generation/03](../adr/recommendation_generation/03_event_recommendation_playback.md) D4).
- `availability = MUSIC_REVISED`인 곡은 현재 ACTIVE revision의 원본 주소를 준다(2026-10-07 결정). 화면은 "추천 당시와 다른 음원이에요. 유사도·BPM은 이전 음원 기준이에요."처럼 안내한다. 옛 revision 원본을 추천 결과 때문에 따로 보존하지 않고, 아티스트가 바꾼 소리가 계속 나가지 않게 하기 위해서다.
- 목록을 받은 뒤 재생하기 전에 음원이 바뀔 수 있다. 그래서 이 API의 응답에도 발급 시점에 판정한 `availability`를 담는다. 최신 결과일 때만 발급하므로 이 값은 화면에 보이는 결과 기준이다. 화면은 목록의 값 대신 이 값으로 음원 변경 안내를 갱신한다(2026-10-12 Codex 리뷰).
- 서버가 주소를 서명하는 동안 음원이 바뀌면, 서버는 옛 음원의 주소를 버리고 새 ACTIVE 음원으로 한 번 다시 서명한다. 응답은 `200`과 `availability = MUSIC_REVISED`다. 다시 서명하는 동안 또 바뀌면 `503 PLAYBACK_UNAVAILABLE`이다(2026-12-08 PR #370 리뷰, ADR recommendation_generation/03 D8).
- 최신 결과인지는 재생 기록을 쓰기 직전에 한 번 더 본다. 서명하는 동안 같은 행사에 새 추천 결과가 저장되면 `409 RECOMMENDATION_OUTDATED`이고 기록도 주소도 없다(2026-12-08 PR #370 리뷰).
- 발급할 때마다 재생 기록을 남긴다. 기록에는 사용자, 그 행사의 추천 결과(행사는 결과에서 찾는다), `musicId`, 발급한 `audioRevision`, 발급 시각과 만료 시각이 들어가고 주소는 저장하지 않는다. 기록을 남기지 못하면 주소를 주지 않는다(ADR recommendation_generation/03 D7·D8).
- 기록을 쓰는 순간 요청자 계정이 `ACTIVE`가 아니면(그사이 탈퇴한 경우) `403 ACCESS_DENIED`이고 기록도 주소도 없다. 회원이 탈퇴하면 그 회원의 재생 기록을 바로 지운다(SSOT `AUTH-162`). 계정을 `WITHDRAWN`으로 바꾸는 트랜잭션에서 DB 트리거가 지우므로 탈퇴 경로와 서버 버전에 관계없다.
- 기록을 쓰는 순간 그 곡을 더는 보여 줄 수 없으면(그사이 아티스트가 AI 추천을 끄거나 탈퇴·정지된 경우) `404 MUSIC_NOT_FOUND`이고 기록도 주소도 없다. 서버는 AI 추천 끄기와 같은 잠금을 잡고 다시 판정한다(ADR recommendation_generation/03 D8).
- 요청 제한은 계정별 요청 한도 `AUDIO_URL`(§5.3)이다. 30건을 연달아 받고 그 뒤 2초마다 1건이다(평균 분당 30건, 설정값, 측정 뒤 조정). 넘으면 `429 TOO_MANY_REQUESTS`와 `Retry-After`(초)를 준다. 2026-10-14 결정의 "Redis 1분 고정 창 카운터"를 2026-12-07 이 공용 장치로 바꿨다. 창 경계 앞뒤로 한도의 두 배까지 받는 문제가 없다(ADR recommendation_generation/03 D5).
- Redis에 접속할 수 없으면 서버 메모리로 센다(계정별 요청 한도의 `MEMORY_FALLBACK`). 서버가 여러 대면 서버마다 연달아 받는 건수는 "30 ÷ 서버 수"의 몫(내림, 최소 1건)이고, 그 뒤 간격은 "2초 × 서버 수"다. 예를 들어 4대면 서버마다 7건을 받은 뒤 8초마다 1건이라, 합계(28건 뒤 2초마다 1건)가 전체 한도를 넘지 않는다. 올림으로 나누면 서버마다 8건, 합계 32건으로 전체 한도를 넘는다. Redis 호출의 timeout, 메모리 항목 상한, 대체 경로 경보는 그 장치의 규칙을 따른다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md)). 메모리 항목 상한이 차면 그 장치는 새 계정의 요청을 세지 않고 통과시키므로, 그동안은 시간당 상한(§5.3)을 보장하지 않는다.
- 장애 때 발급을 막지 않는 이유: 재생은 추천의 핵심 기능이고, 들을 수 있는 곡은 생성 횟수 제한(§5.2)으로 이미 묶여 있으며, 발급마다 재생 기록이 남는다. 추천 생성은 AI 비용과 하루 한도를 지키는 장치라서 Redis 장애 때 거부한다(§5.1).
- Redis 이중화(복제본과 자동 failover)는 배포 단계의 운영 항목이다. 메모리 카운터는 failover 동안의 짧은 장애를 버티는 장치다.
- 서버의 재생 스위치(배포 설정)가 꺼져 있으면 이 API는 인증과 요청 한도 다음에 `503 PLAYBACK_UNAVAILABLE`로 응답한다. `Retry-After`는 없고, 주소도 재생 기록도 만들지 않는다. 2026-12-12 공개 배포에서는 끈다. 권리 신고로 중단한 곡의 발급된 주소를 끊는 방법(NSU-104)과 처리방침의 재생 문장이 준비되면 켠다(2026-12-07 사용자 결정, ADR recommendation_generation/03 D2). 예외로 시연 서버는 NSU-104 없이 2026-12-14 결정 뒤 첫 배포부터 켜서 시연이 끝난 뒤에도 끄는 날(12-19 이후)까지 켜 둔다(2026-12-13·12-14 사용자 결정). 이 예외에서는 위의 즉시 차단(권리 신고나 이용 허락 만료·철회로 중단한 곡의 발급된 주소, NSU-104)이 없다. 권리 신고나 이용 허락 만료·철회 통지로 곡을 중단해야 하면 스위치를 바로 끄고, 끈 설정이 모든 인스턴스에 반영된 뒤 11분이 지나면 살아 있는 주소가 없다. 그 11분 동안 중단한 곡의 발급된 주소로 음원을 받을 수 있는 것은 이 예외가 받아들인 한계다([runbook](../runbook/demo_deployment.md) §3.6).
- 화면은 추천 응답의 `isPlaybackEnabled`(§2.0)가 `false`면 재생 버튼을 숨기거나 비활성으로 둔다. 응답을 받은 뒤 서버가 다시 배포되면 `true`였어도 `503 PLAYBACK_UNAVAILABLE`을 받을 수 있으므로, 이 `503`을 받으면 "지금은 재생할 수 없습니다"를 보여 준다.
- 행사가 취소됐거나 시작했어도 등록자는 주소를 받는다(행사 상태 검사 없음, [ADR event_management/04](../adr/event_management/04_event_content_invariants_and_access.md) 6번).
- 이 API의 응답과, 그 주소로 S3가 내주는 원본 응답(`Range` 요청 포함)에는 `Cache-Control: no-store`가 있고, 서버는 주소를 로그에 남기지 않는다. 주소를 가진 사람은 만료까지 원본을 받을 수 있기 때문이다.
- 같은 요청을 다시 보내면 새 주소와 새 재생 기록이 생긴다. 멱등성 키는 받지 않으며, 재시도해도 요청 한도 1건과 기록 1건이 늘 뿐이라 안전하다.
- `HEAD`는 `405`다. Spring MVC는 `GET` 경로에 `HEAD`도 보내므로, 막지 않으면 본문(주소) 없이 한도·서명·재생 기록만 생긴다(2026-12-13 PR #454 리뷰). §8.6도 같다.
- `503 PLAYBACK_UNAVAILABLE`은 스위치 꺼짐, 서명 실패, 기록 잠금 대기 초과(교착 포함)를 구분하지 않는다(주소의 남은 시간 부족, 다시 서명한 뒤의 음원 변경도 같다). 모든 경우 화면 처리("지금은 재생할 수 없습니다")가 같기 때문이다. 화면은 `message`로 원인을 가르지 않는다.
- `503 SERVER_BUSY`는 위 `503 PLAYBACK_UNAVAILABLE` 묶음에 들지 않는다. DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못한 경우이고 `Retry-After: 1`이 붙는다([00 §8](./00_conventions.md#8-에러-형식)). 주소도 재생 기록도 만들지 않으므로 다시 보내도 된다.

| 상황 | 응답 |
|---|---|
| 로그인하지 않음 | `401 AUTHENTICATION_REQUIRED` |
| `HEAD`로 요청함 | `405`, `Allow: GET`. 상태와 `Allow`만 계약이고 본문 형식은 계약이 아니다(00 §8의 Spring MVC 표준 4xx). 한도를 쓰지 않고 주소도 재생 기록도 없다 |
| 계정별 요청 한도 `AUDIO_URL`(§5.3)을 넘음 | `429 TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 서버의 재생 스위치가 꺼져 있음 | `503 PLAYBACK_UNAVAILABLE`, `Retry-After` 없음 |
| `eventId`가 소문자 UUID 형식이 아님 | `400 INVALID_EVENT_ID` |
| `recommendationId`가 소문자 UUID 형식이 아님 | `400 INVALID_RECOMMENDATION_ID` |
| `musicId`가 소문자 UUID 형식이 아님 | `400 INVALID_MUSIC_ID` |
| 행사가 없음, 또는 등록자가 아닌 사용자의 PRIVATE 행사(03 §4의 조건에 맞아도) | `404 EVENT_NOT_FOUND` |
| 등록자가 아닌 사용자의 PUBLIC 행사 | `403 ACCESS_DENIED` |
| `recommendationId`가 그 행사의 추천 결과가 아님(추천을 한 번도 받지 않은 행사 포함) | `404 RECOMMENDATION_NOT_FOUND` |
| `recommendationId`가 그 행사의 최신 추천 결과가 아님 | `409 RECOMMENDATION_OUTDATED` |
| 곡이 그 추천 결과에 없거나, 발급 시점에 다시 보기에서 빠지는 곡(§4.2)이거나, 판정 뒤 서명 전에 그 음원이 지워짐 | `404 MUSIC_NOT_FOUND` |
| 서버가 주소를 서명하지 못함(자격 증명·설정 문제) | `503 PLAYBACK_UNAVAILABLE` |
| 재생 기록을 쓸 때 요청자 계정이 `ACTIVE`가 아님(그사이 탈퇴 등) | `403 ACCESS_DENIED` |
| 재생 기록을 쓸 때 그 행사에 더 최근 추천 결과가 저장돼 있음(서명하는 동안 저장됨) | `409 RECOMMENDATION_OUTDATED` |
| 재생 기록을 쓸 때 그 곡을 더는 보여 줄 수 없음(그사이 AI 추천 끔, 아티스트 탈퇴·정지 등) | `404 MUSIC_NOT_FOUND` |
| 재생 기록을 쓸 잠금을 3초 안에 얻지 못함(교착 포함) | `503 PLAYBACK_UNAVAILABLE` |
| 새 음원으로 다시 서명한 뒤에도 기록 직전에 음원이 또 바뀜 | `503 PLAYBACK_UNAVAILABLE` |
| 서명 뒤 기록을 쓰기 직전에 주소의 남은 시간이 30초 미만(서버 지연) | `503 PLAYBACK_UNAVAILABLE` |
| 기록을 커밋한 뒤 응답 직전에 주소가 이미 만료됨(서버 지연). 기록은 남는다 | `503 PLAYBACK_UNAVAILABLE` |
| 판정이나 재생 기록에 쓸 DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함(DB를 읽는 단계 어디서든, 그 뒤 검사는 하지 않는다) | `503 SERVER_BUSY`, `Retry-After: 1`. 주소도 재생 기록도 없다 |

- 위 표의 위에서 아래 순서로 확인하고, 처음 걸린 응답을 준다. 요청 한도와 재생 스위치는 경로 형식보다 먼저다(§5.3). 추천 결과는 `404 RECOMMENDATION_NOT_FOUND` → `409 RECOMMENDATION_OUTDATED` → `404 MUSIC_NOT_FOUND` 순서로 확인한다. 최신 결과가 아니면 곡을 확인하지 않고 `409`로 응답해, 화면이 목록부터 새로 불러오게 한다. 서명과 재생 기록은 판정을 모두 통과한 뒤에 한다.

## 3. 신규 아티스트 표시

`isNewArtist`가 `true`인 곡 아티스트는 다음을 모두 만족하는 Artist다.

| 조건 | 판정 데이터 (Spring) |
|---|---|
| 매칭 성사 0건 | 해당 아티스트가 당사자인 Offer 중 `ACCEPTED` 0건. Offer 도메인이 없는 MVP에서는 모든 아티스트가 0건 |
| 활성화 후 90일 이내 | 활성화일 = `role = ARTIST` 사용자의 `users.created_at`. SSOT상 가입 완료와 `ACTIVE` 전환이 같은 시점이다. `users.created_at`은 생성 뒤 바뀌지 않는다고 전제하며, Auth 담당(Seokyun Kang)의 확인은 PR 리뷰에서 받는다(2026-10-05 결정) |

- 신규 판정에 Artist Reliability와 Risk Signal을 쓰지 않는다.
- 신규 아티스트의 곡을 위한 별도 노출 칸은 없다. SSOT `AI-MATCH-155`는 v1.9에서 폐지했다(2026-10-06 팀 상의, 서버 협의 012).
- `isNewArtist`는 순위에 영향을 주지 않는다.
- 다시 볼 때는 현재 값으로 계산한다(§4).
- 신규 기간 90일은 정책값으로 관리한다.

## 4. 저장과 다시 보기

### 4.1 저장하는 값과 다시 볼 때 계산하는 값

| 구분 | 값 |
|---|---|
| 저장한다 (다시 볼 때 저장 값 그대로) | 순서(`rank`, 다시 볼 때 뺀 곡이 있으면 번호만 다시 매김), `(music_id, audioRevision)`, 음악 유사도(반올림 전 소수), 상세 정보, `eligibility.passedConditions`, 음악 조건, 검색 문구와 매핑 버전(§1.0), 템포 비교 결과(§2.2), 결과 버전(AI가 주는 `resultVersion` 1개), 행사 지문(§4.3), 요청한 사용자(§5.2) |
| 다시 볼 때 계산한다 (현재 값) | `trustProfile`, `music.title`, `artist.name`·`profileImageUrl`, `isNewArtist`, `availability`, `isEventChanged`, `excludedCount` |
| 다시 볼 때 저장 값으로 만든다 | `matching.reasons` (저장한 상세 정보·음악 조건·템포 비교 결과·통과 조건으로 템플릿을 다시 적용) |

- 다시 볼 때 AI를 호출하지 않는다.
- 생성 응답도 방금 저장한 결과에 이 표의 규칙을 그대로 적용해 만든다. 그래서 생성하는 동안 바뀐 상태(행사 수정, 아티스트 정지·AI 추천 해제)가 생성 응답에도 나타난다(2026-10-07 결정, Codex 설계 리뷰).
- 섭외 판단에 쓰는 신뢰 정보가 낡지 않도록 `trustProfile`은 현재 값으로 계산한다.
- 다시 볼 때 Eligibility 전체(일정·예산·지역 등)를 다시 검사하지 않는다. §4.2 "빼는 곡" 표의 조건(계정 상태, AI 추천 상태, 곡의 저작권 조건, 곡 삭제, 현재 ACTIVE revision, 아티스트 프로필 삭제)만 다시 확인해 뺀다. 최신 조건을 반영하려면 새로 추천을 받는다.
- 추천 응답은 캐시하지 않는다. 최대 100명의 Trust Profile 일괄 조회 시간을 측정하고, 느릴 때만 Trust Profile 캐시를 도입한다(서버 협의 012).
- 상세 정보와 템포 비교 결과는 형식이 정해진 뒤에 저장한다. 지금은 AI가 상세 정보로 `null`만 주고(서버 협의 017), 검증된 템포 기준이 없어 비교 결과를 만들지 않는다(§2.2). 형식이 정해지면 생성 당시 값을 저장하고, 다시 볼 때 현재 기준으로 다시 계산하지 않는다.

### 4.2 다시 볼 때 빼는 곡과 `availability`

다시 볼 때 그사이 섭외하거나 들을 수 없게 된 곡은 목록에서 뺀다. 남은 곡은 저장된 순서를 유지하고 `rank`를 1부터 다시 매긴다.

| 상황 | 처리 |
|---|---|
| 곡 아티스트가 활동 정지되었거나 탈퇴했다 | 뺀다 |
| 곡 아티스트가 `AI_RECOMMENDATION_ENABLED`가 아니다(AI 추천을 껐거나 AI 분석 동의를 철회했거나 추천에 쓸 수 있는 곡이 없어진 경우 등, SSOT `AI-031`, 판정은 [13](./13_ai_recommendation_settings.md) §6) | 뺀다. 재생 주소도 발급하지 않는다(§2.5) |
| 곡이 저작권 조건(SSOT `AI-MATCH-051`의 `COPYRIGHT_SATISFIED`)을 더 이상 충족하지 않는다. 권리 신고로 재생이 중단된 경우다(NSU-104) | 뺀다. 재생 주소도 발급하지 않는다(§2.5) |
| 곡이 삭제되었다 | 뺀다 |
| 곡 아티스트의 프로필이 없다(삭제함) | 뺀다 |
| 곡의 현재 ACTIVE revision이 없다 | 뺀다. 들을 수 있는 음원이 없다. ACTIVE revision이 다시 생기면 아래 줄을 따른다 |
| 곡의 현재 ACTIVE revision이 저장한 revision과 다르다 | 남기고 `availability = MUSIC_REVISED`. 추천 당시와 다른 음원이다. 재생은 현재 음원으로 한다(§2.5) |
| 그 밖의 경우 | 남기고 `availability = AVAILABLE` |

- 뺀 곡 수는 최상위 `excludedCount`로 알려 준다. 화면은 "섭외할 수 없게 된 곡 2개를 목록에서 뺐어요"처럼 안내한다. 어떤 곡이 왜 빠졌는지는 내보내지 않는다. 활동 정지 같은 제재 사실이 화면 계약에 들어오지 않게 하기 위해서다(§2.3).
- 정지·탈퇴와 저작권 조건은 새 추천을 만들 때 Eligibility(SSOT `AI-MATCH-051`)가 이미 거르고, `AI_RECOMMENDATION_ENABLED`가 아닌 아티스트의 곡은 처음부터 후보가 아니다(§1). 이 규칙은 저장된 결과를 응답할 때 그사이 바뀐 상태에 적용한다.
- 저장된 데이터는 지우지 않는다. 보여 줄 때만 거른다.
- `availability` 값은 `AVAILABLE`, `MUSIC_REVISED` 두 가지다. enum 값은 v1 안에서 추가될 수 있다(00 §3).

### 4.3 `isEventChanged`

추천에 쓴 행사 정보가 응답 시점의 행사와 다르면 `true`다. 결과는 그대로 보여 주고, 화면은 "추천 이후 행사 정보가 바뀌었어요. 새로 추천을 받으면 바뀐 조건이 반영돼요."처럼 안내한다. 다시 볼 때 행사 조건에 따른 Eligibility(일정·예산·지역 등)는 다시 검사하지 않으므로(§4.1), 사용자가 바뀐 조건이 반영됐다고 착각하지 않게 하기 위해서다.

| 바뀌면 `true` (추천에 쓰인 정보) | 바뀌어도 `false` |
|---|---|
| Eligibility 입력: 시간대(`startDate`·`startTime`·`endDate`·`endTime`), `performanceMinutes`, `regionCode`, `budgetMin`·`budgetMax`, `artistType` | `name`, `venue`, `expectedAudience`, `visibility`, `details`(선택정보) |
| 검색 문구의 재료(음악 조건, §1.0): `eventType`, `genres`, `mood`, `tempo`, `vocal`. 고르지 않음 ↔ 값 변경도 `true`, 매핑 버전(문구)만 바뀌면 `false` | `description`(행사 설명. 검색 문구에 쓰지 않는다) |

- 필드 이름은 [03 §3](./03_events.md#3-행사-표현)의 행사 필드다. `genres`는 순서와 관계없이 같은 집합이면 같은 값이다([03 §8.3](./03_events.md#83-iseventchanged-지문)).
- 값을 바꿨다가 원래대로 되돌리면 `false`다.
- 생성을 시작할 때 행사를 한 번 읽어 고정한다(snapshot). Eligibility, 검색 문구, 저장하는 지문을 모두 이 snapshot으로 만든다. 그래서 결과와 지문이 같은 시점의 행사를 가리킨다.
- 지문에는 검색 문구가 아니라 사용자가 고른 코드를 넣는다. 그래서 매핑 버전이 바뀌어도 `isEventChanged`는 바뀌지 않는다. 매핑 차이는 저장한 매핑 버전으로 구분한다.
- 지문은 위 표에서 `true`가 되는 필드의 값으로 계산해 결과와 함께 저장한다. 계산 방법(값 정규화, hash 함수)은 구현에서 정한다.
- 응답할 때마다(생성 응답 포함) 현재 행사로 지문을 다시 계산해 저장한 지문과 비교한다. AI를 기다리는 동안 행사가 바뀌면 생성 응답에서도 `true`다(2026-10-07 결정, Codex 설계 리뷰).

## 5. 장애와 동시 요청

| 상황 | 응답 |
|---|---|
| AI 곡 검색이 재시도 뒤에도 실패 | `503`, `code: RECOMMENDATION_UNAVAILABLE` (서버 협의 010) |
| AI 응답 대기 시간 초과(재시도를 포함한 전체 시간 한도 초과 포함) | `504`, `code: RECOMMENDATION_TIMEOUT` (서버 협의 010) |
| AI 응답이 계약을 어김(§1.2) | `503`, `code: RECOMMENDATION_UNAVAILABLE` |
| 검색 문구의 매핑 버전이 검증되지 않았거나 고른 음악 조건이 검증 범위 밖(§1.0) | `503`, `code: RECOMMENDATION_UNAVAILABLE`. AI를 호출하지 않고 결과를 저장하지 않는다 |
| 후보 곡 수가 AI의 최대 후보 곡 수를 넘어 AI가 거부 | `503`, `code: RECOMMENDATION_UNAVAILABLE`. 서버 경보를 남긴다 |
| Trust Profile 조합 실패 | `500 INTERNAL_SERVER_ERROR`. Trust Profile은 Spring DB에서 조회하므로 부분 응답을 만들지 않는다. 결과는 이미 저장했으므로 생성 횟수(§5.2)에 든다(§1) |
| 같은 사용자의 추천을 생성하는 중(다른 행사 포함) | `409`, `code: RECOMMENDATION_IN_PROGRESS`. AI를 호출하지 않는다 (§5.1) |
| 생성 잠금을 걸 수 없음(Redis 접속 불가, 응답 시간 초과, Redis 오류) | `503`, `code: RECOMMENDATION_UNAVAILABLE`. AI를 호출하지 않고 결과를 저장하지 않으며 서버 경보를 남긴다 (§5.1) |
| 생성 횟수 제한을 넘음(잠금을 얻은 뒤 검사) | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After` 헤더. AI를 호출하지 않는다 (§5.2) |
| 저장할 때 다시 센 횟수가 제한을 넘음(잠금이 저장 전에 만료된 경우) | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After` 헤더. AI는 이미 호출했고, 결과는 저장하지 않는다 (§5.2) |
| 저장할 때 잠금을 3초 안에 얻지 못함(다른 작업이 저장에 필요한 행을 잠근 경우) | `503`, `code: RECOMMENDATION_UNAVAILABLE`. 결과를 저장하지 않는다 |
| 저장 커밋의 결과를 알 수 없음(커밋 명령이 실패해 저장됐는지 모름) | `500`, `code: INTERNAL_SERVER_ERROR`. 결과는 저장됐을 수도 있고, 저장됐으면 생성 횟수(§5.2)에 든다. 생성 잠금을 풀지 않아, 같은 사용자의 다음 생성은 만료 시간까지 `409`일 수 있다 (§5.1) |
| 어느 단계에서든 DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함 | `503`, `code: SERVER_BUSY`, `Retry-After: 1`([00 §8](./00_conventions.md#8-에러-형식)). 저장 전이면 결과를 저장하지 않고 횟수에 들지 않는다(AI는 이미 불렀을 수 있다). 저장을 커밋한 뒤 응답을 만들다 났으면 결과는 저장되어 생성 횟수(§5.2)에 든다. 1분 안에 다시 보내면, 앞선 검사(행사 상태, 생성 잠금)를 통과한 뒤 생성 횟수 검사에서 `429`다. 그사이 행사가 취소되는 등 앞선 검사에 걸리면 그 응답(예: `409 EVENT_CANCELLED`)이 먼저다 |
| 계정별 요청 한도를 넘음(§5.3) | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 계정별 요청 한도를 확인할 수 없음(Redis 접속 불가, §5.3) | `503`, `code: RATE_LIMIT_UNAVAILABLE`. AI를 호출하지 않는다 |
| `eventId`가 소문자 UUID 형식이 아님 | `400`, `code: INVALID_EVENT_ID` |
| 로그인하지 않음 | `401`, `code: AUTHENTICATION_REQUIRED` |
| 행사가 없음, 또는 등록자가 아닌 사용자의 PRIVATE 행사(03 §4의 조건에 맞아도) (생성·다시 보기) | `404`, `code: EVENT_NOT_FOUND` |
| 등록자가 아닌 사용자의 PUBLIC 행사 | `403`, `code: ACCESS_DENIED` |
| 취소한 행사로 생성 | `409`, `code: EVENT_CANCELLED` ([03 §5.2](./03_events.md#52-시작-시각-기준-잠금)) |
| 시작 시각이 지난 행사로 생성 | `409`, `code: EVENT_ALREADY_STARTED` |
| 생성하는 동안 행사가 삭제됨 | 결과는 저장하고 `404`, `code: EVENT_NOT_FOUND` ([03 §8.4](./03_events.md#84-생성하는-동안-행사가-바뀔-때)). 단, 저장 직전 횟수 재확인에서 한도를 넘으면 저장하지 않고 `429`가 먼저다 |
| 추천을 한 번도 받지 않은 행사를 다시 보기 | `404`, `code: RECOMMENDATION_NOT_FOUND` |

- 행사를 볼 수 있는지는 행사 열람 권한(SSOT `EVT-043` PUBLIC/PRIVATE, `EVT-044` 백엔드 인가 검증)과 같은 규칙으로 판단한다. PUBLIC 행사는 누구나 보므로 존재를 숨기지 않고 `403`, PRIVATE 행사는 존재를 드러내지 않도록 `404`를 준다(00 §8). 03 §4의 조건에 맞아 PRIVATE 행사의 상세를 볼 수 있는 사용자도 추천 API에서는 `404`다(ADR event_management/06 결정 15). ARTIST가 부른 경우도 같다. 구체적인 규칙은 [03 §4](./03_events.md#4-열람-권한)에 있다.
- 검사 순서는 권한(`404`·`403`) → 행사 상태(`409`) → 동시 생성 잠금(§5.1) → 생성 횟수(§5.2)다. 시연 서버(`DEMO`)에서는 이 모두보다 먼저, 인증 바로 다음에 `403 DEMO_WRITE_NOT_ALLOWED`(허용 목록 밖 계정)를 검사한다([00 §8](./00_conventions.md#8-에러-형식)). 권한과 행사 상태는 AI 호출과 잠금보다 먼저 검사한다([03 §8.1](./03_events.md#81-추천을-만들-수-있는-조건)).
- 계정별 요청 한도(§5.3)는 시연 서버 검사 다음, `eventId` 형식 검사와 권한 검사보다 먼저 센다. 그래서 한도를 다 쓴 계정은 `400`·`404`·`403`·`409`보다 `429`를 먼저 받는다. 이 한도를 셀 Redis에 접속할 수 없으면 같은 자리에서 `503 RATE_LIMIT_UNAVAILABLE`이고, `400`·`404`·`403`·`409`와 생성 잠금의 `503 RECOMMENDATION_UNAVAILABLE`(§5.1)보다 먼저다.

- 검색 실패를 "추천 0건"(`recommendations: []`)으로 돌려주지 않는다. 빈 목록은 조건에 맞는 곡이 없을 때만 쓴다.
- AI 오류는 오류 응답의 `retryable`을 기준으로 최대 1회 재시도한다. 재시도는 같은 요청을 다시 보내는 것이며 새 검색이 아니다(§1). timeout 값과 전체 시간 한도는 AI 처리 시간을 측정한 뒤 정한다(서버 협의 010).
- `503`·`504` 응답의 `message`에는 AI 서버의 오류 원문(응답 본문, 예외 메시지)을 넣지 않는다. `ErrorCode`의 고정 문구만 쓰고, 원문은 서버 로그에만 남긴다(2026-10-14 결정, 보안 리뷰).
- 재시도 조건과 전체 시간 한도의 판정은 §5.4에 있다.
- 생성 요청은 멱등 키(00 §8)를 받지 않는다. 응답을 받지 못해 다시 보내면 새 생성으로 처리한다. 재요청도 앞 요청과 같은 검사 순서를 따르므로, 계정별 요청 한도(§5.3)와 권한·행사 상태 검사(§5, 예: 그 사이 행사가 시작되면 `409 EVENT_ALREADY_STARTED`)의 응답이 먼저다. 그 검사를 통과했을 때 앞 요청의 생성 잠금이 남아 있으면(앞 요청이 아직 진행 중이거나 커밋 결과를 모를 때, §5.1) 재요청은 `409 RECOMMENDATION_IN_PROGRESS`다. 잠금이 풀렸고 결과가 이미 저장됐으면 같은 행사의 1분 간격(§5.2) 때문에 1분 안의 재요청은 `429`와 `Retry-After`다. 저장된 결과는 다시 보기(`GET .../latest`, NSU-86)가 생긴 뒤 볼 수 있다. 그 전에는 응답을 받지 못한 결과를 API로 다시 볼 방법이 없다.

### 5.1 동시 생성 잠금

- 사용자(호출자의 `users.id`)마다 Redis `SET NX`와 만료 시간으로 잠금을 건다. 잠금을 얻지 못하면 `409`로 응답한다.
- 행사의 추천은 그 행사를 등록한 EVENT_PARTNER만 만들 수 있다(§0.1). 그래서 사용자 잠금은 행사당 1건도 함께 보장한다.
- 잠금을 사용자 단위로 거는 이유: 생성 횟수 제한(§5.2)을 잠금 안에서 세야 같은 사용자의 동시 요청이 하루 한도를 넘지 못한다. 행사 단위 잠금은 서로 다른 행사로 동시에 들어온 요청을 막지 못한다(2026-10-07 결정, Codex 설계 리뷰).
- 만료 시간은 재시도를 포함한 전체 시간 한도에 결과 조립·저장 시간을 더한 것보다 길게 두는 설정값이고, 지금 60초다.
- 서버가 도중에 죽어도 만료 시간이 지나면 잠금이 풀린다.
- 생성이 성공하든 실패하든 끝나면 잠금을 푼다. 성공했으면 결과 저장을 커밋한 뒤, 응답을 조립하기 전에 푼다. 다음 요청이 방금 저장된 결과까지 세게 하기 위해서다.
- 풀 때는 자기가 건 잠금인지 확인한다. 잠금 값에 요청마다 다른 토큰을 넣고 값이 같을 때만 지운다. 만료 뒤 다른 요청이 건 잠금을 지우지 않기 위해서다.
- 저장 커밋의 결과를 알 수 없으면(커밋 명령이 실패해 저장됐는지 모르면) 잠금을 풀지 않고 만료에 맡긴다. 그 요청의 응답은 `500`이고, 결과는 저장됐을 수도 있다(저장됐으면 생성 횟수에 든다). 저장됐을 수 있는 동안 같은 사용자의 다음 생성이 AI를 다시 부르지 않게 하기 위해서다.
- 잠금을 푸는 Redis 명령이 실패해도 응답은 바뀌지 않는다. 잠금은 만료 시간 뒤에 풀린다.
- 잠금을 걸 수 없으면(Redis 접속 불가, 응답 시간 초과, Redis 오류) 추천을 만들지 않고 `503 RECOMMENDATION_UNAVAILABLE`로 응답하며 서버 경보(`ERROR` 로그)를 남긴다. 잠금 없이 진행하면 같은 사용자의 동시 요청이 AI를 여러 번 부를 수 있기 때문이다. 횟수는 저장할 때 다시 세어 지키지만(§5.2) AI 비용은 막지 못한다. 다시 보기는 이 잠금을 쓰지 않으므로 영향이 없다. 계정별 요청 한도(§5.3)가 Redis를 쓸 수 없다고 판정하면 그 한도의 `503 RATE_LIMIT_UNAVAILABLE`이 먼저다. 이 코드는 한도는 통과했지만 잠금에서 Redis를 쓰지 못한 경우다.
- 응답 시간 초과면 잠금이 걸렸는지 알 수 없다. 서버는 응답하기 전에 자기 토큰의 잠금을 한 번 지워 본다. 지우지 못하면 만료 시간 뒤에 풀린다.
- 생성 잠금은 같은 사용자의 생성 요청이 겹치지 않게 하는 장치이고, 생성 횟수는 저장할 때 다시 세어 지킨다(§5.2). 잠금이 사라지면(Redis 재시작, 만료 시간을 넘긴 생성) 같은 사용자의 동시 요청이 모두 진행될 수 있다. 한도 안이면 모두 `201`이고 각각 생성 횟수에 든다. 한도를 넘는 요청은 `429`다.
- 그래서 생성하는 요청이 없어도 `409 RECOMMENDATION_IN_PROGRESS`가 만료 시간(기본 60초)까지 이어질 수 있다. 서버가 생성 중에 죽거나 재시작했을 때, 저장 커밋의 결과를 모를 때, 잠금을 푸는 명령이 실패했을 때, 응답 시간 초과로 걸렸을 수 있는 잠금을 지우지 못했을 때다. 화면은 메시지대로 잠시 뒤 다시 요청하게 한다.

```json
{
  "code": "RECOMMENDATION_IN_PROGRESS",
  "message": "추천을 만들고 있습니다. 끝난 뒤 다시 시도해 주세요."
}
```

### 5.2 생성 횟수 제한

추천을 한 번 만들 때마다 AI 호출이 생기고, 최대 100곡의 원본 재생 주소를 받을 수 있게 된다. 반복 생성으로 인한 비용과 원본 수집을 막고 SSOT `SEC-118`(Rate Limiting)을 지키기 위해 생성 횟수를 제한한다(2026-10-07 결정).

| 제한 | 값 (설정값) | 기준 |
|---|---|---|
| 같은 행사의 재생성 간격 | 1분 | 그 행사에서 마지막으로 성공한 생성 시각부터 |
| 사용자당 하루 생성 횟수 | 5회 | 한국 시간 자정에 초기화 |

- 넘으면 `429 TOO_MANY_REQUESTS`로 응답하고, `Retry-After` 헤더에 다시 시도할 수 있을 때까지 남은 초를 준다.
- 결과를 저장한 생성만 센다. 기준은 HTTP 응답 코드가 아니라 결과를 저장했는지다. 결과를 저장하지 않는 `409`·`429` 거절과 AI 장애(`503`·`504`)는 세지 않는다. 생성하는 동안 행사가 삭제되어 `404`로 응답한 생성은 결과를 저장하므로 센다.
- 확인 순서는 권한 검사(§5) → 행사 상태(§5) → 사용자 잠금(§5.1) → 횟수 제한이다. 잠금을 얻은 뒤에 세므로, 같은 사용자의 요청이 동시에 들어와도 한도를 넘지 못한다(2026-10-07 결정, Codex 설계 리뷰).
- 횟수는 저장된 추천 결과(PostgreSQL)의 요청한 사용자와 `createdAt`으로 센다. 그래서 "결과를 저장한 생성만 센다"와 같은 뜻이다. Redis에는 카운터를 두지 않는다.
- 생성 중 삭제를 세는 이유: 세지 않으면 "등록 → 추천 요청 → 생성 중 삭제"를 반복해 하루 5회 제한을 피할 수 있다([03 §8.4](./03_events.md#84-생성하는-동안-행사가-바뀔-때)).
- 결과를 저장하는 트랜잭션 안에서 사용자 단위로 직렬화(예: PostgreSQL advisory lock)한 뒤 1분 간격과 하루 5회를 한 번 더 확인한다. 넘었으면 저장하지 않고 `429`로 응답한다. 저장이 늦어져 잠금이 먼저 만료되고 다른 요청이 들어와도 한도를 넘지 않게 하기 위해서다(2026-10-12 Codex 리뷰).
- 저장 단계의 `429`는 AI를 호출한 뒤의 거절이다. 그래서 "AI를 호출하지 않는다"는 잠금을 얻은 뒤의 검사에서 거절한 경우에만 해당한다(2026-10-12 Codex 리뷰).

### 5.3 계정별 요청 한도

생성 요청과 재생 주소 요청(§2.5·§8.6)에는 로그인 사용자 쓰기 API의 공용 장치인 계정별 요청 한도도 걸린다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md)). §5.2의 생성 횟수 제한과 별개다.

| 한도 | 연달아 | 그 뒤 | 어떤 1시간에도 | Redis에 접속할 수 없을 때 |
|---|---|---|---|---|
| `RECOMMENDATION` | 5건 | 3분마다 1건 | 25건 이하 | 생성을 막는다(`503 RATE_LIMIT_UNAVAILABLE`) |
| `AUDIO_URL` | 30건 | 2초마다 1건 | 1,830건 이하(Redis에 접속할 수 있을 때) | 서버 메모리로 세어 발급을 계속한다. 메모리 항목 상한이 차면 세지 않고 통과시켜 시간당 상한을 보장하지 않는다(§2.5) |

- 넘으면 `429 TOO_MANY_REQUESTS`와 `Retry-After` 헤더다. 새 `code`는 없다.
- 세는 시점은 모든 API와 같다([00 §8](./00_conventions.md#8-에러-형식)). 인증과 시연 서버 검사(§5)를 통과한 요청은 응답과 관계없이 1건을 쓴다. 이 한도의 `429`로 거절된 요청은 세지 않는다.
- 생성 요청은 `eventId` 형식, 권한, 행사 상태(§5)와 §5.1·§5.2보다 먼저 센다. 이 한도와 §5.2는 따로 `429`를 낼 수 있다.
- `RECOMMENDATION`을 Redis에 접속할 수 없을 때 막는 이유: 생성은 요청마다 AI를 호출하고, §5.1의 잠금도 Redis가 있어야 한다.
- `RECOMMENDATION` 한도는 생성에만 건다. 다시 보기는 Redis에 접속할 수 없어도 응답한다(§7).
- `AUDIO_URL` 한도는 재생 주소 요청에만 걸고, 행사 추천(§2.5)과 즉시 추천(§8.6)의 요청을 한 통으로 센다. §2.5는 재생 스위치, 경로 형식, 등록자 확인(`403`)보다 먼저 센다. 그래서 스위치가 꺼진 서버의 `503`도 1건이다. §8.6은 00 §8대로 머리글 거절 문자의 `400`과 역할(EVENT_PARTNER) 검사의 `403`은 세지 않고, 재생 스위치, 경로 형식, 재생 표 검사(`400`·`409`)보다 먼저 센다.

### 5.4 AI 재시도와 전체 시간 한도

AI에 같은 요청을 다시 보내는 것은 최대 1회다(§1). 다시 보낼지는 오류 응답의 `retryable`을 먼저 본다. 전체 시간 한도는 첫 요청을 보낸 때부터 잰 경과 시간 하나이고, `Retry-After` 대기와 응답을 받아 검사하는 시간까지 포함한다(서버 협의 010).

| AI 결과 | 다시 보내나 | 최종 응답 |
|---|---|---|
| 성공 상태지만 응답을 읽을 수 없거나 §1.2 검사에 걸림 | 안 보냄 | `503` |
| `400`·`401`·`403`·`413`·`415`·`422` | 안 보냄 | `503`. `413`·`422`는 후보 수 상한·입력 거절로 보고 서버 경보를 남긴다 |
| 오류 응답의 `retryable`이 `false`(상태 코드와 관계없음) | 안 보냄 | `503` |
| `429` | `Retry-After`를 지킨 다음 시도가 전체 시간 한도 안에 끝날 수 있을 때만 | `503` |
| `503`(`retryable`이 `true`이거나 없음) | 보냄 | `503` |
| `500`과 그 밖의 상태 | `retryable`이 `true`일 때만 | `503` |
| 연결하지 못함 | 보냄. AI가 요청을 받지 못했다 | `503` |
| 응답 대기 시간 초과 | 안 보냄. AI가 아직 처리 중일 수 있다 | `504` |
| 다시 보낼 오류지만 다음 시도가 전체 시간 한도 안에 끝날 수 없음 | 안 보냄 | `503` |
| 다시 보낼 오류지만 그사이 보낸 곡 가운데 삭제·revision 교체·AI 추천 끄기·계정·권리 조건 탈락이 생김 | 안 보냄. 후보를 바꿔 보내지 않는다 | `503` |
| 경과 시간이 전체 시간 한도를 넘음 | — | `504` |

- 다음 시도가 한도 안에 끝날 수 있는지는 기다리기 전에 `지금 + Retry-After(없으면 0) + 다시 읽는 시간 상한 + 연결 timeout + 응답 대기 timeout ≤ 전체 시간 한도`로 본다. `Retry-After`가 초 수가 아니면 다시 보내지 않고 `503`이다. 기다린 뒤에는 보낸 곡을 다시 읽고(상한을 넘기면 결과를 버리고 `503 RECOMMENDATION_UNAVAILABLE`, 다시 읽기가 DB 연결을 연결 대기 상한 안에 빌리지 못하면 `503 SERVER_BUSY`), `지금 + 연결 timeout + 응답 대기 timeout ≤ 전체 시간 한도`일 때만 다시 보낸다. 아니면 `503`이다. 이미 기다린 `Retry-After`는 다시 더하지 않는다.
- 한 결과에 여러 줄이 맞으면 "안 보냄"이 먼저다. 예: `retryable`이 `false`인 `429`, 다음 시도가 한도 안에 끝날 수 없는 `503`.
- 다시 보낼 때 후보를 다시 모으지 않는다(§1). 다시 보내기 직전에 보낸 곡의 상태를 한 번 다시 읽어, 그사이 추천에서 빠져야 할 곡이 생겼으면 다시 보내지 않는다(SSOT `AI-031`, `AI-038`).

## 6. 이전 계약(v1.8 기준)과의 차이

| 이전 | 지금 |
|---|---|
| `matching.totalScore`(종합 적합도, 의미·BPM·리듬 평균) | `matching.musicSimilarity`(음악 유사도) |
| `matching.itemScores`(`SEMANTIC`·`BPM`·`RHYTHM` 점수) | `matching.details`(상세 정보, 순위 무관) |
| `matching.reasons[]`: AI 설명 API가 만든 `item`·`text`·`evidence`, 실패하면 `null` | Spring 템플릿이 만든 항목별 `item`·`text`, 항상 2개 이상(`MUSIC_SIMILARITY`·`ELIGIBILITY`) |
| `newArtistExposure`(Top10 아래 신규 노출 칸) | 없음. 곡마다 `isNewArtist` |
| `rank` 1~10, Backend 정렬 규칙 | `rank` 1~100, AI 순서 |
| 없음 | `availability`(`AVAILABLE`·`MUSIC_REVISED`), 최상위 `recommendationId`·`createdAt`·`isEventChanged`·`excludedCount` |

프론트 코드(`frontend/src/features/matching/matching.js`)의 로컬 샘플 계산은 이전 항목 평균·Top5 흐름이다. 새 API 소비는 NSU-90에서 프론트 담당과 맞춘다.

012는 2026-10-10 Accepted됐다. 012의 관계 표에서 005·008·009는 대체 범위를 표시해 Superseded로, 006의 신규 retrieval 제안은 Withdrawn으로 정리됐다. 의미 분석은 CLAP 음악 유사도로 이어지고 BPM·리듬 측정은 상세 정보로 유지된다. 폐기 대상은 세 항목 점수의 평균·Backend Ranker·별도 AI 설명 호출이다. ACTIVE 쌍 전달·공연 형태 하드필터·곡 단위 추천·010 오류 처리 등 유지되는 원칙은 012의 관계 표에 남아 있다. 013의 지원 검증은 별도로 관리한다.

## 7. 테스트 기준

| 기준 | 근거 |
|---|---|
| 추천 항목이 곡 단위이고, 각 항목의 `trustProfile`이 그 곡 아티스트의 것이다 | 서버 협의 007 |
| `rank`가 AI가 준 순서를 따르고, Spring이 다시 정렬하지 않는다 | §1.1, 서버 협의 012 |
| `trustProfile`, `isNewArtist`, `details`가 순위를 바꾸지 않는다 | `TRUST-153` |
| 응답은 최대 100곡이고, `rank`는 1부터 빈틈없이 이어진다 | §2.1 |
| AI 응답에 보내지 않은 쌍, 중복 곡, 보낸 쌍 수와 100 중 작은 값과 다른 반환 개수, 순위 연속성·배열 순서 위반, 유효하지 않은 음악 유사도 또는 내림차순 위반, 형식이 다른 `resultVersion`, `details` 키 누락이나 `null`이 아닌 `details`가 있으면 `503`이다 | §1.2 |
| 표시 유사도가 같은 곡은 AI 순서를 유지하고, Spring은 raw cosine을 요구하거나 동점 순서를 재계산하지 않는다 | §1.1·§1.2 |
| 검색 문구는 snapshot의 음악 조건으로만 만들고 행사 설명을 넣지 않는다. 고르지 않은 조건에는 일치 설명을 만들지 않는다. 검색 문구가 Eligibility 입력을 바꾸지 않는다 | §1.0 |
| AI 담당이 검증하지 않은 매핑 버전이거나 고른 음악 조건이 그 버전의 검증 범위 밖이면 AI를 부르지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다. 결과를 저장하지 않고 생성 횟수에 넣지 않는다. Eligibility를 통과한 쌍이 없으면 매핑과 관계없이 `201`과 `[]`다 | §1·§1.0 |
| 상세 분석 실패와 요청 조건 없음이 구분되며, 분석된 측정값만 표시한다. 상세 분석 실패가 음악 순위를 바꾸지 않는다 | §2.2·§2.4 |
| 반올림 전 음악 유사도, 단일 `resultVersion`, 검색 문구와 매핑 버전이 함께 저장되고 다시 보기에도 저장한 기준을 따른다 | §1.0·§2.4·§4.1 |
| 템포 비교 기준(구간)을 바꾼 뒤에도 이미 저장한 추천을 다시 보면 생성 당시의 템포 비교 결과로 추천 이유를 만든다 | §2.2·§4.1 |
| AI를 호출하는 동안 삭제되거나 revision이 바뀐 곡은 빠지고 `rank`가 다시 매겨진다. 저장 트랜잭션에서 곡 상태를 읽은 뒤 커밋 전에 바뀐 곡은 저장에 남고, 응답에서 빠지거나 `MUSIC_REVISED`다 | §1.2 |
| Eligibility를 통과한 쌍이 없으면 AI를 호출하지 않고 `[]`로 응답한다. 이 빈 결과도 저장되고 하루 횟수에 든다 | §1 |
| 모든 곡에 `trustProfile`이 붙고, 일괄 조회의 쿼리 수가 아티스트 수에 비례하지 않는다 | 01 §7 |
| `reasons`는 `MUSIC_SIMILARITY` → `TEMPO` → `RHYTHM` → `ELIGIBILITY` 순서이고, `MUSIC_SIMILARITY`·`ELIGIBILITY`는 항상 있으며, 상세 정보가 `null`인 항목의 이유는 없다 | §2.4 |
| 행사가 희망 공연 형태를 지정하면 형태가 다르거나 형태를 입력하지 않은 아티스트의 곡이 빠지고, 남은 곡에 `PERFORMANCE_TYPE_MATCHED`가 실린다 | §2.3, 서버 협의 009 |
| `retryable = false`인 AI 오류는 상태 코드와 관계없이 재시도하지 않고, 재시도는 최대 1회다. 응답 대기 시간 초과는 재시도하지 않고 `504`, 연결 실패는 재시도한다. `Retry-After`를 지킨 다음 시도가 전체 시간 한도 안에 끝날 수 없으면 재시도하지 않고 `503`이다 | §5.4, 서버 협의 010 |
| AI 검색 최종 실패는 `503 RECOMMENDATION_UNAVAILABLE`, AI 응답 시간 초과는 `504 RECOMMENDATION_TIMEOUT`이며 빈 추천 목록으로 응답하지 않는다 | §5, 서버 협의 010 |
| `503`·`504` 응답의 `message`에 AI 서버의 오류 원문이 없다 | §5 |
| 그 행사를 등록하지 않은 사용자는 추천을 만들거나 다시 볼 수 없다. PUBLIC 행사면 `403 ACCESS_DENIED`, PRIVATE 행사면 03 §4의 조건에 맞아도 `404 EVENT_NOT_FOUND`, 로그인하지 않았으면 `401`이다 | §0.1, §5 |
| 같은 사용자의 추천을 생성하는 중에 들어온 요청은 행사가 달라도 `409 RECOMMENDATION_IN_PROGRESS`이고 AI를 호출하지 않는다 | §5.1 |
| 잠금을 걸 Redis에 접속할 수 없거나 잠금 명령이 시간 초과·오류로 실패하면 생성은 `503 RECOMMENDATION_UNAVAILABLE`이고 AI를 호출하지 않으며 결과를 저장하지 않는다. 다시 보기는 정상 응답한다 | §5.1 |
| 다시 볼 때 AI를 호출하지 않고, `rank`·`musicSimilarity`·`passedConditions`는 저장 값, `trustProfile`·`isNewArtist`는 현재 값이다 | §4.1 |
| 같은 행사에 추천을 여러 번 받으면 결과가 모두 저장되고, 다시 보기는 가장 최근 결과를 보여 준다 | §0.1 |
| 생성은 `201`, 다시 보기는 `200`이며 두 응답의 본문 형식이 같고 `createdAt`이 `+09:00` 오프셋 시각이다 | §0.1, §2.0, 00 §4 |
| 생성 응답과 그 결과의 다시 보기 응답은 `recommendationId`가 같고, 새 추천을 만들면 다시 보기의 `recommendationId`가 바뀐다 | §2.0 |
| 추천을 받은 적 없는 행사의 다시 보기는 `404 RECOMMENDATION_NOT_FOUND`, 없는 행사는 `404 EVENT_NOT_FOUND`다 | §5 |
| 추천 뒤 Eligibility 입력이나 음악 조건 필드가 바뀌면 `isEventChanged = true`, 행사명·행사 설명 등 다른 필드만 바뀌거나 값을 되돌리면 `false`다 | §4.3 |
| 재생 주소는 그 행사의 등록자에게, 경로의 `recommendationId`가 최신 추천 결과이고 그 결과에 있으며 다시 보기에서 빠지지 않는 곡에 대해서만 발급된다. 취소하거나 시작한 행사의 등록자도 받는다. `expiresAt`은 발급 시각(초 아래를 버림) + 10분이고, 발급마다 재생 기록이 남으며 기록에 주소는 없다 | §2.5 |
| 재생 주소 요청의 `recommendationId`가 그 행사의 최신 결과가 아니면 `409 RECOMMENDATION_OUTDATED`이고 주소를 발급하지 않는다. 주소를 서명하는 동안 새 결과가 저장돼도 `409`이고 재생 기록이 없다. 그 행사의 결과가 아닌 ID는 `404 RECOMMENDATION_NOT_FOUND`다 | §2.5 |
| Redis에 접속할 수 있을 때 같은 계정의 31번째 연속 재생 주소 요청은 `429 TOO_MANY_REQUESTS`와 2초 이하의 `Retry-After`다. 응답과 관계없이(`400`·`404`·`409`·`503` 포함) 1건으로 센다. Redis에 접속할 수 없어도 서버 메모리로 세어 발급을 계속하고, 서버별 한도는 §2.5의 계산을 따른다(서버가 30대 이하면 합이 전체 한도를 넘지 않는다) | §2.5, §5.3 |
| 최신 추천 결과에 없는 곡이나 다시 보기에서 빠지는 곡의 재생 주소 요청은 `404 MUSIC_NOT_FOUND`다 | §2.5 |
| `MUSIC_REVISED` 곡의 재생 주소는 현재 ACTIVE revision의 원본을 가리키고, 응답의 `availability`가 `MUSIC_REVISED`다. 목록을 받은 뒤 음원이 바뀐 곡도 재생 주소 응답에서 `MUSIC_REVISED`다. 서명하는 동안 음원이 바뀌어도 새 음원의 주소와 `MUSIC_REVISED`다 | §2.5 |
| 재생 스위치가 꺼진 서버에서는 재생 주소 요청이 경로 형식과 관계없이 `503 PLAYBACK_UNAVAILABLE`(`Retry-After` 없음)이고 재생 기록이 남지 않는다. 추천 생성 응답의 `isPlaybackEnabled`는 꺼진 서버에서 `false`, 켜진 서버에서 `true`다 | §2.0, §2.5 |
| 재생 주소 요청의 `recommendationId`·`musicId`가 소문자 UUID 형식이 아니면 각각 `400 INVALID_RECOMMENDATION_ID`·`400 INVALID_MUSIC_ID`다. 여러 ID가 틀리면 `eventId` → `recommendationId` → `musicId` 순서로 첫 오류다 | §2.5 |
| 판정을 마친 뒤 재생 기록을 쓰기 전에 요청자가 탈퇴하면 `403 ACCESS_DENIED`이고 기록도 주소도 없다. 회원이 탈퇴하면(계정 상태를 SQL로 바꿔도) 그 회원의 재생 기록이 지워지고 다른 회원의 기록은 남는다 | §2.5 |
| 판정을 마친 뒤 재생 기록을 쓰기 전에 곡 아티스트가 AI 추천을 끄면 `404 MUSIC_NOT_FOUND`이고 기록도 주소도 없다. 끄기가 잠금을 잡고 있으면 커밋을 기다린 뒤 같은 결과다 | §2.5 |
| 주소 서명이 실패하거나 재생 기록을 쓸 잠금을 3초 안에 얻지 못하면 `503 PLAYBACK_UNAVAILABLE`이고 기록이 남지 않는다. 기록의 커밋이 실패하면 `500`이고 응답에 주소가 없다 | §2.5 |
| 서명 뒤 기록 직전에 주소의 남은 시간이 30초 미만이면 `503 PLAYBACK_UNAVAILABLE`이고 기록도 주소도 없다. 커밋 뒤 응답 직전에 이미 만료됐으면 기록은 남고 응답은 주소 없는 `503`이다. 같은 아티스트의 곡에 대한 재생 주소 요청 두 건은 서로 기다리지 않는다 | §2.5 |
| 재생 주소 응답과 그 주소로 받은 원본 응답(`Range` 요청 포함)의 `Cache-Control`에 `no-store`가 있고, 서버 로그에 주소가 남지 않는다 | §2.5 |
| 같은 행사를 직전 생성 후 1분 안에 다시 만들거나 사용자가 하루 5회를 넘기면, 잠금을 얻은 뒤의 검사에서 `429 TOO_MANY_REQUESTS`와 `Retry-After`를 받고 AI를 호출하지 않는다. 결과를 저장하지 않은 생성(`409`·`429`·`503`·`504`)은 횟수에 들어가지 않는다. 다만 저장을 커밋한 뒤 응답을 만들다 연결 대기로 난 `503 SERVER_BUSY`는 결과가 저장됐으므로 횟수에 든다(§5) | §5.2 |
| 생성하는 동안 행사가 삭제되면 결과는 저장되고 `404 EVENT_NOT_FOUND`를 받는다. 이 생성은 하루 횟수에 들어가서, 다섯 번 반복하면 여섯 번째 요청은 `429`다. 잠금이 저장 전에 만료돼 다른 요청이 먼저 한도를 채웠다면, 행사가 삭제됐어도 결과를 저장하지 않고 `429`다 | §5.2, 03 §8.4 |
| 하루 4회 성공한 사용자가 서로 다른 두 행사로 동시에 요청하면 AI 호출은 1번이고, 하루 성공 횟수는 5를 넘지 않는다. 결과 저장이 커밋된 뒤에 잠금이 풀린다 | §5.1·§5.2 |
| 저장 전에 잠금이 만료돼 다른 요청이 들어와도, 저장 트랜잭션에서 다시 세어 1분 간격이나 하루 5회를 넘는 결과는 저장하지 않고 `429`와 `Retry-After`를 준다. 이 경우는 AI를 호출한 뒤의 거절이다 | §5.2 |
| 저장한 뒤 응답 조립에서 Trust Profile 조합이 실패하면 `500`이고, 결과는 저장되어 하루 횟수에 든다 | §1, §5 |
| 저장할 때 잠금을 3초 안에 얻지 못하면 `503 RECOMMENDATION_UNAVAILABLE`이고 결과를 저장하지 않는다 | §5 |
| 풀의 연결을 모두 빌린 채 생성하면 5초 안에 `503 SERVER_BUSY`와 `Retry-After: 1`이고, AI를 호출하지 않으며 결과를 저장하지 않는다 | §5 |
| 생성이 실패해도(`429`·`503`·`504`, 생성 중 행사 삭제의 `404`, 저장 뒤 조립 실패의 `500`) 끝나면 잠금이 풀려, 같은 사용자의 다음 요청이 `409`를 받지 않는다 | §5.1 |
| 같은 사용자의 잠금이 걸려 있어도 권한·행사 상태 검사의 응답(`404`·`403`·`409 EVENT_*`)이 먼저이고, 그 요청은 잠금을 바꾸지 않는다 | §5, 03 §8.1 |
| 저장 커밋의 결과를 알 수 없으면 그 요청은 `500`이고 잠금을 풀지 않는다. 같은 사용자는 만료 시간 뒤에 다시 만들 수 있고, 앞 결과가 저장됐으면 횟수에 들어 있다 | §5.1 |
| 잠금을 잡은 서버가 생성 중에 죽어도 만료 시간 뒤에는 같은 사용자가 다시 만들 수 있다 | §5.1 |
| 잠금은 자기가 건 것만 푼다. 만료 뒤 다른 요청이 건 잠금을 앞 요청이 끝나며 지우지 않는다 | §5.1 |
| 잠금을 푸는 Redis 명령이 실패해도 성공한 생성의 응답(`201`)은 바뀌지 않는다 | §5.1 |
| 잠금이 사라진 뒤 같은 사용자가 서로 다른 행사로 동시에 요청하면, 한도 안에서는 모두 `201`이고 각각 횟수에 든다. 하루 한도를 넘는 요청은 `429`다 | §5.1, §5.2 |
| 같은 계정의 6번째 연속 생성 요청은 `429 TOO_MANY_REQUESTS`와 180초 이하의 `Retry-After`다. 한도를 다 쓴 계정은 행사 권한·상태 검사보다 `429`를 먼저 받는다. 이 한도를 셀 Redis에 접속할 수 없으면 `503 RATE_LIMIT_UNAVAILABLE`이고 AI를 호출하지 않는다. 형식이 틀리거나 없는 `eventId`여도 `503`이다 | §5.3 |
| AI `429`의 `Retry-After`를 기다리는 동안 보낸 곡이 삭제되거나 권리 근거가 중단되면 다시 보내지 않고 `503`이다. AI 요청은 1건이고 저장하지 않는다 | §5.4 |
| `eventId`가 소문자 UUID 형식이 아니면 `400 INVALID_EVENT_ID`다 | §5 |
| 다시 볼 때 활동 정지·탈퇴한 아티스트의 곡, `AI_RECOMMENDATION_ENABLED`가 아니게 된 아티스트의 곡, 계정은 `ACTIVE`지만 프로필을 삭제한 아티스트의 곡, 삭제된 곡, 현재 ACTIVE revision이 없는 곡은 빠지고, 남은 곡의 `rank`가 1부터 다시 매겨지며, `excludedCount`가 뺀 곡 수와 같다. revision이 바뀐 곡은 남고 `availability = MUSIC_REVISED`다 | §4.2 |
| 추천 뒤 곡 아티스트가 AI 추천을 끄거나 AI 분석 동의를 철회하면 그 곡의 재생 주소 발급은 `404 MUSIC_NOT_FOUND`다. 철회 전에 발급한 주소는 `expiresAt`까지만 쓸 수 있다 | §2.5·§4.2 |
| 추천 뒤 곡이 권리 신고로 중단되면 다시 보기에서 빠지고(`excludedCount`에 포함) 재생 주소 발급은 `404 MUSIC_NOT_FOUND`다. 같은 아티스트의 다른 곡은 남는다 | §2.5·§4.2 |
| 곡이 권리 신고로 중단되면, 중단 전에 발급해 아직 만료되지 않은 그 곡의 재생 주소로 요청해도 음원을 받을 수 없다(NSU-104) | §2.5 |
| Eligibility의 조건별 판정(경계값, 데이터가 없는 아티스트)은 [recommendation_eligibility/00](../adr/recommendation_eligibility/00_eligibility_rules.md)의 테스트 기준을 따른다. 응답의 `passedConditions`에 `ARTIST_VERIFIED`가 없고 `ACCOUNT_ACTIVE`가 있다 | §2.3 |
| `AI_RECOMMENDATION_ENABLED`가 아닌 아티스트의 곡은 추천 후보가 되지 않는다 | §1 |
| AI를 기다리는 동안 행사의 Eligibility 입력이나 음악 조건 필드가 바뀌면 생성 응답의 `isEventChanged`가 `true`다. Eligibility·검색 문구·저장 지문은 모두 생성을 시작할 때의 snapshot이다 | §4.3 |
| 생성하는 동안 곡 아티스트가 정지되거나 AI 추천을 끄면 생성 응답에서 그 곡이 빠지고 `excludedCount`에 들어간다 | §4.1·§4.2 |
| 첫 매칭 성사 또는 활성화 90일 경과 후 `isNewArtist = false`다 | §3 |
| 신규 판정에 Reliability·Risk Signal을 쓰지 않는다 | §3 |
| `trustProfile`이 단건 API와 같은 스키마다 | 01_trust_profile |
| 검색창 즉시 추천은 고른 필드만 보내도 `200`이고, 최상위 키는 `isPlaybackEnabled`와 `recommendations`이며 원소 키는 §2.1에 `playbackToken`을 더한 것이다 | §8.2·§8.3 |
| 즉시 추천의 `{}`, `eventType = OTHER`만, `"genres": []`만 보낸 요청은 `400 VALIDATION_ERROR`이고 계정별 한도 1건을 쓴다 | §8.2·§8.5 |
| 즉시 추천의 빈 문자열, 소문자, 목록에 없는 코드, 장르 4개·중복·`null` 원소는 `400 VALIDATION_ERROR`다 | §8.2 |
| 즉시 추천의 JSON 문법 오류와 `"mood": ["CALM"]`은 Spring 표준 `400`이고 한도를 쓰지 않는다 | §8.2·§8.5 |
| ARTIST의 즉시 추천은 `403 ACCESS_DENIED`이고 한도를 쓰지 않는다 | §8.4·§8.5 |
| 즉시 추천의 후보가 0곡이면 AI를 호출하지 않고 `200`이며 `recommendations`는 `[]`다 | §8.3 |
| 즉시 추천도 매핑이 검증되지 않았거나 고른 음악 조건이 검증 범위 밖이면 AI를 호출하지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다 | §1.0·§8.4 |
| 즉시 추천의 `passedConditions`는 `[ACCOUNT_ACTIVE, COPYRIGHT_SATISFIED]`이고 `ELIGIBILITY` 문장은 §8.3의 문장이다 | §8.3 |
| 같은 계정의 11번째 연속 즉시 추천은 `429 TOO_MANY_REQUESTS`와 1800초 이하의 `Retry-After`다 | §8.5 |
| 즉시 추천의 한도를 셀 Redis에 접속할 수 없으면 `503 RATE_LIMIT_UNAVAILABLE`이고 AI를 호출하지 않는다 | §8.4·§8.5 |
| 같은 계정의 즉시 추천 두 건이 동시에 오면 하나는 `200`, 하나는 `429`(`Retry-After: 1`)이고 AI 호출은 1번이다 | §8.5 |
| 서버 전체의 즉시 추천 동시 처리 수가 상한에 닿으면 `503 RECOMMENDATION_UNAVAILABLE`이고 AI를 호출하지 않는다 | §8.4 |
| 즉시 추천은 추천 결과 표에 행을 만들지 않고, 행사 기준 추천의 하루 5회에 들지 않는다 | §8.1·§8.5 |
| 재생 스위치가 꺼진 서버의 즉시 추천 응답은 `isPlaybackEnabled = false`이고 모든 `playbackToken`이 `null`이다. 즉시 추천의 재생 주소는 `503 PLAYBACK_UNAVAILABLE`이고 `Retry-After`가 없다 | §8.3·§8.6 |
| 즉시 추천 응답의 재생 표로 재생 주소를 받으면 `200`이고, 추천 결과 칸이 빈 재생 기록이 1행 생긴다. 검색만으로는 재생 기록이 생기지 않는다 | §8.6 |
| 다른 회원의 표, 다른 곡의 표, 값을 바꾼 표, 만료한 표는 `409 INSTANT_RECOMMENDATION_EXPIRED`이고 재생 기록이 없다 | §8.6 |
| 재생 표 머리글이 없거나 base64url 밖의 문자가 있으면 `400 VALIDATION_ERROR`이고 한도 1건을 쓴다. ARTIST는 `403`이고 한도를 쓰지 않는다 | §8.6 |
| 즉시 추천 뒤 음원이 바뀌면 재생 주소는 `200`과 `MUSIC_REVISED`이고, 재생할 수 없게 된 곡은 `404 MUSIC_NOT_FOUND`다 | §8.6 |
| 행사 추천과 즉시 추천의 재생 주소 요청을 섞어 31번째 연속 요청은 `429`다 | §5.3·§8.6 |

## 8. 검색창 즉시 추천

행사를 등록하지 않고 음악 조건만으로 추천 곡 목록을 받는다(SSOT `AI-MATCH-050`). 행사 기준 추천과 같은 검색 문구(§1.0), AI 검색(§1.1~§1.2), 응답 원소(§2.1)를 쓴다. 결과는 저장하지 않는다. 결과의 곡은 응답에 실린 재생 표로 재생 주소를 받는다(§8.6).

- 설계: [recommendation_generation/01](../adr/recommendation_generation/01_instant_recommendation.md) (2026-12-03 NSU-122 설계 세션)
- 재생: [recommendation_generation/04](../adr/recommendation_generation/04_instant_recommendation_playback.md) (2026-12-13 NSU-219 설계 세션)

### 8.1 API

| 메서드 | 경로 | 호출자 | 성공 |
|---|---|---|---|
| `POST` | `/api/v1/instant-recommendations` | EVENT_PARTNER | `200 OK` |
| `GET` | `/api/v1/instant-recommendations/music/{musicId}/audio-url` | EVENT_PARTNER | `200 OK` (§8.6) |

- 요청마다 새로 검색한다. 결과를 저장하지 않아 다시 보기와 추천 ID가 없다.
- EVENT_PARTNER 프로필을 저장하지 않은 계정도 쓸 수 있다.
- 멱등 키를 받지 않는다. 다시 보내면 새 검색이고 계정별 한도 1건을 더 쓴다.

### 8.2 요청 본문

```json
{ "eventType": "WEDDING", "genres": ["JAZZ"], "mood": "CALM", "vocal": "INSTRUMENTAL" }
```

- 예시는 검증 범위 안 선택이다(근거 J01-0, [ADR recommendation_search_input/01](../adr/recommendation_search_input/01_verified_mapping_scope.md) 결정 2). 범위 밖 코드가 하나라도 섞이면 후보 곡이 있을 때 `503 RECOMMENDATION_UNAVAILABLE`이다(§1.0, §8.4). 2026-12-15부터 모든 선택지가 범위 안이라, 지금은 관문이 닫혔을 때(매핑 버전이 검증되지 않았거나 범위를 줄인 뒤)에만 범위 때문에 `503`이 난다. 같은 `RECOMMENDATION_UNAVAILABLE`은 동시 처리 상한이나 AI 검색 실패로도 난다(§8.4). 지금의 범위 값은 [ADR recommendation_search_input/02](../adr/recommendation_search_input/02_widen_verified_scope_to_all_choices.md)가 정한다.

| 필드 | 타입 | 필수 | 값 |
|---|---|---|---|
| `eventType` | string | 아니요 | 행사 종류 코드(03 §3.3) |
| `genres` | string[] | 아니요 | 장르 코드 0~3개, 중복 불가 |
| `mood` | string | 아니요 | 분위기 코드 |
| `tempo` | string | 아니요 | 템포 코드 |
| `vocal` | string | 아니요 | 보컬 코드 |

- 고른 필드만 보낸다. 빼거나 `null`로 보낸 필드와 `"genres": []`는 고르지 않은 것이다.
- 하나 이상 골라야 한다. `eventType`의 `OTHER`(기타)는 검색 문구에서 빠지므로 고르지 않은 것으로 센다. 그래서 `OTHER`만 고른 본문과 `{}`는 `400 VALIDATION_ERROR`다.
- 코드는 03 §3.3과 대소문자까지 같아야 한다. 빈 문자열 `""`, 소문자, 앞뒤 공백이 있는 값, 목록에 없는 값, `genres`의 `null` 원소·4개 이상·중복은 `400 VALIDATION_ERROR`다.
- 모르는 필드는 무시한다(행사 등록과 같다). 철자가 틀린 키(예: `genre`)도 무시되어 그 조건 없이 검색한다. 그래서 남은 필드로 고른 것이 없으면 `400 VALIDATION_ERROR`다.
- JSON 문법이 깨졌거나 값을 필드 타입으로 바꿀 수 없으면(예: `"mood": ["CALM"]`) Spring 표준 `400`(`ProblemDetail`)이다. 03 §3.1의 역직렬화 규칙과 같다. 본문이 `application/json`이 아니면 Spring 표준 `415`다. 두 응답 모두 계정별 한도를 쓰지 않는다.

### 8.3 응답

```json
{ "isPlaybackEnabled": true, "recommendations": [ { "rank": 1, "musicId": "…", "music": { … }, "artistId": "…", "artist": { … }, "isNewArtist": true, "availability": "AVAILABLE", "matching": { … }, "eligibility": { … }, "trustProfile": { … }, "playbackToken": "…" } ] }
```

| 필드 | 설명 |
|---|---|
| `isPlaybackEnabled` | boolean. 이 서버가 곡 재생 주소(§8.6)를 발급하는지. §2.0의 같은 필드와 뜻이 같고, 응답 시점의 서버 상태다 |
| `recommendations` | §2.1 원소에 `playbackToken`을 더한 원소의 배열. 0~100개, `rank` 오름차순 |
| `recommendations[].playbackToken` | 문자열 또는 `null`. 이 곡의 재생 주소(§8.6)를 받을 때 `Playback-Token` 머리글로 그대로 보내는 재생 표. `isPlaybackEnabled`가 `false`면 `null`, `true`면 문자열이다 |

- 행사 기준 응답의 `recommendationId`·`createdAt`·`isEventChanged`·`excludedCount`는 없다. 값이 `null`인 것이 아니라 이 응답의 스키마에 없는 필드다(00 §3). 원소 안의 필드와 `null` 규칙은 §2.1 그대로다. `artist.profileImageUrl`의 주소가 만료돼도 즉시 추천을 다시 요청하지 않는다. 다시 요청하면 검색을 새로 하고 한도(§8.5)를 쓰기 때문이다(16 §5).
- 후보는 §1의 후보(삭제되지 않은 곡의 ACTIVE revision, AI 추천을 켠 아티스트의 곡) 가운데 계정·저작권 조건(§2.3)을 통과하고 아티스트 프로필이 있는 곡이다. 일정·지역·예산·공연 형태는 평가하지 않는다.
- `isPlaybackEnabled`는 서버 상태로만 정한다. 원소의 `playbackToken`은 그 값에 따른다: `false`면 모든 원소가 `null`, `true`면 모든 원소가 문자열이다. 원소가 없으면(후보 0곡) 플래그는 서버 상태 그대로이고 `recommendations`는 `[]`다. 스위치가 꺼져도 두 필드를 빼지 않는다(00 §3).
- `playbackToken`은 화면이 해석하지 않는 문자열이다. 형식, 길이, 유효 기간(지금은 24시간)은 알리지 않고 바뀔 수 있다. 화면은 이 값을 화면 상태(메모리)에만 두고 브라우저 저장소, 주소창, 로그에 남기지 않는다. 받은 회원만 쓸 수 있다(§8.6).
- 두 필드는 NSU-219에서 더했다. 지금 화면(`instant-recommendation-api.js`의 `toResults`)은 `recommendations`만 읽고 원소의 필드를 골라 쓰므로, 더한 필드를 쓰기 전에도 동작이 같다.
- 후보가 0곡이면 AI를 부르지 않고 `200`이며 `recommendations`는 `[]`다(`isPlaybackEnabled`는 서버 상태 그대로). 음악 조건은 순위를 정하는 입력이고 탈락선이 아니므로, 조건을 바꿔도 같은 결과일 수 있다. 화면 안내는 "지금 추천할 수 있는 곡이 없습니다"다.
- `eligibility.passedConditions`는 늘 `["ACCOUNT_ACTIVE", "COPYRIGHT_SATISFIED"]`다.
- `matching.reasons`의 `MUSIC_SIMILARITY` 문장은 §2.4와 같다. `ELIGIBILITY` 문장은 "계정·저작권 조건을 통과했습니다. 행사 일정·지역·예산 조건은 확인하지 않았습니다."다.
- `matching.details`는 §2.2와 같다.
- `availability`는 늘 `AVAILABLE`이다. AI를 기다리는 동안 음원이 바뀌었거나 추천할 수 없게 된 곡은 응답을 만드는 같은 스냅숏에서 빼고 순위를 1부터 다시 매긴다. 클라이언트는 원소를 §2.1과 같이 읽고 `availability`의 다른 값도 처리한다(00 §3 "문서에 적힌 타입이 계약이다").
- 행사 추천의 곡 재생 주소(§2.5)는 이 응답의 곡에 쓸 수 없다. 이 응답의 곡은 §8.6으로 재생 주소를 받는다(2026-12-07 사용자 결정으로 NSU-87에서 나눴고, NSU-219가 정했다).

### 8.4 오류

| 상황 | 응답 |
|---|---|
| 로그인하지 않음 | `401`, `code: AUTHENTICATION_REQUIRED` |
| EVENT_PARTNER가 아님 | `403`, `code: ACCESS_DENIED` |
| 음악 조건이 §8.2 규칙에 맞지 않음 | `400`, `code: VALIDATION_ERROR` |
| JSON 문법 오류, 필드 타입으로 바꿀 수 없는 값(§8.2) | `400`. Spring 표준 `ProblemDetail`이라 `code`가 없다. 한도를 쓰지 않는다 |
| 본문이 `application/json`이 아님 | `415`. Spring 표준 `ProblemDetail`이다. 한도를 쓰지 않는다 |
| 계정별 요청 한도를 넘음(§8.5) | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 계정별 요청 한도를 확인할 수 없음(Redis 접속 불가) | `503`, `code: RATE_LIMIT_UNAVAILABLE`. AI를 호출하지 않는다 |
| 같은 계정의 즉시 추천이 진행 중 | `429`, `code: TOO_MANY_REQUESTS`, `Retry-After: 1`. AI를 호출하지 않는다 |
| 서버 전체의 즉시 추천 동시 처리 수가 상한(설정값)에 닿음 | `503`, `code: RECOMMENDATION_UNAVAILABLE`. AI를 호출하지 않는다 |
| 검색 문구의 매핑 버전이 검증되지 않았거나 고른 음악 조건이 검증 범위 밖(§1.0) | `503`, `code: RECOMMENDATION_UNAVAILABLE`. AI를 호출하지 않는다 |
| AI 곡 검색이 재시도 뒤에도 실패, AI 응답이 계약을 어김, 다시 보내기 전에 보낸 곡이 바뀜(§5, §5.4) | `503`, `code: RECOMMENDATION_UNAVAILABLE` |
| AI 응답 대기 시간 초과, 전체 시간 한도 초과(§5.4) | `504`, `code: RECOMMENDATION_TIMEOUT` |
| Trust Profile 조합 실패 | `500 INTERNAL_SERVER_ERROR`. 저장하지 않으므로 다시 보내면 새 검색이다 |
| DB를 읽는 단계(후보 수집, 다시 보내기 전 다시 읽기, Trust Profile 조합 등)에서 DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함 | `503`, `code: SERVER_BUSY`, `Retry-After: 1`([00 §8](./00_conventions.md#8-에러-형식)). 저장하지 않으므로 다시 보내면 새 검색이다 |

- 검사 순서: 인증(`401`) → 본문 읽기(Spring 표준 `400`·`415`) → 역할(`403`) → 계정별 한도(`429`, `503 RATE_LIMIT_UNAVAILABLE`) → 음악 조건(`400 VALIDATION_ERROR`) → 같은 계정 진행 중(`429`) → 서버 전체 상한(`503`) → 후보 0곡(`200 []`) → 매핑 버전·검증 범위(`503`) → AI 검색(`503`, `504`).
- 시연 서버(`DEMO`)의 쓰기 차단(`403 DEMO_WRITE_NOT_ALLOWED`)은 이 경로를 막지 않는다(00 §8).
- `413`의 자리는 00 §12가 정한다.
- `Content-Type: multipart/*` 요청의 `415`는 위 순서의 예외다. 공통 필터가 본문을 읽기 전에 거절하므로 인증(`401`)보다 먼저 난다(00 §12). 위 순서의 `415`는 그 밖의 미디어 타입(예: `application/vnd.example+json`)이다.
- `503`·`504`의 `message`는 §5와 같이 `ErrorCode`의 고정 문구다. AI 서버의 오류 원문을 넣지 않는다.
- `503 SERVER_BUSY`(`Retry-After: 1`, 00 §8)를 뺀 `503`·`504`에는 `Retry-After`가 없다. 화면은 `429`·`503`·`504`를 자동으로 다시 보내지 않는다. 사용자가 다시 누를 때만 보내고, 그 요청도 한도 1건을 쓴다.

### 8.5 계정별 요청 한도

| 한도 | 연달아 | 그 뒤 | 어떤 1시간에도 | Redis에 접속할 수 없을 때 |
|---|---|---|---|---|
| `INSTANT_RECOMMENDATION` | 10건 | 30분마다 1건 | 12건 이하 | 막는다(`503 RATE_LIMIT_UNAVAILABLE`) |

- 행사 기준 추천의 `RECOMMENDATION`(§5.3)과 따로 센다. 생성 잠금(§5.1)과 생성 횟수 제한(§5.2)은 즉시 추천에 걸지 않는다.
- 세는 시점은 모든 API와 같다(00 §8). 역할 검사를 통과한 요청은 응답과 관계없이 1건을 쓴다. 이 한도의 `429`·`503`, 본문을 읽지 못한 `400`·`415`, `401`·`403`은 세지 않는다. 예외: Redis에 한도 명령을 보낸 뒤 응답 기한을 넘겨 받은 `503 RATE_LIMIT_UNAVAILABLE`은 Redis에서 1건이 빠졌을 수 있다. AI는 부르지 않는다.
- 같은 계정의 즉시 추천은 동시에 1건만 처리한다. 화면은 응답이 올 때까지 검색 버튼을 잠근다.
- 화면은 `Retry-After`로 다시 보낼 수 있는 시각만 안내한다. 값의 크기로 한도 종류를 추측하지 않는다.
- 응답까지 30초 넘게 걸릴 수 있다. AI 전체 시간 한도(§5.4)는 AI에 처음 보낸 때부터 세고, 후보 조회와 응답 조립 시간은 따로 든다. 화면의 요청 시간 한도는 이보다 넉넉히(예: 60초) 둔다.
- 화면이 먼저 끊어도 서버는 그 검색을 끝까지 처리하고, 한도 1건도 이미 썼다. 그 검색이 끝나기 전에 다시 보내면 같은 계정 진행 중이라 `429`(`Retry-After: 1`)다.

### 8.6 곡 재생 주소 (`audio-url`)

즉시 추천 결과의 곡을 바로 들을 수 있게, 재생 버튼을 누를 때 그 곡 원본의 재생 주소(Signed URL)를 발급한다. 즉시 추천은 결과를 저장하지 않으므로, 응답에 실린 그 곡의 재생 표(`playbackToken`, §8.3)로 받은 곡과 당시 음원 버전을 증명한다.

```http
GET /api/v1/instant-recommendations/music/{musicId}/audio-url
Authorization: Bearer {accessToken}
Playback-Token: {playbackToken}
```

| 요청 | 설명 |
|---|---|
| `musicId` (경로) | 즉시 추천 응답의 곡 `musicId`. 소문자 UUID |
| `Playback-Token` (머리글, 필수) | 같은 응답 원소의 `playbackToken` 값 그대로 |

- 응답 본문은 §2.5와 같다(`url`, `expiresAt`, `availability`). 필드의 뜻, `expiresAt`(발급 시각 + 10분), 재생 중 끊기면 다시 받는 규칙도 §2.5 그대로다.
- `availability`는 즉시 추천 응답을 만들 때의 음원 버전과 지금 ACTIVE 음원 버전을 비교해 정한다. 다르면 `MUSIC_REVISED`이고 현재 음원의 주소다. 화면은 §2.5와 같은 안내를 보여 준다.
- 재생 표는 받은 회원과 그 곡에만 맞는다. 다른 회원이 보내거나 경로의 곡이 다르면 `409`다. 지금은 응답을 만든 뒤 24시간 쓸 수 있다(ADR recommendation_generation/04 D4. 바뀔 수 있으므로 화면은 만료 시각을 계산하지 않는다). 서버가 서명 키를 바꿔 다시 배포해도 그 전 표는 `409`다.
- 화면은 `409 INSTANT_RECOMMENDATION_EXPIRED`를 받으면 "검색 결과가 만료되었습니다. 다시 검색해 주세요."를 보여 준다. 자동으로 다시 검색하지 않는다. 다시 검색은 즉시 추천 한도(§8.5)를 쓴다.
- 재생 표를 쿼리나 경로가 아니라 머리글로 받는 이유: 요청 줄은 웹 서버 로그에 남는다([ADR logging/00](../adr/logging/00_structured_logs_and_request_id.md)). 화면도 표를 주소창·브라우저 저장소·로그에 남기지 않는다(§8.3).
- 발급할 때마다 곡을 다시 판정한다. 즉시 추천 뒤 그 곡이 다시 보기에서 빠지는 곡(§4.2)이 됐으면(곡 삭제, AI 추천 끔, 계정·저작권 조건 실패, 아티스트 프로필 삭제 등) 표가 맞아도 `404 MUSIC_NOT_FOUND`다. 판정 규칙, 서명하는 동안 음원이 바뀌면 한 번 다시 서명하는 규칙, 기록 직전의 다시 판정은 §2.5와 같다. 행사와 최신 추천 결과 확인만 없다.
- 발급할 때마다 재생 기록을 남긴다. 기록에는 사용자, `musicId`, 발급한 `audioRevision`, 발급 시각과 만료 시각이 들어가고, 추천 결과 칸은 비어 있다. 주소와 재생 표는 저장하지 않는다. 기록을 남기지 못하면 주소를 주지 않는다. 회원이 탈퇴하면 그 회원의 기록을 바로 지운다(§2.5와 같다).
- 요청 한도는 §2.5와 같은 `AUDIO_URL`(§5.3)이고 두 경로를 한 통으로 센다. Redis에 접속할 수 없을 때 서버 메모리로 세는 규칙도 같다.
- 재생 스위치, `Cache-Control: no-store`, 서버가 주소를 로그에 남기지 않는 것, 이미 발급한 주소의 만료(최대 10분)와 권리 신고로 중단한 곡의 즉시 차단(NSU-104. 시연 서버는 §2.5의 예외대로 NSU-104 없이 스위치를 끄고 11분을 기다린다), `503 PLAYBACK_UNAVAILABLE` 묶음과 `503 SERVER_BUSY`는 §2.5와 같다. 화면은 즉시 추천 응답의 `isPlaybackEnabled`(§8.3)가 `false`면 재생 버튼을 숨기거나 비활성으로 둔다.
- 서버는 재생 표를 로그에 남기지 않는다. 형식이나 서명이 틀린 표는 회원 ID, 곡 ID, 이유만 서버 로그에 경고로 남긴다.
- 같은 요청을 다시 보내면 새 주소와 새 재생 기록이 생긴다. 멱등성 키는 받지 않으며, 재시도해도 요청 한도 1건과 기록 1건이 늘 뿐이라 안전하다. 표가 살아 있는 동안 같은 표로 여러 번 받을 수 있다.
- 받는 사람(즉시 추천으로 그 곡을 받은 행사 관계자)은 SSOT `STORAGE-103`·`SEC-119` 다음 리비전 초안이 정하고 팀 확인 전이다. 시연 서버의 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)은 확정(2026-12-13·12-14 사용자 결정)이고, 시연 서버 밖이나 시연 기간 밖에서 켜려면 SSOT v1.38의 팀 확인이 있어야 한다(ADR recommendation_generation/04 D12). 재생 스위치의 기본값은 꺼짐이다. 시연 서버는 2026-12-14 결정 뒤 첫 배포부터 켜서 시연이 끝난 뒤에도 끄는 날(12-19 이후)까지 켜 둔다(2026-12-13 밤·12-14 사용자 결정, runbook S15). 시연(12-18)이 끝난 뒤 끄는 날까지도 같은 예외다. 켜는 조건은 §2.5와 같다.
- 시연 서버(`DEMO`)의 쓰기 차단(`403 DEMO_WRITE_NOT_ALLOWED`)은 이 경로를 막지 않는다(`GET`, [ADR identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md)). 허용 목록 밖 행사 관계자 계정도 주소를 받고 재생 기록을 남긴다.

| 상황 | 응답 |
|---|---|
| 로그인하지 않음 | `401 AUTHENTICATION_REQUIRED` |
| `HEAD`로 요청함 | `405`, `Allow: GET`. 상태와 `Allow`만 계약이고 본문 형식은 계약이 아니다(00 §8의 Spring MVC 표준 4xx). 역할·한도보다 먼저이고 한도를 쓰지 않으며, 주소도 재생 기록도 없다 |
| `Playback-Token`에 서버가 읽기를 거절하는 문자(제어 문자 등, 00 §8)가 있음 | `400 VALIDATION_ERROR`. 한도를 쓰지 않는다 |
| EVENT_PARTNER가 아님 | `403 ACCESS_DENIED`. 한도를 쓰지 않는다 |
| 계정별 요청 한도 `AUDIO_URL`(§5.3)을 넘음 | `429 TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 서버의 재생 스위치가 꺼져 있음 | `503 PLAYBACK_UNAVAILABLE`, `Retry-After` 없음 |
| `musicId`가 소문자 UUID 형식이 아님 | `400 INVALID_MUSIC_ID` |
| `Playback-Token`이 없거나, 빈 값이거나, base64url 문자(`A-Z`, `a-z`, `0-9`, `-`, `_`) 밖의 문자가 있음 | `400 VALIDATION_ERROR` |
| 재생 표가 이 회원·이 곡의 것이 아님, 값이 바뀌었음, 만료됨, 서버가 읽을 수 없는 형식(서명 키 교체 포함) | `409 INSTANT_RECOMMENDATION_EXPIRED` |
| 곡이 없거나, 발급 시점에 다시 보기에서 빠지는 곡(§4.2)이거나, 판정 뒤 서명 전에 그 음원이 지워짐 | `404 MUSIC_NOT_FOUND` |
| 서버가 주소를 서명하지 못함(자격 증명·설정 문제) | `503 PLAYBACK_UNAVAILABLE` |
| 재생 기록을 쓸 때 요청자 계정이 `ACTIVE`가 아님(그사이 탈퇴 등) | `403 ACCESS_DENIED` |
| 재생 기록을 쓸 때 그 곡을 더는 보여 줄 수 없음(그사이 AI 추천 끔, 아티스트 탈퇴·정지 등) | `404 MUSIC_NOT_FOUND` |
| 재생 기록을 쓸 잠금을 3초 안에 얻지 못함(교착 포함) | `503 PLAYBACK_UNAVAILABLE` |
| 새 음원으로 다시 서명한 뒤에도 기록 직전에 음원이 또 바뀜 | `503 PLAYBACK_UNAVAILABLE` |
| 서명 뒤 기록을 쓰기 직전에 주소의 남은 시간이 30초 미만(서버 지연) | `503 PLAYBACK_UNAVAILABLE` |
| 기록을 커밋한 뒤 응답 직전에 주소가 이미 만료됨(서버 지연). 기록은 남는다 | `503 PLAYBACK_UNAVAILABLE` |
| 판정이나 재생 기록에 쓸 DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함(DB를 읽는 단계 어디서든, 그 뒤 검사는 하지 않는다) | `503 SERVER_BUSY`, `Retry-After: 1`. 주소도 재생 기록도 없다 |

- 위 표의 위에서 아래 순서로 확인하고, 처음 걸린 응답을 준다. 머리글의 거절 문자 검사는 서버가 요청 인자를 읽는 단계라 역할 검사보다 먼저다(00 §8, 첫 사례 14 §7.1). 요청 한도와 재생 스위치는 경로 형식과 재생 표보다 먼저다(§5.3). 재생 표는 곡 판정보다 먼저라, 표가 맞지 않으면 곡이 있는지 알려 주지 않는다. 서명과 재생 기록은 판정을 모두 통과한 뒤에 한다.
- 재생 표의 만료는 표 검사에서 한 번만 본다. 검사를 통과한 요청은 그 뒤에 표가 만료돼도 주소를 받는다.
- Tomcat이 앱에 넘기기 전에 거절하는 문자(예: U+0007)가 든 머리글은 Tomcat의 `400`이고, 위 표의 오류 본문을 보장하지 않는다(00 §8).
- `409 INSTANT_RECOMMENDATION_EXPIRED`는 어느 검사에서 걸렸는지 알려 주지 않는다. 화면이 할 일(다시 검색)이 같고, 위조 시도에 단서를 주지 않기 위해서다.
