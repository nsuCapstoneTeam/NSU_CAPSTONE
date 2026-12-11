# ADR: 곡 음원 검사의 Spring·AI 분담과 AI가 거절한 곡의 자동 삭제

- 상태: **Proposed** (설계 리뷰 3회 완료, 2026-12-03 사용자 설계 승인. PR 리뷰에서 확정)
- 결정일: **2026-12-03** (김동엽, NSU-205 설계 세션 design-nsu-205. AI가 거절한 곡의 자동 삭제와 곡 목록 표시는 2026-12-03 사용자 결정)
- 관련: [04 곡 API](../../api/04_music.md) §1.1·§2.2·§2.3·§4·§5, [music_upload/00](./00_music_upload_validation.md)·[04](./04_music_upload_write_path.md)(PR #323), [operator_alert/00](../operator_alert/00_shared_operator_alert_port.md), [logging/00](../logging/00_structured_logs_and_request_id.md), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), `recommendation_generation/00`(PR #321) §7.3·§11, 서버 협의 002·010·013·015·019, SSOT `AI-032`·`AI-033`·`AI-038`·`AI-040`, NSU-205·63·89·103·104·129·167·190

---

## 1. 결정 요약

**Spring은 파일 내용으로 형식·크기·길이를 엄격하게 검사하고, AI는 decode 전에 같은 허용 목록으로 다시 검사한다. AI가 "이 파일은 분석할 수 없다"고 판정하면(`422 INVALID_AUDIO_INPUT`, `retryable = false`) 서버는 그 곡을 자동으로 삭제한다. 삭제는 music 패키지 안의 창구 하나(package-private)가 맡고, 설정으로 켜기 전에는 revision을 `FAILED`로만 바꾼다.**

| 결정 | 내용 | 절 |
|---|---|---|
| 검사 분담 | Spring: 형식(파일 내용)·크기·길이(프레임 기준, 허용 오차 0). AI: decode 전 허용 목록, decode 가능 여부, decode 중 길이 상한 | §2 |
| 길이 허용 오차 | Spring은 0. AI는 경계마다 9,342샘플의 여유를 둔다 [임시] | §3 |
| 입력 거절 계약 | `422 INVALID_AUDIO_INPUT`, `retryable = false`, 선택 필드 `reason`. 파일 탓일 때만 쓴다 | §4 |
| 거절한 곡 처리 | 그 revision을 `FAILED`로 바꾸고 곡을 삭제한다(`deleted_reason = 'AI_INPUT_REJECTED'`). 원본·서류는 커밋 직후 지운다 | §5 |
| 지우지 않는 곡 | 권리 중단 곡, `DEMO_SEED` 곡, `ACTIVE` revision이 있는 곡, 거절한 revision이 최신이 아닌 곡, 거절한 revision의 길이가 56~60초 밖인 곡 | §5 |
| 삭제 창구 | package-private 클래스 `AiInputRejections` 하나. 같은 music 패키지의 NSU-63 PR-B가 트랜잭션 밖에서 부른다. 설정 `music.ai-rejection.delete-enabled`(기본 꺼짐) | §6 |
| 같은 파일 재업로드 | AI가 거절해 지운 파일은 같은 아티스트가 거절 기간(설정값 `music.ai-rejection.period`, 기본 7일) 동안 다시 올릴 수 없다. `409 MUSIC_AUDIO_REJECTED` | §7 |
| 데이터 | `music.deleted_reason` 칸, CHECK 둘, 실패 revision 부분 인덱스 하나 | §8 |
| 실패 표시 | 같은 거절 기간 동안 곡 목록에 "분석하지 못해 삭제됨"으로 보인다(2026-12-03 사용자 결정). 곡 목록 API는 NSU-207이 만든다 | §9 |
| 운영 알림 | PR-B가 서버마다 10분에 1건까지 보낸다 | §10 |
| 켜는 조건 | AI의 입력 거절 규칙·공유 fixture 통과, AI 삭제 전달 경로, 곡 목록 표시가 갖춰진 뒤 사람이 승인해 켠다 | §12 |

- 마이그레이션, 창구, 업로드 검사 5-1은 NSU-205 PR이 구현한다. #323(NSU-89) 머지 뒤 시작한다.
- 계약(04)과 ADR 04에 넣을 문장은 §13에 모았고, #323 머지 뒤 반영했다.
- 12-12 시연 서버는 `delete-enabled=false`로 둔다(§11 NSU-129 행). PR-B가 시연 서버에 배포된 뒤 AI가 거절한 곡은 `FAILED`로 남아 그 계정의 3곡 자리를 차지한다(§12). 시연 서버의 업로드는 허용 목록의 팀 계정만 하므로, 그 자리는 시연 서버 초기화로 비운다. PR-B가 배포되기 전에는 거절 경로가 없다.

## 2. 검사 분담 (MP3)

M4A 행은 NSU-190이 채운다. 지금 Spring은 MP3만 받는다.

| 항목 | Spring (NSU-89, #323) | AI (요구) |
|---|---|---|
| container·codec | 파일 내용으로 판별한다. MPEG-1·2·2.5 Layer III만 받는다. free format과 예약값은 거절한다 | decode 전에 파일 내용으로 같은 허용 목록을 검사한다(확장자는 보지 않는다). 벗어나면 `422 INVALID_AUDIO_INPUT`, `reason = unsupported_format`. Spring을 거치지 않는 유입 경로도 embedding 입구에서 같은 검사를 받는다 |
| 태그·그 밖의 바이트 | 파일 앞의 ID3v2 태그(크기 상한 안)와 끝의 ID3v1 태그(128바이트)는 받는다(#323 `Mp3FrameMeter`). 그 밖에 프레임이 아닌 바이트가 있으면 거절한다 | Spring이 받는 태그 위치·크기를 그대로 받는다. 태그 때문에 `unsupported_format`을 내지 않는다 |
| 샘플레이트·채널 | MPEG-1·2·2.5의 모든 샘플레이트와 채널 모드를 받는다. 중간에 샘플레이트가 바뀌면 거절한다 | Spring이 받는 조합을 모두 decode한다. MPEG-2·2.5 fixture로 검증한다 |
| 길이 | 프레임 수에서 LAME 지연·패딩을 빼고 잰다. 56~60초, 허용 오차 0 | decode한 샘플 수로 다시 잰다(§3의 여유). decode 중 상한을 둔다. 상한(60초 + §3 여유)을 넘는 첫 블록에서 decode를 멈춘다 |
| 크기 | 파일 10MiB, 요청 36MiB | 요청 11MiB [임시]. `413`은 두 서버의 설정 불일치이고 입력 거절이 아니다 |
| decode 가능 여부 | 보지 않는다. Spring에 decoder를 두지 않는다(music_upload/00) | decoder가 오류를 내면 `reason = audio_decode_failed` |
| SHA-256 | 계산해 보낸다 | 다시 계산해 대조한다. 다르면 `422 SOURCE_SHA_MISMATCH`이고 입력 거절이 아니다 |

- 소리가 깨졌어도 decode되는 파일은 거절하지 않는다. 음질은 평가하지 않는다(SSOT `AI-040`의 취지).
- 프레임 머리만 맞고 내용이 깨진 MP3는 decoder가 오류를 낼 때만 거절된다. Spring은 이 파일을 막지 못한다. 이런 파일이 §5의 삭제 대상이다.

**AI에 요구하는 것** (서버 협의 013 보강, AI 담당 확인 전)

1. decode 전에 파일 내용으로 허용 목록을 검사한다.
2. decode 중 길이 상한을 둔다. 상한(60초 + §3 여유)을 넘는 첫 블록에서 decode를 멈추고 거절한다. 긴 파일을 끝까지 메모리나 임시 WAV에 펼치지 않는다.
3. 길이 머리말(Xing)이 없는 VBR MP3도 끝까지 decode한다. FFmpeg 계열 decoder를 권장한다. 고치기 전에는 정상 파일이 거절돼 지워질 수 있다(§12 켜는 조건). 다시 내보내면 머리말이 생겨 통과하므로 Spring에 거절 규칙을 더하지 않는다.
4. 거절한 파일과 임시 파일을 바로 지운다. `source_path` 같은 경로를 응답과 로그에 남기지 않는다.
5. MPEG-2·2.5와 채널 모드(모노, 스테레오, joint stereo, dual channel)를 fixture로 검증한다.

**AI 테스트 기준**: WAV를 `.mp3`로 바꾼 파일·ALAC·조각난 MP4·오디오 트랙 2개·ADTS AAC는 `422`다. 30분 MP3는 decode가 상한을 넘는 첫 블록에서 멈춘다. 만든 PCM 샘플 수가 상한 + 한 블록 이하인지로 확인한다(요청 전체의 최대 메모리는 모델 적재가 섞여 기준으로 쓰지 않는다). Xing 없는 VBR 58초가 통과한다. 오류 본문에 경로와 Traceback이 없다. 거절 뒤 임시 디렉터리가 빈다. MPEG-2·2.5 fixture와 LAME 56.000초·60.000초가 통과한다.

## 3. 길이 허용 오차 [임시]

- Spring은 오차 없이 56.000~60.000초만 받는다(04 §2.2).
- AI가 받는 범위는 샘플레이트 `sr`일 때 [56 × sr − 9,342, 60 × sr + 9,342] 샘플이다.
  - 9,342 = LAME 인코더 지연·끝 패딩의 최대 합 8,190 + MPEG-1 Layer III 한 프레임 1,152.
  - 하한에도 여유를 둔다. LAME 머리말이 온전하지 않으면(CRC 불일치) Spring은 지연·패딩을 빼지 않는다. decoder는 그 값을 믿고 앞뒤를 잘라 낼 수 있다. 이 차이로 난 거절은 곡 삭제가 된다.
  - 56초에 모자라는 샘플은 AI가 처리 방식을 정한다(예: 무음으로 채움).
- **불변식: Spring이 통과시킨 MP3는 AI의 형식·길이 검사도 통과한다.** 두 서버가 같은 fixture로 테스트한다. fixture 목록과 만드는 명령은 서버 협의 013 보강에 둔다.
  - LAME 56.000초·60.000초(MPEG-1 44.1kHz, MPEG-2 22.05kHz, 모노·스테레오)
  - LAME 머리말 CRC가 틀린 56초
  - 같은 58초 음원에 앞 ID3v2(Spring 상한 크기)와 끝 ID3v1을 붙인 파일
  - Xing 없는 CBR·VBR 58초
  - WAV를 `.mp3`로 바꾼 파일, 30분 MP3, 프레임 머리만 맞는 깨진 MP3(이 셋은 AI가 거절해야 한다)
- AI 담당이 다른 값을 제안하면 이 절을 고친다.

## 4. 입력 거절 계약 (서버 협의 019 C9 제안)

| 항목 | 값 |
|---|---|
| HTTP | `422` |
| `code` | `INVALID_AUDIO_INPUT` |
| `retryable` | `false` |
| `reason` (선택) | `unsupported_format`, `audio_decode_failed`, `audio_duration_below_minimum`, `audio_duration_above_maximum`, `audio_file_empty` |

- 파일 탓일 때만 쓴다. AI 내부 오류(모델 로드 실패, 디스크 부족 등)는 `5xx`다.
- 상태 조회의 `state = failed`, `failure.kind = input`, `retryable = false`는 같은 판정이다. `failure.reason`은 위 값을 쓴다.
- 요청 형식 오류(필드 누락 등)는 `400 INVALID_AUDIO_REQUEST`를 제안한다. `musicId` 형식 오류는 서버 협의 015대로 `422`이고 `INVALID_AUDIO_INPUT`을 쓰지 않는다.
- 본문에 경로, stack, 예외 원문을 넣지 않는다(019 C10).
- `reason`은 AI 공통 오류 본문 제안(`code`, `message`, `retryable`, `requestId`. AI OpenAPI `RecommendationSearchError`)에 더하는 선택 필드다. Spring은 `reason`이 없거나 모르는 값이어도 실패하지 않는다.
- 본문 형식은 AI OpenAPI에 적는다.
- 서버 협의 010 표는 지원하지 않는 형식에 `415`도 넣었다. 이 제안은 파일 내용 탓의 형식 거절을 `422 INVALID_AUDIO_INPUT`(`reason = unsupported_format`)로 모으고 `415`를 쓰지 않는다. AI가 `415`를 보내도 지우는 신호가 아니다(§5). 013·019 보강에 이 문장이 없으므로 AI 담당 확인 항목에 더한다.
- Spring은 `reason`을 로그와 알림 라벨에만 쓴다. 삭제 판단은 `code`와 `retryable`만 본다. 모르는 `reason`은 "기타"로 다룬다.

## 5. AI가 거절한 곡 처리

**AI가 입력을 거절하면 서버는 그 revision을 `FAILED`로 바꾸고 곡을 삭제한다.** 거절된 곡이 3곡 한도(SSOT `AI-032`)의 자리를 차지하지 않게 하기 위해서다.

**지우는 신호** (PR-B가 판정한다)

- 등록 PUT의 응답이 `422`, `code = INVALID_AUDIO_INPUT`, `retryable = false`다.
- 상태 조회의 응답이 `state = failed`, `failure.kind = input`, `retryable = false`다. PUT의 응답을 놓쳐 상태를 조회한 경우다(019 §2 "등록 timeout"). 이 결과가 그 PUT의 처리임을 확인할 수 있을 때만 지우는 신호다.
  - `generationProfileSha256`을 지정해 조회했다. 지정하지 않은 조회가 주는 profile별 목록은 판정에 쓰지 않는다(이전 profile의 실패가 섞일 수 있다).
  - 응답의 `sourceSha256`이 그 revision의 `sha256`과 같다.
  - profile을 모르면(그 PUT의 응답을 받지 못함) 019대로 같은 PUT을 한 번 다시 보내 그 응답으로 판정한다.
  - 확인할 수 없거나 결과가 엇갈리면 지우지 않는다.
- `422 INVALID_AUDIO_INPUT`인데 `retryable = true`면 계약 위반이다. 곡을 지우지 않는다. 그 revision을 어떻게 둘지는 PR-B 설계가 서버 협의 010과 함께 정한다(PR-B 설계(music_upload/06, NSU-63 브랜치, 미머지) §8: 연기와 설정 오류 알림).
- 그 밖의 응답은 지우는 신호가 아니다. 파일은 멀쩡할 수 있기 때문이다: `5xx`, timeout, `429`, 모르는 `code`, 본문 없음, `retryable`이 없거나 boolean이 아닌 본문, `409 REVISION_SOURCE_CONFLICT`, `409 AUDIO_DELETED`, `422 SOURCE_SHA_MISMATCH`, `400 INVALID_AUDIO_REQUEST`, `413`, `415`.

**창구가 하는 일** (한 트랜잭션)

| 순서 | 할 일 | 결과 |
|---|---|---|
| 0 | 곡의 `artist_id`를 잠금 없이 읽는다. 바뀌지 않는 값이다. `write`가 본문 앞에서 건 잠금 대기 상한 안에서 읽는다(ADR 07) | 곡이 없으면 `NOT_APPLICABLE`. 대기 상한을 넘으면 예외 |
| 1 | 잠근다: `users` 행 FOR SHARE(계정 상태 조건 없음) → 아티스트 advisory 잠금. ADR 04 §5와 같은 순서다 | 대기 상한을 넘으면 예외 |
| 2 | 그 revision이 `PROCESSING`일 때만 `FAILED`로 바꾼다 | 0행이면 `NOT_APPLICABLE` |
| 3 | 곡이 이미 삭제됐는지 본다 | 삭제됐으면 `NOT_APPLICABLE` |
| 4 | 설정 `music.ai-rejection.delete-enabled`를 본다 | 꺼져 있으면 `KEPT` |
| 5 | 지우지 않는 곡인지 본다(아래 표) | 해당하면 `KEPT` |
| 6 | 곡을 삭제한다: `deleted_at = now()`, `deleted_reason = 'AI_INPUT_REJECTED'`, `audio_revision + 1`. 그 곡의 S3 키(모든 revision의 원본, 이용허락서, 등록증)를 커밋 뒤 삭제 목록에 넣는다. 저장소는 `DeleteObjects` 한 요청의 상한(1,000개)에 맞춰 나눠 보낸다 | `DELETED` |
| 커밋 뒤 | S3 객체를 지운다(ADR 04 §6). 실패하면 `WARN`만 남긴다 | 결과는 바뀌지 않는다 |

**지우지 않는 곡** (2만 하고 `KEPT`)

| 조건 | 이유 |
|---|---|
| `suspended_at`이 있음(권리 중단) | 분쟁 중인 곡의 서류를 남길지 NSU-104가 아직 정하지 않았다. 아티스트도 중단된 곡을 지울 수 없다(2026-12-10 사용자 결정, [music_upload/09](09_music_delete.md) §3) |
| `rights_basis = 'DEMO_SEED'` | 시연 시드 곡은 시연 절차(NSU-129)가 관리한다 |
| `ACTIVE` revision이 있음 | 원본 교체(NSU-240)가 거절된 경우다. 추천에 쓰는 음원이 이미 있다 |
| 거절한 revision이 곡의 최신 revision(`music.audio_revision`)이 아님 | 그 뒤에 새 원본이 올라왔다. 새 revision의 결과를 따른다 |
| 거절한 revision의 길이(`duration_micros`)가 56.000~60.000초 밖 | 길이 설정을 넓혔던 때 받은 파일이다. AI의 길이 거절일 수 있어 §3 불변식이 보장되지 않는다. 시작 검사(§12)는 앞으로 받을 파일만 막으므로, 이미 받은 파일은 여기서 막는다(2026-12-03 PR 리뷰 지적 반영) |

- 창구는 어떤 상태의 곡으로 불려도 위 표대로 처리한다. PR-B가 창구를 부르기 전에 거르는 조건(계정 `ACTIVE`, AI 분석 동의, 권리 중단, `DEMO_SEED` 등. PR-B 설계(music_upload/06, NSU-63 브랜치, 미머지) §6)이 있으면, 그 조건에 걸린 곡은 창구에 오지 않고 revision은 PR-B 규칙대로 `PROCESSING`으로 남는다. 그때 표의 `KEPT`는 PR-B의 확인과 창구 사이에 상태가 바뀐 경쟁 경우다. 어느 곡을 창구까지 보낼지는 PR-B 설계가 정한다.

- 행을 지우지 않는 소프트 삭제다. 제목, 신고·동의 기록, 등록 칸이 남는다. SSOT `AI-038`의 "권리검증 이력 및 동의 Audit 정보는 별도의 법적·운영상 보존정책을 따른다"에 맞춘다(기간은 NSU-185).
- 삭제로 올린 revision 번호에는 revision 행을 만들지 않는다(서버 협의 015 결정 3-7, ADR 04 §4).
- 삭제한 곡은 곡 수(검사 6)에서 바로 빠진다. 곡 수는 `deleted_at IS NULL`인 곡만 센다(ADR 04 §4).
- 원본·이용허락서·등록증은 커밋 직후 지운다. SSOT `AI-038`의 7일 기한 안이다.
- 하루 삭제 상한은 두지 않는다. 지금 Spring이 받는 형식은 MP3 하나라 거절이 드물다. 허용 형식을 넓힐 때(NSU-190) 다시 본다.
- 창구는 AI를 부르지 않는다. 삭제 revision을 AI에 전하는 일은 곡 삭제의 일반 경로(019 "삭제", NSU-242)가 사유와 상관없이 맡는다. 삭제 revision을 전해야 그 뒤에 도착하는 이전 revision의 늦은 PUT을 AI가 막을 수 있다(서버 협의 002). 그 경로가 생기기 전에는 자동 삭제를 켜지 않는다(§12 조건 3).

**창구의 결과**

| 결과 | 뜻 | PR-B 운영 알림 |
|---|---|---|
| `DELETED` | 곡을 삭제했다 | "곡 삭제"로 센다 |
| `KEPT` | revision만 `FAILED`로 바꾸고 곡은 남겼다(설정 꺼짐, 지우지 않는 곡) | "곡 유지"로 센다 |
| `NOT_APPLICABLE` | 이미 처리됐거나 곡이 이미 삭제됐다 | 보내지 않는다 |

- 창구가 예외를 던지면(잠금 대기 상한, DB 오류) 트랜잭션은 롤백되고 revision은 `PROCESSING`으로 남는다. PR-B는 다음 처리 주기에 그 revision을 다시 다룬다. 2의 조건부 쓰기 덕분에 같은 거절을 두 번 처리해도 DB 상태가 같다.
- 커밋 결과를 모르면(ADR 04 §6 Unknown) 창구는 예외를 던지고 S3 객체를 남긴다. 실제로 커밋됐다면 다음 호출은 2에서 `NOT_APPLICABLE`이다. 그 건의 운영 알림은 빠진다. 드문 경우라 받아들인다. 남은 객체는 삭제한 곡의 파일 정리 작업([music_upload/09](09_music_delete.md) §5)이 지운다.

## 6. 삭제 창구

```java
package com.nsu.capstone.music;

/** AI가 입력을 거절한 음원을 처리한다(ADR music_upload/05). */
class AiInputRejections {

    enum Outcome { DELETED, KEPT, NOT_APPLICABLE }

    /**
     * 그 revision을 FAILED로 바꾸고, 조건이 맞으면 곡을 삭제한다(§5). 트랜잭션 밖에서 불러야 한다.
     * 같은 (musicId, audioRevision)로 다시 불러도 DB 상태가 같다. 두 번째부터는 NOT_APPLICABLE을 돌려준다.
     *
     * @throws IllegalStateException 다른 트랜잭션 안에서 불렀다(호출자 버그)
     */
    Outcome reject(UUID musicId, long audioRevision) { ... }
}
```

PR-B에서 부르는 모습:

```java
// PR-B 작업 스레드. AI 응답을 받은 뒤, 트랜잭션 밖
if (signal.deletesSong()) {
    AiInputRejections.Outcome outcome = aiInputRejections.reject(revision.musicId(), revision.audioRevision());
    if (outcome != AiInputRejections.Outcome.NOT_APPLICABLE) {
        rejectionAlerts.count(outcome, signal.reason()); // 서버마다 10분에 1건(§10)
    }
}
```

- 클래스, 메서드, enum, 생성자 모두 package-private이다. 호출자인 PR-B가 같은 `com.nsu.capstone.music` 패키지에 있다(PR-B 설계(music_upload/06, NSU-63 브랜치, 미머지), architect 합성). ADR 04 §3의 "music 패키지의 타입은 모두 package-private"을 예외 없이 지킨다(2026-12-03 정합성 검사 뒤 public에서 바꿨다. 호출자가 같은 패키지라 공개할 이유가 없다).
- `PrivateObjectStore`, `MusicTransactions`, `MusicTable`은 그대로 package-private이다. music 밖 모듈이 곡을 지우는 경로는 없다. 다른 모듈에서 불러야 하는 일이 생기면 그때 공개 여부를 ADR로 정한다.
- PR-B의 다른 상태 전이(`PROCESSING` → `ACTIVE`, 입력 거절이 아닌 실패의 `FAILED`)를 어디서 쓸지는 NSU-63 PR-B 설계가 정한다(ADR 04 §4의 `processing_status` 소유자는 NSU-63). PR-B 설계는 music 안 package-private `RevisionTransitions`로 정했다(PR-B 설계(music_upload/06, NSU-63 브랜치, 미머지) §3). 이 ADR이 정하는 것은 입력 거절의 `FAILED`와 곡 삭제를 이 창구가 한 트랜잭션에서 한다는 것이다.
- 사유를 인자로 받지 않는다. 이 창구가 다루는 사유는 AI 입력 거절 하나다. AI의 `reason`은 PR-B 로그에 남는다.
- `IllegalStateException` 말고 창구가 던지는 예외(잠금 대기 상한의 `BusinessException`, DB 오류, 커밋 결과 미상)는 모두 "다시 불러도 된다"는 뜻이다. PR-B는 예외 종류로 나누지 않고, revision을 `PROCESSING`으로 둔 채 다음 처리 주기에 다시 다룬다.
- 결과는 enum 세 값이다. `KEPT`의 이유(설정 꺼짐, 권리 중단 등)는 창구 로그에만 남기고 돌려주지 않는다. PR-B가 이유에 따라 다르게 할 일이 없다.
- 트랜잭션은 `MusicTransactions.write`를 재사용한다. 다른 트랜잭션 안에서 부르면 `IllegalStateException`이다(ADR 04 §6). 커밋 결과를 알아야 S3 객체를 지울지 정할 수 있기 때문이다.
- 업로드처럼 쓰기 허가(`music.write-permits`, ADR 04 §5)를 받는다. 허가는 `MusicTransactions.write`가 트랜잭션 직전에 잡고, 커밋·롤백이 끝나면 놓는다(ADR 07). 곡 쓰기가 잡는 DB 연결 수를 허가 수 이하로 묶는 불변식을 PR-B 작업 스레드도 지키게 하기 위해서다(2026-12-03, 구현 세션 질문에 답함). 마감 시각 하나(`music.write-wait`, 3초)를 허가 대기와 잠금 대기가 나눠 쓰고, 트랜잭션 수명 상한도 같은 `music.transaction-timeout`이다. 허가나 잠금 대기가 상한을 넘기면 `BusinessException(MUSIC_UPLOAD_UNAVAILABLE)`이다. HTTP 응답이 되지 않고 PR-B 로그에만 남으므로 새 `code`를 만들지 않는다.
- NSU-205 PR에서 남긴 두 한계는 NSU-209에서 고쳤다(ADR 07). 쓰기 허가는 커밋·롤백 뒤 객체를 지우기 전에 놓는다. 소유자 조회도 잠금 대기 상한(마감까지 남은 시간) 안에서 끝나고, 넘으면 `BusinessException(MUSIC_UPLOAD_UNAVAILABLE)`이다.
- `Scope`에 시스템 삭제용 잠금 메서드를 더한다. `users` 행을 계정 상태 조건 없이 FOR SHARE로 잠근 뒤 advisory 잠금을 잡는다. 정지된 계정의 곡도 처리해야 해서 `ArtistWriteAccess.require`(`ACTIVE`만)를 쓰지 않는다. music이 `users`를 직접 읽는 선례는 ADR 04 §8 검사 2다. 이 메서드도 잠금 증표 `LockedMusicArtist`를 돌려준다. `MusicTable`의 쓰기와 잠금 안 조회가 증표를 받기 때문이다(ADR 04 §5).
- 창구는 결과마다 한 줄 로그를 남긴다: `musicId`, `audioRevision`, 결과, `KEPT`면 이유(`DISABLED`·`SUSPENDED`·`DEMO_SEED`·`HAS_ACTIVE`·`NOT_LATEST`·`OUT_OF_RANGE`). 제목과 아티스트 정보는 넣지 않는다.
- 창구가 예외로 끝나면(롤백, 커밋 결과 미상, 허가·잠금 대기 초과) WARN 한 줄을 남긴다: `musicId`, `audioRevision`. 예외 메시지는 넣지 않는다. 결과 줄과 다른 줄이다. 객체가 남았을 수 있는 곡을 운영자가 먼저 보게 한다. 남은 객체를 빠짐없이 찾는 것은 DB 조회다(§12 켜는 조건 5).
- music의 공개 타입 목록(`domain.RightsBasis` 하나)은 테스트로 고정한다(§14).

## 7. 같은 파일 재업로드 (업로드 검사 5-1)

**AI가 거절해 지운 파일은 같은 아티스트가 거절 기간(서버 설정, 기본 7일) 동안 다시 올릴 수 없다.** 같은 파일을 올리면 다시 거절되고 지워지기를 되풀이하기 때문이다.

| 항목 | 내용 |
|---|---|
| 위치 | 검사 5(권리 중단 기록) 다음, 검사 6(곡 수) 앞. 아티스트 잠금 안 |
| 조건 | 그 아티스트의 곡 중 `deleted_reason = 'AI_INPUT_REJECTED'`이고 `deleted_at`이 거절 기간(설정값 `music.ai-rejection.period`, 기본 7일) 안인 곡이 있고, 그 곡에서 AI가 거절한 revision(삭제로 올리기 직전 번호 `music.audio_revision - 1`, `FAILED`)의 `sha256`이 올린 파일과 같음 |
| 결과 | `409 MUSIC_AUDIO_REJECTED`. 곡을 만들지 않고 S3에 저장하지 않는다 |

- 다른 아티스트는 막지 않는다. 권리 중단 기록(검사 5)과 같은 이유다.
- 7일이 지나면 풀린다. 원본 삭제 기한(SSOT `AI-038`)과 같은 기간이다. 다시 올려 또 거절되면 그때부터 다시 7일이다. 기간은 서버 설정이고 계약 값이 아니다. 응답에 기간을 넣지 않고, 화면은 기간을 가정하지 않는다.
- 설정값은 1일 이상 30일 이하여야 한다. 벗어나면 서버 시작이 멈춘다. 단위를 빠뜨린 값(`7`은 7ms)과 DB `interval`로 바꿀 수 없을 만큼 큰 값을 시작할 때 막는다. 30일은 SSOT의 7일과 시연 조정을 넉넉히 덮는 상한이다(2026-12-03 구현 세션 `backend-verify` 지적에 답함).
- 검사 4(같은 파일의 삭제하지 않은 곡)가 먼저다. 거절되기 전이라 곡이 살아 있으면 검사 4가 그 곡을 돌려준다.
- 권리 중단 기록이 있으면 검사 5의 `409 MUSIC_RIGHTS_SUSPENDED`가 먼저다.
- 비교하는 해시는 곡을 처음 만든 파일(`music.upload_sha256`)이 아니라 AI가 거절한 revision의 파일이다. 원본 교체(NSU-240)로 A를 B로 바꾼 뒤 B가 거절되면 B만 막고 A는 받는다.
- 원본에서 다시 내보낸 파일은 SHA-256이 달라 통과한다. 이것이 안내할 해결 방법이다.
- 화면 문구 예: "이 파일은 분석하지 못해 삭제됐어요. 원본에서 MP3로 다시 내보내 올리거나 다른 파일을 올려 주세요." 음질을 평가하는 표현은 쓰지 않는다(SSOT `AI-040`의 취지).
- 검사 5-1은 설정 `delete-enabled`를 보지 않고 삭제 기록만 본다. 처음부터 꺼 둔 서버는 이 사유로 지운 곡이 없으므로 걸리지 않는다. 켰다가 끈 서버는 새로 지우지 않지만, 이미 지운 곡의 파일은 거절 기간이 끝날 때까지 계속 `409 MUSIC_AUDIO_REJECTED`다. 롤백(§8)에서 기록을 남기는 것과 같은 이유다. 그 파일은 지워져 다시 거절될 것이 분명하기 때문이다.

## 8. 데이터 모델

마이그레이션 하나(`V21__add_music_deleted_reason.sql`). 번호는 머지 직전 main의 최대 번호 + 1로 정했다(2026-12-03 #321의 V20 머지 뒤 지휘 세션이 예약했다. NSU-63 PR-B는 V22). 마이그레이션 테스트는 번호가 아니라 설명으로 파일을 찾는다.
- 이 PR(V21)을 NSU-63 PR-B(V22)보다 먼저 머지하고 배포한다. Flyway `outOfOrder`를 켜지 않으므로, V22가 먼저 적용된 DB에 V21이 오면 검증이 실패해 서버가 시작하지 못한다. 순서가 바뀌면 나중에 머지하는 PR이 머지 전에 미적용 마이그레이션을 최신 main의 최대 번호 + 1로 옮긴다. 머지 순서는 지휘 세션이 지킨다(2026-12-03 PR 리뷰 지적 반영).

```sql
-- ALTER TABLE이 업로드 트랜잭션을 오래 막지 않게 잠금 대기를 3초로 둔다(V19와 같은 이유)
SET LOCAL lock_timeout = '3s';

ALTER TABLE music ADD COLUMN deleted_reason VARCHAR(32);

ALTER TABLE music
    ADD CONSTRAINT ck_music_deleted_reason CHECK (deleted_reason IN ('AI_INPUT_REJECTED'));

-- 삭제한 곡에는 사유가 있고, 삭제하지 않은 곡에는 사유가 없다
ALTER TABLE music
    ADD CONSTRAINT ck_music_deleted_reason_pair CHECK ((deleted_at IS NULL) = (deleted_reason IS NULL));

-- 업로드 검사 5-1. 실패한 revision을 아티스트·파일 해시로 찾는다. 곡 행은 PK로 붙인다
CREATE INDEX idx_music_audio_revisions_failed_sha256
    ON music_audio_revisions (artist_id, sha256)
    WHERE processing_status = 'FAILED';
```

- 삭제 사유는 감사 기록이다. 시스템 삭제와 사용자 삭제를 가른다. 로그는 보존 기간이 지나면 사라져 이 역할을 하지 못한다.
- 짝 CHECK 때문에 앞으로 곡을 지우는 모든 경로(NSU-103 사용자 삭제, NSU-167 탈퇴)는 자기 사유 값을 정해 `ck_music_deleted_reason`에 더한다(§11).
- `music`은 작은 표라 `ALTER TABLE`의 잠금이 짧다.
- 짝 CHECK는 "롤백 대상 앱이 곡을 지울 때 사유를 쓴다"가 참일 때만 건다. 지금 main에는 곡을 지우는 경로가 없어 이 PR이 첫 삭제 경로이고, 롤백 대상(이전 앱)은 곡을 지우지 않는다. 그래서 위 SQL 그대로 건다.
- 구현 때 다른 삭제 경로(NSU-103 등)가 먼저 머지됐으면 이 PR은 짝 CHECK를 걸지 않는다. 롤백한 이전 앱이 `deleted_at`만 쓰고 지우다 짝 CHECK에 막히기 때문이다. 그때는 두 단계로 나눈다.
  1. 이 PR: 칸, 값 목록 CHECK, 한 방향 CHECK `(deleted_reason IS NULL OR deleted_at IS NOT NULL)`, 인덱스만 넣고, 그 삭제 경로가 사유를 쓰게 고친다. 기존 삭제 행은 채우지 않는다(사유를 모른다).
  2. 다음 마이그레이션(이 PR을 배포해 롤백 대상이 사유를 쓰는 앱이 된 뒤): 한 마이그레이션 안에서 이 순서로 한다. (1) 값 목록 CHECK를 다시 만들어 `UNKNOWN`(사유를 모르는 과거 삭제)을 더한다. (2) 사유가 없는 삭제 행을 `UNKNOWN`으로 채운다. (3) 한 방향 CHECK를 지우고 짝 CHECK를 건다. 마이그레이션 테스트는 사유 없이 지운 행과 AI 거절 행을 함께 두고, 끝난 뒤 각각 `UNKNOWN`과 `AI_INPUT_REJECTED`인지 본다.
- revision의 실패 사유 칸은 두지 않는다. AI의 `reason`은 로그와 알림에 남는다.
- 자동 삭제가 문제를 일으키면 먼저 설정만 끈다(`delete-enabled=false`, 앱은 그대로). 새 삭제는 멈추고, 이미 지운 파일의 검사 5-1 차단(§7)은 거절 기간 동안 그대로 남는다. 앱 롤백이 필요 없는 경우는 이것으로 끝낸다.
- 앱 롤백(V21 이전 앱)이 꼭 필요하면 재업로드 차단이 풀린다는 것을 받아들이고 진행한다. 이전 앱에는 검사 5-1이 없고, 지운 곡은 같은 파일 중복 검사와 유니크 인덱스에서 빠진다. 그래서 롤백 동안 같은 아티스트가 거절 기간 안에 같은 파일을 올리면 `201`로 다시 등록된다. 이전 앱에는 AI 처리(PR-B)도 없으므로 그 곡은 `PROCESSING`으로 남고, 새 앱을 다시 배포한 뒤 AI가 다시 거절하면 다시 지워진다. 차단을 유지할 방법(이전 앱에 검사 5-1을 되돌려 넣기)은 두지 않는다. 자동 삭제를 켠 적이 없는 서버는 지운 곡이 없어 영향이 없다.
  - 롤백 전: 거절 기간 안의 AI 삭제 곡 수를 조회해 남긴다(`deleted_reason = 'AI_INPUT_REJECTED' AND deleted_at > now() - <거절 기간>`).
  - 새 앱 재배포 뒤: 롤백 동안 만든 곡 중 그 삭제 곡의 거절 revision과 같은 아티스트·같은 `sha256`(`music_audio_revisions.sha256`)인 곡을 조회해 기록한다. 지우지 않는다. AI 처리 결과를 따른다.
  - PR 리허설에서 확인한 범위는 V21을 적용한 DB에서 이전 앱이 뜨는 것까지다. 롤백 중 재업로드는 위 설명대로 허용 범위로 둔다(2026-12-04 PR 리뷰 지적 반영).
- 롤백: 설정을 끄고(`delete-enabled=false`) 이전 앱을 배포한다. 칸, CHECK, 인덱스는 지우지 않는다. 이전 앱은 곡을 지우지 않고 새 칸을 모르므로 짝 CHECK와 부딪히지 않는다. Flyway의 기본값(`ignoreMigrationPatterns=*:future`)이 DB에만 있는 새 마이그레이션을 허용해 이전 앱이 뜬다. 그래서 삭제 사유와 검사 5-1 기록이 남고, 새 앱을 다시 배포해도 마이그레이션이 다시 돌지 않는다. 칸을 지우면 짝 CHECK를 다시 걸 수 없으므로 지우지 않는다. PR 본문에 적고, 새 마이그레이션을 적용한 DB에서 이전 앱이 뜨는지 한 번 확인한다. 다른 삭제 경로가 먼저 머지된 경우에는 그 DB에서 이전 앱으로 곡을 실제로 지워 보고, 새 앱을 다시 배포한 뒤 AI 거절 행의 삭제 사유와 검사 5-1 차단이 남는지도 확인한다.

## 9. 실패 표시

**AI가 거절해 지운 곡은 거절 기간(기본 7일) 동안 마이페이지 곡 목록에 "분석하지 못해 삭제됨"으로 보인다.** 아티스트가 무엇이 왜 사라졌고 무엇을 하면 되는지 알게 하기 위해서다(2026-12-03 사용자 결정).

- 곡 목록 API는 아직 없다. NSU-207이 그 API를 만들면서 이 표시를 함께 넣는다. 이 PR은 목록 API를 만들지 않는다. NSU-207의 결정은 [music_upload/08](./08_own_music_list.md)이다. 목록은 거절 기간 안의 곡을 최근 20개까지 보인다. 21개 이상 거절된 계정의 오래된 곡은 목록에 없고, 그 파일을 올릴 때의 `409 MUSIC_AUDIO_REJECTED`가 알린다(music_upload/08 §4).
- 보이는 것: 제목, "분석하지 못해 삭제됨", 지운 날, 할 일("원본에서 MP3로 다시 내보내 올리거나 다른 파일을 올려 주세요"). 음질을 평가하는 표현은 쓰지 않는다(SSOT `AI-040`의 취지).
- 이 항목은 3곡 한도에 들지 않는다. 지운 곡이기 때문이다.
- 표시 기간은 검사 5-1의 차단 기간과 같은 설정값(`music.ai-rejection.period`)이다. 목록에서 사라진 뒤에는 같은 파일을 다시 올릴 수 있으므로 화면 안내와 서버 판정이 어긋나지 않는다.
- 읽는 것은 소프트 삭제된 곡 행과 삭제 사유 칸(§8)뿐이다. 새 저장 칸이 없다.
- 업로드 화면도 같은 목록 API를 다시 불러 결과를 보일 수 있다.
- 앱 밖 알림(푸시·문자)은 하지 않는다. 서버에 알림 기능이 없고, SSOT `NOTIFY-093`의 알림 사건에 이 사건이 없다. 알림 기능을 만들 때 더할지 정한다.
- 화면은 프론트 담당이 만든다. 목록 API의 계약을 정한 뒤 `#dev`에서 요청한다.

## 10. PR-B의 로그와 운영 알림

**로그**: 지우는 신호를 받으면 `WARN` 한 줄을 남긴다.

- 넣는 것: `musicId`, `audioRevision`, HTTP 상태, AI `code`(`[A-Z0-9_]{1,64}`), `reason`(`[a-z0-9_]{1,64}`), AI `requestId`(`[A-Za-z0-9_-]{1,64}`), 창구 결과. 패턴에 맞지 않는 값은 `UNKNOWN`이다.
- 넣지 않는 것: AI 응답 본문, `message`, 예외 메시지, 파일 이름·경로(`recommendation_generation/00` §7.3과 같은 방식).

**알림**

- 창구가 돌아온 뒤 `OperatorAlertSender`(operator_alert/00)로 보낸다. 창구의 트랜잭션은 이미 끝났다.
- `NOT_APPLICABLE`이면 보내지 않는다.
- 서버마다 10분(설정값)에 1건까지 보낸다. 그 사이의 거절은 세기만 하고, 다음 알림에 "앞 알림 뒤 보내지 않은 거절 N건"을 넣는다.
  - 거절된 자리가 비므로 같은 계정이 깨진 파일을 계속 올릴 수 있다. 곡 API 요청 한도(`MUSIC`, 10회 버스트, 1분에 1회 충전)로는 하루 약 1,450건이다.
- 본문에는 고정 문장, `reason`을 바꾼 고정 라벨(모르는 값은 "기타"), 처리 라벨("곡 삭제"·"곡 유지"), 건수만 넣는다. 식별자는 넣지 않는다(operator_alert/00 §7).
- 보내지 못하면 `WARN`만 남기고 다시 보내지 않는다.

## 11. 후속 이슈가 따를 규칙

| 이슈 | 따를 것 |
|---|---|
| NSU-63 PR-B | §5의 지우는 신호에서만 창구를 부른다. 상태 조회로 받은 거절은 §5의 확인 조건(profile 지정, `sourceSha256` 일치)을 지킬 때만 신호다. 트랜잭션 밖에서 부른다. 로그와 알림은 §10. 머지·배포 순서는 §8대로 고정한다: NSU-205 PR(#327, V21)을 먼저 머지·배포하고, PR-B(#335, V22)는 그 뒤에 머지한다. 그래서 PR-B는 처음부터 창구를 부른다. 순서가 바뀌면 §8대로 나중에 머지하는 PR이 미적용 마이그레이션 번호를 옮기고, 이 행을 다시 본다(2026-12-04 PR 리뷰 지적 반영). 그 밖의 상태 전이(`ACTIVE`, 입력 거절이 아닌 `FAILED`)를 쓰는 위치는 PR-B 설계가 정한다(§6) |
| NSU-103(곡 삭제. 2026-12-10에 교체는 NSU-240, AI 삭제 전달은 NSU-242로 나눔) | 사용자 삭제의 사유 값은 `ARTIST_DELETED`다([music_upload/09](09_music_delete.md)). 삭제한 곡의 파일 정리 작업은 사유와 상관없이 모든 삭제 곡을 보고, 창구가 커밋 뒤 지우지 못한 객체도 지운다(그 ADR §5). 교체로 `ACTIVE`에서 내려간 revision이 생기면 창구의 "지우지 않는 곡" 조건과 AI 삭제 전달을 함께 다시 보는 일은 NSU-240·242가 맡는다 |
| NSU-104(중단) | 중단된 곡은 창구가 지우지 않는다. PR-B가 중단된 곡을 창구에 보내지 않고 `PROCESSING`으로 두면(§5), 중단 해제 뒤 다시 거절될 때 지울 수 있다. 창구까지 와서 `KEPT`가 된 revision은 `FAILED`로 남는다 |
| NSU-167(탈퇴) | 탈퇴로 곡을 지우면 사유 값을 정해 `ck_music_deleted_reason`에 더한다 |
| NSU-129(시연) | 시연 서버는 `delete-enabled=false`로 둔다. §12의 켜는 조건을 확인하기 전까지다. 초기화 때 두 접두어의 객체를 모두 지우는 규칙(ADR 04 §12)이 창구가 지우지 못한 객체도 지운다 |
| NSU-190(M4A) | §2 표의 M4A 행, AI의 M4A 허용 목록, M4A 길이 오차를 함께 정한다. 창구와 검사 5-1은 바꾸지 않는다 |
| NSU-207(곡 목록 API) | §9. AI 거절로 지운 곡을 거절 기간(`music.ai-rejection.period`) 동안 "분석하지 못해 삭제됨"으로 보이고 3곡 한도에 넣지 않는다. 화면은 계약을 정한 뒤 프론트 담당에게 요청한다 |

## 12. 켜는 조건

- `music.ai-rejection.delete-enabled`의 기본값은 `false`다. 꺼져 있으면 창구는 revision을 `FAILED`로만 바꾸고 `KEPT`를 돌려준다. 설정은 music 한 곳에만 있고, PR-B는 설정을 보지 않고 창구만 부른다.
- `delete-enabled=true`이면 `music.storage.enabled=true`여야 한다. 아니면 서버 시작이 멈춘다. 저장소를 켜야 버킷이 영구 삭제하는지 기동 때 검사하기 때문이다(ADR 04 §6). 이 검사 없이 곡을 지우면 버전 관리 버킷에 원본과 실명 서류가 남는데도 `DELETED`를 돌려준다.
- `delete-enabled=true`이면 업로드 길이 설정이 §3의 범위 안이어야 한다: `music.audio.min-duration` ≥ 56초, `music.audio.max-duration` ≤ 60초. 아니면 서버 시작이 멈춘다. 자동 삭제는 "Spring이 통과시킨 MP3는 AI도 통과한다"(§3 불변식)에 기댄다. 길이 설정만 넓히면 Spring이 받은 곡을 AI가 거절해 원본과 권리 서류가 지워진다.
- 켜기 전에 확인한다.
  1. AI가 §4의 입력 거절 규칙을 구현했다. `INVALID_AUDIO_INPUT`은 파일 탓일 때만 나온다.
  2. AI가 §3의 공유 fixture 테스트를 통과한다. Xing 없는 VBR 58초 통과(§2 요구 3)와 ID3 태그가 붙은 58초 통과가 여기에 들어 있다.
  3. 곡 삭제를 AI에 전하는 일반 경로(019 삭제, NSU-242)가 자동 삭제한 곡도 다루고, 전송에 실패하면 다시 보낸다. 삭제 뒤 이전 revision의 PUT이 도착해도 AI가 등록하지 않는 것을 확인했다.
  4. 곡 목록 API와 화면이 운영에 배포돼, 아티스트 본인의 목록에 삭제 사유와 재업로드 안내가 보인다(§9).
  5. 삭제한 곡이 가리키는 객체를 지우는 정리 작업(NSU-103, [music_upload/09](09_music_delete.md) §5)이 운영에서 돈다. 커밋 결과 미상, 커밋 직후 종료, S3 삭제 실패면 창구가 원본·서류를 지우지 못해 SSOT `AI-038`의 7일을 넘길 수 있기 때문이다. 정리 작업 전에 켜야 하면, 운영자가 로그와 상관없이 날마다 삭제한 곡(`deleted_at IS NOT NULL`)의 키를 [music_upload/09](09_music_delete.md) §5 3의 조회(정리 작업과 같은 조회. 서류 보존 곡은 원본 키만 나온다)로 골라 남은 객체를 지우는 절차를 운영 문서에 먼저 두고 실행한다. 커밋 직후 서버가 멈추면 WARN도 남지 않으므로 로그만 보는 절차로는 7일을 지키지 못한다. 창구의 WARN은 먼저 볼 곡을 알려 줄 뿐이다.
- 켜는 것은 배포 설정 변경이라 사람이 승인한다.
- 꺼 둔 동안 거절된 곡은 `FAILED`로 남아 자리를 차지한다. 켠 뒤에 그 곡을 소급해 지우지 않는다. 시연 서버는 초기화로 비운다.

## 13. 계약과 ADR 04에 넣을 문장 (#323 머지 뒤)

#323이 머지되기 전에는 04와 ADR 04를 고치지 않는다. 머지 뒤 이 PR에서 아래를 반영한다. 2026-12-03 #323 머지(main ae422a81) 뒤 반영했다. `ErrorCode`와 OpenAPI 설명은 구현에서 더한다.

| 문서 | 바꿀 곳 | 내용 |
|---|---|---|
| 04 §1.1 | `audioStatus` | `FAILED` 설명 끝에 "AI가 파일을 분석할 수 없다고 거절하면 곡이 삭제된다(music_upload/05)"를 더한다 |
| 04 §2.2 | 검사 표 | 5-1 행: "AI가 분석하지 못해 지운 같은 파일(SHA-256)의 곡이 7일(설정값) 안에 있음(§2.3)" → `409 MUSIC_AUDIO_REJECTED` |
| 04 §2.2 | 길이 | "경계 근처의 허용 오차는 AI 담당의 답(같은 Slack 제안의 질문 2)을 받아 정한다." → "Spring의 허용 오차는 0이다. AI가 경계에 두는 여유는 music_upload/05 §3(서버 협의 013 보강, 임시)이다." |
| 04 §2.3 | "삭제한 곡과 같은 파일은 새 곡으로 올릴 수 있다" | 뒤에 "AI가 분석하지 못해 지운 파일은 7일 동안 올릴 수 없다(아래)"를 더하고, 그 내용의 새 단락(굵은 첫 문장)을 둔다 |
| 04 §2.3 | 화면이 할 일 | "`409 MUSIC_AUDIO_REJECTED`는 원본에서 다시 내보내거나 다른 파일을 올리라고 안내하고 같은 파일을 다시 보내지 않는다. 차단 기간은 서버 설정이라 화면이 기간을 가정하지 않는다" |
| 04 §4 | 오류 표 | `409 MUSIC_AUDIO_REJECTED` 행 |
| 04 §5 | 테스트 | 5-1 행(7일 안 `409`, 7일 뒤 `201`, 다른 아티스트 `201`, 중단 기록 우선, 교체 뒤 거절이면 거절한 파일만 `409`). 곡 수 행에 "AI 거절로 삭제된 곡은 세지 않는다" |
| 04 §6 | 함께 바뀌는 문서 | 서버 협의 013·019, SSOT `AI-038` v1.30 초안 |
| ADR 04 §3 | 모듈 지도 | "쓰기" 묶음에 `AiInputRejections`(music_upload/05 §6)를 더한다. package-private이다 |
| ADR 04 §4 | 칸 소유자 | `deleted_at`·`audio_revision` 증가 행에 "AI 입력 거절 삭제는 NSU-205 창구", `processing_status` 행에 "입력 거절의 `FAILED`는 NSU-205 창구", 새 행 `deleted_reason` |
| ADR 04 §8 | 업로드 트랜잭션 | "5 중단 기록 → 6 곡 수" → "5 중단 기록 → 5-1 AI 거절 기록 → 6 곡 수" |
| ADR 04 §12 | NSU-63 행 | 끝에 "AI 입력 거절의 `FAILED`와 곡 삭제는 music 창구 `AiInputRejections`가 한다(music_upload/05)."를 더한다. PR-B 설계가 이 행을 먼저 고쳤으면 그 문장에 맞춘다 |
| ADR 04 §4·§12 | 정리 작업, NSU-103 행 | 정리 작업이 지우는 키는 "세 키 칸 어디도 가리키지 않는 키"와 "삭제한 곡이 가리키는 키(사유와 상관없이 7일 안, music_upload/05 §11)" 둘이다. 04 §2.4와 §6의 NSU-103 행에도 같은 구절을 더한다 |

- ADR 04 §4 `processing_status` 행과 §12 NSU-63 행은 PR-B(PR-B 설계(music_upload/06, NSU-63 브랜치, 미머지) §18)도 고친다. PR-B가 나중에 머지되므로(§8) PR-B가 이 PR의 문장에 자기 문장을 합친다.
- 새 `code` 추가다. 이 응답은 AI가 거절해 지운 곡이 있을 때만 나오고, 그런 곡은 이 ADR 전에는 생기지 않았다. 기존 요청의 응답은 바뀌지 않으므로 breaking change가 아니다.
- `ErrorCode`(공유 파일)에 `MUSIC_AUDIO_REJECTED`를 더하고, 업로드의 OpenAPI `409` 설명에 넣는다.

## 14. 테스트 기준 (Testcontainers)

| 대상 | 경우 |
|---|---|
| 창구: 삭제 | `PROCESSING` revision 1인 곡에 `reject` → `DELETED`. revision 1은 `FAILED`, 곡은 `deleted_at`과 `deleted_reason = 'AI_INPUT_REJECTED'`, `audio_revision = 2`, revision 2 행은 없음. 커밋 뒤 원본·이용허락서·등록증을 지운다 |
| 창구: 설정 꺼짐 | `delete-enabled=false` → `KEPT`. revision은 `FAILED`, 곡은 그대로 |
| 창구: 해당 없음 | revision이 이미 `FAILED`·`ACTIVE` → `NOT_APPLICABLE`이고 아무것도 바뀌지 않음. 곡이 이미 삭제됨 → `NOT_APPLICABLE`(revision은 `FAILED`가 된다). 없는 곡 → `NOT_APPLICABLE` |
| 창구: 지우지 않는 곡 | 권리 중단, `DEMO_SEED`, `ACTIVE` revision 있음, 최신이 아닌 revision, 길이 55.999초·60.001초 revision → 각각 `KEPT`이고 곡은 그대로. 56.000초·60.000초는 지운다 |
| 창구: 계정 상태 | `ACTIVE`가 아닌 계정의 곡도 `DELETED` |
| 창구: 트랜잭션 | 다른 트랜잭션 안에서 부르면 `IllegalStateException`이고 아무것도 바뀌지 않음 |
| 창구: 동시성 | 같은 거절을 두 스레드가 동시에 부르면 하나는 `DELETED`, 하나는 `NOT_APPLICABLE`이고 `audio_revision`은 1만 오른다. 같은 아티스트의 업로드와 동시에 불러도 어느 쪽도 `500`이 아니고 곡 수가 3을 넘지 않는다 |
| 창구: S3 | 커밋 뒤 삭제 실패 → `WARN` 한 줄, 결과는 `DELETED`. 커밋 전 실패(롤백) → S3 삭제 호출 없음. 커밋 결과 미상 → 객체를 남긴다 |
| 창구: 잠금 대기 | 같은 아티스트의 잠금을 상한보다 오래 잡아 두면 창구는 상한 안에 예외로 끝나고 revision은 `PROCESSING`으로 남는다. 쓰기 허가를 모두 잡아 둔 경우도 같고, 끝난 뒤 허가가 돌아온다. `music`이 배타 잠금이어도 소유자 조회가 상한 안에 같은 예외로 끝난다(ADR 07) |
| 창구: 로그 | 결과마다 한 줄. 곡 제목이 어떤 로그 줄에도 없다 |
| 업로드 5-1 | 7일 안 같은 파일 → `409 MUSIC_AUDIO_REJECTED`, 곡과 S3 원본이 생기지 않음. 7일 지남(설정을 짧게) → `201`. 다른 아티스트 → `201`. 권리 중단 기록이 함께 있으면 `409 MUSIC_RIGHTS_SUSPENDED`. 곡 3개 중 1곡이 거절 삭제되면 다른 파일 업로드가 `201`. revision 1(A, `FAILED`)과 revision 2(B)가 있는 곡에서 revision 2가 거절 삭제되면 A는 `201`, B는 `409`(테스트가 revision 2 행을 직접 넣는다). 입력 거절이 아닌 이유로 `FAILED`가 된 파일은 막지 않는다 |
| DB 제약 | 사유만 있는 행, 삭제 시각만 있는 행, 목록에 없는 사유는 DB가 거절한다 |
| 공개 타입 | `com.nsu.capstone.music`(하위 패키지 포함)의 public 최상위 타입은 `domain.RightsBasis`뿐이다. `AiInputRejections`도 package-private이다. public 타입을 하나 더하면 실패하는지 변이로 확인한다 |
| 설정 | `music.ai-rejection.period`가 1일 미만이거나 30일 초과면 서버 시작이 멈춘다(`7`, `PT0.0000001S`, `P200000000D`로 확인). `delete-enabled=true`이고 `music.storage.enabled=false`여도 시작이 멈춘다. `delete-enabled=true`이고 `min-duration` 55초 또는 `max-duration` 61초여도 멈춘다. 꺼져 있으면 그 길이로도 뜬다. `min-duration`이 `max-duration`보다 길면 설정과 상관없이 멈춘다 |
| S3 삭제 나누기 | 키 1,001개를 지우면 `DeleteObjects`가 1,000개와 1개 두 번 간다. 1,000개 이하는 한 번이다. 한 묶음이 실패하면 그 묶음의 키만 키마다 WARN(스택 없음)이 남고, 예외 스택은 묶음당 한 번이다. 나머지 묶음은 그대로 지운다 |

## Context

- NSU-205는 Spring 사전 검사와 AI 재검사의 책임, 오류 계약을 확정한다(서버 협의 013 보강). 2026-12-03 위험도를 HIGH로 올렸다. 데이터 삭제, Spring↔AI 연동, 마이그레이션이 들어간다.
- 2026-12-03 AI 실험(NSU_CAPSTONE_AI#103 README)에서 확인한 것
  - 길이 머리말(Xing)이 없는 VBR MP3를 지금 AI decoder가 끝까지 읽지 못한다(§6).
  - decode 중 길이 상한이 없다(§9).
  - WAV를 `.mp3`로 바꾼 파일이 decode된다(§13 표).
- 서버 협의 019 §2의 Backend 제안은 "거절한 곡을 `FAILED`로 두고 경보"였다. 그러면 `FAILED` 곡이 3곡 한도의 자리를 계속 차지한다(04 §5 "삭제하지 않은 곡 3개(`FAILED` 포함)면 `409`"). 곡 삭제(NSU-103)가 없어 아티스트가 자리를 비울 수 없다.
- 2026-12-03 사용자가 다섯 안(유지, 한도에서 제외, 삭제 기능 먼저, 거절 즉시 자동 삭제, 새 업로드 때 자동 삭제) 중 거절 즉시 자동 삭제를 골랐다.
- 2026-12-03 사용자가 실패 표시로 곡 목록 7일 표시를 골랐다.
- `/pstack:architect`는 생략했다. Linear priority가 Medium이다(engineering-router 2.2).
- 외부 공개 API(public-apis 목록)는 검토하지 않았다. 이 결정에는 외부 데이터·서비스가 필요 없고, 음원을 외부로 보내지 않는다.

## Rationale

### 검사를 두 서버에 나눈다

| 관점 | 채택: Spring 엄격 + AI 재검사 | Spring만 검사 | AI만 검사 |
|---|---|---|---|
| 정확성 | 두 서버가 같은 허용 목록을 쓴다. Spring이 보지 못하는 decode 오류를 AI가 잡는다 | decode 오류를 잡지 못해 AI 처리 중에 실패한다 | 형식·길이 거절이 업로드 뒤에야 나온다 |
| 보안 | Spring을 거치지 않는 유입도 AI 입구에서 막힌다 | AI 직접 유입이 무방비다(WAV를 `.mp3`로 바꾼 파일이 decode됨) | Spring이 받은 임의 파일이 S3에 저장된다 |
| 성능 | AI의 추가 검사는 decode 전 파일 앞부분 읽기다 | 차이 없음 | 거절될 파일도 S3 저장과 AI 호출을 거친다 |
| 메모리 | AI decode 상한으로 긴 파일이 메모리를 다 쓰지 않는다 | AI에 상한이 없어 30분 파일이 메모리를 쓴다 | 상한을 두면 채택과 같다 |
| 확장성 | 형식을 넓힐 때 두 서버를 함께 고친다(013) | 차이 없음 | 차이 없음 |
| 운영 부담 | 공유 fixture를 두 서버가 관리한다 | 차이 없음 | 거절 곡 삭제가 훨씬 잦다 |
| 사용자 경험 | 대부분의 거절이 업로드 응답(`400`)으로 바로 나온다 | 채택과 같다 | 업로드 뒤 몇 분이 지나야 거절을 안다 |
| 구현량 | Spring은 #323 그대로. AI 요구 5개 | AI 변경 없음 | #323의 측정 코드를 버린다 |

### 길이 허용 오차

| 관점 | 채택: Spring 0 + AI 9,342샘플 여유 | 둘 다 0 | 둘 다 같은 여유 |
|---|---|---|---|
| 정확성 | Spring이 통과시킨 파일은 AI에서 길이로 거절되지 않는다(불변식) | decoder마다 앞뒤 샘플 처리가 달라 경계 파일이 AI에서 거절된다 | Spring이 계약의 56~60초 밖 파일을 받는다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | AI가 최대 약 0.2초를 더 decode한다 | 차이 없음 | 채택과 같다 |
| 확장성 | 프레임 크기가 다른 형식(M4A)은 NSU-190이 값을 다시 정한다 | 채택과 같다 | 채택과 같다 |
| 운영 부담 | 차이 없음 | 경계 파일 거절이 곡 삭제와 문의가 된다 | 차이 없음 |
| 사용자 경험 | 56.000초·60.000초 파일이 지워지지 않는다 | 경계 파일이 지워진다 | 55.9초 파일을 받아 계약과 어긋난다 |
| 구현량 | AI 범위 식 하나 | 없음 | #323의 길이 검사를 고친다 |

### 지우는 신호를 하나로 둔다

| 관점 | 채택: `422 INVALID_AUDIO_INPUT` + `retryable = false` | 모든 `4xx` | `reason` 값별 판정 |
|---|---|---|---|
| 정확성 | 파일 탓 판정 하나에만 지운다 | 계약 오류(`SOURCE_SHA_MISMATCH` 등)에도 지운다 | `reason` 목록이 바뀌면 판정이 흔들린다 |
| 보안 | AI 오분류가 곡 삭제가 된다. 켜는 조건(§12)으로 막는다 | 같은 위험이 더 넓다 | 채택과 같다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 새 `reason`이 생겨도 Spring을 고치지 않는다 | 차이 없음 | 새 `reason`마다 Spring을 배포한다 |
| 운영 부담 | 차이 없음 | 잘못 지운 곡의 문의가 생긴다 | `reason` 목록을 두 서버가 맞춘다 |
| 사용자 경험 | 멀쩡한 파일을 잃지 않는다 | 멀쩡한 파일을 잃는다 | 채택과 같다 |
| 구현량 | 판정 한 줄 | 채택과 같다 | 판정 표 하나 |

### 삭제를 music 창구가 맡는다

| 관점 | 채택: music 안 창구(package-private) | PR-B가 직접 SQL로 지움 | NSU-103 삭제 기능을 먼저 만듦 |
|---|---|---|---|
| 정확성 | 잠금 순서, S3 정리, 지우지 않는 조건이 music 한 곳에 있다 | music 규칙을 recommendation 쪽에 복제한다 | 채택과 같다 |
| 보안 | 다른 모듈이 저장소를 직접 쓰지 못한다(ADR 04 §3 유지) | PR-B가 S3 삭제 권한과 키를 다룬다 | 차이 없음 |
| 성능 | 트랜잭션 하나, DB 연결 하나 | 채택과 같다 | 채택과 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | NSU-103 사용자 삭제가 같은 내부 코드를 쓸 수 있다 | 삭제 경로가 두 모듈로 갈라진다 | 차이 없음 |
| 운영 부담 | 차이 없음 | 규칙이 두 곳이라 고칠 때 빠뜨린다 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | NSU-103(위험도 HIGH, 미착수)까지 자동 삭제가 늦어진다 |
| 구현량 | 클래스 하나와 잠금 메서드 하나 | PR-B에 SQL | NSU-103 전체 |

### 삭제 사유를 곡 행에 둔다

| 관점 | 채택: `music.deleted_reason` | 거절 기록 표를 따로 둠 | 로그만 남김 |
|---|---|---|---|
| 정확성 | 삭제와 사유가 한 행에 함께 커밋된다. 짝 CHECK가 빠뜨림을 막는다 | 두 표를 함께 맞춰야 한다 | 로그를 잃으면 근거가 없다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 검사 5-1이 부분 인덱스 하나를 탄다 | 표 하나를 더 읽는다 | 검사 5-1을 할 수 없다 |
| 메모리·저장 | 곡마다 칸 하나 | 거절마다 행 하나 | 없음 |
| 확장성 | 다른 삭제 사유도 같은 칸에 더한다 | 사유마다 표가 늘 수 있다 | 차이 없음 |
| 운영 부담 | 사유를 더할 때 CHECK 마이그레이션 | 표를 따로 관리한다 | 감사 요청에 답할 수 없다 |
| 사용자 경험 | 곡 목록 7일 표시(§9)를 칸 하나로 지원한다 | 채택과 같다 | 7일 표시를 할 수 없다 |
| 구현량 | 마이그레이션 하나 | 표와 코드 | 없음 |

### 같은 파일 재업로드를 7일 막는다

| 관점 | 채택: 7일 동안 `409` | 막지 않음 | 영구히 막음 |
|---|---|---|---|
| 정확성 | 같은 파일의 거절·삭제 반복을 끊는다 | 올림 → 거절 → 삭제가 반복된다 | AI decoder가 고쳐져도 그 파일을 올리지 못한다 |
| 보안 | 같은 파일로 AI 자원을 쓰는 반복을 줄인다 | 같은 파일로 AI 호출을 반복할 수 있다 | 채택과 같다 |
| 성능 | 잠금 안에서 인덱스 조회 한 번 | 없음 | 채택과 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 | 차단 기록을 풀 절차가 필요하다 |
| 운영 부담 | 차이 없음 | 반복 거절 알림(10분 상한 안) | 해제 요청에 대응한다 |
| 사용자 경험 | 올리는 순간 이유를 안다. 7일 뒤 다시 시도할 수 있다 | 몇 분 뒤 곡이 또 사라진다 | 영구히 올리지 못한다 |
| 구현량 | 검사 하나와 `code` 하나 | 없음 | 채택과 같다 |

### 원본과 서류를 커밋 직후 지운다

| 관점 | 채택: 커밋 직후 | NSU-103 정리 작업에 맡김 |
|---|---|---|
| 정확성 | SSOT `AI-038`의 7일 기한 안이다 | 정리 작업이 아직 없어 지금은 기한을 지키지 못한다 |
| 보안 | 분석하지 못한 파일이 바로 사라진다 | 7일 동안 남는다 |
| 성능 | 커밋 뒤 트랜잭션 밖에서 S3 DELETE 몇 번 | 차이 없음 |
| 메모리·저장 | 바로 비워진다 | 7일 × 거절 수만큼 남는다 |
| 확장성 | 거절이 몰리면 S3 호출이 몰린다. 지금은 드물다 | 일괄 처리 |
| 운영 부담 | 실패한 삭제는 NSU-103 정리 작업이 줍는다 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | ADR 04 §6 `deleteAfterCommit` 재사용 | NSU-103 정리 작업이 먼저 필요하다 |

### 실패를 곡 목록에 7일 동안 보인다

| 관점 | 채택: 곡 목록에 7일 표시 | 알림 | 업로드 화면에서만 | 알리지 않음 |
|---|---|---|---|---|
| 정확성 | 지운 곡 행과 삭제 사유를 그대로 읽어 어긋나지 않는다 | 전송이 실패하면 놓친다. 재시도와 중복 처리가 필요하다 | 화면을 떠나면 모른다 | 같은 파일을 다시 올려야 이유를 안다 |
| 보안·개인정보 | 로그인한 아티스트 본인 곡만 보인다. 새 노출이 없다 | 푸시·문자면 곡 제목이 외부 발송 경로를 탄다 | 채택과 같다 | 차이 없음 |
| 성능 | 목록 조회가 지운 곡 몇 행을 더 읽는다 | 거절마다 알림 저장·발송 1건 | 올린 뒤 몇 분 동안 주기적으로 조회한다 | 차이 없음 |
| 메모리·저장 | 차이 없음. 곡 행은 소프트 삭제로 어차피 남는다 | 알림 표와 발송 기록이 는다 | 차이 없음 | 차이 없음 |
| 확장성(실서비스 규모) | 곡이 3개로 묶여 목록이 작다 | 다른 알림 사건에 쓸 기반이 생기지만 그 기반을 먼저 만들어야 한다 | 업로드가 몰리면 조회가 는다(업로드는 드물다) | 차이 없음 |
| 운영 부담 | "곡이 사라졌다" 문의가 준다 | 발송 실패 감시와 알림 설정 관리가 는다 | 화면을 떠난 사용자의 문의가 남는다 | 문의가 가장 많다 |
| 사용자 경험 | 7일 안에 마이페이지에 오면 무엇이 왜 사라졌고 무엇을 하면 되는지 본다. 앱 밖에서는 모른다 | 앱 밖에서도 안다(푸시·문자일 때) | 올린 화면에 머물면 가장 빨리 안다 | 곡이 말없이 사라진다 |
| 구현량·일정 | 곡 목록 API(어차피 필요)에 조건 하나와 화면 카드 | SSOT `NOTIFY-093` 개정과 알림 기반 전체 | 곡 조회 API와 주기적 조회 화면 | 없음 |

## Consequences

- 거절된 곡은 자리를 차지하지 않는다. 아티스트는 아무것도 하지 않아도 다른 파일을 올릴 수 있다.
- 거절된 곡은 자리에서 빠지지만 거절 기간 동안 곡 목록에 "분석하지 못해 삭제됨"으로 보인다. 앱 밖에서는 알리지 않는다. 알림 기능을 만들 때(SSOT `NOTIFY-093`) 이 사건을 더할지 정한다.
- 등록부 대조를 통과한 곡도 지워진다. 그 곡이 유일한 근거였다면 Trust Profile의 `COPYRIGHT`가 사라진다. 다시 올리고 등록 정보를 다시 내야 하며, 등록부 조회 한도를 쓴다.
- AI 요구 3을 고치기 전에는 Xing 없는 VBR 정상 파일이 지워질 수 있다. 그래서 켜는 조건(§12)에 공유 fixture 테스트를 둔다.
- NSU-205 PR(V21)을 PR-B(V22)보다 먼저 머지·배포해야 한다(§8). PR-B는 처음부터 지우는 신호를 창구에 잇는다(§11).
- 커밋 뒤 S3 삭제에 실패한 객체는 NSU-103 정리 작업이 생기기 전까지 남는다. 코드에 `shortcut:` 주석으로 표시한다. 시연 서버는 초기화로 지운다.
- music 패키지에 쓰기 창구가 생기지만 package-private이라 music 밖에서는 부를 수 없다. 공개 타입 테스트가 목록(`domain.RightsBasis`)을 고정해, 늘 때마다 ADR을 거치게 한다.

## Excluded

- 창구에서 AI 삭제 호출: 삭제 revision 전달은 사유와 상관없이 곡 삭제의 일반 경로(NSU-242)가 맡는다. 그 경로 전에는 켜지 않는다(§5, §12).
- 하루 삭제 상한: 거절이 드물다. NSU-190 때 다시 본다(§5).
- revision 실패 사유 칸: 로그와 알림으로 충분하다(§8).
- Spring의 decode 검사: Spring에 decoder를 두지 않는다(music_upload/00).
- `INVALID_AUDIO_INPUT` 재시도: 서버 협의 010 표의 "잘못된 요청, 파일 크기 초과, 지원하지 않는 형식, 손상된 파일(`400`·`413`·`415`·`422`)은 재시도 안 함"과 `retryable = false`를 따른다.

## Reused

- `MusicTransactions.write`·`Scope`·`CommitOutcome`·`deleteAfterCommit`(ADR 04 §5·§6): 트랜잭션, 잠금 대기, 수명 상한, 커밋 결과 분류, 커밋 뒤 S3 삭제.
- ADR 04 §5의 잠금 순서, `Deadline`, `music.write-wait`, `music.transaction-timeout`.
- `MusicTable`의 `JdbcClient` 방식, `uk_music_artist_upload_sha256`의 부분 인덱스 방식.
- `OperatorAlertSender`(operator_alert/00): PR-B 알림.
- `recommendation_generation/00` §7.3의 로그 방식: PR-B 로그.
- AI 오류 본문(`code`, `message`, `retryable`)과 상태 조회의 `failure{kind, reason}`(서버 협의 019), 010의 오류 원칙.
- `Mp3FrameMeter`: Spring 길이 측정. 바꾸지 않는다.
- 찾았지만 쓰지 못한 것: ArchUnit은 `backend/build.gradle`에 없다. #323과 #321에 공개 타입을 검사하는 테스트가 없다. 그래서 공개 타입 테스트는 `verification.identity.PublicSurfaceTest`(컴파일된 패키지 디렉터리의 최상위 클래스를 리플렉션으로 센다)와 같은 방식으로 music에 하나 쓴다. 하위 패키지(`music.domain`)까지 센다는 점만 다르다.

## Rejected Alternatives

- 유지, 한도에서 제외, 삭제 기능 먼저, 새 업로드 때 자동 삭제: 2026-12-03 사용자 결정으로 거절 즉시 자동 삭제를 골랐다.
- PR-B가 `deleted_at`을 직접 쓴다: 곡 삭제 규칙(잠금, S3, 지우지 않는 조건)이 music 밖에 복제된다.
- 이벤트·아웃박스로 music에 알린다: 아웃박스 기반이 없다. 단계와 실패 지점이 는다.
- 모든 `4xx`에서 지운다: 일시 오류와 계약 오류로 멀쩡한 곡을 잃는다.
- 곡 행까지 지운다: 동의 기록 보존(SSOT `AI-038`)을 어긴다.
- 실패를 알림으로, 업로드 화면에서만 알리거나 알리지 않는다: 2026-12-03 사용자 결정으로 곡 목록 표시를 골랐다(Rationale 표).
