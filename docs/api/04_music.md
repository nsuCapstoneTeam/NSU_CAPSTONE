# 곡 API

ARTIST가 추천에 쓸 곡(AI Sample)을 올리고, 저작권을 등록한 곡이면 등록 정보를 내 "등록정보 일치"를 받는 API다.

- 구현 이슈: NSU-89 (새 곡 업로드, 형식·크기·길이 검사, 권리 서류 검증, 저작권 등록 정보), NSU-103 (곡 삭제와 삭제한 곡의 파일 정리. 원본·이용허락서 교체는 NSU-240, 어떤 곡도 가리키지 않는 파일 정리는 NSU-241, AI 서버에 삭제 전달은 NSU-242), NSU-104 (권리 신고 대응: 수령인 공지·즉시 중단·양쪽 통보·재개·반복 침해 계정 정지), NSU-105 (실명 본인확인), NSU-205 (AI가 거절한 곡의 자동 삭제와 같은 파일 재업로드 차단), NSU-207 (내 곡 목록과 AI 거절로 지운 곡 표시)
- 요구사항: SSOT v1.17(2026-11-05 승인. 문서 전체 최종 승인 리비전은 표현 정정 v1.17.1) `AI-030`~`AI-034`, `AI-038`, `RIGHTS-014`~`026`·`RIGHTS-161`, `ADMIN-095`·`096`, `STORAGE-101`~`103`, `SEC-118`
- 결정 기록: [music_upload/00 업로드 검사](../adr/music_upload/00_music_upload_validation.md), [music_upload/01 곡 권리 검증](../adr/music_upload/01_music_rights_verification.md), [music_upload/02 곡 권리 서류](../adr/music_upload/02_music_rights_documents.md), [music_upload/04 구현 구조](../adr/music_upload/04_music_upload_write_path.md), [music_upload/05 Spring·AI 검사 분담과 AI 거절 곡 삭제](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md), [music_upload/08 내 곡 목록](../adr/music_upload/08_own_music_list.md), [music_upload/09 곡 삭제](../adr/music_upload/09_music_delete.md)
- 관련 계약: [02 추천 응답 §2.3·§2.5·§4.2](./02_recommendation_trust_and_new_artist.md), 서버 협의 [001](https://linear.app/nsu-capstone/document/001-audio-revision과-생성-버전-분리-c5c95e36f3e2)·[002](https://linear.app/nsu-capstone/document/002-revision별-벡터-보관과-active-전환-후-정리-e974a4620c8f)·[003](https://linear.app/nsu-capstone/document/003-ai-처리-상태와-backend-활성-상태-분리-3a0c0ca81f50)·[013](https://linear.app/nsu-capstone/document/013-ai-sample-업로드-형식크기와-추천-목록-재생-2a3ba45048cd)·[015](https://linear.app/nsu-capstone/document/015-audiorevision-타입이름증가-규칙과-musicid-타입-75e01dadc3f4)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다

> 상태: Proposed. 2026-10-20 NSU-89 설계 세션(`51255b80`)과 NSU-48·89 설계 세션에서 정했다. 권리 서류(§2.1의 `hasThirdPartyRights`·`licenseFiles`)는 2026-11-05 결정을 반영했다([music_upload/02](../adr/music_upload/02_music_rights_documents.md)). 업로드 길이는 SSOT v1.17 `AI-033`의 56~60초(경계 포함)다(§2.2). 2026-12-02 NSU-89 구현 설계에서 M4A를 NSU-190으로 미루고(사용자 결정), 요청 한도·동시 처리 자리·multipart 경계를 더했다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md)). 2026-12-07 NSU-207 설계에서 내 곡 목록(§1.2)을 더했다([music_upload/08](../adr/music_upload/08_own_music_list.md)). 2026-12-10 NSU-103 설계에서 곡 삭제(§1.3)를 더했다([music_upload/09](../adr/music_upload/09_music_delete.md)).

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 곡 업로드(§2)와 형식·크기·길이·권리 서류 검사(§2.2) | 곡 하나만 읽는 조회(NSU-12 마이페이지. 지금은 목록(§1.2)이 곡 전부를 준다) |
| 저작권 등록 정보 제출(§3) | 원본·이용허락서 교체(NSU-240) |
| 곡 표현과 권리 상태(§1.1), 내 곡 목록(§1.2, NSU-207), 곡 삭제(§1.3, NSU-103) | 권리 신고 대응 절차(NSU-104, §6) |
| 응답 상태와 오류(§4) | 실명 본인확인 API(NSU-105) |
| | AI 임베딩 요청, ACTIVE 전환, AI에 보내는 시점(NSU-63) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 곡 업로드 | `POST /api/v1/me/music` | ARTIST | `201` + 곡(§1.1) |
| 저작권 등록 정보 제출 | `PUT /api/v1/me/music/{musicId}/copyright-registration` | 그 곡을 올린 ARTIST | `200` + 곡(§1.1) |
| 내 곡 목록 | `GET /api/v1/me/music` | ARTIST | `200` + 목록(§1.2) |
| 곡 삭제 | `DELETE /api/v1/me/music/{musicId}` | 그 곡을 올린 ARTIST | `204`, 본문 없음(§1.3) |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7). 업로드와 등록 정보 제출의 본문은 `multipart/form-data`다. 목록 조회와 삭제는 본문이 없다.
- `music`은 02 §2.5의 재생 주소 경로(`…/music/{musicId}/audio-url`)와 같은 이름이다. 셀 수 없는 명사라 복수형을 만들지 않는다(00 §2 예외).
- `musicId`는 서버가 만드는 UUIDv7이다(서버 협의 015). 소문자 하이픈 표기이며, 형식이 아니면 `400 INVALID_MUSIC_ID`다.
- 저작권 등록 정보는 곡의 1:1 하위 자원이라 `PUT`으로 둔다(00 §2). 같은 요청을 다시 보내도 결과(곡의 등록정보 일치 상태와 응답)가 같다. 서버 안에서는 새 제출로 처리해 대조를 다시 하고 등록증을 새로 저장한다(§3.2).
- 업로드 응답에 `Location`을 넣지 않는다. `Location`은 만든 곡 하나의 주소여야 하는데, 곡 하나만 읽는 API가 없다(§1.2). 그런 API가 생기면 넣는다. 응답 헤더 추가는 하위 호환이다.

### 1.1 곡 (응답 본문)

```json
{
  "musicId": "0192f3c8-5d6e-7f80-9a1b-2c3d4e5f6a7b",
  "title": "봄비",
  "isCover": false,
  "isOwnComposition": true,
  "hasThirdPartyRights": false,
  "isCollectivelyManaged": false,
  "rights": {
    "basis": "DECLARED",
    "isRegistrationMatched": false,
    "registrySource": null,
    "isSuspended": false
  },
  "audioStatus": "PROCESSING",
  "createdAt": "2026-10-20T21:00:00+09:00"
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `musicId` | UUID 문자열 | 곡 식별자. AI의 `music_id`와 같은 값이다(서버 협의 015) |
| `title` | 문자열 | 곡 제목 |
| `isCover` | 불리언 또는 `null` | 남이 먼저 발표한 곡을 다시 부르거나 연주한 곡인지(보호기간이 끝난 곡 포함). 올릴 때 아티스트가 고른다 |
| `isOwnComposition` | 불리언 또는 `null` | 작사·작곡·편곡을 모두 올린 아티스트가 직접 했고 그 권리를 지금도 가지고 있는지. 올릴 때 아티스트가 고른다 |
| `hasThirdPartyRights` | 불리언 또는 `null` | 아티스트 말고 권리를 가진 사람이 있는지. 올릴 때 아티스트가 고른다. `true`인 곡은 올릴 때 이용허락서를 함께 냈다(§2.1). 서버는 이용허락서의 진위와 허락 범위를 판단하지 않는다 |
| `isCollectivelyManaged` | 불리언 또는 `null` | 이 곡의 저작권을 KOMCA·KOSCAP 같은 신탁관리단체에 맡겼는지. 올릴 때 아티스트가 신고한다 |
| `rights.basis` | enum | 권리의 근거. `DECLARED`(아티스트가 권리 확인·이용 동의를 했고, 제3자 권리가 있으면 이용허락서를 냈음. 서버는 서류 내용을 판단하지 않는다), `VERIFIED`(올린 음원이 등록 저작물임을 확인함), `DEMO_SEED`(시연 서버에서 팀이 시드로 만든 곡. 아무도 권리 확인·이용 동의를 하지 않았고, 그래서 위 신고 네 칸이 `null`이다. 추천 후보가 되지 않는다). 지금은 `VERIFIED`를 주는 경로가 없다. 오디오 지문 검사처럼 음원과 등록 저작물을 잇는 검사를 넣을 때 정한다. 업로드 API로 만든 곡은 언제나 `DECLARED`로 시작하고 신고 네 칸이 있다. 클라이언트는 모르는 값도 처리할 수 있어야 한다 |
| `rights.isRegistrationMatched` | 불리언 | 저작권 등록부와 대조를 통과했는지(§3). 본인확인 이름이 등록부의 저작자·권리자 중 한 명의 이름과 같고, 그 제호로 등록된 번호를 냈다는 뜻이다. 이름이 같은 다른 사람일 수 있고, 올린 음원이 그 저작물인지도 모른다. 그래서 `basis`도 권한(`VERIFIED_ARTIST`)도 바꾸지 않는 정보다 |
| `rights.registrySource` | enum 또는 `null` | 대조를 통과한 등록부. `DEMO`(시연용 가상 등록부), `COPYRIGHT_COMMISSION`(한국저작권위원회 등록부). `isRegistrationMatched = false`면 `null`이다. 지금 시연 서버에서 나오는 값은 `DEMO`뿐이다(`COPYRIGHT_COMMISSION`은 NSU-195 뒤). 화면은 `DEMO`를 "시연용 가상 등록부와 일치"로 표시한다. 클라이언트는 모르는 값도 처리할 수 있어야 한다 |
| `rights.isSuspended` | 불리언 | 권리 신고로 재생이 중단됐는지(NSU-104) |
| `audioStatus` | enum | 지금 쓰는 음원의 처리 상태. `PROCESSING`(AI 처리 전·중), `ACTIVE`(추천에 쓸 수 있음), `FAILED`(AI 처리 실패). AI가 파일을 분석할 수 없다고 거절하면 그 revision은 `FAILED`가 되고, 삭제를 켠 서버는 곡도 지운다. 지운 곡은 거절 기간 동안 내 곡 목록의 `deletedItems`(§1.2)에 보인다. 권리 중단 중인 곡, 시연용 곡, 추천에 쓰는 음원이 이미 있는 곡, 최신이 아닌 revision이 거절된 곡, 거절된 파일의 길이가 56~60초 밖인 곡은 지우지 않고 남긴다([music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §5). 남은 곡의 파일을 다시 올리면 §2.3대로 처리한다(곡을 처음 만든 파일이고 나머지 입력도 같으면 그 곡이 `201`, 입력이 다르면 `409 MUSIC_ALREADY_UPLOADED`) |
| `createdAt` | 시각 문자열 (00 §4) | 올린 시각 |

- 새 곡은 `rights.basis = DECLARED`, `rights.isRegistrationMatched = false`, `rights.registrySource = null`, `rights.isSuspended = false`, `audioStatus = PROCESSING`으로 시작한다.
- 곡이 추천 후보가 되려면 넷을 모두 만족해야 한다. 이 문서는 앞의 셋을 정하고, 넷째는 SSOT `AI-031`을 따른다.
  1. `rights.basis`가 `DECLARED` 또는 `VERIFIED`다.
  2. `rights.isSuspended = false`다.
  3. `audioStatus = ACTIVE`다.
  4. 곡 아티스트가 `AI_RECOMMENDATION_ENABLED`다. 그 조건은 계정이 `ACTIVE`인 ARTIST, AI 분석 동의, 1·2를 만족하는 곡 1개 이상이다. 등록정보가 일치한 곡이 없어도 된다(2026-10-20 결정, SSOT v1.17 `AI-031`). 판정은 DB 뷰 `ai_recommendation_enabled_artists` 하나가 정하고, 그 뷰가 이 곡 표의 `rights_basis`·`suspended_at`·`deleted_at`을 읽는다([13](./13_ai_recommendation_settings.md) §6).
- 1·2는 Eligibility의 저작권 조건(`COPYRIGHT_SATISFIED`)이다(02 §2.3). 3·4는 후보 곡을 모을 때 거른다(02 §1).
- `audioRevision`은 서버 사이에서만 쓰고 이 응답에 내보내지 않는다(02 §2.1과 같다).
- enum 값은 v1 안에서 추가될 수 있다(00 §3).

### 1.2 내 곡 목록

`GET /api/v1/me/music`은 호출한 ARTIST의 곡을 돌려준다. 올린 곡의 처리 상태를 보고, AI가 분석하지 못해 서버가 지운 곡을 알리는 목록이다([music_upload/08](../adr/music_upload/08_own_music_list.md)).

```json
{
  "items": [
    {
      "musicId": "0192f3c8-5d6e-7f80-9a1b-2c3d4e5f6a7b",
      "title": "봄비",
      "isCover": false,
      "isOwnComposition": true,
      "hasThirdPartyRights": false,
      "isCollectivelyManaged": false,
      "rights": {
        "basis": "DECLARED",
        "isRegistrationMatched": false,
        "registrySource": null,
        "isSuspended": false
      },
      "audioStatus": "PROCESSING",
      "createdAt": "2026-10-20T21:00:00+09:00"
    }
  ],
  "deletedItems": [
    {
      "musicId": "0192f2a1-3b4c-7d5e-8f60-718293a4b5c6",
      "title": "겨울밤",
      "deletedReason": "AI_INPUT_REJECTED",
      "deletedAt": "2026-10-19T15:20:00+09:00"
    }
  ]
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `items` | 곡(§1.1) 배열 | 삭제하지 않은 내 곡 전부. 업로드 응답과 같은 모양이다. 처리 상태(`PROCESSING`·`ACTIVE`·`FAILED`), 재생 중단(`rights.isSuspended = true`), 시연용 곡(`rights.basis = DEMO_SEED`)도 모두 넣는다. 곡 수 한도(§2.2 검사 6)가 세는 곡과 같아 3개 이하다 |
| `deletedItems` | 배열 | AI가 파일을 분석할 수 없다고 거절해 서버가 지운 내 곡 가운데 거절 기간 안의 곡. 곡 수 한도에 들지 않는다. 최근 20개까지 |
| `deletedItems[].musicId` | UUID 문자열 | 지운 곡의 식별자 |
| `deletedItems[].title` | 문자열 | 곡 제목 |
| `deletedItems[].deletedReason` | enum | 지운 이유. 지금은 `AI_INPUT_REJECTED`(AI가 파일을 분석할 수 없다고 거절함)뿐이다. 클라이언트는 모르는 값도 처리할 수 있어야 한다 |
| `deletedItems[].deletedAt` | 시각 문자열 (00 §4) | 서버가 곡을 지운 시각 |

- 호출한 ARTIST의 곡만 돌려준다. `items`와 `deletedItems`는 언제나 있고, 곡이 없으면 `[]`다(00 §3).
- 정렬: `items`는 `createdAt` 내림차순, 같으면 `musicId` 내림차순이다. `deletedItems`는 `deletedAt` 내림차순, 같으면 `musicId` 내림차순이다(00 §5).
- 페이지네이션하지 않는다(00 §5). `items`는 곡 수 한도 때문에 3개 이하다. `deletedItems`는 가장 최근 20개까지다. 20개를 넘어 목록에 없는 곡의 파일도 거절 기간 안이면 다시 올릴 때 `409 MUSIC_AUDIO_REJECTED`(§2.2 검사 5-1)다. 그 곡의 삭제 사유는 목록에서 볼 수 없고 업로드의 `409`가 알린다. 거절 기간 동안 목록에 보인다는 [music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §9의 예외다([music_upload/08](../adr/music_upload/08_own_music_list.md) §4).
- 거절 기간(`music.ai-rejection.period`, 기본 7일)은 서버 설정이라 응답에 넣지 않는다. 지운 곡의 파일은 거절 기간이 끝날 때까지 다시 올리면 `409 MUSIC_AUDIO_REJECTED`다(§2.2 검사 5-1). 목록 표시와 재업로드 차단은 같은 설정값, 같은 조건으로 기간을 판정한다. 그래서 기간이 끝나 목록에서 빠진 곡은 다시 올릴 수 있다. 20개 상한 때문에 목록에 없는 곡은 기간이 끝날 때까지 여전히 막힌다(바로 위 항목)([music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §7·§9).
- 삭제 설정(`music.ai-rejection.delete-enabled`)은 새로 거절되는 곡에만 적용된다. 삭제를 끈 동안 거절된 곡은 지워지지 않고 `items`에 `audioStatus = FAILED`로 남는다. 삭제를 켠 적이 없는 서버(지금의 시연 서버)는 `deletedItems`가 늘 `[]`다. 삭제를 켰다가 끈 서버(롤백 포함)는 켜 있던 동안 지운 곡이 거절 기간이 끝날 때까지 `deletedItems`에 남고, 그 파일의 재업로드도 그때까지 `409`다.
- 다른 이유로 지운 곡(사용자 삭제 NSU-103, 탈퇴 NSU-167)은 어느 목록에도 없다.
- 두 목록은 한 DB 스냅숏, 즉 같은 시점의 상태다. 곡이 지워지는 순간과 목록 조회가 겹쳐도 그 곡이 두 목록에 함께 나오거나, 시점 차이로 둘 다에서 빠지지 않는다. 이 보장은 삭제와 조회가 겹칠 때만의 이야기다. 거절 기간이 끝났거나 최근 20개 밖이라 `deletedItems`에 없는 곡은 위 항목의 규칙을 따른다.
- 넣지 않는 것: 저장소 객체 키, 파일 SHA-256, `audioRevision`, AI가 준 거절 코드·사유, 저작권 등록번호, 거절 기간과 다시 올릴 수 있는 시각, 곡 수 한도 값, 재생 주소(02 §2.5, NSU-87).
- 곡 하나만 읽는 API는 없다. 주소에 `musicId`가 있는 화면은 이 목록에서 그 곡을 찾는다.

호출 조건:

- 호출 주체는 ARTIST다. 비로그인은 `401 AUTHENTICATION_REQUIRED`, EVENT_PARTNER는 `403 ACCESS_DENIED`다(§4).
- 계정 상태와 실명 본인확인을 보지 않는다. 정지된 아티스트도 `200`이다. 다른 본인 조회와 같다(09 §4.1, 11 §4). 목록이 비는 조건은 가진 곡이 없는 것이다. 본인확인 전 아티스트는 곡을 올릴 수 없지만(§2.2 검사 2-1), 시연 시드(`DemoMusicSeed`)는 본인확인을 보지 않고 곡을 만든다. 그 곡은 `items`에 나온다.
- 탈퇴한 계정의 토큰은 인증 단계에서 `401`이다(11 §4 "탈퇴한 계정"과 같다).
- 요청 한도를 쓰지 않는다. 곡 API 한도(`MUSIC`, §2.2 검사 1-2)는 업로드, 등록 정보 제출, 삭제(§1.3)만 쓴다.
- 본문과 쿼리 파라미터가 없다. 쿼리 파라미터는 보내도 무시한다. `multipart/*` 본문을 보내면 인증보다 먼저 `415`다. 앱이 받은 `Content-Length`가 64KiB를 넘으면 그보다 먼저 `413 REQUEST_BODY_TOO_LARGE`다(§4, 00 §12).
- DB만 읽는다. 곡 저장소를 끈 서버에서도 `200`이다. 시연 서버의 쓰기 차단(§2.2 검사 1-1)을 받지 않는다.
- DB를 읽지 못하면 `500 INTERNAL_SERVER_ERROR`다. DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못하면 `503 SERVER_BUSY`와 `Retry-After: 1`이다(00 §8). 업로드의 `503 MUSIC_UPLOAD_UNAVAILABLE`(§2.2)은 쓰지 않는다.

화면이 할 일:

- `PROCESSING` 곡이 있으면 5초마다 다시 부른다. `PROCESSING` 곡이 없어지거나, 3분이 지나거나, 탭이 보이지 않으면 멈추고 "새로 고침"을 둔다. AI 처리는 재시도 때문에 오래 걸릴 수 있다([music_upload/06](../adr/music_upload/06_ai_audio_registration.md) §9).
- `PROCESSING`은 "분석 중"으로 보인다. 실패처럼 보이지 않게 한다(music_upload/06 §17).
- AI 추천을 켜지 않은 아티스트(`GET /api/v1/me/ai-recommendation`의 `isTurnedOn = false`, [13](./13_ai_recommendation_settings.md) §3)의 `PROCESSING` 곡은 AI 추천이 꺼져 있어서 서버가 새 분석 요청을 보내지 않는다. 이 곡은 "분석 중"만 보이지 말고 기다리는 이유(예: "AI 추천이 꺼져 있어 분석을 기다리고 있어요")를 함께 보이고, 위의 5초 자동 갱신을 시작하지 않는다. 켜면 서버가 다음 시도부터 분석 요청을 다시 보낸다([music_upload/06](../adr/music_upload/06_ai_audio_registration.md) §6, §19 NSU-201 인수 기준 (d)). 다만 서버의 AI 등록 기능(`music.ai-registration.enabled`)이 켜져 있고 계정이 `ACTIVE`일 때만이다(06 §1, §10). 그 조건이 맞지 않으면 추천을 켜도 분석이 시작되지 않아 "분석 중"이 이어질 수 있다. 켠 뒤에는 위의 "분석 중"과 5초 자동 갱신이 그대로 적용된다. 예외가 둘 있다.
  - `rights.isSuspended = true`인 곡과 `rights.basis = DEMO_SEED`인 곡은 AI 추천을 켜도 서버가 보내지 않는다(§1.1의 추천 후보 조건 1·2, music_upload/06 §6). 그래서 위의 "AI 추천이 꺼져 있어 기다린다"는 이유를 이 곡에 쓰지 않는다. 권리 중단 곡은 아래의 "재생 중단" 표시를 따르고, `DEMO_SEED` 곡은 분석 대상이 아닌 시연용 곡이라는 이유(예: "시연용 곡이라 분석하지 않아요")를 보인다.
  - 끄기 전에 이미 나간 요청은 끈 뒤에도 끝날 수 있다(music_upload/06 §6 경계). 그 곡은 자동 갱신이 없어도 목록을 다시 읽을 때(화면을 다시 열거나 "새로 고침"을 누를 때) 그때까지 반영된 상태가 보인다. 성공이 반영되면 `ACTIVE`, 최종 실패가 반영되어 곡이 남으면 `FAILED`다. 서버가 처리를 미루면(AI가 입력을 거절했어도 그 뒤 확인에서 AI 추천이 꺼져 있으면 미룬다) `PROCESSING`이 이어지고, 입력 거절로 지운 곡은 `deletedItems`에 보인다. 그래서 `isTurnedOn = false`만 보고 이 곡이 AI 서버로 가지 않았다고 단정하지 않는다.
- 이 API의 응답은 바뀌지 않는다. 화면은 곡 목록과 함께 `GET /api/v1/me/ai-recommendation`으로 켜짐 여부를 읽어 구분한다.
- `FAILED`는 "분석하지 못한 곡이에요. 추천에 나오지 않아요"처럼 보인다. 이 곡은 곡 수 한도의 자리를 차지한다. 곡 삭제(§1.3)로 자리를 비울 수 있다.
- `deletedItems`의 곡은 제목, "분석하지 못해 삭제됨", 지운 날(`deletedAt`), "원본에서 MP3로 다시 내보내 올리거나 다른 파일을 올려 주세요"를 보인다. 음질을 평가하는 표현은 쓰지 않는다(SSOT `AI-040`의 취지). 거절 기간을 화면에 적지 않는다.
- `deletedReason`이 모르는 값이면 제목, "삭제됨", 지운 날만 보인다.
- `rights.isSuspended = true`인 곡은 "재생 중단"으로 보인다.
- 남은 업로드 자리는 3에서 `items` 개수를 뺀 값이다.

### 1.3 곡 삭제

`DELETE /api/v1/me/music/{musicId}`는 호출한 ARTIST의 곡을 삭제한다. 응답은 `204 No Content`이고 본문이 없다. 결정 근거는 [music_upload/09](../adr/music_upload/09_music_delete.md)다.

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 1 | 로그인 | `401 AUTHENTICATION_REQUIRED` |
| 1-1 | 시연 서버(`DEMO`)에서는 허용 목록 계정만 통과([00 §8](./00_conventions.md#8-에러-형식)) | `403 DEMO_WRITE_NOT_ALLOWED` |
| 1-2 | 곡 API 요청 한도(업로드와 같은 `MUSIC`, §2.2). 역할 검사(검사 2)는 이보다 먼저 본다 | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 2 | 역할이 ARTIST. 계정 상태는 보지 않는다 | `403 ACCESS_DENIED` |
| 3 | `musicId` 형식 | `400 INVALID_MUSIC_ID` |
| 4 | 서버에 DB에 쓰는 자리가 있고 같은 아티스트의 다른 곡 쓰기와 그 곡을 바꾸는 다른 쓰기가 끝남(합쳐 대기 상한 3초, 설정값) | `503 MUSIC_DELETE_BUSY` |
| 5 | 호출자가 올린, 삭제하지 않은 곡 | `404 MUSIC_NOT_FOUND` |
| 6 | 곡이 권리 신고로 중단되지 않음 | `409 MUSIC_RIGHTS_SUSPENDED` |

- 본문을 보내지 않는다. `multipart/*` 본문을 보내면 인증보다 먼저 `415`이고, 앱이 받은 `Content-Length`가 64KiB를 넘으면 그보다 먼저 `413 REQUEST_BODY_TOO_LARGE`다(§4, 00 §12). 쿼리 파라미터는 무시한다.
- 형식이 틀린 `musicId`(`400`)도 곡 API 요청 한도를 쓴다. 등록 정보 제출과 같다. EVENT_PARTNER의 `403`은 쓰지 않는다.
- 계정 상태와 실명 본인확인을 보지 않는다. 정지된 아티스트도 `204`다. 탈퇴한 계정의 토큰은 인증 단계에서 `401`이다(§1.2와 같다).
- 처리 상태(`PROCESSING`·`ACTIVE`·`FAILED`)와 권리 근거(`DEMO_SEED` 포함)와 상관없이 지울 수 있다. 분석하지 못한 `FAILED` 곡을 지워 업로드 자리를 비울 수 있다.
- 이미 삭제한 곡(AI가 분석하지 못해 서버가 지운 곡 포함), 없는 곡, 다른 아티스트의 곡은 모두 `404 MUSIC_NOT_FOUND`다. 같은 요청을 다시 보내도 곡의 상태는 같다.
- 권리 신고로 중단된 곡(`rights.isSuspended = true`)은 `409 MUSIC_RIGHTS_SUSPENDED`이고 곡과 서류가 그대로 남는다(2026-12-10 사용자 결정. 분쟁 중인 곡의 삭제와 서류 보존은 NSU-104에서 다시 정한다).
- 운영자의 권리 재개·중단과 겹치면 곡 행 잠금 순서로 정한다. 재개가 먼저 커밋되면 `204`, 삭제가 먼저 중단을 확인하면 `409`다. 곡이 남아 있는데 `404`로 답하지 않는다.
- 삭제하면 그 순간부터 곡은 내 곡 목록(`items`·`deletedItems` 어디에도 없다), 곡 수 한도, 추천 후보, 저장된 추천 결과, 재생 주소 발급(02 §1.2·§2.5·§4.2)에서 빠진다. 같은 파일로 새 곡을 올릴 수 있다(§2.3). 단, 권리 중단 기록이 남은 파일은 올릴 수 없다.
- 곡 행은 지우지 않는다(소프트 삭제). 제목, 권리 신고·동의 기록, 등록 정보, 권리 중단 기록이 남는다. SSOT `AI-038`은 권리검증 이력·동의 기록을 "별도의 법적·운영상 보존정책"에 맡기고, 보관 기간은 NSU-185가 정한다. 서버 안의 `audioRevision`이 1 오르지만(서버 협의 015) 응답에는 없다.
- 원본(모든 revision)·이용허락서·등록증은 삭제 뒤 7일 안에 지운다(`AI-038`, `STORAGE-102`). 커밋 직후 지우고, 실패하거나 서버가 멈추면 삭제한 곡의 파일 정리 작업이 1분 뒤부터 다시 지운다. AI가 분석하지 못해 서버가 지운 곡도 같다. 예외: 권리 중단된 채 운영자가 지운 곡의 이용허락서·등록증은 NSU-104가 정할 때까지 남긴다(2026-12-10 사용자 결정). 지우는 쓰기에서 DB가 표시하고, 그 뒤의 재개로 바뀌지 않는다. 그 곡의 원본은 같은 기한으로 지운다. 삭제한 뒤에 중단한 곡은 서류도 지운다([music_upload/09](../adr/music_upload/09_music_delete.md) §5).
- 곡 저장소를 끈 서버에서도 `204`다. 파일은 저장소를 켤 때 정리 작업이 지운다. 저장소를 끈 동안은 7일 기한을 지키지 못할 수 있어, 운영 서버는 저장소를 켠다.
- 대기 상한(검사 4)은 업로드·등록 정보 제출과 같은 값과 규칙이다(§2.3). `503 MUSIC_DELETE_BUSY`에는 `Retry-After`를 붙이지 않는다. DB 연결을 빌리는 대기는 이 상한에 들지 않고 §2.3 마지막 항목의 규칙을 따른다(공통 `503 SERVER_BUSY`와 `Retry-After: 1`, 00 §8).
- 커밋을 요청한 뒤 결과를 모르면 `500`이다. 실제로 지워졌으면 정리 작업이 파일을 지운다. 다시 보내면 지워졌을 때 `404`, 아니면 `204`다.
- AI 서버에 삭제를 전하는 일은 NSU-242다. 그 전까지 AI 서버는 삭제한 곡의 임베딩을 갖고 있지만, 위처럼 Spring이 추천 결과에서 뺀다.

화면이 할 일:

- [삭제] 전에 "곡을 삭제하면 되돌릴 수 없어요. 추천에서 바로 빠져요."로 확인을 받는다.
- `204`를 받으면 목록(§1.2)을 다시 부른다.
- `404`는 이미 삭제된 것으로 보고 오류를 보이지 않고 목록을 다시 부른다.
- `409 MUSIC_RIGHTS_SUSPENDED`는 "권리 신고로 중단된 곡은 지금 삭제할 수 없어요"라고 안내하고 다시 보내지 않는다. 목록에서 `rights.isSuspended = true`인 곡은 [삭제]를 막거나 같은 문구를 보인다.
- 응답을 받지 못했거나 `5xx`(`503 MUSIC_DELETE_BUSY`·`503 SERVER_BUSY` 포함)를 받으면 같은 요청을 다시 보낸다. 간격을 늘려 가며(1초, 2초, 4초) 3번까지만 보낸다.
- `429 TOO_MANY_REQUESTS`는 `Retry-After`가 지난 뒤 다시 보낸다.
- `deletedItems`의 곡에는 [삭제]를 두지 않는다(이미 지운 곡이다).

## 2. 곡 업로드

```mermaid
sequenceDiagram
    autonumber
    actor A as ARTIST 화면
    participant S as Spring (곡 API)
    participant T as 임시 파일
    participant B as S3 비공개 버킷
    participant D as DB

    A->>S: POST /api/v1/me/music (음원, 제목, 커버곡 여부, 직접 작사·작곡 여부, 제3자 권리 여부, 신탁 여부, 권리 확인·이용 동의와 문구 버전, 이용허락서)
    S->>S: 인증·역할·계정 상태, 입력 칸 검사
    S->>T: 음원과 이용허락서를 임시 파일로 받음 (파일마다 10MiB 상한)
    S->>T: 임시 파일을 다시 읽어 SHA-256, 형식 판별, 프레임으로 길이 측정, 이용허락서 형식 판별 (결과는 §2.2 순서로 보고)
    S->>D: 같은 파일의 기존 곡·권리 중단 기록·AI 거절 기록 확인, 곡 수 확인 (아티스트 단위 잠금)
    alt 중단 기록·AI 거절 기록·곡 수·형식·길이·서류 검사 실패
        S-->>A: 400, 409 또는 413
    else 통과
        S->>B: 원본 저장 (private/ai-samples/...), 이용허락서 저장 (private/rights-evidence/...)
        S->>D: 곡, revision 1, 이용허락서 정보 저장 후 커밋
        S-->>A: 201 + 곡 (DECLARED, PROCESSING)
    end
    Note over S,D: 서버는 서류의 진위·허락 범위를 판단하지 않는다. AI 임베딩 요청과 ACTIVE 전환은 NSU-63
```

### 2.1 요청

```http
POST /api/v1/me/music
Authorization: Bearer {accessToken}
Content-Type: multipart/form-data; boundary=...
```

| 파트 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `file` | 파일 | O | MP3. 10MiB(10,485,760바이트) 이하. 길이는 §2.2. AAC를 담은 M4A는 서버 협의 013 확정과 AI decoder 변경 뒤 받는다(NSU-190). 그 전에는 `400 UNSUPPORTED_AUDIO_FORMAT`이다 |
| `title` | 문자열 | O | 앞뒤 공백을 지운 뒤 1~100자 |
| `isCover` | 불리언 | O | `true` 또는 `false`. `true`이면 `400 COVER_MUSIC_NOT_ACCEPTED`이고 곡을 만들지 않는다. MVP에서는 커버곡(보호기간이 끝난 원곡을 직접 연주한 곡 포함)을 받지 않는다(2026-11-05 김동엽 결정, SSOT v1.18 초안, 팀 확인 전). 원곡이 신탁된 곡이면 작곡가의 허락서도 재생 근거가 되지 않고, 원곡의 신탁 여부나 보호기간 만료는 서버가 확인할 수 없기 때문이다. 출시 전 신탁단체 협의 뒤 다시 정하며, 그때까지 이 검사를 설정값으로 끄지 않는다 |
| `isOwnComposition` | 불리언 | O | `true` 또는 `false`. `false`이면 `400 THIRD_PARTY_COMPOSITION_NOT_ACCEPTED`이고 곡을 만들지 않는다. MVP에서는 작사·작곡·편곡을 아티스트가 모두 직접 했고 그 권리를 지금도 가진 곡만 받는다(2026-11-05·06 김동엽 결정, SSOT v1.18 초안, 팀 확인 전). 남이 쓴 곡을 부른 곡, 공동 창작곡, 남이 만든 MR·비트·샘플을 쓴 곡, 직접 만들었지만 작사·작곡·편곡 권리를 음악출판사 등에 양도하거나 독점 계약한 곡이 여기에 걸린다. 지금 작사·작곡 권리자가 KOMCA·KOSCAP 회원이면 그 권리자의 이용허락서도 재생 근거가 되지 않고, 서버는 그 신탁 여부를 확인할 수 없기 때문이다. 출시 전 신탁단체 협의 뒤 다시 정한다 |
| `hasThirdPartyRights` | 불리언 | O | 아티스트 말고 실연·녹음물 권리를 가진 사람이 있으면 `true`. 함께 연주·노래한 사람, 남이 가진 녹음물(Master)이 그렇다. 발매된 Master는 MVP에서 받지 않는다(ADR `music_upload/02` §5·`03`, SSOT v1.19 초안, 팀 확인 전). 이를 막는 발매 음원 검사의 계약은 아직 이 문서에 없다(03 §7 4). 남의 작사·작곡·편곡과 양도·독점계약한 작사·작곡·편곡 권리는 이 값과 상관없이 `isOwnComposition`으로, 커버곡은 `isCover`로 거절한다 |
| `isCollectivelyManaged` | 불리언 | O | `true` 또는 `false`. `true`이면 `400 COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED`이고 곡을 만들지 않는다(2026-11-05 김동엽 결정, SSOT v1.18 초안, 팀 확인 전). 신탁곡은 재생·분석 근거가 없어서, 플랫폼이 출시 전 신탁단체(KOMCA·KOSCAP)와 이용허락·요율을 협의한 뒤에 받는다. 협의가 끝나면 이 검사를 설정값으로 끈다([music_upload/01](../adr/music_upload/01_music_rights_verification.md)) |
| `isRightsWarranted` | 불리언 | O | 권리 확인·이용 동의. `true`만 받는다 |
| `rightsWarrantyVersion` | 문자열 | O | 화면에 보여 준 권리 확인·이용 동의 문구(서식 01의 화면판)의 버전. 지금 버전이어야 한다 |
| `licenseFiles` | 파일, 여러 개 | 조건부 | `hasThirdPartyRights = true`면 1개 이상 필수이고, `false`면 보내지 않는다. 권리자별 이용허락서(서식 02) 또는 같은 범위를 담은 기존 계약서. PDF·JPEG·PNG, 파일당 5MiB(5,242,880바이트) 이하, 최대 5개(설정값). 형식은 파일 내용으로 판별한다 |

- 불리언 파트는 문자열 `true`·`false`로 보낸다. 다른 값과 빠진 파트는 `400 VALIDATION_ERROR`다.
- 불리언에 기본값을 두지 않는다. 화면이 커버곡 여부, 작사·작곡·편곡을 직접 했고 그 권리를 지금도 가지고 있는지, 제3자 권리 여부, 신탁 여부를 아티스트에게 꼭 묻게 하기 위해서다. 모두 아티스트의 자기 신고이며 서버는 사실인지 확인하지 않는다.
- 권리 확인·이용 동의는 서식 01(곡 업로드 권리 확인 및 이용 동의서)의 화면판이다. 아티스트는 곡의 권리 관계를 밝히고, 자기 권리에 대해 플랫폼의 보관·CLAP 분석·추천·EVENT_PARTNER 재생을 허락하며, 제3자 권리가 있으면 그 권리자의 허락을 받았고 확인 내용이 사실과 다르면 책임진다고 확인한다(2026-11-05 결정, `51255b80` 2-1). 문구는 가입 약관처럼 서버 설정의 ID·버전(`<문구 ID>:<버전>`)으로 관리한다([artist-oauth-signup](./artist-oauth-signup.md)).
- 지금 문구는 ID `music-rights-warranty`, 버전 `v1`이다. 서버 설정 `music.rights-warranty.version`(기본값 `music-rights-warranty:v1`, 환경 변수로 덮을 수 있음)과 화면의 상수는 같은 값을 쓴다. 화면은 `rightsWarrantyVersion`에 버전만(`v1`) 보낸다. 서버는 설정의 버전 부분과 비교하고, 요청 값을 그대로 저장한다. 버전을 올리면 설정과 화면을 같은 배포로 바꾼다.
- 화면은 보여 준 문구의 버전을 `rightsWarrantyVersion`으로 보낸다. 서버는 그 버전이 지금 버전인지 확인하고, 보증 시각과 요청에 담긴 버전을 기록한다. 처리 시점의 버전을 대신 기록하면, 문구가 바뀐 뒤 열어 둔 화면에서 옛 문구에 동의한 사람을 새 문구에 동의한 것으로 남기기 때문이다.
- 이용허락서는 `licenseFiles` 이름의 파트를 파일 수만큼 반복해 보낸다.
- 서버는 이용허락서에 적힌 이용 기간을 읽거나 저장하지 않는다. 허락 만료·철회는 권리자나 아티스트가 알려 오면 NSU-104의 즉시 중단 절차로 멈춘다([music_upload/02](../adr/music_upload/02_music_rights_documents.md) 6절).
- **서버는 검증만 한다.** 서버는 동의 문구 버전, 아티스트가 고른 커버곡·직접 작사·작곡·신탁곡 여부(MVP에서 거절, SSOT v1.18 초안, 팀 확인 전), 이용허락서 첨부 여부·개수, 파일 형식·크기만 확인한다. 서류의 진위, 서명한 사람의 권한, 허락 범위는 판단하지 않고 사람이 심사하지도 않는다. 권리 문제는 신고가 오면 NSU-104 절차로 처리한다([music_upload/02](../adr/music_upload/02_music_rights_documents.md)).
- 위 "만"은 권리 검증의 범위다. 이용허락서·등록증 파일에도 SSOT `SEC-118`의 보안 검사(File Type Validation, Malware Scan 등)를 적용한다. Malware Scan은 NSU-89에서 하지 않고 후속 이슈 NSU-194로 붙인다(2026-12-02 사용자 결정, SSOT `SEC-118` v1.28 초안). 붙이는 시점은 허용 목록 밖 사용자가 올릴 수 있게 되기 전과 사람이 서류 원본을 여는 기능을 열기 전 중 먼저 오는 때다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §11.1).
- **곡은 실명 본인확인을 마친 아티스트(`VERIFIED_ARTIST`)만 올린다(2026-11-05 결정).** 침해 신고가 왔을 때 책임을 물을 실명이 남게 하기 위해서다. 본인확인은 NSU-105가 만든다. 시연에서는 PortOne + NHN KCP 테스트 채널로 본인확인한 계정(출처 `SANDBOX`)과, 팀이 시드 스크립트로만 만든 Mock 본인확인 계정이 통과한다([music_upload/02](../adr/music_upload/02_music_rights_documents.md) 7절).
- 파일 이름과 `Content-Type`은 판정에 쓰지 않는다. 형식은 파일 내용으로 판별한다(§2.2).

### 2.2 검사

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 1 | 로그인 | `401 AUTHENTICATION_REQUIRED` |
| 1-1 | 시연 서버(`DEMO`)에서 허용 목록 계정([00 §8](./00_conventions.md#8-에러-형식)) | `403 DEMO_WRITE_NOT_ALLOWED` |
| 1-2 | 곡 API 요청 한도([user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) `MUSIC`, 설정값). 역할 검사(검사 2의 ARTIST)는 이보다 먼저, 계정 `ACTIVE`는 이보다 뒤에 본다(00 §8 요청 한도) | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 2 | 역할이 ARTIST이고 계정이 `ACTIVE` | `403 ACCESS_DENIED` |
| 2-1 | 실명 본인확인을 마침(`VERIFIED_ARTIST`, NSU-105) | `403 IDENTITY_VERIFICATION_REQUIRED` |
| 2-2 | 곡 저장소가 켜져 있고(설정값), 서버에 파일을 받는 자리가 있음(설정값). 기다림 상한은 §2.3 | `503 MUSIC_UPLOAD_UNAVAILABLE` |
| 3 | 파트 검증(§2.1). 아래 순서로 보고 처음 걸린 오류 하나만 준다 | ① 파트 누락·형식 오류는 `400 VALIDATION_ERROR` ② 동의 문구 버전이 지금 버전이 아니면 `400 REQUIRED_TERMS_NOT_AGREED` ③ `isCover = true`이면 `400 COVER_MUSIC_NOT_ACCEPTED`(커버곡, 2026-11-05 김동엽 결정, SSOT v1.18 초안, 팀 확인 전) ④ `isOwnComposition = false`이면 `400 THIRD_PARTY_COMPOSITION_NOT_ACCEPTED`(남의 작사·작곡·편곡이 들어갔거나 그 권리를 양도·독점계약한 곡, SSOT v1.18 초안, 팀 확인 전) ⑤ `isCollectivelyManaged = true`이면 `400 COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED`(신탁곡, 출시 전 협의까지 받지 않음, SSOT v1.18 초안, 팀 확인 전) ⑥ `hasThirdPartyRights = true`인데 이용허락서가 없으면 `400 RIGHTS_LICENSE_REQUIRED` |
| 3-1 | 서버에 DB에 쓰는 자리가 있음(설정값). 기다림 상한은 §2.3 | `503 MUSIC_UPLOAD_UNAVAILABLE` |
| 4 | 같은 파일(SHA-256)로 이미 올린 곡이 있음(§2.3) | 같은 입력이면 `201` + 그 곡, 다른 입력이면 `409 MUSIC_ALREADY_UPLOADED` |
| 5 | 같은 파일(SHA-256)에 권리 중단 기록이 남아 있음(§2.3) | `409 MUSIC_RIGHTS_SUSPENDED` |
| 5-1 | AI가 분석하지 못해 지운 같은 파일(SHA-256)의 곡이 7일(설정값) 안에 있음(§2.3) | `409 MUSIC_AUDIO_REJECTED` |
| 6 | 삭제하지 않은 곡이 이미 3개 | `409 MUSIC_LIMIT_EXCEEDED` |
| 7 | 형식: MP3(M4A는 NSU-190 전까지 이 오류) | `400 UNSUPPORTED_AUDIO_FORMAT` |
| 8 | 길이 | `400 AUDIO_DURATION_OUT_OF_RANGE` |
| 9 | 이용허락서 형식: PDF·JPEG·PNG, 파일당 5MiB 이하 | `400 UNSUPPORTED_LICENSE_FORMAT`, `413 LICENSE_TOO_LARGE` |

- 시연 서버(`DEMO`)에서는 허용 목록에 있는 팀 계정만 올린다(`403 DEMO_WRITE_NOT_ALLOWED`, NSU-158). 시연 본인확인(`SANDBOX`)은 이름을 저장하지 않아, 업로더를 특정하는 것은 이 허용 목록이다. 검사 순서는 위 표의 1-1(인증 바로 다음)이고, 오류는 00 §8의 공통 오류다([identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md)). 이 검사가 없는 버전의 업로드 API는 외부에서 접속할 수 있는 서버에 배포하지 않는다([music_upload/02](../adr/music_upload/02_music_rights_documents.md) 7절).

- **크기**: 10MiB를 넘으면 서버가 파일을 다 받기 전에 끊는다. 응답은 `413`이고 본문은 Spring 표준 `ProblemDetail`이다(ADR-007 §4.4). 화면은 상태 코드로 분기한다. 이 검사는 검사 3에서 파트를 읽을 때 나온다. 검사 2-2까지는 본문을 읽기 전이라 이보다 먼저이고, 검사 3의 ①~⑥보다는 먼저 나올 수 있다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §8). 요청 전체 상한은 36MiB(설정값)다. 파일 합계 35MiB(음원 10MiB + 이용허락서 5개 × 5MiB)에 텍스트 파트와 multipart 경계 1MiB를 더한 값이다([ADR 00](../adr/music_upload/00_music_upload_validation.md)). 5MiB를 넘는 이용허락서는 `413 LICENSE_TOO_LARGE`(ADR-007 본문)다. 10MiB를 넘는 이용허락서는 음원과 같은 표준 `413`이 먼저 나올 수 있다.
- **형식**: 파일 앞부분의 바이트로 MP3와 MP4 계열을 가린다. 지금은 MP3만 받고 MP4 계열은 모두 `UNSUPPORTED_AUDIO_FORMAT`이다. 아래 M4A 규칙은 NSU-190(서버 협의 013 확정과 AI decoder 변경 뒤)이 M4A를 받을 때 적용한다. M4A는 오디오 트랙의 코덱이 AAC(`mp4a`)인지 보고, `esds`의 AudioSpecificConfig로 AAC 코어가 AAC-LC(객체 유형 2)인지 본다. HE-AAC(5)·HE-AACv2(29)는 그 안의 코어 객체 유형이 2여야 한다. 다음 파일은 형식 오류로 거절한다.
  - 조각난 MP4(`moof`)
  - 오디오 트랙이 2개 이상인 M4A
  - AAC-LC 코어가 아니거나 프레임이 1024샘플이 아닌 AAC(960샘플 구성인 `frameLengthFlag = 1`, 480·512샘플인 AAC-LD·ELD 등)
  - 지원하지 않는 재생 구간 표(edit list, `edts`·`elst`)가 있는 M4A. 구간 반복, 빈 구간(`media_time = -1`), 속도 변경(`media_rate ≠ 1`), 항목 2개 이상, 시작 위치(`media_time`)가 앞쪽 무음 범위를 넘는 것이 그렇다
  - 개수 칸을 믿을 수 없는 M4A: 표의 항목 수 × 항목 크기가 상자 본문 길이와 다르거나, 샘플 수(`stsz`의 `sample_count`, 고정 크기 모드 포함)가 상한(설정값, 기본 8,192)을 넘거나, `stsc`로 센 샘플 수가 `stsz`의 샘플 수와 다른 파일. 1KB 파일이 샘플 수억 개를 주장해 서버 메모리를 다 쓰게 하는 것을 막는다. 상한은 허용 길이 상한(여유 포함) × 지원하는 최대 코어 샘플레이트(96kHz) ÷ 1024보다 크게 잡는다
  - 샘플 표가 가리키지 않는 데이터가 있는 M4A: `mdat`이 2개 이상이거나, 샘플 표(`stsc`·`stco`/`co64`·`stsz`)로 계산한 샘플 범위가 `mdat` 본문을 빈틈·겹침 없이 정확히 채우지 않거나, `moov`·`mdat` 밖의 최상위 상자(`free`·`skip` 등)가 합쳐서 64KiB(설정값)를 넘는 파일. 샘플 표만 앞 70초로 줄이고 `mdat`에 3분을 남기면 재생은 70초여도 원본 파일에는 3분이 들어 있기 때문이다. 크기 합만 비교하면 청크 오프셋을 겹쳐 일부를 비울 수 있어 범위를 직접 계산한다
  - 이 검사로 막지 못하는 경우가 남는다. 샘플 크기를 실제 프레임보다 크게 적어 샘플 안에 여분 바이트를 넣는 경우, 메타데이터(표지 그림 등)나 MP3의 ID3 태그에 숨기는 경우다. 다시 인코딩해야 막을 수 있어, 상용화 전 미디어 작업 서버에서 다시 인코딩한 파일만 내보낸다([music_upload/00](../adr/music_upload/00_music_upload_validation.md))
  - 중간에 샘플레이트가 바뀌는 MP3
  - MPEG Layer III가 아닌 MPEG 오디오(MP2 등), 프레임 사이에 프레임이 아닌 데이터가 있는 MP3(앞의 ID3v2 태그와 끝의 ID3v1 태그만 허용), ID3v2 태그가 상한(설정값)을 넘는 MP3
- **길이**: 파일 머리말에 적힌 길이를 믿지 않고, 실제 오디오 프레임으로 잰다([music_upload/00](../adr/music_upload/00_music_upload_validation.md)).
  - MP3: 모든 프레임의 샘플 수를 정수로 더하고, 첫 Info·Xing 프레임의 LAME 확장 머리말이 온전하면(CRC 일치) 거기 적힌 인코더 지연·끝 패딩(합계 최대 8,190샘플)을 뺀 뒤 샘플레이트로 나눈다. 디코더가 돌려주는 길이와 같게 하기 위해서다. 첫 Xing·Info·VBRI 머리말 프레임은 세지 않는다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §10).
  - M4A(NSU-190): AAC 프레임 수 × 1024 ÷ 코어 샘플레이트로 잰다. 1024샘플 구성(`frameLengthFlag = 0`)만 받고, 코어 샘플레이트는 AudioSpecificConfig에서 읽는다. `mp4a` 상자의 샘플레이트 칸은 쓰지 않는다.
  - M4A의 일관성 검사: 시간 표(`stts` 합 ÷ `mdhd` 시간 단위)로 잰 길이가 프레임으로 잰 길이와 허용 오차(설정값, 기본 1초) 넘게 다르면 형식 오류다. 재생 구간 표가 있으면 항목 1개, 일반 재생만 받고, 그 구간 길이(`segment_duration` ÷ `mvhd` 시간 단위)도 프레임으로 잰 길이와 허용 오차 안이어야 한다. 인코더가 앞쪽 무음 샘플(priming)을 잘라 내려고 넣는 항목이 이 경우다. 플레이어는 재생 구간 표대로 재생해서, 구간을 반복하거나 잘라 내면 프레임 길이와 실제 재생 길이가 달라지기 때문이다.
  - 재생 구간의 시작 위치(`media_time`)는 앞쪽 무음 범위(설정값, 기본 4096샘플) 이하여야 한다. 시작 위치에 구간 길이(미디어 시간 단위로 바꾼 값)를 더한 끝 위치는 샘플 범위(`stts` 합) 안이어야 한다. 70초 파일의 시작 위치를 60초로 옮기고 구간 길이를 70초로 두면, 길이 비교는 통과해도 실제로는 마지막 10초만 재생되기 때문이다.
  - 허용 범위는 설정값이고, SSOT v1.17 `AI-033`의 **56~60초(경계 포함)**다. 2026-10-20 AI 담당이 동의했다(서버 협의 013).
  - Spring의 허용 오차는 0이다. AI가 경계에 두는 여유는 [music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §3(서버 협의 013 보강, 임시)이다.
- 검사 3까지는 파일 내용을 보지 않는다. 파일 내용(SHA-256, 형식, 길이, 이용허락서 형식)은 검사 3 뒤에 서버가 받은 임시 파일을 다시 읽어 한 번에 재고, 결과는 위 순서대로 보고한다. SHA-256도 받은 임시 파일을 다시 읽어 계산한다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §5·§8). 이용허락서 형식(검사 9)은 파일 앞부분의 바이트로 판별하며, 서류의 내용은 읽지 않는다.

### 2.3 같은 파일로 다시 올림

**같은 아티스트가 같은 파일을 다시 올리면 새 곡을 만들지 않는다.** 응답을 받지 못해 다시 보낸 업로드가 곡을 하나 더 만들어 3곡 한도를 차지하지 않게 하기 위해서다. 그래서 이 API는 `Idempotency-Key` 헤더를 받지 않는다. 응답을 잃은 업로드를 다른 탭에서 지운 뒤 재전송이 새 곡을 만드는 경우는 한계로 두고(2026-12-11 사용자 결정, [music_upload/09](../adr/music_upload/09_music_delete.md) Consequences), 시도 단위 식별은 NSU-245에서 정한다.

| 같은 파일(SHA-256)로 이미 올린 곡 | 응답 |
|---|---|
| 없음 | 새 곡을 만든다 |
| 있고, `title`·`isCover`·`isOwnComposition`·`hasThirdPartyRights`·`isCollectivelyManaged`·`rightsWarrantyVersion`과 이용허락서 SHA-256 목록도 같음 | `201` + 그 곡(지금 상태). 새 곡을 만들지 않는다 |
| 있고, 위 값 중 하나라도 다름 | `409 MUSIC_ALREADY_UPLOADED`. 곡은 바뀌지 않는다 |

- 비교 대상은 그 아티스트의 삭제하지 않은 곡이다. 삭제한 곡과 같은 파일은 새 곡으로 올릴 수 있다. 단, 그 파일에 권리 중단 기록이 남아 있으면 올릴 수 없다(아래). AI가 분석하지 못해 지운 파일은 거절 기간(서버 설정, 기본 7일) 동안 올릴 수 없다(아래).
- 다른 아티스트의 곡과는 비교하지 않는다.
- 제목은 앞뒤 공백을 지운 값으로 비교한다.
- 이용허락서는 파일마다 SHA-256을 구해 순서와 상관없는 목록으로 비교한다. 같은 서류로 다시 보낸 재시도만 `201`이고, 새로 받은 사본은 저장하지 않는다(내용이 같기 때문이다). 서류가 하나라도 다르면 `409 MUSIC_ALREADY_UPLOADED`다. 다른 서류를 조용히 버리고 성공으로 응답하지 않기 위해서다.
- 동의 문구 버전(`rightsWarrantyVersion`)도 비교한다. 문구가 바뀐 뒤 같은 파일을 새 버전으로 다시 보내면 `409 MUSIC_ALREADY_UPLOADED`다. `201`로 기존 곡을 돌려주면 곡에 저장된 동의 기록이 아티스트가 방금 동의한 문구와 달라지기 때문이다. 새 문구로 다시 동의하려면 곡을 삭제하고 다시 올린다. 기존 곡의 동의만 갱신하는 경로는 두지 않는다(곡 상태를 바꾸지 않는 원칙).
- 예외: 커밋은 됐지만 응답을 잃은 사이에 동의 문구 버전이 바뀌면, 같은 입력의 재시도는 검사 3②에서 `400 REQUIRED_TERMS_NOT_AGREED`이고, 새 문구로 다시 보내면 `409`다. 이때 화면은 곡이 이미 올라갔을 수 있다고 안내하고, 내 곡 목록(§1.2)에서 확인하게 한다. 문구 버전은 드물게 바뀌므로 검사 순서를 바꾸지 않는다.
- 이미 올린 곡의 이용허락서를 바꾸는 경로는 이 문서에 없다. 원본·서류 교체와 함께 NSU-240에서 정한다.
- 같은 파일을 동시에 두 번 올려도 곡은 하나다. DB가 (아티스트, 파일 SHA-256)의 중복을 막는다. 늦게 온 요청은 먼저 온 요청이 커밋할 때까지 아티스트 단위 잠금에서 기다린 뒤 위 표대로 응답한다. S3에는 잠금 안에서 판정을 마친 뒤에만 저장하므로, 늦게 온 요청은 원본을 저장하지 않는다. 그래도 저장할 때 DB 제약에 걸리면 자기 S3 원본을 지우고 다시 판정한다. 지우지 못한 파일은 NSU-241의 정리 작업이 지운다.
- 곡 수 검사(검사 6)는 아티스트 단위 잠금 안에서 센다. 동시에 올려도 4곡이 되지 않는다.
- 잠금과 중복 확인의 기다림에는 요청마다 상한(설정값, 기본 3초)이 있다. DB에 쓰는 자리(검사 3-1)와 잠금 여러 개를 기다리는 시간, 다시 판정하는 시간을 합친 값이다. 잠금은 같은 아티스트의 곡 쓰기가 잡는 잠금이다. 스키마 변경처럼 이 규칙 밖의 작업이 행을 오래 잡으면 그 기다림은 잠금마다 상한까지만 기다리지만 합은 이 상한에 들지 않고, 한 문장이 10초를 넘으면 `500`이다. 저장하지 않은 원본은 지운다(§2.4). 파일을 받는 자리(검사 2-2)는 본문을 읽기 전에 따로 같은 상한까지 기다린다. 넘으면 곡을 저장하지 않고 `503 MUSIC_UPLOAD_UNAVAILABLE`이다. 먼저 온 요청이 멈춰도 기다리는 요청들이 DB 연결을 붙잡고 있지 않게 하기 위해서다(03 §5.3.1과 같은 방식). 이 `503`에는 `Retry-After`를 붙이지 않는다. DB 연결을 빌리는 대기는 이 상한에 들지 않고 서버 전체의 연결 대기 상한(약 1초)을 따른다. 그 상한을 넘으면 어느 단계에서 넘었든(검사 1-1의 시연 서버 허용 계정 확인, 계정 상태 확인, 저장) 공통 `503 SERVER_BUSY`와 `Retry-After: 1`이다. 등록 정보 제출도 같다(00 §8).

**권리 중단 기록이 남은 파일은 다시 올릴 수 없다.** 중단된 곡을 지우고 같은 파일을 새 곡으로 올리면, 새 곡은 `DECLARED`·중단 아님으로 시작한다. 그러면 정식 재개 절차(NSU-104) 없이 다시 추천·재생된다. 이를 막는다.

- 중단 기록은 (아티스트, 파일 SHA-256)으로 남는다. 곡을 삭제(§1.3)하거나 원본을 교체(NSU-240)해도 지우지 않고, 정식 재개 절차로만 풀린다(NSU-104).
- 업로드는 이 기록을 확인한다(검사 5). 기록이 남아 있으면 `409 MUSIC_RIGHTS_SUSPENDED`이고 곡을 만들지 않는다.
- 기록은 NSU-104가 만든다. NSU-89는 기록을 읽는 창구만 두고, NSU-104 전에는 "기록 없음"을 돌려주는 빈 구현을 쓴다. NSU-104 전에는 곡을 중단할 수 없으니 이 값은 사실과 같다(NSU-70의 빈 구현과 같은 방식).
- 삭제하지 않은 중단된 곡과 같은 파일은 검사 4가 먼저 처리한다. 같은 입력이면 그 곡(`rights.isSuspended = true`)을 돌려준다.
- 다른 아티스트가 같은 파일을 올리는 경우는 이 기록으로 막지 않는다. 신고한 진짜 권리자가 자기 파일을 올리는 것까지 막게 되기 때문이다.
- 메타데이터 1바이트만 바꾸거나 다시 인코딩해 SHA-256이 바뀐 파일은 이 기록으로 막지 못한다. 상용화 전 1순위인 오디오 지문 검사로 막는다([music_upload/01](../adr/music_upload/01_music_rights_verification.md)).

**AI가 분석하지 못해 지운 파일은 같은 아티스트가 거절 기간(서버 설정, 기본 7일) 동안 다시 올릴 수 없다.** 같은 파일을 올리면 다시 거절되고 지워지기를 되풀이하기 때문이다([music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §7).

- AI가 파일을 분석할 수 없다고 거절하면 삭제를 켠 서버는 그 곡을 지운다. 지운 곡은 곡 수(검사 6)에 들지 않는다.
- 거절돼도 지우지 않는 곡이 있다: 권리 중단 중인 곡, 시연용 곡, 추천에 쓰는 음원이 이미 있는 곡, 최신이 아닌 revision이 거절된 곡, 거절된 파일의 길이가 56~60초 밖인 곡([music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §5). 이 곡은 남아 있으므로 검사 5-1은 걸리지 않고, 다시 올린 파일은 §2.3대로 처리한다. 곡을 처음 만든 파일이고 나머지 입력도 같으면 검사 4가 그 곡을 `201`로 돌려주고, 입력이 다르면 `409 MUSIC_ALREADY_UPLOADED`다. 화면은 거절을 곧 삭제로 가정하지 않는다.
- 업로드는 그 아티스트가 7일(설정값) 안에 이 이유로 지운 곡을 확인한다(검사 5-1). AI가 거절한 파일과 SHA-256이 같으면 `409 MUSIC_AUDIO_REJECTED`이고 곡을 만들지 않는다.
- 비교하는 파일은 AI가 거절한 파일이다. 곡을 처음 만든 파일이 아니다. 원본을 교체(NSU-240)한 뒤 새 파일이 거절되면 새 파일만 막는다.
- 7일이 지나면 풀린다. 다시 올려 또 거절되면 그때부터 다시 7일이다. 기간은 서버 설정이고 계약 값이 아니다. 응답에 기간을 넣지 않는다.
- 삭제하지 않은 같은 파일의 곡이 있으면 검사 4가 먼저 처리한다.
- 권리 중단 기록이 함께 있으면 검사 5의 `409 MUSIC_RIGHTS_SUSPENDED`가 먼저다.
- 다른 아티스트는 막지 않는다. 권리 중단 기록과 같은 이유다.
- 원본에서 다시 내보낸 파일은 SHA-256이 달라 통과한다.

**화면이 할 일**
- (권장) 올리기 전에 본인확인 상태(`GET /api/v1/me/identity-verification`)를 보고, 본인확인 전이면 [올리기] 버튼을 막는다. Access Token 만료가 가까우면 올리기 직전에 먼저 다시 받는다. 거절될 업로드를 보내지 않아 사용자 시간을 아낀다. 서버는 파일을 읽기 전에 거절해도(`401`·`403`·`429`·`503`) 응답을 전달하지만, 그 응답은 업로드를 다 보낸 뒤에 나온다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §11.2).
- `401`은 기존 흐름대로 토큰을 다시 받은 뒤 같은 입력으로 다시 보낸다.
- 응답을 받기 전에는 다시 보내지 않는다. [올리기] 버튼을 막는다.
- 응답을 받지 못했거나 `5xx`(`503 MUSIC_UPLOAD_UNAVAILABLE`·`503 SERVER_BUSY` 포함)를 받으면 같은 파일과 같은 입력으로 다시 보낸다. 간격을 늘려 가며(1초, 2초, 4초) 3번까지만 보낸다.
- `429 TOO_MANY_REQUESTS`는 `Retry-After`가 지난 뒤 같은 입력으로 다시 보낸다.
- `409 MUSIC_ALREADY_UPLOADED`는 "이미 올린 곡이에요"라고 안내한다.
- `409 MUSIC_RIGHTS_SUSPENDED`는 "권리 신고로 중단된 파일이라 올릴 수 없어요"라고 안내하고 다시 보내지 않는다.
- `409 MUSIC_AUDIO_REJECTED`는 원본에서 다시 내보내거나 다른 파일을 올리라고 안내하고 같은 파일을 다시 보내지 않는다. 차단 기간은 서버 설정이라 화면이 기간을 가정하지 않는다. 음질을 평가하는 표현은 쓰지 않는다(SSOT `AI-040`의 취지).
- `400 REQUIRED_TERMS_NOT_AGREED`는 최신 권리 보증 문구를 다시 보여 주고, 동의를 받은 뒤 그 버전으로 보낸다.

### 2.4 저장

- 원본을 S3 비공개 버킷의 `private/ai-samples/` 아래에 서버가 만든 키로 저장한다(`STORAGE-103`). 아티스트의 파일 이름은 키에 쓰지 않는다.
- `Content-Type`은 판별한 형식(`audio/mpeg`. M4A는 NSU-190 뒤 `audio/mp4`)으로 서버가 정한다. 파일 이름이나 임시 파일 확장자로 추정하지 않는다.
- 저장 순서는 "S3 저장 → DB 커밋"이다(`51255b80` 질문 8). S3 저장은 업로드 트랜잭션 안에서 한다. 이 트랜잭션은 아티스트 잠금을 잡기 전에 시작해 커밋이나 롤백으로 끝난다.
- **업로드 트랜잭션의 수명은 DB가 강제한다.** 업로드 트랜잭션에 PostgreSQL `transaction_timeout`을 2분(설정값)으로 건다. PostgreSQL의 기본값은 0(꺼짐)이라 따로 걸어야 한다. 시간을 넘기면 DB가 세션을 끊어 그 트랜잭션은 커밋될 수 없다. Spring `@Transactional(timeout)`은 SQL을 실행하기 전에만 시간을 확인해 커밋 시각을 보장하지 못하므로, 그것만으로 두지 않는다.
- **S3 원본은 DB에 저장되지 않은 것이 확실할 때만 지운다.** 커밋은 됐는데 응답만 잃었을 때 원본을 지우면, 커밋된 곡이 없는 파일을 가리킨다. 같은 파일로 다시 올려도 §2.3에 따라 그 곡을 돌려줄 뿐이라 복구되지 않는다.

| 실패 | 커밋 | S3 원본 | 응답 |
|---|---|---|---|
| 커밋을 요청하기 전에 난 오류(제약 위반, 잠금 대기 상한, SQL 오류), DB가 커밋을 거절했다고 답함 | 안 됨(확실) | 바로 지운다 | 그 오류의 응답(§2.3·§4). 그 밖은 `500` |
| 커밋을 요청한 뒤 연결이 끊기거나 시간이 초과됨 | 모름 | 지우지 않는다 | `500` |

- "DB가 커밋을 거절했다고 답함"은 DB가 오류로 답했고 그 오류가 롤백을 뜻하는 경우(제약 위반 `23xxx`, 직렬화 실패 `40001`, 교착 `40P01`)만이다. 관리자 종료(`57P01`)·트랜잭션 시간 초과(`25P04`)·완료 상태 모름(`40003`)은 "모름"이다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §6).

- 결과를 모르는 원본과 지우지 못한 원본은 NSU-241의 정리 작업이 지운다. 그 작업은 어떤 revision도 가리키지 않고, S3에 저장된 지 정리 유예(설정값, 기본 1시간)가 지난 키만 지운다. 어떤 곡도 가리키지 않는 등록증·이용허락서도 같은 방식으로 지운다(§3.2). NSU-241 전까지 이 파일은 남는다. 삭제한 곡이 가리키는 원본·서류는 삭제 사유와 상관없이 삭제한 곡의 파일 정리가 삭제 뒤 7일 안에 지운다(§1.3, [music_upload/09](../adr/music_upload/09_music_delete.md) §5).
- 정리 유예는 `transaction_timeout`보다 충분히 길어야 한다. 그렇지 않으면 설정 오류로 서버 시작을 막는다(NSU-241). 원본은 트랜잭션이 시작된 뒤에 저장되므로, 유예가 지난 원본을 만든 트랜잭션은 이미 끝났다. 커밋됐으면 revision이 보이고, 커밋되지 않았으면 다시는 커밋될 수 없다. 그래서 정리 작업이 아직 커밋되지 않은 원본을 지우는 일이 없다.
- 화면은 `500`을 받으면 §2.3대로 같은 파일로 다시 보낸다. 커밋이 됐다면 그 곡(`201`)을 받고, 원본도 남아 있다. 커밋이 안 됐다면 새 곡이 생기고, 앞의 원본은 NSU-241의 정리 작업이 지운다.
- 곡, revision 1(`PROCESSING`), 파일 SHA-256, 측정한 길이, 제3자 권리 여부, 동의 시각과 동의 문구 버전(요청 값), 이용허락서마다 S3 키·형식·크기·SHA-256을 저장한다.
- **이용허락서도 원본과 같은 규칙으로 저장한다.** S3 비공개 버킷의 `private/rights-evidence/` 아래에 서버가 만든 키로, 같은 업로드 트랜잭션 안에서 저장한다(`STORAGE-102`). `Content-Type`은 판별한 형식으로 서버가 정한다. 커밋을 요청하기 전에 실패하거나 DB가 커밋을 거절하면 바로 지우고, 결과를 모르면 남겨 NSU-241의 정리 작업이 지운다(위 표와 같다). 열람 API는 없고, IAM 권한은 등록증과 같다(§3.2). 곡을 삭제하면 원본과 같은 주기(7일 이내, `AI-038`)로 지운다(§1.3).
- 응답은 `201 Created`이고 본문은 곡(§1.1)이다.

## 3. 저작권 등록 정보 제출

**한국저작권위원회 등록부와 대조해 통과하면 곡에 "등록정보 일치"(`rights.isRegistrationMatched = true`)를 기록한다. 권리 근거는 `DECLARED` 그대로다.** 등록부에는 음원이 없어서, 올린 파일이 그 등록 저작물인지는 이 대조로 알 수 없기 때문이다. 대조는 서버가 등록부를 조회해 한다. 시연 서버는 서버 설정에 적힌 시연용 가상 등록부(등록번호 1건)를 조회하고, 한국저작권위원회 등록정보 OpenAPI 실연동은 NSU-195다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §9). 사람이 서류를 심사하지 않는다([music_upload/01](../adr/music_upload/01_music_rights_verification.md)).

```mermaid
sequenceDiagram
    autonumber
    actor A as ARTIST 화면
    participant S as Spring (곡 API)
    participant I as 본인확인 기록 (NSU-105)
    participant R as 등록부 (시연: 가상 등록부, NSU-195 뒤: 등록정보 OpenAPI)
    participant B as S3 비공개 버킷
    participant D as DB

    A->>S: PUT .../copyright-registration (등록번호, 등록증 파일)
    S->>D: 내 곡인지, 중단된 곡인지, 등록번호를 내 다른 곡이 쓰는지
    S->>I: 본인확인 이름 조회
    S->>R: 등록번호로 조회 (시간 제한)
    alt 조회 실패·시간 초과
        S-->>A: 503 COPYRIGHT_REGISTRY_UNAVAILABLE
    else 번호·분류·제호·이름 중 하나라도 다름
        S-->>A: 400 COPYRIGHT_REGISTRATION_MISMATCH (곡은 그대로)
    else 모두 일치
        S->>B: 등록증 저장 (private/rights-evidence/...)
        S->>D: 등록정보 일치, 등록번호, 대조 시각, 대조에 쓴 본인확인 기록 저장
        S-->>A: 200 + 곡 (등록정보 일치, 근거는 DECLARED)
    end
```

### 3.1 요청

```http
PUT /api/v1/me/music/{musicId}/copyright-registration
Authorization: Bearer {accessToken}
Content-Type: multipart/form-data; boundary=...
```

| 파트 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `registrationNumber` | 문자열 | O | 한국저작권위원회 저작권 등록번호. 앞뒤 공백을 지운 뒤 1~30자. 정확한 형식은 OpenAPI 활용 신청 뒤 확정한다 |
| `certificate` | 파일 | O | 등록증. PDF·JPEG·PNG, 5MiB(5,242,880바이트) 이하. 형식은 파일 내용으로 판별한다 |

### 3.2 판정

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 1 | 로그인 | `401 AUTHENTICATION_REQUIRED` |
| 1-1 | 시연 서버(`DEMO`)에서 허용 목록 계정([00 §8](./00_conventions.md#8-에러-형식)) | `403 DEMO_WRITE_NOT_ALLOWED` |
| 1-2 | 곡 API 요청 한도(업로드와 같은 `MUSIC`, §2.2) | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 2 | 역할이 ARTIST이고 계정이 `ACTIVE` | `403 ACCESS_DENIED` |
| 3 | `musicId` 형식 | `400 INVALID_MUSIC_ID` |
| 4 | 호출자가 올린, 삭제하지 않은 곡 | `404 MUSIC_NOT_FOUND` |
| 4-1 | 서버에 파일을 받는 자리가 있음(업로드와 같은 자리, 설정값) | `503 COPYRIGHT_REGISTRATION_BUSY` |
| 5 | 파트 검증(§3.1) | `400 VALIDATION_ERROR` |
| 6 | 실명 본인확인을 마침(NSU-105) | `403 IDENTITY_VERIFICATION_REQUIRED` |
| 6-1 | 본인확인 이름이 있음. 출처가 `SANDBOX`인 본인확인은 이름을 저장하지 않는다 | `403 IDENTITY_NAME_UNAVAILABLE` |
| 7 | 곡이 중단되지 않음 | `409 MUSIC_RIGHTS_SUSPENDED` |
| 8 | 등록증이 PDF·JPEG·PNG이고 5MiB 이하 | `400 UNSUPPORTED_CERTIFICATE_FORMAT`, `413 CERTIFICATE_TOO_LARGE` |
| 9 | 그 등록번호를 내 다른 곡이 쓰지 않음 | `409 COPYRIGHT_REGISTRATION_ALREADY_USED` |
| 10 | 요청 제한(사용자당 1시간 10회, 설정값) | `429 TOO_MANY_REQUESTS`, `Retry-After` |
| 11 | 등록부 조회(시연 서버는 가상 등록부. 등록부가 설정되지 않은 서버는 조회하지 않음) | `503 COPYRIGHT_REGISTRY_UNAVAILABLE` |
| 12 | 등록부와 대조 | `400 COPYRIGHT_REGISTRATION_MISMATCH` |
| 13 | 서버에 DB에 쓰는 자리가 있음(설정값). 저장할 때 4·7·9를 다시 확인한다 | `503 COPYRIGHT_REGISTRATION_BUSY`. 다시 확인에서 걸리면 그 검사의 오류 |

**대조 기준 (검사 12)** — 모두 맞아야 통과한다.

| 항목 | 기준 |
|---|---|
| 등록번호 | 등록부에 있다 |
| 저작물 분류 | 음악이다 |
| 제호 | 곡 `title`과 같다. 양쪽을 NFC로 정규화하고, 앞뒤 공백을 지우고, 이어진 공백은 하나로 보고, 영문 대소문자는 구분하지 않는다 |
| 저작자·권리자 | 그중 한 명의 이름이 아티스트의 본인확인 이름과 같다. 양쪽을 NFC로 정규화하고, 공백은 무시한다 |

- **대조가 확인하는 범위**: "본인확인 이름이 등록부의 저작자·권리자 중 한 명의 이름과 같고, 그 제호로 등록된 번호를 냈다"까지다. 이름이 같은 다른 사람이 등록부를 이름으로 검색해 남의 등록번호를 내도 통과하고, 등록 저작자가 자기 번호를 남의 음원에 붙여도 통과한다. 그래서 통과해도 `rights.basis`와 `VERIFIED_ARTIST`를 바꾸지 않는다. Trust Profile의 `COPYRIGHT`는 "등록부 저작자·권리자와 실명 일치"라는 정보로만 쓴다(01 §4.3). 음원과 등록 저작물을 잇는 확인 방법은 상용화 전에 정한다(오디오 지문 검사 등).
- 시연 서버의 대조는 시연용 가상 등록부(등록번호 1건, 서버 설정)와 가상 이름으로 만든 Mock 본인확인 시드 계정으로 한다(2026-12-02 사용자 결정. 2026-11-05의 "팀원 실명과 팀원 등록곡"을 대체한다). 팀원의 실명이나 실제 등록증을 쓰지 않는다. 가상 등록부는 서버 설정으로만 켜고, 임의의 이름이나 등록부 값을 요청으로 받는 경로는 없다. 대조 결과는 곡의 `rights.registrySource = DEMO`와 Trust Profile `COPYRIGHT`의 `provider = DEMO`로 알린다. 가상 등록번호는 `DEMO-`로 시작해 실제 등록번호와 겹치지 않는다. `SANDBOX` 본인확인은 이름을 저장하지 않으므로 등록 정보를 내면 `403 IDENTITY_NAME_UNAVAILABLE`이다. 본인확인을 다시 해도 풀리지 않으므로 `IDENTITY_VERIFICATION_REQUIRED`와 구분한다(NSU-105 ADR `identity_verification/00`). 대조에 쓴 본인확인 기록을 가리켜 남긴다. 출처(`MOCK`·`SANDBOX`)는 그 기록에 있고, 그 기록은 탈퇴 파기(NSU-167) 말고는 고치거나 지우지 않는다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §4). 시연 데이터(테스트 본인확인으로 받은 등록정보 일치와 등록증)는 운영으로 옮기지 않는다(NSU-105, [identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "운영 단계").
- 예명으로 등록한 곡은 본인확인 이름과 달라 통과하지 못한다. 그 곡은 등록정보 일치를 받지 못한다.
- **공동 저작자·권리자**: 같은 등록번호를 여러 아티스트가 각자 낼 수 있다. 제출자마다 따로 대조하고, 등록부의 저작자·권리자 중에 자기 본인확인 이름이 있어야 통과한다. 등록번호를 플랫폼 전체에서 한 곡에만 쓰게 하면 공동 권리자가 막히고, 먼저 낸 사람이 번호를 차지할 수 있기 때문이다. 한 아티스트는 한 등록번호를 곡 하나에만 쓴다(검사 9).
- 커버곡은 MVP에서 업로드를 받지 않는다(§2.1 `isCover`). 출시 전 신탁단체 협의 뒤 다시 정한다.
- **OpenAPI 응답은 신뢰하지 않는 입력으로 다룬다(NSU-195에서 실연동할 때).** 필드가 빠졌거나 형식이 다르면 대조하지 않고 `503`으로 응답하며 서버 로그를 남긴다. `503`의 `message`에 외부 응답 원문을 넣지 않는다(02 §5와 같다).
- 요청 제한은 외부 API를 부르기 직전에 센다(검사 10). 형식이 틀린 요청은 세지 않는다. 카운터는 02 §2.5와 같은 방식이다(Redis 1분 고정 창 대신 1시간 고정 창, Redis에 접속할 수 없으면 서버 메모리 카운터). 이 한도는 검사 1-2의 곡 API 요청 한도와 따로 센다.
  - 10회는 Redis가 정상일 때의 한도다. Redis 장애가 있는 창에서는 서버 프로세스마다 메모리 10회가 더 허용되고, 장애 중 서버를 다시 시작하면 시작할 때마다 10회가 더 생긴다(서버 1대, 재시작 없음이면 최대 20회). 받아들인 이유는 [music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §9에 있다.

**결과**

- 통과하면 등록증을 S3 비공개 버킷의 `private/rights-evidence/` 아래에, 서버가 요청마다 새로 만든 키로 저장한다(`STORAGE-102`). 덮어쓰지 않는다. `Content-Type`은 판별한 형식(`application/pdf`·`image/jpeg`·`image/png`)으로 서버가 정한다. 그리고 `rights.isRegistrationMatched`를 `true`로 바꾼다. `rights.basis`는 바꾸지 않는다. 등록번호, 대조 시각, 대조에 쓴 본인확인 기록(출처 포함), 대조한 등록부(`rights.registrySource`)를 함께 남긴다. 응답은 `200`과 곡(§1.1)이다.
- 실패하면 곡은 바뀌지 않는다. 등록증도 저장하지 않는다.
- **등록증 저장도 §2.4와 같은 규칙을 따른다.** 트랜잭션은 등록부 조회가 끝난 뒤 시작한다. 외부 응답을 기다리는 동안 DB 연결을 잡지 않기 위해서다. 이 트랜잭션에도 `transaction_timeout`을 걸고, 등록증은 그 안에서 저장한다. 커밋을 요청하기 전에 실패했거나 DB가 커밋을 거절하면 등록증을 바로 지운다. 결과를 모르면 남기고 NSU-241의 정리 작업이 지운다.
- **저장할 때 검사 4·7·9를 다시 본다.** 조회하는 동안 곡이 삭제·중단되거나 등록번호가 쓰였을 수 있기 때문이다. 저장은 업로드와 같은 아티스트 단위 잠금 안에서 한다. 잠금 대기가 상한(설정값, 기본 3초)을 넘으면 등록 정보를 저장하지 않고 `503 COPYRIGHT_REGISTRATION_BUSY`다. `Retry-After`는 붙이지 않는다. 규칙 밖 작업과의 누적 대기는 §2.3과 같다.
- **등록번호 중복은 저장할 때 DB가 막는다.** 검사 9는 외부 API를 부르기 전에 빨리 거절하려는 사전 검사다. 같은 아티스트가 제목이 같은 두 곡에 같은 등록번호를 동시에 내면 둘 다 검사 9를 통과할 수 있다. 그래서 (아티스트, 등록번호)에 삭제하지 않은 곡만 대상으로 하는 부분 유니크 인덱스를 둔다. 저장할 때 이 제약에 걸리면 `409 COPYRIGHT_REGISTRATION_ALREADY_USED`이고, 롤백이 확실하므로 저장한 등록증을 바로 지운다.
- 이미 등록정보가 일치한 곡에 다른 등록번호를 내면 새로 대조한다. 통과하면 새 등록 정보로 바꾸고, 커밋이 끝난 뒤 이전 등록증을 지운다. 커밋 전에 지우면 커밋이 실패했을 때 DB가 지워진 등록증을 가리키기 때문이다. 지우지 못하면 NSU-241의 정리 작업이 지운다. 대조에 실패하면 이전 등록 정보가 그대로 남는다.
- **같은 요청을 다시 보내면 새 제출로 처리한다.** 대조를 다시 하고(검사 10의 횟수를 쓴다), 통과하면 등록증을 새 키로 저장하고 커밋 뒤 이전 등록증을 지운다. 응답은 처음과 같은 `200`과 곡이다. 등록번호·등록증이 같아도 비교해 건너뛰지 않는다. 그사이 등록부나 본인확인 기록이 바뀌었을 수 있고, 같은 요청의 재시도는 드물기 때문이다.
- **화면이 할 일**: 응답을 받지 못했거나 `5xx`(`503 COPYRIGHT_REGISTRATION_BUSY` 포함)를 받아도 자동으로 다시 보내지 않고, 사용자가 다시 내게 한다. 다시 낼 때마다 검사 10의 횟수를 쓰기 때문이다. 다시 내도 곡의 결과는 같다.
- NSU-241의 정리 작업은 어떤 곡도 가리키지 않고 정리 유예가 지난 `private/rights-evidence/` 키도 지운다. 등록증과 이용허락서에는 실명·서명 같은 개인정보가 있어, 연결이 끊긴 파일을 기한 없이 남기지 않기 위해서다. 유예는 이 트랜잭션의 `transaction_timeout`보다도 길어야 한다.
- 등록증 파일은 열람 API를 두지 않는다. 권리 분쟁(NSU-104)에 대비해 보관만 한다. 곡을 삭제하면 원본과 같은 주기(7일 이내, `AI-038`)로 지운다(§1.3).
- IAM 권한은 경로가 아니라 주체(역할) 단위로 준다. Spring 역할은 `private/rights-evidence/`에 저장·삭제(`PutObject`·`DeleteObject`)만 갖고 읽기(`GetObject`)는 갖지 않는다. 그래서 재생 주소(서명 URL)를 잘못 만들어도 등록증은 읽히지 않는다. AI 서버 역할은 이 경로에 아무 권한이 없다. 분쟁 때 열람은 운영 담당 역할로 따로 한다(NSU-104).

## 4. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. 표준 `413`(10MiB 초과)만 Spring 표준 `ProblemDetail`이다(ADR-007 §4.4). 업로드(`POST`)와 등록 정보 제출(`PUT`)이 아닌 요청에 `multipart/*` 본문을 보내면 본문을 읽기 전에 `415`(Spring 표준 `ProblemDetail`)다(00 §12). 같은 경로의 목록 조회(`GET`)와 곡 삭제(`DELETE`)도 그렇다. 앱이 받은 `Content-Length`가 64KiB를 넘으면 `413 REQUEST_BODY_TOO_LARGE`가 먼저다(00 §12).

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| EVENT_PARTNER가 호출함. 업로드·등록 정보 제출에서 계정이 `ACTIVE`가 아님(목록 조회와 삭제는 계정 상태를 보지 않는다, §1.2·§1.3) | 403 | `ACCESS_DENIED` |
| `musicId`가 UUID 형식이 아님 | 400 | `INVALID_MUSIC_ID` |
| 파트가 빠짐, 불리언이 아닌 값, 제목 길이, `isRightsWarranted = false`, 등록번호 길이, `hasThirdPartyRights = false`인데 이용허락서를 보냄, 이용허락서 6개 이상. 파트 종류가 틀림(파일 파트를 텍스트로 보내거나 그 반대), 반복할 수 없는 파트를 두 번 보냄, 계약에 없는 파트. 파트 21개 이상, 파트 머리말 2KiB 초과, 텍스트 파트 합계 64KiB 초과, 텍스트 파트가 올바른 UTF-8이 아님, multipart 본문을 읽을 수 없음(경계 오류, 파일 이름의 제어 문자, 잘못 인코딩된 `Content-Disposition` 등) | 400 | `VALIDATION_ERROR` |
| MP3가 아님(M4A는 NSU-190 전까지 이 오류). MPEG Layer III가 아님, 샘플레이트가 바뀌는 MP3, 프레임 사이에 프레임이 아닌 데이터가 있는 MP3. NSU-190 뒤의 M4A: 조각난 MP4, 오디오 트랙 2개 이상, AAC-LC 코어가 아니거나 1024샘플 프레임이 아닌 AAC, 지원하지 않는 재생 구간 표(edit list), 개수 칸이 상한을 넘거나 서로 맞지 않음, 샘플 표가 가리키지 않는 데이터, 프레임으로 잰 길이와 시간 표·재생 구간이 허용 오차 넘게 다름 | 400 | `UNSUPPORTED_AUDIO_FORMAT` |
| 권리 확인·이용 동의 문구 버전이 지금 버전이 아님 | 400 | `REQUIRED_TERMS_NOT_AGREED` |
| `hasThirdPartyRights = true`인데 이용허락서가 없음 | 400 | `RIGHTS_LICENSE_REQUIRED` |
| `isCover = true`(커버곡, MVP에서 받지 않음) | 400 | `COVER_MUSIC_NOT_ACCEPTED` |
| `isOwnComposition = false`(남의 작사·작곡·편곡, 또는 그 권리를 양도·독점계약함. MVP에서 받지 않음) | 400 | `THIRD_PARTY_COMPOSITION_NOT_ACCEPTED` |
| `isCollectivelyManaged = true`(신탁곡, 신탁단체 협의 전) | 400 | `COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED` |
| 이용허락서가 PDF·JPEG·PNG가 아님 | 400 | `UNSUPPORTED_LICENSE_FORMAT` |
| 길이가 허용 범위 밖 | 400 | `AUDIO_DURATION_OUT_OF_RANGE` |
| 등록증이 PDF·JPEG·PNG가 아님 | 400 | `UNSUPPORTED_CERTIFICATE_FORMAT` |
| 등록부와 대조 실패(§3.2) | 400 | `COPYRIGHT_REGISTRATION_MISMATCH` |
| 실명 본인확인을 하지 않고 곡을 올리거나 등록 정보를 냄 | 403 | `IDENTITY_VERIFICATION_REQUIRED` |
| 본인확인 출처가 `SANDBOX`라 이름이 없는데 등록 정보를 냄 | 403 | `IDENTITY_NAME_UNAVAILABLE` |
| 곡이 없음, 삭제됨, 다른 아티스트의 곡 | 404 | `MUSIC_NOT_FOUND` |
| 같은 파일로 올린 곡이 있는데 다른 입력을 보냄(§2.3) | 409 | `MUSIC_ALREADY_UPLOADED` |
| 삭제하지 않은 곡이 이미 3개 | 409 | `MUSIC_LIMIT_EXCEEDED` |
| 권리 신고로 중단된 곡에 등록 정보를 냄. 권리 중단 기록이 남은 파일을 올림(§2.3). 권리 신고로 중단된 곡을 삭제함(§1.3) | 409 | `MUSIC_RIGHTS_SUSPENDED` |
| AI가 분석하지 못해 7일(설정값) 안에 지운 곡과 같은 파일을 올림(§2.3) | 409 | `MUSIC_AUDIO_REJECTED` |
| 그 등록번호를 내 다른 곡이 쓰고 있음 | 409 | `COPYRIGHT_REGISTRATION_ALREADY_USED` |
| 파일 하나(음원·이용허락서·등록증)가 10MiB를 넘거나 요청 전체가 36MiB를 넘음 | 413 | 없음. Spring 표준 `ProblemDetail` |
| 등록증이 5MiB를 넘음 | 413 | `CERTIFICATE_TOO_LARGE` |
| 이용허락서가 5MiB를 넘음 | 413 | `LICENSE_TOO_LARGE` |
| 곡 API 요청 한도를 넘음(업로드·등록 정보 제출·삭제, 검사 1-2). 등록부 조회 한도(1시간 10회, §3.2 검사 10)를 넘음 | 429 | `TOO_MANY_REQUESTS`, `Retry-After` 헤더 |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |
| 삭제의 쓰기 자리·잠금 대기가 상한을 넘음(§1.3). `Retry-After` 없음. DB 연결 대기 초과는 공통 `SERVER_BUSY`(00 §8) | 503 | `MUSIC_DELETE_BUSY` |
| 등록정보 OpenAPI 조회 실패·시간 초과·응답 형식 오류 | 503 | `COPYRIGHT_REGISTRY_UNAVAILABLE` |
| 업로드의 잠금·중복 확인 대기나 동시 처리 자리 대기가 상한을 넘음(§2.3). 저장소를 쓰지 않게 설정한 서버. `Retry-After` 없음 | 503 | `MUSIC_UPLOAD_UNAVAILABLE` |
| 등록 정보 제출의 잠금 대기나 동시 처리 자리 대기가 상한을 넘음(§3.2). `Retry-After` 없음 | 503 | `COPYRIGHT_REGISTRATION_BUSY` |
| DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함. 업로드·등록 정보 제출·내 곡 목록의 어느 단계든(검사 1-1 포함). `Retry-After: 1`(00 §8) | 503 | `SERVER_BUSY` |

- 다른 아티스트의 곡은 `403`이 아니라 `404`다. 곡 식별자로 다른 아티스트의 곡이 있는지 알아낼 수 없게 하기 위해서다(00 §8).
- 본인확인을 하지 않은 아티스트는 `403 IDENTITY_VERIFICATION_REQUIRED`다. 요청 본문을 고쳐서는 풀리지 않는 선행 조건이라 `400`이 아니다.
- `COPYRIGHT_REGISTRATION_MISMATCH`는 네 기준 중 무엇이 틀렸는지 `code`로 나누지 않는다. `message`에 "제목이 등록부와 달라요"처럼 적을 수 있지만, 클라이언트는 `message`를 파싱하지 않는다(00 §8).

## 5. 테스트 기준

| 대상 | 경우 |
|---|---|
| 역할·상태 | EVENT_PARTNER의 업로드·등록 정보 제출은 `403 ACCESS_DENIED`. `SUSPENDED` 아티스트도 `403` |
| 업로드 자격 | 실명 본인확인을 하지 않은 `ACTIVE` 아티스트의 업로드는 `403 IDENTITY_VERIFICATION_REQUIRED`이고 곡과 파일이 남지 않는다. PortOne 테스트 채널로 본인확인한(`SANDBOX`) 시연 계정과 Mock 본인확인 시드 계정은 통과한다 |
| 파트 | 각 필수 파트를 뺀 요청, 불리언에 `"yes"`, 제목 0자·101자, `isRightsWarranted = false`는 `VALIDATION_ERROR`이며 `ProblemDetail`이 아니다 |
| 동의 문구 버전 | 지금 버전과 다른 `rightsWarrantyVersion`은 `400 REQUIRED_TERMS_NOT_AGREED`이고 곡이 생기지 않는다. 통과한 곡에는 요청에 담긴 버전이 저장된다 |
| 커버곡(2026-11-05 김동엽 결정, SSOT v1.18 초안, 팀 확인 전) | `isCover = true`이면 `400 COVER_MUSIC_NOT_ACCEPTED`이고 곡과 파일이 남지 않는다. 신탁곡이면서 커버곡이면 `400 COVER_MUSIC_NOT_ACCEPTED`가 먼저다 |
| 남의 작곡, 양도·독점계약한 작곡(SSOT v1.18 초안, 팀 확인 전) | `isOwnComposition = false`이면 `400 THIRD_PARTY_COMPOSITION_NOT_ACCEPTED`이고 곡과 파일이 남지 않는다. 커버곡이기도 하면 `COVER_MUSIC_NOT_ACCEPTED`가 먼저다 |
| 신탁곡(SSOT v1.18 초안, 팀 확인 전) | `isCollectivelyManaged = true`이면 `400 COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED`이고 곡과 파일이 남지 않는다. 검사를 끄는 설정에서는 `201`이다 |
| 권리 서류 | `hasThirdPartyRights = true`에 이용허락서가 없으면 `400 RIGHTS_LICENSE_REQUIRED`이고 곡이 생기지 않는다. `false`에 이용허락서를 보내거나 6개를 보내면 `VALIDATION_ERROR`. 확장자만 `.pdf`인 텍스트 파일은 `UNSUPPORTED_LICENSE_FORMAT`. 5MiB 이용허락서는 통과, 1바이트 넘으면 `413 LICENSE_TOO_LARGE`. 통과한 곡의 이용허락서는 `private/rights-evidence/`에 저장되고, 거절된 요청의 이용허락서는 남지 않는다 |
| 서류 내용 | 서명이 없는 빈 서식 PDF도 형식이 맞으면 통과한다. 서버는 서류 내용을 판단하지 않는다 |
| 크기 | 10MiB(10,485,760바이트)는 통과, 1바이트 넘으면 `413`. 등록증 5MiB는 통과, 1바이트 넘으면 `413 CERTIFICATE_TOO_LARGE` |
| 형식 | 확장자를 `.mp3`로 바꾼 WAV·텍스트 파일은 `UNSUPPORTED_AUDIO_FORMAT`. ALAC를 담은 M4A, 조각난 MP4, 오디오 트랙 2개인 M4A, AAC-LD M4A도 같다 |
| 길이 | 허용 범위의 하한·상한과 같은 길이는 통과, 범위 밖은 `AUDIO_DURATION_OUT_OF_RANGE`. CBR·VBR MP3와 ID3 태그가 붙은 MP3를 모두 확인한다 |
| AAC 구성 | HE-AAC·HE-AACv2 M4A도 실제 길이로 잰다. 1024샘플 파일의 `frameLengthFlag`만 1(960샘플)로 고친 M4A는 `UNSUPPORTED_AUDIO_FORMAT`이고 저장되지 않는다 |
| 숨긴 데이터 | 샘플 표가 앞 70초만 가리키고 `mdat`에 3분 데이터가 남은 M4A, 청크 오프셋(`stco`)을 겹치게 고쳐 크기 합은 같지만 `mdat` 일부를 가리키지 않는 M4A, 샘플 범위가 `mdat` 밖으로 나가는 M4A, `mdat`이 2개인 M4A, 최상위 `free` 상자가 64KiB를 넘는 M4A는 `UNSUPPORTED_AUDIO_FORMAT`이고 저장되지 않는다. FFmpeg·Apple 인코더로 만든 정상 M4A는 통과한다 |
| 재생 구간 표 | 70초 AAC를 두 번 재생하는 edit list(재생 약 140초), 빈 구간이 있는 edit list, 3분 AAC를 70초만 재생하게 자른 edit list, 항목 2개짜리 edit list, 구간 길이는 70초로 두고 시작 위치(`media_time`)만 60초로 옮긴 edit list는 모두 `UNSUPPORTED_AUDIO_FORMAT`이고 저장되지 않는다. 앞쪽 무음 샘플(2112샘플)만 잘라 내는 항목 1개짜리 edit list는 통과한다 |
| 개수 칸 | `stsz` 고정 크기 모드의 `sample_count = 2^31−1`, `stsc`의 `samples_per_chunk = 2^31−1`인 1KB M4A는 큰 메모리 할당 없이 바로 `UNSUPPORTED_AUDIO_FORMAT`이다. 항목 수 × 항목 크기가 상자 본문과 다른 표, `stsc`로 센 샘플 수와 `stsz` 샘플 수가 다른 파일도 같다 |
| 헤더 위조 | `mvhd` 길이를 58초로 고친 3분짜리 M4A는 `AUDIO_DURATION_OUT_OF_RANGE` 또는 `UNSUPPORTED_AUDIO_FORMAT`이며, 저장되지 않는다. Xing 헤더 길이를 고친 3분짜리 MP3도 저장되지 않는다 |
| 다시 올림 | 같은 파일·같은 입력은 `201`과 같은 `musicId`이며 곡은 1개다. 같은 이용허락서로 다시 보내도 서류가 중복 저장되지 않는다. 같은 파일에 제목, `hasThirdPartyRights`, 이용허락서, 동의 문구 버전 중 하나라도 다르면 `409 MUSIC_ALREADY_UPLOADED`이고 새 서류는 남지 않는다. 동의 문구가 바뀐 뒤 같은 파일·같은 입력을 새 버전으로 보내면 `409`이고 기존 곡의 동의 기록은 그대로다. 곡을 삭제한 뒤 같은 파일은 새 곡으로 `201` |
| 중단 기록 | 중단 기록 창구가 그 (아티스트, SHA-256)에 기록이 있다고 답하면 `409 MUSIC_RIGHTS_SUSPENDED`이고 곡과 S3 원본이 남지 않는다. 같은 파일을 다른 아티스트가 올리면 `201`. 빈 구현(NSU-104 전)에서는 곡을 삭제한 뒤 같은 파일이 `201` |
| AI 거절 기록(검사 5-1) | AI가 거절해 지운 곡과 같은 파일을 7일 안에 올리면 `409 MUSIC_AUDIO_REJECTED`이고 곡과 S3 원본이 생기지 않는다. 7일이 지나면(설정을 짧게) `201`. 다른 아티스트는 `201`. 권리 중단 기록이 함께 있으면 `409 MUSIC_RIGHTS_SUSPENDED`. 원본 교체 뒤 새 파일이 거절됐으면 거절한 파일만 `409`이고 처음 파일은 `201`. 입력 거절이 아닌 이유로 `FAILED`가 된 파일은 막지 않는다 |
| 동시 업로드 | 같은 파일을 동시에 두 번 보내면 곡은 1개이고 두 응답 모두 `201`과 같은 `musicId`다. 곡이 2개인 아티스트가 다른 파일 두 개를 동시에 보내면 하나는 `201`, 하나는 `409 MUSIC_LIMIT_EXCEEDED`다. 어느 경우도 `500`이 아니다 |
| 곡 수 | 삭제하지 않은 곡 3개(`FAILED` 포함)면 `409 MUSIC_LIMIT_EXCEEDED`. AI 거절로 삭제된 곡은 세지 않는다 |
| 대기 상한 | 먼저 온 업로드의 트랜잭션을 상한보다 오래 붙잡아 두면, 같은 아티스트의 다른 업로드는 상한 안에 `503 MUSIC_UPLOAD_UNAVAILABLE`로 끝나고 DB 연결을 돌려준다. S3에 원본을 쓰지 않는다. DB 연결 풀이 차면 언제 찼든(요청 전부터 찬 경우의 검사 1-1 포함) `500`이 아니라 `503 SERVER_BUSY`와 `Retry-After: 1`이다 |
| 저장 실패 | 커밋을 요청하기 전에 DB 오류가 나면 S3 원본을 지우고 `500`이다. 곡은 없다 |
| 커밋 결과 미상 | 커밋은 됐는데 응답 직전에 연결이 끊긴 경우(커밋 뒤 연결 예외를 던지는 대역)는 `500`이고 S3 원본이 남는다. 같은 파일·같은 입력으로 다시 보내면 `201`과 같은 `musicId`이고, 그 원본을 읽을 수 있다. 커밋 요청 뒤 시간이 초과된 경우도 원본을 지우지 않는다 |
| 트랜잭션 수명 | `transaction_timeout`을 짧게 둔 테스트에서, S3 저장 뒤 시간을 넘긴 업로드 트랜잭션은 커밋되지 않고 곡이 생기지 않는다. 업로드 트랜잭션에 `transaction_timeout`이 걸려 있는지 확인한다 |
| 등록 정보 | 본인확인 전이면 `403 IDENTITY_VERIFICATION_REQUIRED`, 본인확인 출처가 `SANDBOX`이면 `403 IDENTITY_NAME_UNAVAILABLE`. 다른 아티스트의 곡은 `404`. 중단된 곡은 `409`. 내 다른 곡이 쓴 등록번호는 `409 COPYRIGHT_REGISTRATION_ALREADY_USED` |
| 공동 권리자 | 등록부에 함께 오른 공동 저작자 두 명은 같은 등록번호로 각자의 곡에서 통과한다. 먼저 낸 사람이 있어도 다른 아티스트는 `409`가 아니다 |
| 동시 등록번호 제출 | 같은 아티스트가 제목이 같은 두 곡에 같은 등록번호를 동시에 내면, 하나만 `200`이고 다른 하나는 `409 COPYRIGHT_REGISTRATION_ALREADY_USED`다. 진 요청의 등록증은 남지 않는다. 두 요청 모두 외부 API 대조를 통과한 경우로 확인한다 |
| 대조 | 번호 없음, 분류가 음악이 아님, 제호 다름, 저작자·권리자에 본인확인 이름이 없음은 각각 `COPYRIGHT_REGISTRATION_MISMATCH`이고 곡은 `isRegistrationMatched = false`로 남는다. 제호의 앞뒤 공백·대소문자만 다르면 통과 |
| 통과 결과 | 통과하면 `200`이고 `rights.isRegistrationMatched = true`, `rights.basis = DECLARED`다. `VERIFIED`가 되지 않는다 |
| 가상 등록부 | 시연용 가상 등록부를 켠 서버에서 가상 레코드와 네 항목이 맞으면 `200`이고 `rights.registrySource = "DEMO"`다. 그 아티스트의 Trust Profile에는 `COPYRIGHT`·`DEMO`가 생기고, 제출 전에는 없다. 등록 정보 제출은 `rights.basis`를 보지 않으므로 `DEMO_SEED` 곡도 같다. 같은 번호에 다른 제호는 `400 COPYRIGHT_REGISTRATION_MISMATCH`이고 곡은 바뀌지 않는다. 가상 번호가 아닌 번호는 `400 COPYRIGHT_REGISTRATION_MISMATCH`다 |
| 등록부 없음 | 등록부를 설정하지 않은 서버에서는 `503 COPYRIGHT_REGISTRY_UNAVAILABLE`이고 등록증이 저장되지 않는다. 외부 API의 시간 초과·`5xx`·필드가 빠진 응답(NSU-195)도 같고, `message`에 외부 응답 원문이 없다 |
| 요청 제한 | 1시간에 11번째 제출은 `429`와 `Retry-After`. 형식이 틀린 요청(`400`)은 횟수에 들어가지 않는다 |
| 재제출 | 등록정보가 일치한 곡에 다른 등록번호를 내 실패하면 이전 등록 정보가 남는다. 통과하면 새 등록 정보로 바뀌고, 커밋 뒤 이전 등록증이 지워진다 |
| 등록증 저장 실패 | 등록증을 S3에 저장한 뒤 커밋 전에 DB 오류가 나면 등록증이 남지 않는다. 커밋 결과를 모르면 등록증이 남고, 정리 유예가 지나면 NSU-241의 정리 작업이 지운다. 재제출에서 이전 등록증 삭제가 실패해도 NSU-241의 정리 작업이 지운다 |
| 본인확인 출처 | Mock 본인확인으로 통과한 곡은 대조에 쓴 본인확인 기록을 가리키고, 그 기록의 출처가 `MOCK`이며, 곡의 `rights.registrySource`는 대조한 등록부다. 다른 아티스트의 본인확인 기록은 가리킬 수 없다(DB가 거절) |
| 곡 API 요청 한도 | 업로드·등록 정보 제출이 `MUSIC` 한도를 넘으면 `429`와 `Retry-After`. EVENT_PARTNER의 요청(`403`)은 세지 않는다 |
| 업로드 밖 multipart | 업로드가 아닌 경로(공개 `GET`, OAuth 콜백 포함)에 chunked multipart를 보내면 인증보다 먼저 `415`이고, 임시 파일이 생기지 않으며 파트로 파싱하지 않는다 |
| 본문 전 거절 | 본인확인 전 아티스트의 업로드는 `403 IDENTITY_VERIFICATION_REQUIRED`이고 임시 파일이 생기지 않는다. 토큰 없는 업로드(`401`)와 한도를 넘은 업로드(`429`)도 같다 |
| 파트 종류 | `title`을 파일로, `file`을 텍스트로 보냄, `title` 두 번, 계약에 없는 파트는 `400 VALIDATION_ERROR`이고 `500`이 아니다. 쿼리 문자열 `?title=x`는 무시된다 |
| multipart 상한 | 파트 21개, 파트 머리말 2KiB 초과, 텍스트 파트 합계 64KiB 초과는 각각 `400 VALIDATION_ERROR`. `filename*`이 잘못 인코딩된 `Content-Disposition`은 `400 VALIDATION_ERROR`. 요청 전체 36MiB 초과는 `413`. 파일 이름에 NUL과 가짜 이메일이 든 파트는 `400`이고 어떤 로그 줄에도 그 이메일이 없다. 임시 디렉터리를 쓸 수 없거나 서버가 저장한 텍스트 파트를 다시 읽지 못하면 `500`이고 메시지 없는 ERROR 한 줄이다 |
| MP3 측정 | 44.1kHz 원본을 정확히 56초·60초로 잘라 LAME으로 인코딩한 MP3는 통과하고(인코더 지연·끝 패딩을 뺀 길이), 원본이 한 프레임 짧거나 길면 `AUDIO_DURATION_OUT_OF_RANGE`. 모노·스테레오, MPEG-1·MPEG-2, CRC 보호를 켠 파일이 모두 같다. 중간에 샘플레이트가 바뀌는 MP3, 프레임 사이에 데이터를 끼운 MP3, MPEG Layer II 파일은 `UNSUPPORTED_AUDIO_FORMAT`. 정상 AAC-LC M4A도 NSU-190 전까지 `UNSUPPORTED_AUDIO_FORMAT` |
| 동시 처리 자리 | 자리가 모두 찬 상태의 업로드는 상한 안에 `503 MUSIC_UPLOAD_UNAVAILABLE`, 등록 정보 제출은 `503 COPYRIGHT_REGISTRATION_BUSY`이고 본문을 파싱하지 않는다 |
| 여러 파일 저장 | 이용허락서 3개 중 두 번째 저장이 실패하면 그 요청이 저장한 파일이 모두 지워지고 곡이 없다. 이미 있는 키로의 저장 거절(`If-None-Match`)은 그 키의 객체를 지우지 않는다 |
| 커밋 결과 분류 | DB가 `57P01`·`25P04`·`40003`으로 답한 커밋은 결과를 모르는 것으로 보고 원본을 남긴다. `23505`·`40001`·`40P01`은 지운다 |
| 등록 정보 저장 | 저장할 때 잠금 대기가 상한을 넘으면 `503 COPYRIGHT_REGISTRATION_BUSY`이고 등록증이 남지 않는다. 대조하는 동안 곡이 삭제되면 `404`, 중단되면 `409 MUSIC_RIGHTS_SUSPENDED`이고 등록증이 남지 않는다 |
| 같은 요청 재제출 | 같은 등록번호·등록증으로 다시 내면 `200`이고, 대조를 다시 해 조회 횟수를 쓰며, 등록증 키가 새로 바뀌고 이전 등록증은 커밋 뒤 지워진다 |
| 목록: 역할·상태 | 비로그인은 `401 AUTHENTICATION_REQUIRED`, EVENT_PARTNER는 `403 ACCESS_DENIED`. `SUSPENDED` 아티스트는 `200`이고 자기 곡이 보인다. 본인확인 전 아티스트는 `200`이고, 곡이 없으면 두 목록이 `[]`, 시드 곡(`DEMO_SEED`)이 있으면 그 곡이 `items`에 있다. `WITHDRAWN` 아티스트의 토큰은 `401` |
| 목록: 본인 곡만 | 두 아티스트가 같은 파일로 곡을 올리고 각자 AI 거절로 지운 곡도 있을 때, 각자 자기 곡만 `items`·`deletedItems`에 보인다 |
| 목록: 곡 | `items`에 `PROCESSING`·`ACTIVE`·`FAILED` 곡, 권리 중단 곡(`rights.isSuspended = true`), `DEMO_SEED` 곡이 모두 있다. 각 원소는 그 곡의 업로드 응답(§1.1)과 필드·값이 같다. `createdAt` 내림차순이고 같으면 `musicId` 내림차순이다. 지운 곡은 `items`에 없다 |
| 목록: 지운 곡 | AI 거절로 지운 곡은 `deletedItems`에 `musicId`·`title`·`deletedReason = "AI_INPUT_REJECTED"`·`deletedAt`(00 §4 형식)만으로 나온다. `deletedAt` 내림차순이고 같으면 `musicId` 내림차순이다. 곡 수 한도에 들지 않는다(지운 곡이 있어도 살아 있는 곡 3개까지 올릴 수 있다) |
| 목록: 거절 기간 경계 | 지운 시각을 거절 기간 경계의 1분 안쪽에 둔 곡은 `deletedItems`에 있고 같은 파일 업로드가 `409 MUSIC_AUDIO_REJECTED`다. 1분 바깥쪽에 둔 곡은 `deletedItems`에 없고 같은 파일 업로드가 검사 5-1에 걸리지 않는다 |
| 목록: 삭제를 끈 뒤 | 삭제를 켠 설정에서 곡을 지운 뒤 같은 DB에서 설정을 끄면, 그 곡은 거절 기간 안에는 `deletedItems`에 남고 그 파일 업로드는 `409 MUSIC_AUDIO_REJECTED`다. 끈 뒤 거절된 곡은 같은 응답의 `items`에 `FAILED`로 있다 |
| 목록: 지운 곡 상한 | 거절 기간 안에 AI 거절로 지운 곡이 21개면 `deletedItems`는 가장 최근 20개다. 빠진 1개의 파일도 다시 올리면 `409 MUSIC_AUDIO_REJECTED`다 |
| 목록: 넣지 않는 값 | 응답 JSON에 `audioRevision`, 저장소 객체 키, SHA-256, 저작권 등록번호, 거절 기간, 재생 주소가 없다. 원소에 계약에 없는 필드가 없다 |
| 목록: 한 시점 | 목록 한 번에 SQL 문장이 1개다(`StatementCountingConfiguration`) |
| 목록: 저장소·한도 | 곡 저장소를 끈 서버에서도 `200`이다. 업로드로 `MUSIC` 한도를 다 쓴 뒤에도 목록은 `200`이고, 목록을 여러 번 불러도 업로드 한도가 줄지 않는다 |
| 목록: multipart | `GET /api/v1/me/music`에 multipart 본문을 보내면, 앱이 받은 `Content-Length`가 64KiB 이하면 인증보다 먼저 `415`(`ProblemDetail`)이고, 64KiB를 넘으면 `413 REQUEST_BODY_TOO_LARGE`(`{code, message}`)다 |
| 목록: API 문서 | OpenAPI에 `GET /api/v1/me/music`이 있고 `200`·`401`·`403` 응답을 적는다 |
| 삭제: 성공 | 자기 곡을 지우면 `204`이고 본문이 없다. 곡 행이 남고 `deleted_at`, `deleted_reason = 'ARTIST_DELETED'`가 있으며 `audio_revision`이 1 올랐다. revision 행은 늘지 않는다. `PROCESSING`·`ACTIVE`·`FAILED`·`DEMO_SEED` 곡이 모두 같다 |
| 삭제: 바로 빠짐 | 지운 곡은 목록의 `items`·`deletedItems`에 없고, 곡 수에 들지 않아 곡 3개였던 아티스트가 바로 새 곡을 올릴 수 있다. 추천 후보 조회와 재생 주소 발급에서 빠진다. 같은 파일로 새 곡을 올리면 `201`이다 |
| 삭제: 역할·상태 | 비로그인 `401`, EVENT_PARTNER `403 ACCESS_DENIED`. `SUSPENDED` 아티스트와 본인확인 전 아티스트는 `204`. `WITHDRAWN` 아티스트의 토큰은 `401` |
| 삭제: 대상 | `musicId` 형식 오류 `400 INVALID_MUSIC_ID`. 없는 곡, 다른 아티스트의 곡, 이미 지운 곡, AI 거절로 지운 곡은 `404 MUSIC_NOT_FOUND`이고 어떤 행도 바뀌지 않는다 |
| 삭제: 중단된 곡 | `suspended_at`이 있는 곡은 `409 MUSIC_RIGHTS_SUSPENDED`이고 곡 행과 파일이 그대로다. 저장소 대역에 삭제 호출이 없다. 재개 트랜잭션이 곡 행을 먼저 잠그고 커밋하면 기다렸던 삭제는 `204`다. 삭제가 먼저 행을 잠가 중단을 확인하면 `409`이고, 재개는 삭제가 끝난 뒤 적용된다 |
| 삭제: 동시성 | 같은 곡을 동시에 두 번 지우면 하나는 `204`, 하나는 `404`이고 `audio_revision`은 1만 오른다. AI 거절 창구와 동시에 오면 곡은 한 번만 지워지고 번호는 1만 오른다. 등록 정보 제출과 겹치면 잠금 순서로 두 경우를 따로 본다. 삭제가 먼저면 제출은 `404`이고 등록증이 남지 않는다. 제출이 먼저면 제출이 성공하고 뒤의 삭제는 `204`이며 그 등록증도 지워진다 |
| 삭제: 대기 상한 | 같은 아티스트의 곡 쓰기 트랜잭션을 상한보다 오래 붙잡아 두면 삭제는 상한 안에 `503 MUSIC_DELETE_BUSY`로 끝나고 곡이 그대로다. 아티스트 잠금을 상한 가까이 기다린 뒤 다른 트랜잭션이 그 곡 행을 쥐고 있어도, 두 대기를 합쳐 상한 안에 `503 MUSIC_DELETE_BUSY`로 끝난다. `Retry-After`가 없다. DB 연결 풀이 고갈되면 `503 SERVER_BUSY`와 `Retry-After: 1`이고, 연결이 돌아오면 같은 요청이 `204`다 |
| 삭제: 파일 | `204` 뒤 그 곡의 모든 revision 원본·이용허락서·등록증이 저장소에서 지워진다. 커밋 뒤 삭제가 실패해도 `204`다 |
| 삭제: 커밋 결과 미상 | 커밋 뒤 연결 예외를 던지는 대역에서 `500`이고 빠른 삭제를 하지 않는다. 곡이 지워졌으면 정리 작업이 파일을 지운다 |
| 삭제: 저장소 꺼짐 | 저장소를 끈 서버에서 `204`이고 저장소 호출이 없다. 정리 작업도 저장소를 부르지 않는다. 저장소를 켜면 정리 작업이 그 곡의 파일을 지운다 |
| 삭제: 요청 한도 | `MUSIC` 한도를 넘으면 `429`와 `Retry-After`. 업로드와 한도를 함께 쓴다. EVENT_PARTNER의 `403`은 세지 않는다 |
| 삭제: multipart | 64KiB 이하 multipart 본문은 인증보다 먼저 `415`, 64KiB를 넘으면 `413 REQUEST_BODY_TOO_LARGE` |
| 삭제: API 문서 | OpenAPI에 `DELETE /api/v1/me/music/{musicId}`이 있고 `204`·`400`·`401`·`403`·`404`·`409`·`429`·`503` 응답을 적는다 |
| 정리 작업: 다시 지움 | 빠른 삭제가 실패한 곡(사용자 삭제와 AI 거절 삭제 모두)은 다음 실행에서 지워지고 `objects_purged_at`이 채워진다. 저장소가 키 하나라도 지우지 못하면 그 곡은 표시되지 않고, 다음 시각이 1분·2분·4분…최대 1시간으로 늘며, 5번 넘게 실패하면 곡마다 WARN 한 줄이다 |
| 정리 작업: 배포 전 곡 | V32 전에 AI 거절로 지운 곡도 첫 실행에서 지워지고 표시된다 |
| 정리 작업: 남기는 파일 | 지운 곡과 같은 파일로 새로 올린 곡, 지우지 않은 곡, 다른 아티스트의 곡의 파일은 남는다. 권리 중단된 채 운영자 SQL로 지운 곡(DB 트리거가 표시)은 원본만 지우고 이용허락서·등록증을 남긴다. 삭제한 뒤에 중단한 곡은 서류도 지운다. 중단 트랜잭션을 먼저 열고 삭제를 먼저 커밋해도, 정리 전·후에 재개해도 결과가 같다. 커밋 직후 삭제·정리 작업·수동 파기가 고르는 키가 같다 |
| 정리 작업: 서버 여러 대 | 정리 작업 둘을 동시에 돌려도 모든 곡이 표시되고 위 파일이 남는다. 한 번에 설정한 곡 수까지만 맡는다. 빌린 곡의 다음 시각은 재시도 간격과 인수 시간(한 묶음의 최장 처리 시간, ADR §5) 가운데 긴 쪽만큼 미뤄진다. 한 정리 작업이 느린 저장소에서 묶음을 처리하는 동안 다른 정리 작업은 그 곡을 맡지 않는다 |
| 정리 작업: 설정 | `music.deleted-file-sweep.batch-size`가 0이거나 1,000을 넘으면 서버가 시작하지 않는다. 저장소를 켠 서버에서 쓰기 허가 수가 DB 최대 연결 수 이상이면 서버가 시작하지 않는다. 저장소를 끈 서버는 이 검사를 하지 않는다(ADR §5) |
| 마이그레이션(V32) | 삭제하지 않은 곡에 정리 칸을 쓰면 DB가 거절한다. `deleted_reason`에 `ARTIST_DELETED`는 받고 다른 새 값은 거절한다 |

- M4A 행(형식의 M4A 부분, AAC 구성, 숨긴 데이터, 재생 구간 표, 개수 칸, `mvhd` 헤더 위조)은 NSU-190에서 확인한다. NSU-89에서는 정상 M4A가 `UNSUPPORTED_AUDIO_FORMAT`인지만 확인한다.

## 6. 함께 바뀌는 문서

| 문서 | 바꿀 내용 |
|---|---|
| [02 추천 응답](./02_recommendation_trust_and_new_artist.md) | §2.3 `ARTIST_VERIFIED` → `ACCOUNT_ACTIVE`, 저작권 조건은 곡 단위. §1·§2.5·§4.1·§4.2 저작권 조건 문구를 곡 단위로. `musicId` 예시를 UUID로. 이 PR에서 고친다 |
| [02 추천 응답 §2.5](./02_recommendation_trust_and_new_artist.md) | 원본 형식 문장에 "지금은 MP3만, M4A는 NSU-190 뒤"를 더한다(NSU-89) |
| [01 Trust Profile §4.3](./01_trust_profile.md#43-verifications) | `COPYRIGHT`를 넣는 조건을 "등록정보가 일치하고(`rights.isRegistrationMatched`) 중단되지 않았고 삭제하지 않은 곡이 1개 이상"으로. 표시는 "등록부 저작자·권리자와 실명 일치"이고 권한의 근거가 아니다. 이 PR에서 고친다 |
| [00 공통 규칙 §8·§12](./00_conventions.md) | §8 `VALIDATION_ERROR`에 "multipart 본문을 읽을 수 없는 경우"를 더한다. §12에 업로드 경로 밖의 `multipart/*` 본문은 본문을 읽기 전 `415`라는 줄을 더한다(NSU-89) |
| 서버 협의 013 | 업로드 길이 56~60초는 2026-10-20 AI 담당이 동의했다. MP3·M4A 해독 검증이 끝날 때까지 013은 Proposed다 |
| 서버 협의 013·019, SSOT `AI-038` v1.30 초안 | AI 입력 검사 분담, 길이 여유, 입력 거절 계약(`422 INVALID_AUDIO_INPUT`), 거절한 곡의 자동 삭제([music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md), NSU-205) |
| Linear NSU-103·104·105 이슈 | NSU-103: 정리 작업은 어떤 revision도 가리키지 않고 정리 유예(1시간)가 지난 원본과, 어떤 곡도 가리키지 않는 등록증·이용허락서를 지운다. 삭제한 곡이 가리키는 원본·서류도 사유와 상관없이 삭제 뒤 7일 안에 지운다. 유예가 `transaction_timeout`보다 길지 않으면 서버 시작을 막는다(§2.4·§3.2). 곡 삭제·원본 교체가 권리 중단 기록을 지우지 않는다(§2.3). NSU-104: 신고 대응 다섯 가지를 구현한다. ① 신고 수령인 공지 ② 즉시 중단(새 재생 주소 발급, 이미 발급한 재생 주소, 추천·다시 보기, AI 분석 모두) ③ 신고자와 업로더 양쪽 통보 ④ 소명하면 재개(재개 예정일 전에 소송 제기를 통보받으면 제외) ⑤ 반복 침해 계정 정지. 중단 기록을 (아티스트, 파일 SHA-256)으로 남기고 정식 재개로만 푼다. NSU-105: 본인확인 결과는 서버가 발급한 ID로 사용자 계정에 묶고 한 번만 쓴다. 남의 인증 결과로 이름을 가져와 `VERIFIED_ARTIST`·등록정보 일치를 얻지 못하게 하기 위해서다 |
| SSOT v1.17 (2026-11-05 승인, 반영됨) | `RIGHTS-*` 곡 단위 검증과 Work·AI Sample 통합, 등록부 대조는 "등록정보 일치"로 기록하고 권리 근거를 바꾸지 않음, `VERIFIED_ARTIST` = 실명 본인확인을 마친 `ACTIVE` ARTIST, `ADMIN-096` 표시를 "등록부 저작자·권리자와 실명 일치"로, `AI-030`·`AI-031` AI 추천 조건에서 `VERIFIED_ARTIST`를 빼고 "추천에 쓸 수 있는 곡 1개 이상"으로, `AI-032` 최대 3곡, `AI-MATCH-051` 판정식과 곡 단위 저작권, `AI-033` 업로드 길이 56~60초. 2026-11-05 추가: `RIGHTS-016`·`017`·`023` 제3자 권리가 있으면 이용허락서 첨부, `ADMIN-095` 관리자 권리 검증 없음, `STORAGE-102` 이용허락서 보관, `RIGHTS-161` 곡 권리 신고·중단·재개 신설 |
| SSOT v1.18 (초안, 팀 확인 전) | `RIGHTS-023` 커버곡은 MVP에서 업로드를 받지 않음(`COVER_MUSIC_NOT_ACCEPTED`). 남의 작사·작곡·편곡이 들어간 곡과 작사·작곡·편곡 권리를 양도·독점계약한 곡도 받지 않음(`THIRD_PARTY_COMPOSITION_NOT_ACCEPTED`, `RIGHTS-016`·`017`). 신탁곡(KOMCA·KOSCAP)은 출시 전 신탁단체 협의까지 업로드를 받지 않음(`COLLECTIVELY_MANAGED_MUSIC_NOT_ACCEPTED`, 2026-11-05 김동엽 결정) |
| 권리 서식 `docs/곡_권리_서식_샘플/` | 운영자 검토 단계를 빼고 서버 검증과 신고 대응으로 고쳤다. 실행 코드가 읽지 않는 문서라 jar에 넣지 않도록 `docs/`에 둔다. 이 PR에서 함께 넣는다 |
| [music_upload/05 §9·§12](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) | §9 첫 항목에 NSU-207 결정([music_upload/08](../adr/music_upload/08_own_music_list.md)) 링크를 더한다(NSU-207 PR). §12 켜는 조건 4는 목록 API(§1.2)와 화면이 모두 운영에 배포돼야 채워진다 |
| 화면 요청(NSU-207) | 업로드 화면·마이페이지의 곡 목록을 프론트 담당에게 `#dev`로 요청한다(§1.2 "화면이 할 일"). NSU-207 PR은 `frontend/`를 고치지 않는다 |
| [music_upload/04 §4·§6·§12](../adr/music_upload/04_music_upload_write_path.md), [05 §5·§11·§12](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md), [02 §8](../adr/music_upload/02_music_rights_documents.md), [08 §10](../adr/music_upload/08_own_music_list.md) | "NSU-103 정리 작업"을 삭제한 곡의 파일 정리(이 문서 §1.3, [music_upload/09](../adr/music_upload/09_music_delete.md))와 NSU-241로 나눠 적는다. 05 §12 조건 3은 NSU-242, 조건 5는 music_upload/09가 채운다. 02 남은 결정 5에 2026-12-10 사용자 결정을 적는다(NSU-103 PR) |
| [user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) | `MUSIC` 행에 `DELETE /api/v1/me/music/{musicId}`(NSU-103)를 더한다(NSU-103 PR) |
| Linear NSU-103·104, NSU-240·241·242 (2026-12-10) | NSU-103 범위를 곡 삭제와 삭제한 곡의 파일 정리로 줄이고, 원본·서류 교체는 NSU-240, 어떤 곡도 가리키지 않는 파일 정리는 NSU-241, AI 서버에 삭제 전달은 NSU-242로 나눴다. 위 "Linear NSU-103·104·105 이슈" 행의 NSU-103 부분은 그때의 기록이다. NSU-104에 권리 중단된 곡의 삭제 허용과 분쟁 서류 보존을 넘겼다 |
| SSOT `AI-038`·`STORAGE-102`·`RIGHTS-161` (2026-12-10 사용자 결정) | NSU-104 전까지 권리 중단된 곡은 아티스트가 삭제할 수 없다(§1.3). 삭제 전에 중단된 채 운영자가 지운 곡의 이용허락서·등록증은 7일 규칙에서 빠진다(원본은 7일). SSOT 리비전(minor)은 지휘 세션이 올린다 |
| 화면 요청(NSU-103) | 곡 삭제 버튼과 확인 문구, 응답 처리(§1.3 "화면이 할 일")를 프론트 담당에게 `#dev`로 요청한다. NSU-103 PR은 `frontend/`를 고치지 않는다 |
| [시연 배포 절차 §3.6](../runbook/demo_deployment.md) | "곡 목록이 생기면 그 경로가 중단된 곡을 빼는지 본다"는 내 곡 목록(§1.2)에 해당하지 않는다. 본인 곡만 주고 재생 주소가 없어, 중단된 곡도 본인에게 `rights.isSuspended = true`로 보인다. 그 문서는 열린 PR이 고치고 있어 NSU-129가 반영한다 |
