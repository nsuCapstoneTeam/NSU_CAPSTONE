# ADR: 곡 업로드·등록 정보 제출의 구현 구조

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-02** (김동엽, NSU-89 설계 세션 design-nsu-89)
- 관련: [04 곡 API](../../api/04_music.md) §2·§3·§4·§5, [00 공통 규칙](../../api/00_conventions.md) §8·§12, [01 Trust Profile](../../api/01_trust_profile.md) §4.3, [music_upload/00](./00_music_upload_validation.md)~[03](./03_released_recording_check.md), [request_body_limit/00](../request_body_limit/00_request_body_size_limit.md), [logging/00](../logging/00_structured_logs_and_request_id.md)·[01](../logging/01_server_error_exception_log.md), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md)·[01](../identity_verification/01_identity_verification_attempt_and_record.md), NSU-89·48·63·103·104·129·167·190

---

## 1. 결정 요약

**곡 코드는 닫힌 패키지 하나에 둔다. multipart 본문은 업로드 두 경로에서만, 핸들러 안에서 늦게 파싱한다. 곡의 모든 쓰기는 잠금 순서 하나(`users` FOR SHARE → 아티스트 advisory 잠금)를 쓰고, S3 객체와 DB의 결과는 커밋 결과 분류 하나로 맞춘다.**

이 ADR은 계약(04)이 정한 동작을 코드로 옮기는 구조를 정한다. 계약의 동작은 바꾸지 않는다. 계약에 더한 것은 §14에 모았다.

| 항목 | 결정 |
|---|---|
| 범위 | MP3 업로드(이용허락서 포함), 저작권 등록 정보 제출(시연용 가상 등록부 조회, 가상 이름 Mock 본인확인 대조), Trust Profile `COPYRIGHT` source(2026-12-02 사용자 결정 A, 가상 등록부는 같은 날 사용자 결정). 등록정보 OpenAPI 실연동(`OdcloudCopyrightRegistry`)은 NSU-195다(§9). M4A는 NSU-190이다. 그 전까지 M4A는 `400 UNSUPPORTED_AUDIO_FORMAT`이다 |
| 모듈 경계 | 새 곡 코드는 `com.nsu.capstone.music` 한 패키지에 두고 모든 타입을 package-private으로 한다. 다른 모듈이 import하는 새 곡 타입은 없다. 전역에 새로 여는 public 타입은 `global.web.MultipartEndpoint`(애너테이션) 하나다 |
| multipart 수신 | `spring.servlet.multipart.resolve-lazily=true`. 컨트롤러는 요청을 `FormParts` 어댑터로 감싸 넘기고, 파싱은 첫 파트를 읽을 때 시작한다. 업로드 경로 밖의 multipart 요청은 본문을 읽기 전에 `415`다 |
| 데이터 | 마이그레이션 1개. 표 3개(`music`, `music_audio_revisions`, `music_rights_licenses`)와 `identity_verifications`의 `UNIQUE (id, user_id)` |
| 잠금 | 곡을 바꾸는 모든 쓰기는 `users` FOR SHARE → `pg_advisory_xact_lock(hashtextextended('music:' \|\| artist_id, 0))` 순서다. NSU-103(삭제), NSU-240(교체), NSU-104(중단)도 같다 |
| 대기 상한 | 요청마다 마감 시각 하나(기본 3초)를 쓰기 허가를 기다릴 때 정하고, 모든 잠금 대기와 재판정이 남은 시간만 쓴다. 파싱 자리를 기다리는 상한(기본 3초)과 DB 연결을 빌리는 상한(Hikari `connectionTimeout`)은 따로다(§5) |
| 동시 처리 | 서버마다 파싱 자리(기본 8)와 쓰기 허가(기본 4). 임시 디스크는 "파싱 자리 × 36MiB" 이하, DB 연결은 "쓰기 허가 수" 이하로 묶인다 |
| 커밋 결과 | DB가 롤백했다고 답한 경우만 S3 객체를 지운다(허용 목록). 나머지는 결과를 모르는 것으로 보고 남긴다 |
| MP3 길이 | 프레임 머리와 ID3v2 태그 머리를 직접 읽고 프레임을 하나씩 따라가며 샘플 수를 정수로 더한다. Tika는 형식 판별(`tika-core`)에만 쓴다. ADR 00의 "Tika `Mp3Parser`" 구현 방법을 보정한다(§10) |
| 요청 한도 | 두 엔드포인트에 `@UserRequestLimit(RequestBudget.MUSIC)`(Redis 장애 때 메모리 카운터). 등록부 조회 1시간 10회는 그와 별도다 |
| 등록부 | `music.registry.provider` 설정 하나로 고른다. 기본 `NONE`(조회 없이 `503`), 시연 서버 `DEMO`(시연용 가상 등록부 1건). 대조한 등록부는 곡마다 기록하고 응답 `rights.registrySource`와 Trust Profile `COPYRIGHT`의 `provider`로 알린다(§9) |
| 계약에 더한 오류 코드 | 등록 정보 제출의 대기 상한 초과 `503 COPYRIGHT_REGISTRATION_BUSY` 하나. 계약 04가 이미 정한 곡 오류 코드와 함께 `ErrorCode`에 넣는다(Consequences). 업로드의 `MUSIC_UPLOAD_UNAVAILABLE`과 나눈 이유는 화면 처리가 달라서다. 업로드 `503`은 화면이 자동으로 다시 보내고(04 §2.3), 등록 정보 제출은 다시 낼 때마다 등록부 조회 횟수를 써서 자동으로 다시 보내지 않는다. 이름은 기존 `EXTERNAL_ACCOUNT_BUSY`·`ARTIST_PROFILE_BUSY`·`ARTIST_SCHEDULE_BUSY`를 따른다 |
| 사람 판단 | Malware Scan은 후속 이슈로 붙인다(§11.1). 본문을 읽기 전 거절의 응답은 `max-swallow-size` 40MB로 전달한다(§11.2). 둘 다 2026-12-02 사용자 결정 |

## 2. 사용 예시 (호출자 시점)

```java
// MusicController (package-private)
@PostMapping(path = UPLOAD_PATH, consumes = MULTIPART_FORM_DATA_VALUE)
@PreAuthorize("hasRole('ARTIST')")         // SecurityConfig URL 규칙과 두 겹(기존 ArtistScheduleController와 같다)
@MultipartEndpoint                       // RequestBodyLimitFilter가 이 표시로 multipart 허용 경로를 만든다
@ResponseStatus(HttpStatus.CREATED)
@UserRequestLimit(RequestBudget.MUSIC)
MusicView upload(@AuthenticationPrincipal Jwt caller, MultipartHttpServletRequest request) {
    return uploads.upload(artistId(caller), new MultipartFormParts(request));
}

@PutMapping(path = REGISTRATION_PATH, consumes = MULTIPART_FORM_DATA_VALUE)
@PreAuthorize("hasRole('ARTIST')")
@MultipartEndpoint
@UserRequestLimit(RequestBudget.MUSIC)
MusicView submitCopyrightRegistration(@AuthenticationPrincipal Jwt caller, @PathVariable String musicId,
                                      MultipartHttpServletRequest request) {
    return registrations.submit(artistId(caller), musicId, new MultipartFormParts(request));
}

// MusicUploads 안의 쓰기
MusicView view = transactions.write(scope -> {
    LockedMusicArtist lock = scope.lockArtist(artistId);   // users FOR SHARE → music: advisory (남은 대기 시간만)
    UploadDecision d = UploadPolicy.decide(fingerprint,
            table.findLiveUpload(lock, sha), suspensions.isRecorded(artistId, sha),
            table.countLiveSongs(lock), contentVerdict);
    return switch (d) {
        case UploadDecision.Reject r -> throw new BusinessException(r.code());
        case UploadDecision.ReturnExisting e -> e.view();          // S3에 쓰지 않는다
        case UploadDecision.Create c -> {
            scope.put(ObjectKey.aiSample(revisionKeyId), parts.audio(), c.audio().format().contentType());
            yield table.insertUpload(lock, c.newMusic(...));
        }
    };
});

// Trust Profile: trust 모듈은 VerificationProvider에 DEMO·COPYRIGHT_COMMISSION 두 값만 더한다.
// package-private @Component MusicCopyrightVerificationSource가 registration_registry를 이 enum으로 바꿔
// CompositeVerificationReader의 List<VerificationSource>에 들어간다(SQL 1번).
```

- `@RequestParam`·`@RequestPart`로 파트를 메서드 인자에 바인딩하지 않는다. 파트는 `FormParts`가 이름과 종류(파일·텍스트)를 보고 읽는다. 그래서 Linear NSU-89 댓글(2026-11-29)의 "단순 타입 `@RequestParam` 이름으로 파일 파트를 보내면 `ConversionNotSupportedException`(500)" 경로가 생기지 않는다. 이름은 맞고 종류가 틀린 파트는 `400 VALIDATION_ERROR`다(§7.3).
- 파싱이 핸들러 안에서 시작하므로 파싱 실패를 `MultipartFormParts` 한 곳에서 분류한다. Linear NSU-89 댓글(2026-11-17)과 logging/00 Decision 7-6의 요구(입력 오류만 400, 저장소 장애는 500)를 `GlobalExceptionHandler`를 고치지 않고 지킨다(§7.4).

## 3. 모듈 지도와 타입

패키지 `com.nsu.capstone.music`. 아래 타입은 모두 package-private이다.

| 묶음 | 타입 | 하는 일 |
|---|---|---|
| HTTP | `MusicController`, `FormParts`, `MultipartFormParts`, `MusicFormDocs` | 요청을 받는다. `MultipartFormParts`는 파싱 실패를 분류하는 유일한 곳이다. `MusicFormDocs`는 OpenAPI 문서용 record이고, 파트 이름이 `FormParts`가 읽는 이름과 같은지 테스트로 대조한다 |
| 유스케이스 | `MusicUploads`, `CopyrightRegistrations` | 검사 순서(§8)대로 부른다 |
| 파트 해석 | `UploadForm`, `RegistrationForm`, `MusicTitle`, `RegistrationNumber`, `RightsDeclaration` | 텍스트 파트를 값으로 바꾼다 |
| 판정(순수 함수) | `UploadPolicy`(`decide`, `contentVerdict`), `UploadDecision`(sealed: `ReturnExisting \| Reject \| Create`), `ContentVerdict`, `UploadFingerprint`, `RegistryMatch` | DB·S3 없이 테스트한다. `Create`는 `ContentVerdict.Accepted`가 있어야만 만들어진다 |
| 파일 | `IncomingFile`, `Sha256`, `EvidenceFormat`, `AudioInspector`, `Mp3FrameMeter`, `AudioFormat`, `AudioFacts` | `IncomingFile`은 크기와 "다시 열 수 있는 스트림"만 준다. 파일 이름·`Content-Type` 메서드가 없다 |
| 쓰기 | `MusicTransactions`(+`Scope`), `CommitOutcome`, `LockedMusicArtist`, `MusicTable`, `MusicRequestSlots`, `AiInputRejections`(AI 입력 거절 창구, [music_upload/05](05_audio_validation_split_and_ai_rejection.md) §6) | §5·§6 |
| 저장소 | `PrivateObjectStore`(put·delete, NSU-63이 `read(key, expectedSize)`를 더한다), `S3PrivateObjectStore`, `ObjectKey`(`aiSample(UUID)`·`rightsEvidence(UUID)`만) | 읽기는 NSU-63의 `read` 하나다(music_upload/06 §8). IAM `s3:GetObject`는 `private/ai-samples/*`에만 준다 |
| 외부 | `CopyrightRegistry`, `RegistryLookup`(`Found \| NotFound \| Unavailable`), `RegistryRecord`, `RegistrySource`, `DemoCopyrightRegistry`, `RegistryLookupQuota` | §9. `OdcloudCopyrightRegistry`는 NSU-195 |
| 후속 창구 | `RightsSuspensionRecords` + `NoRightsSuspensionRecords` | NSU-104 전에는 항상 "기록 없음"(04 §2.3) |
| 기타 | `MusicCopyrightVerificationSource`, `MusicProperties`, `MusicConfig`, `MusicView` | |

- 기존 `music.domain.RightsBasis`(public, NSU-48 `EligibilityFilter`가 쓴다)를 재사용하고 `DEMO_SEED` 값만 더한다(§9). 같은 enum을 새로 만들지 않는다.
- 곡 표를 바꾸는 SQL은 `MusicTable`에 둔다. AI 등록의 점유·게이트·등록 지연 SQL은 `AudioRegistrationTable`·`RegistrationSendGate`에 둔다(music_upload/06 §3).
- 하위 패키지를 만들지 않는다. 하위 패키지를 두면 그 안의 타입이 public이어야 해서, 다른 모듈이 `PrivateObjectStore`를 import해 `Scope`를 거치지 않고 저장·삭제할 수 있다.
- 새 `src/main/java` 파일은 모두 김동엽이 만든다. Lombok 권장 4개를 쓰고 `lombok-style-files.txt`에 더한다.

## 4. 데이터 모델

마이그레이션 하나(`V<번호>__create_music_tables.sql`). 번호는 머지 직전 main의 최대 번호 + 1이다(지금은 V16). 아래는 구조 스케치이고, 칸 타입의 세부는 구현에서 정하되 제약은 그대로 둔다.

| 표 | 행의 뜻 | 주요 칸과 제약 |
|---|---|---|
| `music` | 곡 하나 | `id`(UUIDv7), `artist_id` → `users(id)`, `title`, 신고 4개(`is_cover`·`is_own_composition`·`has_third_party_rights`·`is_collectively_managed`), `rights_basis`(`DECLARED`·`VERIFIED`·`DEMO_SEED`. `DEMO_SEED`면 신고 4개와 동의 두 칸이 `NULL`, 다른 근거면 모두 있음. §9), `rights_warranty_version`, `rights_warranted_at`, `upload_sha256`(32바이트), `audio_revision`(이 곡에 마지막으로 발급한 revision 번호, `BIGINT`, 1 이상), 등록 칸 5개, `suspended_at`, `deleted_at`, `created_at`. `UNIQUE (id, artist_id)` |
| `music_audio_revisions` | 음원 파일 하나(ADR 00 "행 하나 = 파일 하나") | `(music_id, artist_id)` → `music(id, artist_id)`, `audio_revision`(1부터, `music.audio_revision` 이하), `object_key`(UNIQUE, 접두어 `private/ai-samples/` CHECK), `audio_format`(**`CHECK (audio_format IN ('MP3'))`**), `size_bytes`(1~10,485,760), `sha256`, `duration_micros`, `processing_status`(`PROCESSING`·`ACTIVE`·`FAILED`), `created_at`. PK `(music_id, audio_revision)`. 곡마다 `ACTIVE` 하나(아래 데이터 규칙) |
| `music_rights_licenses` | 이용허락서 파일 하나 | `id`, `(music_id, artist_id)` → `music(id, artist_id)`, `object_key`(UNIQUE, 접두어 `private/rights-evidence/` CHECK), `format`(`PDF`·`JPEG`·`PNG`), `size_bytes`(1~5,242,880), `sha256`, `created_at` |

**등록 칸 5개**: `registration_number`, `registration_matched_at`, `registration_identity_verification_id`, `registration_certificate_key`, `registration_registry`.

- CHECK로 "다섯 모두 있거나 모두 없음"이다. `rights.isRegistrationMatched`는 저장하지 않고 `registration_number IS NOT NULL`에서 끌어낸다. 불리언과 번호가 어긋나는 상태가 생기지 않는다.
- `registration_certificate_key`는 UNIQUE이고 접두어 `private/rights-evidence/` CHECK를 둔다. 등록증은 곡마다 하나라 `music`의 칸으로 둔다. 이용허락서와 한 표에 두면 "등록증 칸이 이용허락서 행을 가리키는" 상태를 FK로 막지 못한다.
- `registration_registry`는 대조한 등록부다. `CHECK (registration_registry IN ('DEMO', 'COPYRIGHT_COMMISSION'))`. `DEMO`는 시연용 가상 등록부, `COPYRIGHT_COMMISSION`은 한국저작권위원회 등록부(NSU-195)다. 응답 `rights.registrySource`와 Trust Profile `COPYRIGHT`의 `provider`가 이 칸을 그대로 쓴다(§9). 같은 DB에 두 등록부의 대조 결과가 함께 남을 수 있어 설정이 아니라 곡마다 기록한다.
- `(registration_identity_verification_id, artist_id)` → `identity_verifications(id, user_id)` 복합 FK. 다른 사람의 본인확인 행을 가리킬 수 없다. 이 FK를 위해 `identity_verifications`에 `UNIQUE (id, user_id)`를 더한다(V15와 같은 패턴. V15는 김동엽 파일이고, 새 마이그레이션이 `ALTER TABLE`로 더한다). 등록 칸이 모두 NULL이면 FK를 검사하지 않는다(PostgreSQL 기본 `MATCH SIMPLE`).
- **대조에 쓴 본인확인 출처는 이 FK로 기록한다.** 출처(`MOCK`·`SANDBOX`)는 그 본인확인 행의 `source`에 있다. 그 행은 INSERT만 하고 고치거나 지우는 코드가 없다(V15, `IdentityVerificationRepository`의 `ON CONFLICT (user_id) DO NOTHING`). FK가 있는 동안 지울 수도 없다. 예외는 탈퇴 파기다(SSOT `AUTH-162`, [authentication/02](../authentication/02_account_withdrawal.md)). 그때는 곡의 등록 칸 5개를 먼저 비운 뒤 지운다(§12 NSU-167). 그래서 출처를 `music`에 복사하지 않는다(music_upload/01 본인확인 출처 안전장치 1, 04 §3.2).

**부분 유니크 인덱스 둘**

- `uk_music_artist_upload_sha256 (artist_id, upload_sha256) WHERE deleted_at IS NULL`: 같은 파일 재업로드(04 §2.3)의 최종 방어선이다. 곡 수 세기도 이 인덱스를 탄다.
- `uk_music_artist_registration_number (artist_id, registration_number) WHERE deleted_at IS NULL AND registration_number IS NOT NULL`: 등록번호 중복(04 §3.2)의 최종 방어선이다.
- 둘 다 `music`에 둔다. 조건 칸 `deleted_at`이 `music`에 있어서, 다른 표에 두면 삭제할 때 두 표를 함께 맞춰야 한다.

**그 밖의 데이터 규칙**

- `upload_sha256`은 곡을 만든 업로드의 파일 해시이고 바꾸지 않는다. revision의 `sha256`과 따로 둔다. 원본을 교체(NSU-240)해도 재업로드 판정 키가 흔들리지 않는다. 교체 뒤의 재업로드 판정은 NSU-240이 정한다.
- revision 번호는 서버 협의 015 결정 3을 따른다. `music.audio_revision`은 이 곡에 마지막으로 발급한 번호다. 업로드는 이 값을 1로 만들고 revision 1 행을 `PROCESSING`으로 넣는다. 교체(NSU-240)와 삭제(NSU-103, [music_upload/09](09_music_delete.md))는 §5의 잠금 안에서 1 올린다(015 결정 3-7). 삭제로 올린 번호에는 파일이 없으므로 revision 행을 만들지 않는다(Spring 내부 결정).
- 015 Consequences의 "곡 행을 잠근 뒤 1 올린다"는 §5의 아티스트 잠금이 맡는다. 같은 아티스트의 곡 쓰기를 모두 한 줄로 세우므로 곡 행 잠금보다 넓다.
- 곡마다 `ACTIVE` revision은 하나다(015 결정 3-9). `uk_music_audio_revisions_active (music_id) WHERE processing_status = 'ACTIVE'`가 최종 방어선이다. NSU-89는 `ACTIVE`를 쓰지 않지만, 표를 만들 때 규칙을 함께 둔다.
- 추천 후보(NSU-48 `MusicCandidate.audioRevision`)와 재생은 `ACTIVE` revision을 쓴다. 응답의 `audioStatus`는 NSU-89에서 revision 1 하나뿐이라 그 행의 상태다. 교체 중(새 revision이 `PROCESSING`·`FAILED`)에 어느 행을 보일지는 NSU-240이 ADR music_upload/03 §6 2와 함께 정한다.
- S3 키는 `music_audio_revisions.object_key`, `music_rights_licenses.object_key`, `music.registration_certificate_key` 세 칸에서만 참조한다. 정리 작업은 이 세 칸으로 판정한다. 삭제한 곡(`deleted_at`이 있음)이 이 세 칸으로 가리키는 키는 사유와 상관없이 삭제 뒤 7일 안에 지운다(SSOT `AI-038`, [music_upload/09](09_music_delete.md) §5, NSU-103). 두 접두어 아래에서 이 세 칸 어디도 가리키지 않고 정리 유예가 지난 키는 NSU-241이 지운다.
- 파일 이름은 어디에도 저장하지 않는다.

**칸의 소유자** (쓰는 이슈는 하나다)

| 칸 | 쓰는 쪽 | 읽는 쪽 |
|---|---|---|
| `music` 행 추가(`audio_revision` = 1), 신고·동의·`upload_sha256`, revision 1 행 | NSU-89 업로드 | 재업로드 판정, 응답, NSU-63 후보 |
| 등록 칸 5개 | NSU-89 등록 정보 제출 | 응답, `COPYRIGHT` source |
| `suspended_at` | NSU-104 | 응답, 등록 검사 7, `COPYRIGHT`, NSU-63 |
| `deleted_at`, `audio_revision` 증가(교체·삭제), revision 2 이상 | 삭제는 NSU-103([music_upload/09](09_music_delete.md)), 교체와 revision 2 이상은 NSU-240. AI 입력 거절 삭제는 NSU-205 창구 | 모든 "삭제하지 않은 곡" 조건 |
| `processing_status` | NSU-63 PR-B(`RevisionTransitions`: `ACTIVE`와 입력 거절이 아닌 `FAILED`, music_upload/06). 입력 거절의 `FAILED`는 NSU-205 창구 `AiInputRejections`(music_upload/05) | 응답 `audioStatus` |
| `deleted_reason` | NSU-205 창구(`AI_INPUT_REJECTED`). 다른 삭제 사유는 그 경로가 더한다 | 업로드 검사 5-1, 곡 목록 표시(NSU-207) |
| `rights_basis = 'VERIFIED'` | 미래 검사(지금은 없음) | 응답, NSU-48 `EligibilityFilter` |

NSU-201 판정 뷰(`ai_recommendation_status`)가 `rights_basis`·`suspended_at`·`deleted_at`을 읽는다. 이 칸을 지우는 마이그레이션은 뷰 의존성 때문에 실패한다. 이름 변경은 성공하고 뷰도 새 이름을 따라간다([ai_recommendation_optin/00](../ai_recommendation_optin/00_ai_recommendation_optin_and_consent.md)).

## 5. 쓰기와 동시성

**잠금 규칙은 하나다.** 곡을 바꾸는 트랜잭션은 다음 순서로 잠근다.

1. `ArtistWriteAccess.require(artistId)`(`users` 행을 `role = 'ARTIST' AND status = 'ACTIVE'`로 `FOR SHARE`). `write`의 프로그래밍 트랜잭션 안에서 부르므로 `MANDATORY` 전파가 채워진다. 부르기 전에 `lock_timeout`을 남은 시간으로 건다. 행이 없으면 `403 ACCESS_DENIED`다. 커밋할 때까지 계정 상태 변경을 막는다.
2. `pg_advisory_xact_lock(hashtextextended('music:' || :artistId, 0))`. 같은 아티스트의 곡 쓰기를 한 줄로 세운다.

- 업로드와 등록 정보 제출이 같은 순서를 쓰므로 교착이 없다. NSU-103(삭제), NSU-240(교체), NSU-104(중단)도 이 순서를 따르면 곡 수·재업로드·중단 불변식을 깨지 않는다.
- 잠금 증표 `LockedMusicArtist`는 `Scope`의 잠금 메서드(`lockArtist`, AI 입력 거절 창구용 시스템 잠금 — music_upload/05 §6)만 만들고 artistId를 가진다. `write`가 끝나면 무효다. `MusicTable`의 쓰기와 잠금 안 조회(`findLiveUpload`, `countLiveSongs`)는 이 증표를 받는다. 두 조회를 잠금 밖으로 옮기는 실수를 시그니처가 막는다.
- 3곡 상한은 설정값이 아니라 상수다(SSOT `AI-032`, 04 §2.2가 3으로 정했다).

**대기 상한은 요청마다 마감 시각 하나다.**

- 쓰기 허가를 기다리기 시작할 때 마감 시각(지금 + 3초, 설정값)을 정한다.
- `write`는 본문을 시작하기 전에 한 번 걸고(잠금 메서드 앞 문장도 상한 안에 둔다, ADR 07), 잠금 문장마다 바로 앞에서 `set_config('lock_timeout', <남은 ms>, true)`를 건다. PostgreSQL의 `lock_timeout`은 잠금 시도마다 따로 적용되므로, 시도마다 남은 시간만 준다. 마감은 허가 대기와 잠금 시도 하나하나를 묶고, 트랜잭션 전체 시간은 묶지 않는다. 잠금 뒤 문장은 잠금 시도마다 마지막으로 건 값까지 기다리고, 한 문장의 누적 대기는 `statement_timeout`이 묶는다(ADR 07 §5 보장 범위).
- 남은 시간이 0 이하이거나 `55P03`(lock_not_available)이 나면 곡을 저장하지 않고 `503`이다. 업로드는 `MUSIC_UPLOAD_UNAVAILABLE`, 등록 정보 제출은 `COPYRIGHT_REGISTRATION_BUSY`다. `Retry-After`는 붙이지 않는다(04 §2.3과 같다).
- **DB 연결을 빌리는 대기는 이 마감 시각 밖이다.** 쓰기 허가는 Hikari 연결을 예약하지 않는다. 쓰기 허가 수가 최대 연결 수보다 작으므로(아래) 곡 쓰기끼리는 연결을 다 쓰지 않지만, 다른 API가 풀을 다 잡으면 허가를 받은 요청도 연결을 기다린다. 그 상한은 Hikari `connectionTimeout`(전역, 지금 기본 30초)이다. Hikari는 호출마다 대기 시간을 줄 수 없고, 곡 쓰기 전용 풀을 따로 두면 다른 모듈의 저장소(`ArtistWriteAccess` 등)를 같은 트랜잭션에서 쓸 수 없어 전역 값을 따른다. 대신 다음을 지킨다.
  - **연결 대기 시간 초과는 유스케이스 안 어디서 나든 경로별 `503`이다(2026-12-02 설계 리뷰 2차 반영, 일반화).** 1차 수정은 트랜잭션 시작(`CannotCreateTransactionException`)만 바꿨고, 2차 리뷰가 쓰기 허가 전 계정 상태 읽기(`CannotGetJdbcConnectionException`)가 `500`으로 남는 경로를 찾았다. Spring이 감싸는 타입은 호출 위치마다 다르므로 열거하지 않는다. 두 유스케이스(`MusicUploads`, `CopyrightRegistrations`)의 입구가 유스케이스 전체를 한 번 감싸고, 원인 사슬에 `SQLTransientConnectionException`(Hikari 연결 대기 초과)이 있으면 경로별 `503`으로 바꾼다. 파싱 자리와 쓰기 허가는 `finally`로 놓는다.
  - 그래서 컨트롤러는 유스케이스 하나만 부르고, 유스케이스 밖에서 DB를 읽지 않는다. 유스케이스 밖(보안 필터 등)의 연결 대기 초과는 다른 API와 같이 전역 처리기를 따른다. 이 경로만의 문제가 아니어서 이 PR의 경계로 둔다.
  - **2026-12-09 바뀜(NSU-226, [db_timeouts/03](../db_timeouts/03_connection_wait_response.md)):** 연결 대기 실패는 유스케이스 안팎과 상관없이 전역 처리기가 `503 SERVER_BUSY`와 `Retry-After: 1`로 답한다. 두 유스케이스 입구의 감싸기(`unlessConnectionWaitEnds`)는 지운다. 경로별 `503`(`MUSIC_UPLOAD_UNAVAILABLE`·`COPYRIGHT_REGISTRATION_BUSY`)은 잠금·처리 자리 대기에만 남는다. 연결 대기 상한은 [db_timeouts/01](../db_timeouts/01_connection_wait_timeout.md)이 1초로 줄였다(위 "기본 30초"는 그 전 값).
  - 연결을 받은 직후 마감 시각이 지났으면 본문을 시작하지 않고 `503`이다.
  - 최악의 경우 한 요청이 파싱 자리와 쓰기 허가를 "3초 + `connectionTimeout`" 동안 잡는다. 풀이 다 찬 것은 이미 서버 전체의 장애이고, 그동안 다른 곡 요청은 자리 대기 3초 뒤 `503`으로 빨리 끝난다. 전역 `connectionTimeout`을 줄이는 것은 모든 API의 동작을 바꾸므로 이 PR에서 하지 않는다.
- 잠금 밖 쓰기와 경합해 `23505`(`uk_music_artist_upload_sha256`)가 나면 RolledBack이다(§6). 새 `write`에서 한 번 더 판정한다. 재판정은 쓰기 허가를 다시 받고, 허가 대기와 잠금 대기 모두 남은 시간만 쓴다. 같은 잠금을 쓰는 한 이 경로는 생기지 않지만, 인덱스가 최종 방어선이다.

**트랜잭션 수명은 DB가 강제한다(ADR 00).** 상한은 2분(설정값, `music.transaction-timeout`)이다.

- PostgreSQL은 트랜잭션 안에서 `transaction_timeout`을 양수로 바꿀 때 타이머가 꺼져 있을 때만 새 타이머를 시작한다. 이미 도는 타이머(역할·DB·연결 설정에서 물려받은 값)는 줄이지 않는다(PostgreSQL 18 `assign_transaction_timeout`).
- 그래서 트랜잭션의 첫 문장은 물려받은 값을 읽는다(`SELECT current_setting('transaction_timeout')`). 물려받은 값이 0이면 둘째 문장에서 `set_config('transaction_timeout', <상한>, true)`로 타이머를 시작한다. 0보다 크고 상한 이하이면 이미 그 값으로 타이머가 돌고 있으므로 그대로 둔다. 상한보다 크면 S3에 아무것도 올리지 않고 롤백한 뒤 `500`과 메시지 없는 ERROR 한 줄("상속된 transaction_timeout이 상한보다 길다")이다. 이 검사를 통과하지 않은 트랜잭션은 S3 키를 만들 수 없다(§6의 `put`은 이 검사 뒤에만 부른다).
- 두 문장은 트랜잭션 시작 직후 차례로 실행되므로, 타이머는 사실상 트랜잭션 시작부터 잰다. S3 객체는 이 뒤에 올리므로, 정리 유예(1시간)가 지난 객체를 만든 트랜잭션은 이미 끝났다(04 §2.4).

**동시 처리 자리** (`MusicRequestSlots`, 서버마다, 설정값)

| 자리 | 언제 잡고 놓나 | 무엇을 묶나 | 기본값 |
|---|---|---|---|
| 파싱 자리 | 첫 파트를 읽기 직전에 잡고, 받은 파트의 임시 파일을 지운 뒤 놓는다 | Tomcat 임시 파일 합계 ≤ 자리 수 × 36MiB | 8 (288MiB) |
| 쓰기 허가 | `MusicTransactions.write`가 트랜잭션 직전에 잡고, 커밋·롤백이 끝나면 객체 삭제(§6) 전에 놓는다 | 곡 쓰기가 동시에 잡는 DB 연결 수 | 4 |

- 업로드와 등록 정보 제출이 같은 자리를 쓴다.
- 쓰기 허가는 `MusicTransactions.write`가 잡고 놓는다. 커밋·롤백이 끝나 DB 연결을 돌려준 뒤 놓고, 그다음에 §6의 객체를 지운다. 그래서 S3 삭제(상한 `music.storage.api-call-timeout`) 동안 다른 곡 쓰기가 허가를 받는다. 호출자는 허가를 다루지 않는다(ADR 07, NSU-209).
- 파싱 자리는 임시 파일을 지운 뒤 놓는다(2026-12-03, PR 전 Codex 리뷰 지적 반영). 성공·실패와 상관없이, 자리를 놓기 직전에 받은 파트마다 `Part.delete()`를 부른다. Spring의 `cleanupMultipart`는 응답 처리 뒤 `DispatcherServlet`에서 돌기 때문에, 그것을 기다리면 자리를 놓은 뒤에도 임시 파일이 남는다. 그사이 다음 요청이 파싱을 시작하면 "자리 수 × 36MiB" 상한을 넘는다. 두 번 지워도 해가 없어 Spring의 정리는 그대로 둔다. 파싱이 중간에 실패하면 Tomcat이 그때까지 만든 임시 파일을 지운다(`FileUploadBase.parseRequest`). 이 전제도 테스트로 확인한다.
- 파싱 자리는 본문을 읽기 전에 따로 최대 3초(설정값) 기다린다. 쓰기 허가는 위 마감 시각을 쓴다. 그래서 허가 대기, 잠금 대기, 재판정을 합쳐 요청마다 3초다. 넘으면 위와 같은 `503`이다. DB 연결 대기는 위 "DB 연결을 빌리는 대기"를 따른다.
- `music.storage.enabled=true`일 때 쓰기 허가 수가 1 이상이고 Hikari 최대 연결 수보다 작지 않으면 설정 오류로 서버 시작을 막는다. 곡 쓰기가 연결을 다 잡아 다른 API가 멈추지 않게 하기 위해서다.
  - 저장소가 꺼져 있으면 이 검사를 하지 않는다(2026-12-03, 구현 세션 질문에 답함). 그때 업로드는 저장소 확인에서 `503`으로 끝나고, 등록 정보 제출은 등록부가 `NONE`일 수밖에 없어(§9 시작 검사) `503`으로 끝난다. 그래서 쓰기 허가까지 가는 요청이 없다. 연결 풀을 작게 띄우는 다른 모듈의 테스트가 곡 설정을 몰라도 된다. 쓰기 허가를 쓰는 설정(저장소 켬)은 모두 이 검사를 받는다.
- `music.write-wait`가 1ms 이상 5초(db_timeouts/00 잠금 대기 최댓값) 이하가 아니면 서버 시작을 막는다(ADR 07 D5). 이 검사는 저장소 설정과 관계없이 한다.
- 앱은 파일을 따로 복사하지 않는다. SHA-256 계산, 형식 판별, 길이 측정, S3 전송 모두 Tomcat이 쓴 파트 파일을 다시 열어 읽는다. 복사본을 두면 디스크 사용이 두 배가 되고, 복사 중 실패한 파일을 지우는 일이 생긴다.

**등록 정보 제출**: 외부 조회는 트랜잭션 앞에서 한다. 외부 응답을 기다리는 동안 DB 연결과 잠금을 잡지 않기 위해서다(04 §3.2). 트랜잭션 안에서는 잠금 → 검사 4·7·9를 다시 읽음(조회하는 동안 바뀌었을 수 있다) → 등록증 put → 등록 칸 UPDATE → 이전 등록증 키를 `deleteAfterCommit`에 넣는다.

**S3 호출 시간 상한**: S3 클라이언트에 `apiCallAttemptTimeout` 5초, `apiCallTimeout` 15초(SDK 재시도 포함, 설정값)를 건다. 한 트랜잭션은 파일을 최대 6개(음원 1 + 이용허락서 5) 올린다. "6 × `apiCallTimeout` < `transaction_timeout`"이 아니면 설정 오류로 서버 시작을 막는다. S3가 느려도 트랜잭션 수명 안에서 실패로 끝나게 하기 위해서다.

**응답 시간 상한**(2026-12-03, PR 사람 리뷰 지적 반영): 곡 쓰기 한 요청의 최악 응답 시간은 "파싱 자리 대기 + 쓰기 허가 대기 + `transaction_timeout` + 정리 삭제 호출 1번(`apiCallTimeout`)"이다. 기본값은 3 + 3 + 120 + 15 = 141초다. 이 합이 앞단 nginx `proxy_read_timeout` 150초(§7.1)보다 짧지 않으면 설정 오류로 서버 시작을 막는다. 150초는 앱 상수로 두고 README의 nginx 값과 같은 값임을 테스트로 고정한다. 그래서 정리 삭제는 키 수와 상관없이 S3 호출 1번이다(§6).

## 6. 커밋 결과와 S3 객체

`MusicTransactions.write(Deadline, ErrorCode, Function<Scope, T>)`가 쓰기 허가·DB·S3 순서 규칙을 가진 유일한 곳이다. `@Transactional`·`TransactionTemplate`을 쓰지 않고 `PlatformTransactionManager`를 직접 부른다. 두 방식은 커밋 전 실패와 커밋 실패를 같은 예외로 섞기 때문이다.

| 상황 | 분류 | S3 |
|---|---|---|
| `getTransaction` 뒤 `set_config`나 body가 던짐(COMMIT을 보낸 적 없음) | RolledBack | 기록한 키를 지운다. 롤백이 실패해도 지운다. 연결과 쓰기 허가를 놓은 뒤 지운다(ADR 07) |
| `commit()`이 `UnexpectedRollbackException`을 던짐 | RolledBack | 지운다 |
| `commit()` 예외의 원인에 서버 응답이 있는 `PSQLException`(`getServerErrorMessage() != null`)이 있고 SQLState가 `23xxx`·`40001`·`40P01` | RolledBack | 지운다 |
| 그 밖 전부(`08xxx`, `25P04`, `40003`, `57P0x`, 서버 응답 없는 예외, `SQLException` 없음) | Unknown | 남긴다. ERROR 한 줄(메시지 없음)과 `500`. NSU-241 정리 작업이 유예 뒤 지운다. 곡 삭제의 커밋 결과 미상은 [music_upload/09](09_music_delete.md) §5의 정리 작업이 지운다 |
| 커밋 성공 | Committed | 쓰기 허가를 놓은 뒤 `deleteAfterCommit`에 넣은 키를 지운다. 실패하면 WARN. 삭제한 곡의 키는 [music_upload/09](09_music_delete.md) §5, 그 밖의 키는 NSU-241 정리 작업이 지운다 |

- **지우는 방법**: 지울 키(최대 6개)를 `DeleteObjects` 한 번으로 지운다(`apiCallTimeout` 15초 한 번). 키마다 `DeleteObject`를 차례로 부르면 마지막 PUT이 실패한 업로드의 정리에만 6 × 15초가 더 걸려, 트랜잭션 수명과 합쳐 nginx 150초를 넘고 앱 응답 전에 `504`가 난다(§5 응답 시간 상한). 응답의 키별 실패(`Errors`)와 호출 자체의 실패는 키마다 WARN을 남기고 정리 작업에 맡긴다(지금과 같은 처리. 삭제한 곡의 키는 [music_upload/09](09_music_delete.md) §5, 그 밖의 키는 NSU-241). 권한은 `s3:DeleteObject` 그대로다. 버전 관리를 켜지 않은 버킷이라 `versionId` 없이 지운다.

- 허용 목록 방식이다. "롤백이 확실하다"는 서버 응답이 있는 경우만 지우고, 모르는 경우는 모두 남긴다. `57P01`(관리자 종료)·`40003`(완료 상태 모름)·`25P04`(트랜잭션 시간 초과)처럼 커밋됐을 수 있는 경우에 원본을 지우면, 커밋된 곡이 없는 파일을 가리킨다(04 §2.4).
- 바깥 트랜잭션에 참여하지 않는다. `status.isNewTransaction()`이 아니면 `IllegalStateException`이다. 바깥 트랜잭션에 섞이면 커밋 시점을 이 메서드가 모른다.
- 이 트랜잭션에는 `TransactionSynchronization`을 등록하지 않는다. Spring `commit()`은 물리 커밋 뒤 `afterCommit` 콜백의 예외도 던질 수 있어서, 등록하면 "커밋 성공"이 "커밋 실패"로 보인다.
- **키를 소유하는 규칙**: 키는 서버가 만든 UUID로 만들고, PUT하기 전에 기록한다. PUT에는 `If-None-Match: *`를 붙인다. `412`(이미 있는 객체)면 실패로 처리하되 키는 기록에 남겨 롤백 때 지운다(2026-12-03, 구현 리뷰 backend-verify 지적 반영). SDK 재시도가 켜져 있어(§5), 첫 PUT이 저장된 뒤 응답을 잃으면 재시도가 `412`를 받는다. 그 객체는 이 요청이 올린 것이므로 기록에서 빼면 실명 서류가 남는다(04 §2.4 위반). 키는 요청·파일마다 새로 만든 UUID라 다른 요청의 객체와 겹치지 않는다. 그래서 `412`를 "남의 객체"로 보지 않고, 대신 키가 요청마다·파일마다 다름을 테스트로 고정한다. PutObject의 SDK 재시도를 끄는 안은 일시적인 S3 `5xx`에 업로드가 바로 실패하고 §5의 재시도 시간 계산을 바꿔서, 그대로 두고 NSU-103에 맡기는 안은 그 전까지 서류가 남아서 쓰지 않는다. 응답을 잃은 PUT도 객체가 생겼을 수 있으므로 기록에 남겨 롤백 때 지운다. 없는 키의 `DeleteObject`는 성공으로 끝나 해가 없다. LocalStack이 `If-None-Match`를 지원하는지는 구현 때 확인하고, 지원하지 않으면 그 분기는 저장소 대역으로 테스트한다(확인 필요).
- 파일 여러 개 중 가운데 PUT이 실패하면 body가 던지므로 RolledBack이고, 기록한 키(올린 것과 실패한 것)를 모두 지운다.
- **버킷 버전 관리는 한 번도 켜지 않은 상태여야 한다**(2026-12-03, PR 전 Codex 리뷰 지적 반영). 버전 관리를 켠 버킷(`Enabled`·`Suspended`)에서는 `versionId` 없는 `DeleteObject`가 삭제 표식만 더한다. 그러면 실명·서명이 든 이전 서류가 이전 버전으로 남아 04 §2.4·§3.3의 삭제가 지켜지지 않는다. `music.storage.enabled=true`면 서버가 시작할 때 `GetBucketVersioning`으로 확인한다. 상태가 비어 있지 않거나 확인 호출이 실패하면 서버 시작을 막는다(fail-closed). IAM에 `s3:GetBucketVersioning`을 더한다. `versionId`를 기록해 그 버전을 지우는 안은 쓰지 않는다. 응답을 잃은 PUT(위 `412` 경우)은 `versionId`를 모르고, 정리 작업(NSU-103·241)도 버전 목록 조회·버전 삭제 권한이 더 필요하기 때문이다.

## 7. multipart 경계

### 7.1 설정

| 설정 | 값 | 이유 |
|---|---|---|
| `spring.servlet.multipart.enabled` | `true`(지금 `false`를 지운다) | logging/00 Decision 7-6이 NSU-89에 넘겼다 |
| `spring.servlet.multipart.resolve-lazily` | `true` | 파싱을 첫 파트 접근까지 미룬다. 기본값은 `false`(Spring Boot 4.1.1 설정 메타데이터) |
| `spring.servlet.multipart.max-file-size` | `10MB` | ADR 00 |
| `spring.servlet.multipart.max-request-size` | `36MB` | ADR 00 |
| `spring.servlet.multipart.file-size-threshold` | `0B`(기본값) | 파일을 힙에 올리지 않는다 |
| `server.tomcat.max-part-count` | `20`(기본 50) | 정상 요청은 이용허락서를 뺀 파트 8개 + 이용허락서 최대 5개다. 이용허락서 상한(설정값)을 올리면 이 값과 요청 상한 36MiB도 함께 고친다 |
| `server.tomcat.max-part-header-size` | `2KB`(기본 512B) | 긴 한글 파일 이름(UTF-8 3바이트)이 기본값에 걸리지 않게 한다 |
| `server.tomcat.max-swallow-size` | `40MB`(기본 2MB. Boot의 MB는 MiB) | 요청 상한 36MiB보다 크다. 본문을 읽기 전에 거절해도 Tomcat이 남은 본문을 읽어 버린 뒤 닫아 응답이 전달된다(§11.2) |
| `server.tomcat.max-http-form-post-size` | `64KB`(그대로) | Tomcat은 multipart의 텍스트 파트 합계에도 이 값을 쓴다. 넘으면 `400 VALIDATION_ERROR`(§7.4) |
| 앞단 nginx(NSU-129) | 업로드 두 경로만 별도 location에서 `client_max_body_size 37m`. 그 밖 `/api/`는 `1m` 그대로(request_body_limit/00 Decision 9) | `1m`이면 1MiB가 넘는 음원이 nginx의 HTML `413`으로 막힌다. `37m`이면 36MiB 초과도 앱이 `413`으로 답한다. 같은 두 location에 `proxy_read_timeout 150s`도 둔다(2026-12-03, 구현 리뷰 발견). 곡 쓰기는 S3 PUT 최대 6번(호출마다 재시도 포함 15초)으로 트랜잭션 수명 `music.transaction-timeout`(2분)까지 걸릴 수 있어, nginx 기본 60초면 nginx가 `504`로 끊은 뒤에도 서버는 커밋할 수 있고 화면은 결과를 모른다. 150초는 2분에 자리·허가 대기(각 3초)와 롤백 정리 삭제 호출 1번(15초)을 더한 141초보다 길다(§5 응답 시간 상한, 2026-12-03 PR 사람 리뷰 반영). 합이 150초 이상이면 서버가 시작하지 않으므로, 설정을 늘리려면 이 값과 앱 상수를 함께 고친다 |

- 설정은 `config/web.properties`에 둔다(ADR 00의 "`application.yml`"을 보정한다). `config/logging.properties`의 `spring.servlet.multipart.enabled=false` 줄과 그 주석을 지운다.
- 곡 기능 설정(대기 상한, 자리 수, 등록부, 저장소)은 새 `config/music.properties`(`MusicProperties`)에 둔다. `MusicConfig`가 `@PropertySource("classpath:config/music.properties")`로 읽는다(`IdentityVerificationConfig`·`UserRequestLimitConfig`와 같은 방식). `application.properties`의 `spring.config.import`는 고치지 않는다.
- logging/00 AC3의 "multipart 꺼짐" 테스트는 §13의 "파싱 분류" 테스트(가짜 이메일과 NUL 파일 이름)로 바꾼다. logging/00에 이행 기록을 적었다.

### 7.2 업로드 경로 밖의 multipart

multipart를 켜면 Boot는 `MultipartConfigElement`를 DispatcherServlet 전체에 건다. 그러면 Tomcat은 어느 경로든 `getParameter*`가 불릴 때 multipart 본문을 파싱한다(request_body_limit/00 "NSU-89에 넘기는 것"). 그래서 `RequestBodyLimitFilter`가 본문을 읽기 전에 다음처럼 가른다.

| 요청 | 처리 |
|---|---|
| `Content-Type: multipart/*`이고 `@MultipartEndpoint` 매핑의 메서드·경로 | 64KiB 래퍼 없이 통과. 크기는 §7.1의 multipart 상한이 맡는다 |
| `Content-Type: multipart/*`이고 그 밖의 경로(메서드 무관, 공개 `GET` 포함) | 본문을 읽지 않고 `415`. 인증보다 먼저다. 필터가 응답을 직접 쓴다(`413`과 같은 방식). `Content-Type: application/problem+json`이고 본문은 Spring이 다른 경로의 `415`에 쓰는 `ProblemDetail`과 같은 모양(`type`·`title`·`status`·`detail`·`instance`. 요청 경로를 URI로 만들 수 없으면 `instance`만 빼고 `415`는 그대로 보낸다)이며 `detail`은 고정 문구다. 모양이 같은지 테스트로 대조한다 |
| multipart가 아님 | 지금과 같다(64KiB, 00 §12) |

- 허용 경로는 `@MultipartEndpoint`가 붙은 매핑(메서드와 경로 패턴)에서 시작할 때 만든다. 경로를 손으로 적는 목록을 두지 않는다.
- 필터 안의 순서: ① 업로드 매핑의 multipart는 그대로 통과 ② `Content-Length`가 64KiB를 넘으면 `413`(지금과 같다) ③ 그 밖의 multipart는 `415` ④ 나머지는 64KiB 래퍼. 업로드 밖 multipart라도 길이를 밝힌 큰 요청은 `413`이다(00 §12).
- 대조 테스트를 둔다: "multipart를 받는 매핑(`consumes`가 multipart) ⇔ `@MultipartEndpoint`". 한쪽만 바꾸면 실패한다.
- 이 거절은 업로드가 아닌 경로의 동작을 바꾼다. 지금은 JSON API에 multipart를 보내면 인증 뒤 Spring의 `415`이고, `GET`에 multipart 헤더를 붙이면 본문을 무시한다. 바뀐 뒤에는 둘 다 인증보다 먼저 `415`다. 정상 클라이언트는 그런 요청을 보내지 않는다. 00 §12에 한 줄로 적는다.

### 7.3 파트 읽기 (`MultipartFormParts`)

- 첫 접근은 Spring 래퍼의 파싱 메서드(`getMultiFileMap()` 등 `initializeMultipart`를 거치는 것)로 시작한다. 파싱 실패는 여기서 한 번에 잡아 §7.4대로 분류한다.
- 텍스트 값은 `Part`에서 직접 읽는다. `getSubmittedFileName() == null`인 파트만 텍스트로 본다. UTF-8로 엄격하게 읽는다. 올바르지 않은 바이트를 대체 문자(`U+FFFD`)로 바꾸지 않고 `400 VALIDATION_ERROR`로 거절한다(2026-12-03, PR 전 Codex 리뷰 지적 반영). 바꾸면 제출자가 보내지 않은 제목이 저장된다. 칸마다 길이 상한을 둔다.
- `getParameter*`를 부르지 않는다. Spring 래퍼가 `getParameterValues`를 재정의하지 않아 Tomcat이 직접 파싱하고(`guard`를 거치지 않음), 쿼리 문자열 값도 섞이기 때문이다. 쿼리 문자열은 읽지 않는다.
- 파트 종류와 이름이 계약과 다르면 `400 VALIDATION_ERROR`다.
  - 파일 이름의 파트(`file`, `licenseFiles`, `certificate`)가 텍스트로 옴
  - 텍스트 이름의 파트가 파일로 옴
  - 반복할 수 없는 이름(`licenseFiles` 말고 모두)이 두 번 옴
  - 계약에 없는 이름의 파트가 옴
- 파일 이름과 파트의 `Content-Type`은 판정·키·로그에 쓰지 않는다(04 §2.1).

### 7.4 파싱 실패 분류

원인 사슬의 예외 타입으로 가른다. 메시지 문자열은 보지 않는다. Spring이 메시지로 만든 `MaxUploadSizeExceededException` 여부도 믿지 않고, 그 아래 Tomcat 예외 타입을 본다. 아래 순서대로 보고 처음 맞는 줄로 정한다. Tomcat의 `InvalidParameterException`은 `IllegalStateException`의 하위 타입이고 크기 초과와 파트 수 초과를 함께 감싸므로, 타입 하나만 보고 정하지 않는다.

| 순서 | 원인 사슬에 있는 타입 | 분류 |
|---|---|---|
| 1 | `FileSizeLimitExceededException`(파일 하나 10MiB 초과) | TOO_LARGE |
| 2 | `SizeLimitExceededException`이고 `getPermittedSize()`가 설정한 요청 상한(`max-request-size`, 36MiB)과 같음 | TOO_LARGE |
| 3 | 그 밖의 `SizeLimitExceededException`. Tomcat은 파트 머리말이 `max-part-header-size`(2KiB)를 넘어도 이 타입을 던진다(`MultipartStream.readHeaders`) | INPUT |
| 4 | `FileCountLimitExceededException`(파트 21개 이상). Tomcat이 `InvalidParameterException`에 `413`을 달아도 따르지 않는다(계약 04 §5는 `400`) | INPUT |
| 5 | `InvalidFileNameException`(NUL 등. `RuntimeException` 직속) | INPUT |
| 6 | 원인 사슬 어디에든 클라이언트 쪽 오류가 있음(`ClientAbortException`, `EOFException`, `SocketTimeoutException`, 본문이 중간에 끝난 `MalformedStreamException`). 감싼 타입은 보지 않는다 | INPUT |
| 7 | 그 밖의 `IOFileUploadException`. Tomcat은 파트를 임시 파일로 복사하다 난 모든 `IOException`을 이 타입으로 감싸므로 디스크 쓰기 실패도 여기 든다 | SERVER |
| 8 | 그 밖의 `FileUploadException`(깨진 스트림, 잘못된 `Content-Type`·경계) | INPUT |
| 9 | 원인 사슬에 `IOException`이 있음(`UncheckedIOException`이 감싼 것 포함). 예: 임시 디렉터리 없음, 임계값 `0B`라 디스크에 저장된 텍스트 파트를 Tomcat이 다시 읽다 실패(`DiskFileItem.get()`이 `UncheckedIOException`으로 감싼다) | SERVER |
| 10 | 그 밖의 `RuntimeException`. 예: Tomcat이 텍스트 파트 합계 64KiB 초과에 던지는 `IllegalStateException`, Spring이 파트의 `Content-Disposition`(잘못 인코딩된 `filename*` 등)을 해석하다 던지는 `IllegalArgumentException` | INPUT |
| 11 | 그 밖 전부(`Error`) | SERVER |

**분류 기본값은 "파싱 호출 안의 예외는 입력 오류"다(2026-12-02 설계 리뷰 반영).** 리뷰가 표에 없던 입력 오류 경로 두 개(파트 머리말 2KiB 초과가 `413`, `Content-Disposition` 해석 오류가 `500`)를 찾았다. 경로를 하나씩 더하는 대신 기본값을 바꿨다.

**단, 원인 사슬에 I/O 예외가 있으면 서버 오류다(2026-12-02 설계 리뷰 2차 반영, 일반화).** 2차 리뷰가 디스크 읽기 실패가 `UncheckedIOException`으로 감싸져 `RuntimeException` 줄에 걸려 `400`이 되는 경로를 찾았다. 같은 종류의 지적이 두 번째라, 감싼 타입을 하나 더 적지 않고 원칙을 정했다. 클라이언트 원인 허용 목록(1~6번)과 Tomcat 파싱 예외(7·8번)를 지나고 나면, 원인 사슬에 `IOException`이 있으면 SERVER이고 없는 `RuntimeException`만 INPUT이다. 서버 자원은 I/O로만 실패하고, 입력이 만든 실패는 I/O 원인 없이 던져진다는 것이 이 경계의 가정이다. 가정이 깨지는 예외는 9번 줄로 `500`과 ERROR가 남으므로 묻히지 않는다.

- 이 분류는 `MultipartFormParts`의 파싱 호출(첫 파트 접근) 안에서 난 예외에만 쓴다. 그 호출이 읽는 것은 모두 클라이언트가 보낸 본문이라, 그 안의 `RuntimeException`은 입력이 만든 것으로 본다. 파싱 뒤의 코드(판정, DB, S3)에서 난 예외는 평소처럼 `500`이다.
- `500`으로 남는 것은 서버 자원에서 나는 `IOException` 계열(임시 파일 쓰기·다시 읽기, 임시 디렉터리)과 `Error`뿐이다.
- 크기 초과는 타입이 같아도 Tomcat 예외가 담은 허용 크기를 설정값과 비교해 `413`(요청 전체)과 `400`(파트 머리말)을 가른다. 메시지는 보지 않는다.
- 10번 줄로 `400`이 된 경우는 예외 클래스 이름만 담은 WARN 한 줄을 남긴다. Tomcat·Spring의 버그가 `400`에 묻히지 않게 하기 위해서다. 메시지와 파일 이름은 남기지 않는다.

| 분류 | 응답과 로그 |
|---|---|
| TOO_LARGE | `MaxUploadSizeExceededException`으로 던져 Spring 표준 `413` `ProblemDetail`(04 §2.2). 로그 없음 |
| INPUT | `400 VALIDATION_ERROR`(`{code, message}`). 로그 없음(10번 줄만 예외 클래스 이름 WARN 한 줄) |
| SERVER | multipart가 아닌 예외로 감싸 `500`. 메시지 없는 ERROR 한 줄 |

- 6번 줄의 원인 목록은 허용 목록이다. 목록에 없는 원인은 SERVER로 남아 ERROR 로그가 남는다. 모르는 실패를 입력 오류로 숨기지 않기 위해서다.
- 원인에는 파일 이름 원문이 들어 있다(logging/00 Decision 7-6). 어느 분류든 예외 메시지와 파일 이름을 로그 문장에 넣지 않는다.
- 파트 수 초과에 Tomcat이 `413`을 다는 것은 Tomcat 11.0.24 소스로 확인했다(`Request`가 `SizeException`과 `FileCountLimitExceededException`을 `InvalidParameterException(e, 413)`으로 바꾼다). 파트 머리말 초과는 `413`이 아니다. 어느 Tomcat 예외가 어느 줄에 걸리는지는 실제 Tomcat(`RANDOM_PORT`) 테스트로 고정한다(§13).

## 8. 검사 순서

계약(04 §2.2·§3.2)의 순서를 지킨다. 비싼 측정(파일 읽기)은 잠금 밖에서 미리 하고, 결과는 계약 순서대로 잠금 안에서 보고한다. 아래 "본문"은 본문을 읽기 전인지 뒤인지다.

**업로드**

| 단계 | 어디서 | 본문 | 결과 |
|---|---|---|---|
| 1 로그인 | Spring Security | 전 | `401` |
| (1-1 시연 서버 허용 목록) | NSU-158 필터 | 전 | `403 DEMO_WRITE_NOT_ALLOWED`. NSU-89 범위 밖 |
| 2 역할 ARTIST | `SecurityConfig` URL 규칙(본문 파싱보다 먼저), 메서드의 `@PreAuthorize`(두 번째 방어선) | 전 | `403 ACCESS_DENIED`. 한도를 세지 않는다 |
| 1-2 요청 한도 | `@UserRequestLimit` advisor | 전 | `429`. 여기부터 센다 |
| 2 계정 `ACTIVE` | music 안의 잠금 없는 읽기(`role = 'ARTIST' AND status = 'ACTIVE'`). `ArtistWriteAccess.require`는 트랜잭션 안에서만 부를 수 있고 `FOR SHARE`를 걸어 여기 쓰지 않는다 | 전 | `403 ACCESS_DENIED` |
| 2-1 본인확인 | `IdentityVerifications.isVerifiedArtist` | 전 | 거짓이면 `ACTIVE`를 다시 읽어, 그사이 정지됐으면 `ACCESS_DENIED`, 아니면 `IDENTITY_VERIFICATION_REQUIRED`. `isVerifiedArtist`는 `ACTIVE`도 함께 보기 때문이다 |
| 2-2 저장소 켜짐, 파싱 자리 | `MusicProperties`, `MusicRequestSlots` | 전 | `503 MUSIC_UPLOAD_UNAVAILABLE` |
| 3 파트 검증 | `UploadForm` | **여기서 파싱** | `400`(04 §2.2 3①~⑥), `413` |
| 측정 | SHA-256, 음원 형식·길이, 이용허락서 형식·크기 | 후 | 결과만 `ContentVerdict`에 담고 아직 보고하지 않는다 |
| 3-1 쓰기 허가 | `MusicRequestSlots` | 후 | `503 MUSIC_UPLOAD_UNAVAILABLE` |
| 트랜잭션 | 잠금 → 4 같은 파일 → 5 중단 기록 → 5-1 AI 거절 기록 → 6 곡 수 → 7·8·9 `ContentVerdict` → `Create`면 put + insert | 후 | 04 §2.2 4~9 |

**등록 정보 제출**

| 단계 | 어디서 | 본문 | 결과 |
|---|---|---|---|
| 1, (1-1), 2 역할, 요청 한도, 2 `ACTIVE` | 업로드와 같다 | 전 | |
| 3 `musicId` 형식 | 서비스 | 전 | `400 INVALID_MUSIC_ID` |
| 4 내 곡 | `MusicTable` 잠금 없는 읽기 | 전 | `404 MUSIC_NOT_FOUND` |
| 4-1 파싱 자리 | `MusicRequestSlots` | 전 | `503 COPYRIGHT_REGISTRATION_BUSY` |
| 5 파트 검증 | `RegistrationForm` | **여기서 파싱** | `400`, `413` |
| 6·6-1 본인확인·이름 | `IdentityVerifications` | 후 | `403` |
| 7 중단 | 4에서 읽은 행 | 후 | `409` |
| 8 등록증 형식·크기 | `EvidenceFormat` | 후 | `400`, `413` |
| 9 번호 사전 검사 | `MusicTable` | 후 | `409` |
| 10 등록부 조회 한도 | `RegistryLookupQuota` | 후 | `429` |
| 11 조회, 12 대조 | `CopyrightRegistry`, `RegistryMatch` | 후 | `503`, `400` |
| 13 쓰기 허가, 트랜잭션 | 잠금 → 4·7·9 다시 읽기 → put → UPDATE | 후 | `404`·`409`·`503 COPYRIGHT_REGISTRATION_BUSY` |

- 본문을 읽기 전의 거절(`401`·`403`·`429`·`503`)도 Tomcat이 남은 본문을 40MB까지 읽어 버린 뒤 연결을 닫으므로 응답이 브라우저에 닿는다(§11.2). 응답은 업로드를 다 보낸 뒤에 나온다.
- 업로드의 2-1이 파싱보다 먼저라, 본인확인을 하지 않은 계정은 임시 파일을 만들지 않는다. 등록 정보 제출은 계약이 파트 검증(5)을 본인확인(6)보다 먼저 두어서 파싱한 뒤 본다.

## 9. 등록부 조회와 요청 한도

**등록부 제공자** (`CopyrightRegistry`, 설정 `music.registry.provider`)

| 값 | 동작 |
|---|---|
| `NONE`(기본) | 조회하지 않고 검사 11에서 `503 COPYRIGHT_REGISTRY_UNAVAILABLE` |
| `DEMO` | 시연용 가상 등록부(`DemoCopyrightRegistry`). 설정에 적힌 레코드 1건만 `Found`이고, 다른 번호는 모두 `NotFound` → `400 COPYRIGHT_REGISTRATION_MISMATCH` |

- 2026-12-02 사용자 결정: 12-12 시연은 실제 등록곡 없이 가상 등록부로 대조 장면을 보인다. 팀원 전원이 조건에 맞는 곡이 없다고 답해 identity_verification/00 Rejected "시연 서버에서 등록부 조회도 Mock"의 재검토 조건이 충족됐다.
- 바꾸는 것은 조회 결과의 출처뿐이다. 검사 10(조회 한도)과 검사 12(번호·분류·제호·이름 비교, `RegistryMatch`)는 실제 등록부와 같은 코드를 탄다. 비교할 이름은 제출자의 본인확인 이름뿐이고, 이름을 입력받는 칸은 없다. 대조용 아티스트 B는 가상 이름으로 만든 Mock 본인확인 시드 계정이다(NSU-129). Mock 본인확인은 시드 스크립트로만 만든다(identity_verification/00).
- 가상 레코드 값 4개는 `config/music.properties`에 키만 두고 시연 서버 환경 변수로 넣는다: `music.registry.demo.registration-number`, `.classification`, `.title`, `.holder-name`(저작자·권리자 이름 1명). 값은 NSU-129가 정한다. 실제 사람의 이름이나 등록증을 쓰지 않는다.
- 다음이면 서버 시작을 막는다(fail-closed). HTTP로 제공자를 고르거나 실행 중에 바꾸는 경로는 없다.
  - `provider`가 목록에 없는 값
  - `DEMO`인데 `app.environment`가 `DEMO`가 아님(지금 환경은 `DEMO`뿐이다. 운영 환경이 생길 때 가상 등록부가 따라가지 않게 한다)
  - `DEMO`인데 값 4개 중 빈 것이 있음
  - 가상 등록번호가 `DEMO-`로 시작하지 않거나 계약의 등록번호 길이(30자)를 넘음. 실제 등록번호와 겹칠 수 없게 해, 실제 번호를 낸 사람이 가상 레코드와 일치하는 일을 막는다
  - 가상 등록번호에 제출값과 같은 정규화(`RegistrationNumber.of()`, 앞뒤 공백 제거 등)를 적용하면 값이 바뀜(2026-12-03, PR 전 Codex 리뷰 지적 반영). 제출값은 정규화한 뒤 설정 원문과 비교하므로, 그런 설정이면 유일한 가상 레코드가 늘 불일치한다. 제목·이름은 대조할 때 양쪽을 같은 규칙으로 맞추므로 해당하지 않는다
  - 가상 분류가 `RegistryMatch`가 음악으로 받는 값이 아님(시연이 늘 불일치로 끝나는 설정을 막는다). 그 값은 문자열 `음악` 하나이고, 앞뒤 공백을 지우고 NFC로 맞춘 뒤 비교한다(2026-12-02 구현 질문에 답함). 실제 등록부의 분류 값은 NSU-195가 응답으로 확인하고 그때 대응을 더한다
  - `NONE`이 아닌데 `music.storage.enabled=false`
- 일치하면 곡에 `registration_registry`(§4)를 남긴다. `DEMO`로 일치한 곡은 응답 `rights.registrySource = "DEMO"`, Trust Profile `COPYRIGHT`의 `provider = "DEMO"`이고, 화면은 "시연용 가상 등록부와 일치"로 표시한다(04 §1.1, 01 §4.3).
- **출처는 DB에서 화면까지 끊기지 않게 이 PR이 함께 바꾼다(2026-12-02 설계 리뷰 2차 반영).** 등록부 출처를 곡마다 남겨도 중간 한 곳이 값을 버리면 가상 일치가 실제 일치처럼 보인다. 그래서 세 곳을 같은 PR에서 바꾸고, 출처 둘을 함께 가진 아티스트로 끝까지 확인한다(§13).
  - DB → Trust Profile: `MusicCopyrightVerificationSource`가 `registration_registry`를 trust 모듈의 `VerificationProvider`로 바꾼다. 이 enum에 `DEMO`·`COPYRIGHT_COMMISSION`을 더한다(지금 값은 `YOUTUBE`·`SOUNDCLOUD`뿐). 바꾸는 `switch`에 `default`를 두지 않아, 등록부 값이 늘면 컴파일 오류가 난다.
  - Trust Profile → 화면: `frontend/src/features/my-page/verification-badge.js`의 `describeOne`은 지금 `COPYRIGHT`를 `provider`와 상관없이 "등록부 저작자·권리자와 실명 일치"로 그린다. `provider`로 가른다(2026-12-03 결정으로 이 PR 범위에서 빼고 프론트 담당에게 요청한다. 반영 시점은 아래 줄): `COPYRIGHT_COMMISSION`은 지금 이름, `DEMO`는 "시연용 가상 등록부와 일치", 모르는 값은 "저작권 등록부와 일치"이고 배지 색을 켜지 않는다(모르는 출처를 실제 등록부로 보이지 않게). 이 파일은 김동엽이 만들었다(Trust Profile 화면과 내 정보 화면이 함께 쓴다).
  - 화면 반영 전에도 팀만 접속하는 동안은 `provider = DEMO`를 켤 수 있다. 그동안 `COPYRIGHT` 배지를 그리는 화면 2개(Trust Profile 화면, 내 정보 화면)는 열지 않는다. 외부에 공개하기 전에는 이 화면 변경이 반영돼 있어야 한다(2026-12-03 사용자 결정 3B, NSU-129 문서가 운영 조건을 정한다).
- **시연 시드 곡의 권리 근거는 `DEMO_SEED`다(2026-12-02, design-nsu-129 질문에 답함).** 대조할 아티스트 B의 곡은 AI로 만든 시연용 음원이다. 일반 업로드로 올리면 누군가 "직접 작사·작곡·편곡"과 이용 동의를 대신 체크해야 하는데, 사실과 다르고 사용자 인계("일반 업로드의 자작곡 확인을 대신 체크하지 않는다")에 어긋난다. 그래서 시드가 곡을 직접 만든다. A의 시연 업로드는 2026-12-02 사용자 결정으로 예외다(NSU-129 대본). 즉시 추천의 배포 기준(`docs/runbook/demo_deployment.md` §4)을 채우는 추천 곡을 AI로 만든 음원으로 올리는 시연 업로드도 2026-12-03 사용자 결정으로 예외다. 두 예외 모두 시연 서버에만 해당하고 일반 업로드 경로(이 ADR의 검사)를 거친다. 실제 서비스의 업로드 규칙은 그대로다.
  - `music.rights_basis`에 `DEMO_SEED`를 더한다. `DEMO_SEED`면 신고 4개와 동의 버전·동의 시각 여섯 칸이 모두 `NULL`이고, 다른 근거면 여섯 칸이 모두 있어야 한다(CHECK 하나). 아무도 하지 않은 신고·동의가 DB에 남지 않는다.
  - `DEMO_SEED` 곡은 seed 소스 세트(`backend/src/seed`, 시드 jar에만 있고 서버 jar에는 없다)의 `music` 패키지 시드 클래스만 만든다. 업로드 경로의 `UploadPolicy`는 `DECLARED`만 만든다(`Create`의 근거는 상수). 서버 jar에 그 시드 클래스가 없음은 기존 `ServerJarContentsTest`에 한 줄 더해 확인한다. 시드는 업로드와 같은 S3 키 규칙(`ObjectKey.aiSample`), SHA-256, `audio_revision = 1`을 쓰고, 등록 칸 5개는 모두 비운다. 실행 조건은 identity 시드와 같다(DEMO 환경, NSU-129).
  - 시드 곡 클래스는 NSU-89가 실행 진입점까지 만든다(2026-12-03, 구현 세션 질문에 답함). `com.nsu.capstone.music.DemoMusicSeed`의 `main`이 표준입력 세 줄(아티스트 이메일, 곡 제목, MP3 파일 경로)만 읽는다. 환경 변수와 명령행 인수로는 값을 받지 않는다(`IdentitySeed`와 같은 이유). HTTP 포트를 열지 않고(`server.port=-1`), Flyway와 예약 작업을 끈다. 실행은 같은 시드 jar에서 `java -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dloader.main=com.nsu.capstone.music.DemoMusicSeed -cp <seed.jar> org.springframework.boot.loader.launch.PropertiesLauncher`이고(인코딩 옵션 세 개의 이유는 ADR `demo_environment/03`) `build.gradle`은 바꾸지 않는다. MP3는 업로드와 같은 측정기와 길이 규칙으로 검사하고, 아티스트당 곡 상한도 같다. 같은 아티스트의 살아 있는 곡에 같은 파일(SHA-256)이 있으면 새로 만들지 않고 실패한다. 성공하면(종료 코드 0) 표준출력에 `musicId=<UUID>` 한 줄을 로거가 아닌 표준출력으로 찍는다. 시연 대본이 B의 곡 ID를 받아야 하는데 내 곡 목록 API가 아직 없고, 콘솔 로그는 JSON(logstash)이라 `grep '^musicId='`로 그 줄만 골라낼 수 있게 하기 위해서다(2026-12-03, design-nsu-129 요청). 시드는 계정을 만들지 않는다. 이메일로 이미 있는 ARTIST 계정을 찾는다. B 계정과 Mock 본인확인은 NSU-129가 계정 시드와 `IdentitySeed`로 먼저 만든다. 시드 jar를 실제로 실행하는 테스트로 확인한다(출력 줄의 `musicId`가 만든 행과 같음 포함). NSU-129는 입력값을 준비해 이 명령을 실행한다. 진입점 없이 곡을 만드는 메서드만 두는 안은 실행 경로가 검증되지 않고 NSU-129가 시드 코드를 다시 고쳐야 해서 쓰지 않는다.
  - 응답 `rights.basis`에 `DEMO_SEED`가 나오고, 그 곡의 신고 4개(`isCover` 등)는 `null`이다(04 §1.1).
  - 추천 후보에서 뺀다. NSU-48 `EligibilityFilter.hasAcceptedRightsBasis`의 `switch`(default 없음)에 `DEMO_SEED -> false`를 더한다. 시연 순서에 B 곡의 추천이 없고, 권리를 확인하지 않은 곡을 행사에 추천하지 않기 위해서다. Trust Profile `COPYRIGHT`의 곡 조건은 근거를 보지 않으므로 B는 대조 뒤 `COPYRIGHT`·`DEMO`를 받는다.
  - 등록 정보 제출(PUT)은 근거를 보지 않는다. `DEMO_SEED` 곡도 검사 4·7·9를 그대로 탄다.
- 등록부 이름·제호 비교는 양쪽을 NFC로 정규화한 뒤 한다(`RegistryMatch`, 2026-12-02). 가상 레코드 값은 환경 변수로 들어와 정규화 형식이 보장되지 않고, NSU-195의 외부 응답도 같다. 본인확인 이름(`IdentityName`)과 같은 정규화다.
- identity_verification/00이 "기록마다 (테스트) 표시"를 버린 결정은 본인확인에 대해 그대로다. 그 결정의 전제는 "`DEMO`의 본인확인은 모두 테스트라 배너 하나로 정확하다"였다. 등록부 출처에는 이 전제가 맞지 않는다. 같은 시연 DB에 가상 등록부 대조 결과와 (NSU-195 뒤) 실제 등록부 대조 결과가 함께 남을 수 있어, 배너로는 어느 곡이 어느 쪽인지 구분하지 못한다. 그래서 등록부 출처만 곡마다 남긴다.

**`OdcloudCopyrightRegistry`는 이 PR에서 만들지 않는다(NSU-195).** 한국저작권위원회 등록정보 OpenAPI(공공데이터포털 odcloud)의 필드 뜻(저작자·권리자 칸, 음악 분류 값, 등록번호 표기)은 서비스 키를 받은 뒤 실제 응답으로만 확인할 수 있다. 추측한 필드로 만들면 테스트가 추측을 굳힌다. NSU-195가 `provider = ODCLOUD`로 더할 때 따를 규칙은 다음과 같다.

- `RestClient.builder()`로 직접 만든다. 다른 곳에 주입되는 `RestClient` 빈을 등록하지 않는다(NSU-161).
- 연결 2초, 응답 5초(설정값). 재시도하지 않는다. 화면이 `503` 뒤 사용자 판단으로 다시 낸다.
- 서비스 키는 환경 변수로만 받는다. 키가 쿼리 문자열에 들어가므로 요청 URL을 로그에 남기지 않는다. `RegistryRecord`의 `toString`에 이름·제호가 나오지 않게 한다.
- 응답을 신뢰하지 않는다. 정상 응답이고 그 번호의 행이 없으면 `NotFound`(`400 MISMATCH`). 필수 칸이 없거나 타입이 틀린 행이 하나라도 있음, 응답 형식 오류, 시간 초과, `5xx`는 `Unavailable`(`503 COPYRIGHT_REGISTRY_UNAVAILABLE`)과 서버 로그(응답 원문 없음). 번호로 행을 거르기 전에 필수 칸부터 검사한다. 깨진 행을 건너뛰면 깨진 응답이 `503` 대신 `400`이 되기 때문이다.
- 일치한 곡의 `registration_registry`는 `COPYRIGHT_COMMISSION`이다.

**`RegistryLookupQuota`** (04 §3.2 검사 10, 사용자당 1시간 10회)

- Redis 1시간 고정 창(서울 시간 정각). `INCR`과 `EXPIRE`를 Lua 스크립트 하나로 실행한다. 따로 실행하면 그 사이 실패로 만료 없는 키가 남는다(`RedisPublicRequestLimitStore` 선례).
- Redis 오류면 서버 메모리 카운터로 센다(04 §3.2). Redis가 같은 창 안에 돌아오면 Redis 카운터로 돌아가고, 메모리에서 센 횟수는 합치지 않는다.
- 그래서 이 한도는 Redis가 정상일 때만 정확히 10회다. Redis 장애가 있는 창에서는 Redis 10회에 더해 **서버 프로세스마다** 메모리 10회가 더 허용된다. 메모리 카운터는 프로세스와 함께 사라지므로, 장애 중에 서버를 다시 시작하면 시작할 때마다 10회가 더 생기고, 서버가 여러 대면 대마다 10회다(서버 1대, 재시작 없음이면 최대 20회).
- 이 상한을 받아들이는 이유: 이 한도의 목적은 외부 등록부 API의 호출량 보호와 남용 억제이고, 남은 예산을 장애 중 재시작까지 지키려면 Redis 밖의 저장소가 또 필요하다. 지금 제공자 `DEMO`는 외부를 부르지 않는다. Redis 장애 중 재시작은 운영자가 하는 드문 일이다. NSU-195가 외부 API를 켤 때 공공데이터포털의 일일 호출 한도와 이 상한을 비교해 다시 본다(§12).
- 외부 조회 직전에만 센다. 형식이 틀린 요청은 세지 않는다.
- `shortcut: 등록부 조회 전용 고정 창 카운터, 메모리 대체 정책이 같은 공용 고정 창 장치가 생기면 옮긴다`. 재사용을 검토한 것: `@UserRequestLimit`(GCRA)은 "1시간 정확히 10회"를 맞추지 못하고 메서드 앞에서 센다. `BudgetLedger`는 package-private이다. `RedisPublicRequestLimitStore`는 Redis 장애 때 `503`이다.

**`RequestBudget.MUSIC`** (user_request_limit/00)

- 두 엔드포인트에 단다. 로그인 사용자의 쓰기는 모두 한도를 받는다는 커버리지 테스트(user_request_limit/00 테스트 1)를 지킨다.
- `OutagePolicy.MEMORY_FALLBACK`. 곡 등록은 Redis 장애 때 메모리 카운터로 넘어간다고 이미 정했다(user_request_limit/00 Context).
- `capacity=10`, `refill-every=PT1M`(설정값, 측정한 최적값이 아니다). 정상 사용(최대 3곡, 실패 재시도 3번, 등록 정보 제출)은 걸리지 않고, 36MiB 요청을 몰아 보내는 것은 막는다.
- 등록 정보 제출에는 `429`가 두 곳에서 날 수 있다. 메서드 앞의 `MUSIC` 한도와, 외부 조회 직전의 등록부 조회 한도(검사 10)다. 둘 다 `429 TOO_MANY_REQUESTS`와 `Retry-After`다.

## 10. MP3 길이 측정 (ADR 00 구현 방법 보정)

**ADR 00의 결정("MP3는 Tika, 길이는 실제 프레임으로")은 그대로다. 구현 방법만 바꾼다.**

- 확인한 사실(Tika 3.2.3 소스): `Mp3Parser`는 프레임 길이를 더하지만 메타데이터에는 첫 오디오 프레임의 샘플레이트만 준다. 그래서 "샘플레이트가 바뀌면 거절"을 할 수 없다. 프레임을 순회하는 `MpegStream`은 package-private이라 밖에서 쓸 수 없다. `main` 브랜치 소스도 Xing 계열 프레임을 길이에 더한 뒤에야 비트레이트 통계에서 뺀다.
- 확인한 사실(Tika 3.2.3 javadoc): 프레임 머리를 해석하는 `AudioFrame` 생성자 둘은 deprecated다. 권장 생성자는 비트레이트·샘플레이트를 이미 해석한 값으로 받는다. 남는 public 기능(`isAudioHeader`, `ID3v2Frame`의 태그 머리 읽기)은 몇 줄짜리다.
- 그래서 `Mp3FrameMeter`가 프레임 머리를 직접 해석하고 프레임을 따라간다. Tika 오디오 파서 모듈은 넣지 않는다. 몇 줄 때문에 파서 모듈과 그 전이 의존성을 들이지 않는다.
  - 앞의 ID3v2 태그는 머리 10바이트의 크기(syncsafe 정수. v2.4 footer 플래그면 10바이트 더)만 읽고 건너뛴다. 태그 크기 상한(설정값)을 넘으면 거절한다.
  - 프레임 머리 4바이트는 MPEG 오디오 표준의 비트레이트·샘플레이트 표로 해석한다. 프레임 길이는 MPEG-1이면 `144 × 비트레이트(bps) ÷ 샘플레이트 + 패딩`, MPEG-2·2.5면 `72 × …`(정수 나눗셈)다. free format(비트레이트 색인 0)과 예약 값은 `UNSUPPORTED_AUDIO_FORMAT`이다.
  - MPEG-1·2·2.5 Layer III만 받는다. 첫 프레임의 샘플레이트와 다른 프레임이 나오면 `UNSUPPORTED_AUDIO_FORMAT`이다.
  - 첫 프레임이 Xing·Info·VBRI 머리말 프레임이면 세지 않는다.
  - 프레임 사이에 프레임이 아닌 바이트가 있으면 거절한다. 끝의 ID3v1 태그(128바이트)만 허용한다.
  - 길이는 프레임마다 샘플 수(MPEG-1 1152, MPEG-2·2.5 576)를 `long`으로 더하고, 끝에 `샘플 수 × 1,000,000 ÷ 샘플레이트`로 마이크로초를 구한다. 프레임마다 밀리초 `float`를 더하면 56·60초 경계에서 판정이 흔들릴 수 있어 그렇게 하지 않는다.
  - **인코더 지연과 끝 패딩을 뺀다(2026-12-02 설계 리뷰 반영).** MP3는 프레임 단위로만 끝나서, 정확히 60초(44.1kHz에서 2,646,000샘플)인 원본도 프레임으로 세면 60초를 넘는다(MPEG-1이면 최소 2,297프레임 = 60.003초). 인코더는 앞에 지연 샘플, 끝에 패딩 샘플을 넣고 그 수를 첫 Info·Xing 프레임의 LAME 확장 머리말에 적는다(각 12비트, 최대 4,095). 디코더(FFmpeg 등)는 이 값으로 앞뒤를 잘라 원본 길이를 돌려준다. 그래서 측정 길이는 "센 샘플 수 − 지연 − 패딩"이다. 단, 다음을 모두 만족할 때만 뺀다.
    - 첫 프레임이 Info·Xing 프레임이고 LAME 확장 머리말이 있다.
    - Xing·Info 머리말의 플래그 네 개(프레임 수, 바이트 수, TOC, 품질)가 모두 켜져 있다. 그래야 LAME 확장 머리말이 Xing·Info 표식 뒤 120바이트 자리에 있다. LAME은 Info 프레임에 네 칸을 모두 쓴다. 아니면 확장 머리말이 없는 것으로 본다.
    - LAME 확장 머리말의 CRC-16이 맞는다. 계산 범위는 프레임 첫 바이트부터 CRC 칸 직전까지이고, CRC 칸은 실제로 찾은 Xing·Info 표식 위치 + 154바이트에 있다. 표식 위치는 프레임 머리 4바이트 뒤 side info 크기(MPEG-1 스테레오 32·모노 17, MPEG-2·2.5 스테레오 17·모노 9바이트)로 정해지고, CRC 보호 비트와 상관없다. LAME은 보호 비트를 켜도 그 2바이트를 빼고 표식을 같은 자리에 쓴다(`VbrTag.c`). 그래서 보호 2바이트를 더하지 않는다(2026-12-02 설계 리뷰 3차). 그래서 범위는 MPEG-1 스테레오 190바이트, 모노 175바이트처럼 프레임마다 다르다. 고정 190바이트를 쓰지 않는다(2026-12-02 설계 리뷰 2차). 맞지 않으면 빼지 않고 센 그대로 잰다.
    - 지연 + 패딩이 센 샘플 수보다 작다.
  - 빼는 양은 최대 8,190샘플(44.1kHz에서 약 0.19초)이다. 그래서 이 칸을 고쳐도 긴 파일을 허용 범위 안으로 줄일 수 없다. 이 칸 말고 Xing 프레임의 프레임 수·바이트 수 칸은 여전히 쓰지 않는다.
  - LAME 확장 머리말이 없는 인코더로 만든 파일은 센 그대로 잰다. 그런 파일은 원본이 정확히 60초여도 마지막 프레임만큼 넘어 거절될 수 있다. 경계 허용 오차 0의 알려진 한계이고, 서버 협의 013 질문 2의 답(허용 오차)으로 다시 본다.
- 경계 허용 오차는 AI 담당 답(서버 협의 013 질문 2) 전까지 0이다. 56.000~60.000초, 경계 포함, 설정값.
- 테스트(§13): MPEG-1·2·2.5 각각의 CBR·VBR 파일 길이가 인코더가 적은 샘플 수와 같음, ID3v2.3·v2.4(footer 포함) 태그 건너뛰기, 상한을 넘는 ID3v2 태그 거절, free format 거절, 샘플레이트가 바뀌는 MP3 거절, 56·60초 경계(44.1kHz 원본을 정확히 56초·60초로 잘라 LAME으로 인코딩한 파일은 통과하고 FFmpeg로 디코딩한 샘플 수와 서버가 잰 샘플 수가 같음, 원본이 1프레임 길면 거절. MPEG-1(44.1kHz)·MPEG-2(22.05kHz) 각각 모노·스테레오 네 가지, CRC 보호를 켠 44.1kHz MPEG-1 스테레오), LAME 확장 머리말의 CRC가 틀린 파일은 지연·패딩을 빼지 않음, 지연·패딩을 최대값으로 고친 70초 파일 거절, Xing 길이를 고친 3분 MP3 거절, 프레임 사이에 데이터를 끼운 MP3 거절.
- MP3 후보는 Tika가 `audio/mpeg`로 판별한 파일과, 첫 2바이트가 Layer III 프레임 머리(MPEG-1·2·2.5 × CRC 유무 6가지: `FF FA`·`FF FB`·`FF F2`·`FF F3`·`FF E2`·`FF E3`)인 파일이다(2026-12-03, PR 전 Codex 리뷰 지적 반영). Tika 3.4.0 시그니처에는 CRC를 켠 MPEG-2.5(`FF E2`)가 없어, 받기로 한 파일이 측정 전에 거절되기 때문이다. 후보인지만 여기서 가리고, MP3인지는 `Mp3FrameMeter`가 파일 전체를 따라가며 정한다.
- 의존성은 `tika-core`(형식 판별, 버전 고정) 하나다. ADR 00이 적은 오디오 파서 모듈은 넣지 않는다(ADR 00 보정). `AutoDetectParser`를 쓰지 않는다.

## 11. 사람 판단 두 가지

2026-12-02 18:49 지휘 세션(nsu-command)에 물었고, 20:18 사용자가 두 가지 모두 권장안으로 정했다.

### 11.1 Malware Scan(SSOT `SEC-118`)의 MVP 범위 — (가) 후속 이슈

**결정**: NSU-89는 바이러스 검사를 하지 않는다. 아래 "지금 방어"로 시연하고, 바이러스 검사는 후속 Linear 이슈로 붙인다. 붙이는 시점은 "허용 목록 밖 사용자가 올릴 수 있게 되기 전"과 "사람이 서류 원본을 여는 기능(`ADMIN-096`·NSU-104)을 열기 전" 중 먼저 오는 때다. 둘 다 그 전에는 열지 않는다(필수 선행). 후속 이슈는 NSU-194이고, SSOT `SEC-118` 초안 리비전은 v1.28이다(둘 다 2026-12-02 지휘 세션이 올렸다). 방식((나) ClamAV, (다) GuardDuty)은 배포 환경(NSU-129)이 정해진 뒤 후속 이슈에서 고른다.

계약 04 §2.1은 "Malware Scan의 방식과 MVP 적용 범위는 NSU-89 구현 때 정한다"고 넘겼다.

| 선택지 | 내용 |
|---|---|
| (가) 지금 방어 + 후속 이슈 (권장) | 파일 내용으로 형식 판별, MP3 프레임 전체 순회, 서류 열람 API 없음, Spring 역할은 서류 쓰기·삭제만, 비공개 저장소. 바이러스 검사는 "허용 목록 밖 사용자가 올릴 수 있게 되기 전"과 "사람이 서류 원본을 여는 기능을 열기 전" 중 먼저 오는 때에 붙인다 |
| (나) ClamAV 컨테이너 지금 | 감염이면 `400`(새 코드), ClamAV 장애면 `503`. 공식 권장 RAM 3GiB 이상 |
| (다) GuardDuty Malware Protection for S3 | 배포 때. 비동기 검사, 유료(미국 동부 GB당 $0.09, 계정·리전당 월 1,000건·1GB 무료) |
| (라) 외부 검사 API | 제외(아래 표) |

- (가)는 승인된 SSOT `SEC-118`(최종 승인 v1.17.1)이 "최소 적용"으로 정한 Malware Scan의 시점을 늦춘다. 그래서 SSOT에 초안 리비전으로 적용 시점을 기록하고 Human Confirm을 받는다.

**검사를 끼울 자리**: 어느 안이든 측정 단계(§8, 잠금 밖, 쓰기 허가 전)다. `ContentVerdict`에 결과를 더하고, 보고 순서는 계약을 고칠 때 정한다. 이 자리에 두면 검사가 DB 연결과 잠금을 잡지 않는다.

**외부 파일 검사 API 검토** (public-api-scout, public-apis "Anti-Malware" 분류)

| 후보 | 결과 | 이유 |
|---|---|---|
| VirusTotal | 제외 | 약관이 보낸 샘플을 공개 공유한다는 전제다("공유를 원하지 않으면 보내지 말라"). 실명·서명이 든 서류를 보낼 수 없다 |
| Scanii | 제외 | 유료(월 $49에 1,000건부터). 확인한 리전이 EU뿐이라 서류를 해외로 보내고 개인정보 처리 위탁 고지가 필요하다 |
| Hybrid Analysis | 제외 | 샌드박스 행위 분석용이다. 공유 약관을 확인하지 못했다 |
| Virushee | 제외 | 도메인이 응답하지 않는다 |

### 11.2 본문을 읽기 전 거절의 응답 전달 — (나) `max-swallow-size` 상향

- 사실: Tomcat은 읽지 않은 본문을 `max-swallow-size`(기본 2MiB)까지만 읽어 버리고 연결을 닫는다. Tomcat 문서는 이때 클라이언트가 응답을 보기 어렵다고 적고, RFC 9112 §9.6도 연결을 닫을 때 클라이언트가 응답을 읽기 전에 지워질 수 있다고 적는다.
- 그래서 2MiB가 넘는 업로드가 §8의 "본문 전" 단계에서 거절되면, 브라우저는 `401`·`403`·`429`·`503` 대신 네트워크 오류를 볼 수 있다. 가장 흔한 경우는 Access Token 만료(30분, 07 계약)다. 10MiB·36MiB 상한 초과의 `413`도 같은 이유로 끊길 수 있다.
- 선택지: (가) 서버는 그대로, 프론트가 사전 확인 (나) `server.tomcat.max-swallow-size`를 업로드 최대 크기 이상(예: 40MB)으로 올림 + 프론트 사전 확인 권장 (다) 음악 경로에서만 앱이 본문을 읽어 버림 (라) eager 파싱(이미 버림, 아래 Rejected).
- **결정 (나)**: `server.tomcat.max-swallow-size`를 `40MB`로 올린다(`config/web.properties`, §7.1). 설정 한 줄로 Spring Security의 `401`을 포함한 모든 거절이 전달되고, 프론트의 기존 `401` 재발급 흐름이 업로드에도 작동한다.
- 영향 범위: nginx 뒤에서는 그 밖 `/api/`의 1MiB 상한이 먼저 막으므로, 2MiB가 넘는 본문이 Tomcat에 닿는 곳은 업로드 두 경로(§7.1의 별도 location)뿐이다. 버리는 바이트는 힙에 쌓이지 않는다. 거절된 업로드 하나는 본문을 다 받을 때까지 워커 스레드 하나를 쓴다. nginx가 본문을 먼저 받아 두므로 서버 안 전송이라 짧다.
- 프론트의 사전 확인(본인확인 상태로 [올리기] 버튼 막기, 업로드 직전 토큰 갱신)은 권장이다. 거절될 업로드를 보내지 않아 사용자 시간을 아낀다(계약 04 §2.3 "화면이 할 일"). 프론트 공지는 지휘 세션이 올린다.
- request_body_limit/00 Decision 4의 "2MiB 기본값 유지"를 고쳤다.
- 테스트(§13): 실제 Tomcat에서 토큰 없는 30MiB 업로드가 연결 끊김이 아니라 `401` 응답을 받는다. 본인확인 전 아티스트의 30MiB 업로드도 `403`을 받는다.

## 12. 후속 이슈가 따를 규칙

| 이슈 | 따를 것 |
|---|---|
| NSU-103(곡 삭제. 2026-12-10에 교체는 NSU-240, 주인 없는 키 정리는 NSU-241로 나눔) | [music_upload/09](09_music_delete.md). §5의 잠금 순서, `deleted_at`과 `music.audio_revision` 증가(서버 협의 015 결정 3), 커밋 결과 분류(§6) 재사용. 삭제한 곡이 가리키는 키는 사유와 상관없이 그 ADR의 정리 작업이 7일 안에 지운다. 교체(revision 2 이상, 교체 중 응답 `audioStatus`, ADR 03 §6 2)는 NSU-240, §4의 세 키 칸 어디도 가리키지 않는 키는 NSU-241이 맡는다 |
| NSU-104(중단) | §5의 잠금 순서. `suspended_at` 칸은 V19에 있고(NULL이 아니면 중단) 그 칸에 쓰는 기능과 중단 기록 표는 NSU-104가 만든다. NSU-104 전에는 시연 런북의 운영자 SQL이 같은 잠금 순서로 쓴다(NSU-129). `RightsSuspensionRecords`의 빈 구현을 실제 구현으로 바꾼다 |
| NSU-63(AI 처리) | music_upload/06이 등록을 맡는다. 인계 포트 없이 `processing_status = 'PROCESSING'`인 revision을 DB에서 찾아 AI에 보내고 `ACTIVE`·`FAILED`로 바꾼다. 곡마다 `ACTIVE`는 하나다(§4). 원본은 `PrivateObjectStore.read`로 읽고 `private/ai-samples/`의 `GetObject` 권한을 더한다(06 §8). AI 입력 거절의 `FAILED`와 곡 삭제는 music 창구 `AiInputRejections`가 한다([music_upload/05](05_audio_validation_split_and_ai_rejection.md)) |
| NSU-167(탈퇴·파기) | [authentication/02](../authentication/02_account_withdrawal.md)의 파기 표가 이 순서를 이미 적었다. `registration_identity_verification_id` FK가 본인확인 행 삭제를 막는다. 본인확인 행을 지우기 전에 그 아티스트 곡의 등록 칸 5개를 함께 비운다(CHECK가 다섯을 함께 요구한다). 등록 칸만 비우면 등록증 객체는 NSU-241 정리 작업이 지우고, 곡을 소프트 삭제하면 [music_upload/09](09_music_delete.md) §5의 정리 작업이 지운다(그 ADR §11) |
| NSU-190(M4A) | ADR 00의 M4A 측정기, `ck_music_audio_revisions_format`에 `'M4A'`를 더하는 마이그레이션, 04 §2.1·§2.2의 M4A 문장 복원을 함께 한다. 서버 협의 013 확정과 AI decoder 변경이 먼저다 |
| NSU-129(시연 공개) | S3 버킷은 버전 관리를 켜지 않고 만들고, Spring 역할에 `s3:GetBucketVersioning`을 준다(§6 시작 검사). 검사 1-1(`DEMO_WRITE_NOT_ALLOWED`) 필터는 NSU-158이 만들었다. 이 필터가 없는 버전의 업로드 API는 외부에서 접속할 수 있는 서버에 배포하지 않는다(04 §2.2). 가상 등록부 값 4개(§9의 제약: 번호 `DEMO-` 접두어, 분류 음악, 이름은 B의 Mock 시드 이름과 같은 글자. NFC로 맞춰 비교한다)와 `music.registry.provider=DEMO`. 시드 곡 B는 `DEMO_SEED`이고 등록 칸 5개를 비운다(§9). 가상 번호는 1건이고 검사 9가 다른 곡의 같은 번호를 `409`로 막으므로, 리허설마다 새 B를 만든다(NSU-129 결정). 남은 객체: NSU-241 정리 작업 전에는 커밋 결과를 모르는(Unknown) 요청의 원본과 커밋 뒤 삭제에 실패한 객체를 지우는 작업이 없다. 그래서 시연 서버를 초기화할 때 DB와 함께 두 접두어(`private/ai-samples/`, `private/rights-evidence/`)의 객체를 모두 지운다(2026-12-03, 구현 리뷰 질문에 답함) |
| NSU-194(Malware Scan) | §11.1. 검사는 측정 단계(§8, 잠금 밖, 쓰기 허가 전)에 끼운다 |
| NSU-195(등록부 실연동) | §9의 `OdcloudCopyrightRegistry` 규칙. `provider = ODCLOUD`를 더하고 일치한 곡은 `COPYRIGHT_COMMISSION`. 공공데이터포털 일일 호출 한도와 등록부 조회 한도의 Redis 장애 상한(§9)을 비교한다 |

## 13. 테스트 기준 (04 §5에 더하는 것)

| 대상 | 경우 |
|---|---|
| 본문 전 거절 | 실제 Tomcat에서 본인확인 전 아티스트가 업로드하면 `403`이고 임시 디렉터리에 파일이 생기지 않는다. `401`·`429`도 같다. 본문이 30MiB여도 클라이언트가 연결 끊김이 아니라 그 응답을 받는다(§11.2) |
| 업로드 밖 multipart | 업로드가 아닌 경로(공개 `GET`, OAuth 콜백 포함)에 chunked multipart를 보내면 인증보다 먼저 `415`이고, 임시 파일이 생기지 않고 파트로 파싱하지 않는다(request_body_limit/00 인계 기준) |
| 매핑 대조 | multipart를 받는 매핑과 `@MultipartEndpoint`가 다르면 실패한다. 하나를 지우면 빨간불인지 변이로 확인한다 |
| 필터 전제 | 업로드 요청이 컨트롤러에 닿기 전에 어느 필터도 `getParameter*`를 부르지 않는다(실제 Tomcat, 파싱 횟수 확인) |
| 파싱 분류 | 실제 Tomcat에서: 파일 이름에 가짜 이메일과 NUL → `400`이고 어떤 로그 줄에도 가짜 이메일이 없음. 임시 디렉터리를 만들 수 없음(같은 이름의 파일이 있음. 없기만 하면 Spring Boot가 만든다), 임시 디렉터리 쓰기 금지(파트 복사 중 쓰기 실패) → 각각 `500`과 메시지 없는 ERROR 한 줄. 클라이언트가 본문 중간에 연결을 끊음 → ERROR 로그 없음. 실제 Tomcat에서 만들기 어려운 원인은 §7.4 분류기의 단위 테스트(원인 사슬을 만든 예외)로 고정한다. 그중 텍스트 파트를 다시 읽다 난 실패(`UncheckedIOException(IOException)`)와 `IllegalStateException`이 감싼 `IOException`은 `500`과 메시지 없는 ERROR다. 10MiB + 1바이트, 요청 36MiB 초과 → 각각 `413` `ProblemDetail`. 파트 21개, 파트 머리말 2KiB 초과, 텍스트 파트 합계 64KiB 초과, `filename*`이 잘못 인코딩된 `Content-Disposition` → 각각 `400 VALIDATION_ERROR`(마지막 것은 예외 클래스 이름만 담은 WARN 한 줄) |
| 파트 종류 | `title`을 파일로, `file`을 텍스트로, `title` 두 번, 계약에 없는 파트 → `400 VALIDATION_ERROR`(`500` 아님). 쿼리 문자열 `?title=x`는 무시된다 |
| 대기 상한 | 한 요청이 `users` FOR SHARE와 advisory 잠금을 차례로 기다려도 전체 대기가 3초와 여유 안에 끝난다. `23505` 재판정도 남은 시간만 쓴다. 다른 스레드가 Hikari 연결을 모두 잡은 상태(테스트는 `connectionTimeout`을 짧게)는 풀이 찬 시점을 나눠 본다. 계정 상태를 읽은 뒤 풀이 차면(트랜잭션 시작에서 초과) 업로드·등록 정보 제출은 `500`이 아니라 경로별 `503`이다. 요청 전부터 풀이 찼으면 유스케이스 밖의 시연 서버 쓰기 검사(NSU-158)에서 초과하므로 `500`이다(§5 경계). 2026-12-09부터는 두 경우 모두 `503 SERVER_BUSY`다([db_timeouts/03](../db_timeouts/03_connection_wait_response.md)). 두 경우 모두 끝난 뒤 파싱 자리와 쓰기 허가가 모두 돌아온다 |
| 상속된 트랜잭션 수명 | 쓰기 역할에 `ALTER ROLE ... SET transaction_timeout = '2h'`를 건 DB에서 업로드는 `500`이고 S3 객체가 생기지 않는다. 상속값이 0이면 설정한 상한(테스트는 짧게)이 지나면 세션이 끝난다. 상속값이 상한보다 짧으면 그 값으로 끝난다 |
| 자리 | 파싱 자리가 다 찬 상태의 업로드는 3초 안에 `503`이고 본문을 파싱하지 않는다. 저장소가 켜졌을 때 쓰기 허가 수가 0 이하이거나 Hikari 최대 연결 수 이상이면 시작이 멈춘다. 저장소가 꺼져 있으면 작은 풀에서도 시작한다 |
| 커밋 결과 | `CommitOutcome` 단위 테스트: `23505`·`40001`·`40P01`(서버 응답 있음)만 RolledBack. `08006`·`25P04`·`40003`·`57P01`·서버 응답 없음은 Unknown. 바깥 트랜잭션 안에서 `write`를 부르면 `IllegalStateException` |
| 버킷 버전 관리 | 저장소 켬에서 버전 관리 `Enabled`·`Suspended` 버킷, `GetBucketVersioning` 실패 → 서버 시작 실패. 한 번도 켜지 않은 버킷 → 시작 |
| 파싱 자리와 임시 파일 | 업로드·등록 정보 제출이 성공·검증 실패·서버 오류로 끝날 때 파싱 자리를 놓는 시점에 그 요청의 임시 파일이 남아 있지 않다. 파싱이 중간에 실패해도 남지 않는다 |
| 텍스트 파트 인코딩 | 올바르지 않은 UTF-8 바이트가 든 `title`·불리언 파트 → `400 VALIDATION_ERROR`이고 곡이 저장되지 않는다 |
| 415 `instance` | 요청 경로를 `URI`로 만들 수 없는 multipart 요청도 `415` `ProblemDetail`이다(`instance` 없음) |
| OpenAPI `413` | 생성된 OpenAPI 문서에서 두 경로의 `413`이 `ErrorResponse`(`code` 있음)와 `ProblemDetail`(`application/problem+json`) 두 형식을 함께 선언한다 |
| 응답 시간 상한 | 파일 6개 중 마지막 PUT이 실패한 업로드의 정리가 S3 삭제 호출 1번이다(키 6개). 삭제 응답에 키별 실패가 있거나 호출이 실패해도 요청의 원래 실패가 그대로 나가고 키마다 WARN이 남는다. 대기 2개 + `transaction-timeout` + `api-call-timeout`이 150초 이상이면 서버 시작 실패, 기본값은 시작. 앱의 150초 상수와 README의 nginx `proxy_read_timeout` 값이 같다 |
| S3 키 | 파일 3개 중 두 번째 PUT 실패 → 기록한 키 모두 삭제. `If-None-Match` 거절(`412`, 첫 PUT 저장 뒤 재시도) → 요청은 실패하고 그 키도 지움. 한 요청의 키들과 두 요청의 키가 서로 다름. 실제 DB 커밋 뒤 연결 예외(대역) → 원본 남음 |
| 가상 등록부 | `provider=DEMO`에서 가상 레코드와 네 항목이 맞으면 `200`이고 `rights.registrySource = "DEMO"`, Trust Profile API 응답의 `COPYRIGHT` `provider = "DEMO"`. 가상 레코드 이름을 NFD로 넣어도 NFC 본인확인 이름과 일치. `DEMO_SEED` 시드 곡은 제출 전 `COPYRIGHT` 없음, 제출 뒤 `DEMO` 한 항목이고, `EligibilityFilter`가 후보에서 뺀다. DB CHECK: `DEMO_SEED`인데 신고 칸이 있거나 `DECLARED`인데 신고 칸이 `NULL`인 행 거절. 서버 jar에 시드 곡 클래스 없음. 화면(`verification-badge.test.js`, 프론트 담당 요청 범위): `DEMO`와 `COPYRIGHT_COMMISSION`을 함께 받으면 서로 다른 이름이고, 모르는 `provider`는 배지 색을 켜지 않음. 같은 번호에 다른 제호는 `400 MISMATCH`이고 곡은 바뀌지 않음. 다른 번호는 `400 MISMATCH`. `provider=NONE`이면 `503 COPYRIGHT_REGISTRY_UNAVAILABLE`. 시작 실패: 값 빈칸, `DEMO-` 접두어 없음, 앞뒤 공백이 있는 가상 등록번호, 분류가 음악 아님, 목록에 없는 `provider`, 저장소 꺼짐 |
| 조회 한도 | Lua 스크립트 하나로 `INCR`·`EXPIRE`. Redis를 멈추면 메모리 카운터로 세고, 같은 창에 돌아오면 Redis 카운터로 센다. Redis가 멈춘 창에서 프로세스를 다시 시작하면 메모리 10회가 새로 생긴다(§9가 받아들인 상한, 문서와 같은지 확인) |
| 계정 상태 경합 | 검사 2 뒤 정지된 아티스트는 `IDENTITY_VERIFICATION_REQUIRED`가 아니라 `ACCESS_DENIED`다 |
| 재제출 | 같은 등록번호·등록증으로 다시 내면 `200`이고, 대조를 다시 하며 등록부 조회 한도를 쓰고, 등록증 키가 새로 바뀌고 이전 키는 커밋 뒤 지워진다 |
| MP3 측정 | §10의 경우들. ID3 태그 없이 Layer III 프레임 머리 6가지(MPEG-1·2·2.5 × CRC 유무)로 시작하는 정상 MP3가 모두 측정까지 간다(CRC를 켠 MPEG-2.5 포함) |
| `COPYRIGHT` source | 등록정보가 일치하고 중단·삭제되지 않은 곡이 있는 아티스트만 `COPYRIGHT`. `provider`는 그 곡의 `registration_registry`이고, 두 등록부의 곡이 모두 있으면 provider마다 한 항목. 아티스트 여러 명을 SQL 1번으로 읽는다 |
| DB 제약 | 등록 칸 5개 중 일부만 채운 행, 다른 사람의 본인확인 행을 가리키는 행, `'M4A'` revision, 한 곡의 두 번째 `ACTIVE` revision, `audio_revision`이 1보다 작은 곡, 접두어가 다른 키는 DB가 거절한다 |

## 14. 계약에 반영한 것

| 문서 | 바꾼 것 |
|---|---|
| 04 §1 | 같은 등록 요청의 재시도는 결과(곡 상태)가 같고 내부 기록은 새로 쓴다는 한 줄. §1.1에 `rights.registrySource` |
| 04 §2.1·§2.2 | M4A는 서버 협의 013 확정과 AI decoder 변경 뒤(NSU-190). 이번에는 MP3만. 요청 한도·파싱 자리 행. SHA-256은 받은 임시 파일을 다시 읽어 계산 |
| 04 §3·§3.2 | 요청 한도·파싱 자리 행. 같은 요청 재시도는 새 제출. 본인확인 출처는 대조에 쓴 본인확인 기록을 가리켜 남김. 시연 서버의 대조는 가상 등록부와 가상 이름 Mock 계정. 등록부 조회 한도의 Redis 장애 상한 |
| 04 §4 | `429`가 업로드에도 남. 파트 수·파트 헤더·텍스트 64KiB 초과와 파트 종류 오류는 `400 VALIDATION_ERROR`. 대기·자리 초과 `503`(업로드 `MUSIC_UPLOAD_UNAVAILABLE`, 등록 `COPYRIGHT_REGISTRATION_BUSY`) |
| 04 §5 | 위 §13 가운데 계약에서 보이는 동작 |
| 00 §8 | `VALIDATION_ERROR`에 "multipart 본문을 읽을 수 없는 경우" |
| 00 §12 | 업로드 경로 밖의 multipart는 본문을 읽기 전 `415` |
| 01 §4.3 | `COPYRIGHT`의 곡 조건에 "삭제하지 않은". `COPYRIGHT`의 `provider`(`DEMO`·`COPYRIGHT_COMMISSION`) |
| 02 §2.5 | 원본 형식 문장에 "지금은 MP3만, M4A는 NSU-190 뒤" |
| music_upload/00·01·02 | 00은 머리말에 적은 보정. 01 표의 `COPYRIGHT` 조건에 "삭제하지 않은". 02 §7 "MVP 시연" 행의 등록부 대조 시연 |
| request_body_limit/00 | `max-swallow-size` 40MB(Decision 4), 업로드 두 경로의 예외(Decision 5), nginx 별도 location(Decision 9), multipart 켬(현재 상태 표) |
| logging/00 | multipart를 켠 이행 기록과 AC3 테스트 대체 |
| user_request_limit/00 | 한도 표에 `MUSIC` |

**저장소 밖에서 고칠 것** (지휘 세션이 반영한다)

| 대상 | 고칠 것 |
|---|---|
| SSOT `SEC-118` | 초안 리비전으로 Malware Scan 적용 시점을 적는다(§11.1). Human Confirm 대상 |
| Linear 후속 이슈 | NSU-194 업로드 파일 Malware Scan(§11.1), NSU-195 등록부 실연동(§9). 둘 다 2026-12-02에 만들었다 |
| ADR identity_verification/00 | 등록부 대조 시연을 가상 등록부·가상 이름으로(NSU-129 담당 설계 세션이 고친다) |
| Slack `#dev` 프론트 공지 | 업로드 전 사전 확인 권장(§11.2) |
| SSOT `AI-034`·`STORAGE-103` | 고치지 않는다. 요구사항(MP3·M4A)은 그대로이고 구현을 NSU-89(MP3)와 NSU-190(M4A)으로 나눴다(2026-12-02 사용자 결정). 그 사이 M4A는 `400 UNSUPPORTED_AUDIO_FORMAT`이다 |
| Linear NSU-89 | 범위·AC: "MP3만(M4A는 NSU-190)", "통과한 파일은 revision 1을 `PROCESSING`으로 저장한다. AI 임베딩 요청은 NSU-63" |
| Linear NSU-63 | AC: "NSU-89가 저장한 `PROCESSING` revision을 찾아 AI에 요청하고 `ACTIVE`·`FAILED`로 바꾼다", "원본 읽기 메서드와 `GetObject` 권한을 더한다". revision 저장은 NSU-89가 한다 |
| Linear NSU-129 | S3 버킷·IAM(Consequences), `music.storage.enabled`·`music.storage.bucket`·`music.registry.provider=DEMO`와 가상 레코드 값 4개 환경 변수, nginx 업로드 두 경로 location(§7.1), 시드 아티스트 B의 곡은 MP3 56~60초, `rights_basis = DEMO_SEED`(신고·동의 칸 `NULL`), 등록 칸 5개는 모두 비움. 리허설 기준: B가 번호를 내기 전에는 Trust Profile에 `COPYRIGHT`가 없고, 낸 뒤에는 `COPYRIGHT`·`DEMO` 한 항목 |

## Context

- 계약 04와 ADR music_upload/00~03은 업로드·등록 정보 제출의 동작을 정했다. 코드 구조(모듈, 표, 잠금, multipart 처리)는 정하지 않았다.
- 레포에는 multipart를 쓰는 코드가 없고 multipart가 꺼져 있다(`config/logging.properties`). 켤 때 지킬 것을 세 문서가 넘겼다.
  - logging/00 Decision 7-6: 입력 오류만 `400`, 저장소 장애는 `500`. 파일 이름 원문을 로그에 남기지 않는다.
  - logging/01 Consequences: 단순 타입 `@RequestParam`으로 파일 파트를 보내면 `500`이 될 수 있다.
  - request_body_limit/00 "NSU-89에 넘기는 것": `resolve-lazily`만으로는 업로드 밖 경로의 Tomcat 파싱을 막지 못한다. 텍스트 파트 합계 초과는 `IllegalStateException`이다.
- 후속 이슈 셋(NSU-103·104·63)이 같은 곡 행을 쓰고 읽는다. 쓰는 규칙이 이슈마다 다르면 곡 수·재업로드·중단 불변식이 깨진다.
- 열린 축이 넷이었다: multipart 격리 방식, S3 연동, `transaction_timeout` 거는 방법, 아티스트 잠금 방식. Linear priority High라 `/pstack:architect`로 후보 둘을 겨뤘다(engineering-router 2.2절).

## Rationale

### 잠금 규칙을 하나로 둔다

| 관점 | 업로드·등록 모두 advisory (채택) | 업로드 advisory, 등록 곡 행 FOR UPDATE (후보 1) |
|---|---|---|
| 정확성 | 곡 수·재업로드·등록번호 판정이 같은 줄에 선다 | 등록번호 유일성은 부분 유니크에 기대고, 업로드와 등록이 서로를 기다리지 않는다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 같은 아티스트의 쓰기만 한 줄로 선다. 아티스트당 쓰기는 드물다 | 등록끼리는 곡 행 단위라 조금 더 병렬이다. 실익은 작다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | NSU-103·104가 규칙 하나만 따르면 된다 | 후속 이슈가 쓰기마다 어느 규칙인지 골라야 한다 |
| 운영 부담 | 교착 분석 대상이 하나다 | 두 잠금의 순서를 함께 관리한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 증표 하나 | 잠금 방식 둘 |

### multipart를 늦게 파싱하고 업로드 밖은 415로 막는다

| 관점 | 지연 파싱 + 필터 415 (채택) | eager 파싱 | 업로드 전용 서블릿 |
|---|---|---|---|
| 정확성 | 계약의 검사 순서(403·`musicId`·소유권이 파트 검증보다 먼저)를 지킨다 | 파싱 실패 `400`이 `403`·`404`보다 먼저 나서 계약 순서와 어긋난다 | 지킨다 |
| 보안 | 본인확인 전 계정은 임시 파일을 만들지 않는다. 업로드 밖 경로는 파싱하지 않는다 | 누구나 36MiB 임시 파일을 만든다 | 업로드 밖 경로는 multipart 설정이 없어 파싱하지 않는다 |
| 성능 | 거절할 요청을 파싱하지 않는다 | 거절할 요청도 끝까지 파싱한다 | 채택안과 같다 |
| 메모리·디스크 | 임시 파일 ≤ 파싱 자리 × 36MiB | 동시 요청 수 × 36MiB | 채택안과 같다 |
| 확장성 | 새 업로드 API는 애너테이션 하나 | 차이 없음 | 서블릿 매핑을 손으로 늘린다 |
| 운영 부담 | 필터 한 곳 | 파싱 실패 분류를 `GlobalExceptionHandler`(강석윤 님 파일)에 넣어야 한다 | Security·로그 필터·OpenAPI가 두 서블릿을 함께 다뤄야 한다 |
| 사용자 경험 | 본문 전 거절도 `max-swallow-size` 40MB로 응답이 전달된다(§11.2) | 본인확인 `403`은 업로드 뒤 전달된다. `401`·역할 `403`·`429`는 그대로 끊긴다 | 채택안과 같다 |
| 구현량 | 필터 분기, 어댑터 | 가장 적다 | 서블릿 등록, 보안·문서 설정 |

### 커밋 결과는 허용 목록으로 가른다

"SQLState가 있고 `08`이 아니면 롤백 확실"로 보면 `57P01`·`40003`·`25P04`처럼 커밋됐을 수 있는 경우에 원본을 지운다. 그러면 커밋된 곡이 없는 파일을 가리키고, 같은 파일로 다시 올려도 그 곡을 돌려줄 뿐이라 복구되지 않는다(04 §2.4). 지우지 못한 파일은 정리 작업이 지우므로, 모를 때는 남기는 쪽이 비용이 작다.

### Tomcat 파트 파일을 다시 읽는다

Tomcat은 파트를 이미 디스크에 쓴다(`file-size-threshold=0`). 앱이 다시 복사하면 디스크가 두 배로 들고, 복사 도중 실패한 파일을 지우는 경로가 생긴다. SHA-256·형식·길이·S3 전송은 각각 파트 파일을 처음부터 다시 연다. 10MiB를 서너 번 읽는 비용은 ms 단위다. 04 §2.2의 "SHA-256은 임시 파일에 쓰면서 함께 계산한다"를 "받은 임시 파일을 다시 읽어 계산한다"로 고쳤다.

## Synthesis decision

`/pstack:architect`(checkpoint 모드)로 관점이 다른 후보 둘을 만들고 교차 심판으로 골랐다. 산출물은 `/tmp/arena-nsu-89/`(레포 밖)에 있다.

- 후보 1: 공개 인터페이스를 가장 작게(깊은 모듈).
- 후보 2: 데이터 모델과 소유권 경계 먼저.
- **교차 심판은 Codex였다**(`arena-judge.sh` exit 0, 2026-12-02). 심판은 후보를 A(= 후보 2)·B(= 후보 1)로만 보고 A를 추천했다. 점수(1~5, 후보 2/후보 1): 계약 3/3, 인터페이스 깊이 3/4, 동시성 3/2, 웹 경계 2/2, 기존 패턴 4/3, 테스트 가능성 4/3.

**base는 후보 2다.** 쓰기 규칙이 하나이고(위 Rationale), 칸마다 쓰는 이슈가 정해져 있으며(§4), 등록 근거를 본인확인 행 FK로 남기는 기존 방식(`IdentityVerificationRef` javadoc)과 맞고, 커밋 결과 분류가 더 보수적이다.

**후보 1에서 가져온 것(graft)**

1. 닫힌 모듈 경계와 지연 파싱, `FormParts` 어댑터(§3·§7). 후보 2는 하위 패키지가 public이라 내부를 import할 수 있었고, eager 파싱이 계약 순서를 어겼다(심판 High).
2. 잠금 증표를 받는 조회와 3곡 상수(§5).
3. MP3 전용 DB CHECK(§4).

**base에서 고친 것**

| 결함 | 출처 | 고친 모양 |
|---|---|---|
| eager 파싱이 `403`·`musicId`·소유권보다 먼저 `400`을 냄 | 심판 High | graft 1 |
| `InvalidFileNameException`을 `FileUploadException` 계열로 분류(실제는 `RuntimeException` 직속) → NUL 파일 이름이 `500` | 심판 High | §7.4에 따로 분기, 실제 Tomcat 테스트 |
| `CommitOutcome`이 `40003` 등을 롤백 확실로 봄. 바깥 트랜잭션 참여를 막지 않음 | 심판 High | §6 허용 목록, `isNewTransaction` 검사 |
| 등록증 FK가 이용허락서 행도 가리킬 수 있음. 본인확인 FK가 다른 아티스트 행을 가리킬 수 있음 | 심판 Medium | 등록증은 `music`의 칸, 이용허락서는 별도 표. 본인확인은 `(id, user_id)` 복합 FK |
| 재업로드 비교에 등록증 SHA가 섞일 수 있고, 같은 서류 두 번의 개수를 잃음 | 심판 Medium | 이용허락서만, 정렬한 목록(중복 유지)으로 비교. 서류가 없으면 빈 목록 |
| 잠금 증표를 다른 트랜잭션에서 다시 쓸 수 있음 | 심판 | `Scope.lockArtist`만 만들고 `write`가 끝나면 무효 |
| `Created`·`AlreadyUploaded`를 컨트롤러가 같은 `201`로 처리 | 심판 Medium | 서비스는 `MusicView` 하나를 돌려준다 |
| `COPYRIGHT` 조회가 `MusicTable` 밖에서 SQL을 씀 | 심판 Medium | SQL은 `MusicTable` 한 곳 |

**두 후보가 모두 놓친 것(심판)과 반영한 곳**: 3초 마감 시각 하나와 `afterCommit` 예외(§5·§6), Tomcat 임시 파일과 S3 시간 상한(§5), S3 키 소유 규칙(§6), 파트 출처와 `413` 범위(§7.3·§7.4), 등록부 응답 검증과 Redis 원자성(§9), 같은 `PUT` 재시도와 계정 상태 경합(§8·§13), Tika 측정 한계(§10).

## Consequences

- 의존성: `org.apache.tika:tika-core`(버전 고정), `software.amazon.awssdk:s3`(`netty-nio-client` 제외), 테스트 `org.testcontainers:localstack`. 동기 `S3Client`만 쓰므로 비동기 HTTP 클라이언트를 뺀다. 빼지 않으면 그 클라이언트가 끌어오는 `netty-transport-classes-epoll` 때문에 Linux에서 Lettuce가 시작할 때 epoll을 시험하며 JVM의 네이티브 접근 경고(JSON이 아닌 줄)를 stdout·stderr에 찍어, 로그 수집 전제(logging/00)와 `LogStartupPrivacyTest`가 깨진다(2026-12-03 CI). JVM 옵션(`--enable-native-access`)이나 Lettuce epoll 끄기로 막는 안은 배포 설정을 늘리고 쓰지 않는 코드를 남겨 쓰지 않는다. `backend/build.gradle`은 강석윤 님 파일이라 PR 특이사항이다.
- `GlobalExceptionHandler`(강석윤 님 파일)는 고치지 않는다.
- 공유 파일 최소 변경: `ErrorCode`(`COPYRIGHT_REGISTRATION_BUSY`와 곡 코드들. NSU-128이 더하는 `IDENTITY_VERIFICATION_REQUIRED`는 NSU-128 머지 뒤 main을 merge해 쓰고 다시 더하지 않는다), `SecurityConfig`(업로드 두 경로의 ARTIST 규칙), `RequestBodyLimitFilter`(§7.2), `RequestBudget`·`config/user-request-limit.properties`(`MUSIC`), `OpenApiDocsIntegrationTest`, `lombok-style-files.txt`, `config/web.properties`·`config/logging.properties`(§7.1), `00_conventions.md`. 바뀐 파일마다 최초 작성자를 PR 요청 때 확인한다.
- 업로드 경로 밖의 multipart가 `415`로 바뀐다(§7.2). 정상 클라이언트에는 영향이 없다.
- 배포 설정: S3 버킷·IAM과 비용은 배포 전 사람 승인이다. NSU-89가 쓰는 권한은 두 접두어의 `PutObject`·`DeleteObject`와 버킷의 `GetBucketVersioning`(시작 검사, §6)이다. 버킷은 버전 관리를 켜지 않고 만든다. `private/ai-samples/`의 `GetObject`는 재생 주소 서명(02 §2.5)과 AI 전달(NSU-63)을 구현하는 쪽이 더한다. `private/rights-evidence/`에는 읽기를 주지 않는다(04 §2.4). 앞단 nginx는 업로드 두 경로만 별도 location에서 `37m`이다(§7.1). 이번 PR은 비용이 없다(테스트는 LocalStack, 기본 `music.storage.enabled=false`).
- 저장소 설정 키(`config/music.properties`, 2026-12-03 구현 질문에 답함): `music.storage.enabled`(기본 `false`), `music.storage.bucket`(기본 빈칸), `music.storage.region`(기본 `ap-northeast-2`), `music.storage.endpoint`(비우면 AWS 기본, LocalStack 테스트만 씀), `music.storage.api-call-attempt-timeout`(`PT5S`)·`music.storage.api-call-timeout`(`PT15S`, §5). 앞의 셋은 같은 이름의 환경 변수(`MUSIC_STORAGE_ENABLED` 등)로 덮는다. 자격 증명은 AWS SDK 기본 provider chain(IAM 역할)이고 키 설정을 두지 않는다. `enabled=true`인데 `bucket`이 비면 서버 시작을 막는다. 접두어 `music.`은 환경 변수 목록에서 무엇의 저장소인지 바로 보이게 하려는 것이다.
- 기본 설정(`music.registry.provider=NONE`, `music.storage.enabled=false`)에서는 업로드가 본문을 읽기 전에 `503 MUSIC_UPLOAD_UNAVAILABLE`, 등록 정보 제출이 검사 11에서 `503 COPYRIGHT_REGISTRY_UNAVAILABLE`로 끝난다. `provider`가 `NONE`이 아닌데 `music.storage.enabled=false`면 설정 오류로 서버 시작을 막는다. 켜는 것은 NSU-129 배포 준비다.
- request_body_limit/00의 예외 경로 장치("NSU-89가 업로드 경로를 뺄 때 만든다")는 `@MultipartEndpoint`로 이행한다.

## Excluded

| 뺀 것 | 이유 |
|---|---|
| `AiSampleHandoff` 포트(업로드 커밋 뒤 AI 처리에 넘기는 창구) | 커밋 결과를 모르면 인계가 빠진다. NSU-63은 DB의 `PROCESSING` revision을 찾아 처리한다 |
| 권리 중단 기록 표 | NSU-104가 만든다. NSU-89는 읽는 창구와 빈 구현만 둔다 |
| 커버곡 DB CHECK(`is_cover = false`) | 검사 3③이 막고, 출시 전 정책이 바뀌면 마이그레이션이 필요해진다 |
| 앱의 임시 파일 복사 | Rationale "Tomcat 파트 파일을 다시 읽는다" |
| 서류 열람·다운로드 API | 계약 04 §2.4·§3.2가 두지 않는다 |
| M4A 측정기 | NSU-190 |

## Reused

| 재사용 | 쓰는 곳 |
|---|---|
| `ArtistWriteAccess.require`(계정 `ACTIVE`, `users` FOR SHARE, `MANDATORY`) | 잠금 1단계. 검사 2의 잠금 없는 읽기는 music 안에 두고 `ArtistWriteAccess`는 고치지 않는다 |
| `IdentityVerifications`(`isVerifiedArtist`, 이름·출처 조회) | 검사 2-1, 6, 6-1 |
| `VerificationSource`·`CompositeVerificationReader` | `COPYRIGHT` source. trust 모듈에서는 `VerificationProvider`에 `DEMO`·`COPYRIGHT_COMMISSION`을 더하는 것만 바뀐다(2026-12-02 설계 리뷰 2차) |
| `UuidV7Generator`, `Clock` 빈 | `musicId`, 시각 |
| `RedisPublicRequestLimitStore`의 Lua 스크립트 패턴 | 등록부 조회 한도의 `INCR`·`EXPIRE` |
| `ArtistSchedules`식 SQLState·제약 이름 변환 | `23505`를 제약 이름으로 `409`에 잇기 |
| `@UserRequestLimit`·`RequestBudget` | 두 엔드포인트의 요청 한도 |
| `RequestBodyLimitFilter` | 업로드 밖 multipart 거절(§7.2) |
| `music.domain.RightsBasis` | `rights_basis` |
| `tika-core` 형식 판별 | 형식 판별 |
| AWS SDK `RequestBody.fromContentProvider`(파트 파일을 다시 여는 스트림) | S3 전송. 재시도 때 스트림을 처음부터 다시 연다 |

## Rejected Alternatives

| 안 | 버린 이유 |
|---|---|
| `CommitFailure.isDefinite`("SQLState 있고 `08` 아님이면 삭제", 후보 1) | 커밋됐을 수 있는 경우(`57P01`, `40003`, `25P04`)에 원본을 지운다 |
| 텍스트 파트를 `getParameterValues`로 읽기(후보 1) | Tomcat이 직접 파싱해 분류를 우회한다. NUL 파일 이름이 `500`, 크기 초과가 64KiB용 JSON `413`이 된다. 쿼리 문자열 값도 섞인다 |
| 서버 오류를 그대로 던지기(후보 1) | Spring이 오분류한 `MaxUploadSizeExceededException`이 `413`으로 나간다 |
| 등록 정보 제출의 곡 행 FOR UPDATE(후보 1) | 잠금 규칙이 둘이 된다 |
| 트랜잭션 밖 `ArtistWriteAccess.require` 사전 검사(후보 1) | `MANDATORY` 전파라 트랜잭션 밖에서는 예외이고, 트랜잭션을 열면 FOR SHARE를 `lock_timeout` 없이 건다. 사전 검사는 music 안의 잠금 없는 읽기로 한다 |
| `LargeBodyRoute` 빈(경로 목록, 후보 1) | 경로·메서드를 손으로 맞추는 목록이다. 애너테이션에서 끌어낸다 |
| 본인확인 출처 문자열만 저장(후보 1) | `IdentityVerificationRef`가 정한 근거 FK와 어긋난다 |
| `GlobalExceptionHandler` 수정(후보 2) | 지연 파싱이면 필요 없다 |
| `music_rights_documents` 한 표 + 등록증 순환 FK(후보 2) | 종류(kind)를 FK로 막지 못하고, INSERT·UPDATE·DELETE 순서 제약이 생긴다 |
| public 하위 패키지(후보 2) | 다른 모듈이 내부를 import할 수 있다 |
| eager 파싱 | Rationale 표 |
| 업로드 전용 서블릿 | Rationale 표 |
| `Mp3Parser`를 그대로 불러 길이만 받기 | 샘플레이트 변경을 거절할 수 없다(§10) |
| 프레임 길이를 밀리초 `float`로 더하기(`AudioFrame.getDuration()`) | 56·60초 경계에서 누적 오차가 판정을 흔들 수 있다 |
| Tika `AudioFrame`·`ID3v2Frame`으로 프레임·태그 머리 해석 | 머리를 해석하는 `AudioFrame` 생성자 둘이 3.2.3에서 deprecated다. 권장 생성자는 해석한 값을 받으므로 표 해석은 어차피 직접 한다. 남는 기능이 몇 줄이라 파서 모듈을 넣지 않는다(§10) |
| 외부 파일 검사 API(VirusTotal, Scanii 등) | §11.1 표 |
| 이 PR에서 `OdcloudCopyrightRegistry`까지 만들기 | 응답 필드 뜻을 서비스 키 발급 뒤에야 확인할 수 있다. 추측한 필드로 만들면 테스트가 추측을 굳히고 다시 고쳐야 한다(§9, NSU-195) |
| 등록부 출처를 시연 배너로만 알리기 | 같은 DB에 가상·실제 등록부 대조 결과가 함께 남을 수 있어 배너로 구분하지 못한다(§9) |
| 가상 등록부를 HTTP 요청이나 관리자 API로 켜기, 가상 레코드 값을 요청으로 받기 | 외부에 열린 시연 서버에서 누구나 원하는 이름·번호로 일치를 만들 수 있다. 설정과 시작 검사로만 켠다 |
| 버킷 버전 관리 아래에서 `versionId`로 지우기 | 응답을 잃은 PUT은 `versionId`를 모른다. 정리 작업(NSU-103·241)에 버전 목록·버전 삭제 권한이 더 필요하다(§6) |
| 파싱 자리를 Spring `cleanupMultipart`에 맡기기 | 응답 처리 뒤에 돌아, 자리를 놓은 뒤에도 임시 파일이 남는다(§5) |
| 가상 번호 형식을 제한하지 않기 | 실제 등록번호와 같은 값을 넣으면 실제 번호를 낸 사람이 가상 레코드와 일치한다. `DEMO-` 접두어를 시작 검사로 강제한다 |
| nginx `proxy_read_timeout`을 정리 시간까지 늘리기(예: 240초) | 키마다 삭제하면 최악 응답이 트랜잭션 2분 + 6 × 15초로 늘어, 실패를 알리는 데 4분 가까이 걸리고 nginx·Tomcat 스레드도 그만큼 잡는다. 키 수가 늘면 값을 다시 고쳐야 한다(§6 지우는 방법) |
| 키별 삭제를 병렬로 하거나 응답 뒤 비동기로 지우기 | 병렬은 S3 연결·스레드를 키 수만큼 더 쓰고, 비동기는 서버가 멈추면 실명 서류가 남는다. `DeleteObjects` 한 번이 둘보다 단순하다 |
| 상속된 `transaction_timeout`을 믿고 `set_config`만 걸기 | 이미 도는 더 긴 타이머를 PostgreSQL이 줄이지 않는다(§5) |
| 곡 쓰기 전용 Hikari 풀로 연결 대기를 3초 안에 넣기 | 다른 모듈의 저장소(`ArtistWriteAccess` 등)를 같은 트랜잭션에서 쓸 수 없다(§5) |
| 시연 시드 곡을 `DECLARED`로 만들고 신고·동의 칸을 시드가 채우기 | 아무도 하지 않은 "직접 작곡" 신고와 이용 동의가 DB에 남고, 자작곡 확인을 대신 체크하는 경로가 생긴다(§9 `DEMO_SEED`) |
| MP3 길이를 센 프레임 그대로 쓰기 | 정확히 60초인 원본이 프레임 단위 올림과 인코더 패딩 때문에 거절된다(§10) |
