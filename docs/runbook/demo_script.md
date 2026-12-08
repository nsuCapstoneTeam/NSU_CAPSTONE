# MVP 시연 대본: API 호출 (초안)

배포 요구사항과 리허설 계획은 [demo_deployment.md](./demo_deployment.md), 초기화 날짜의 삭제는 [demo_reset.md](./demo_reset.md)에 있다.

화면이 없는 시연 단계를 서버 API 호출로 보여 준다. 시연 순서와 결과는 ADR [identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "시연 흐름"을 따른다. 화면이 생긴 단계는 화면으로 바꾼다.

> 상태: 초안(2026-12-02). 실제 서버에서 한 번도 실행하지 않았다. 아래 선행 작업이 머지·배포된 뒤 리허설에서 확인한다. 2026-12-03에 1·3단계의 행사 열람·댓글 요청과 상태 코드를 `main`의 계약 [03 §4](../api/03_events.md#4-열람-권한)·[10](../api/10_event_comments.md)과 대조했다. 2026-12-07에 로컬(환경 `DEMO`, S3 대역, AI 서버 없음, 쓰기 차단 필터(NSU-158)가 없는 `main`)에서 0 → 1 → "예비 계정 A'로 바꾸기" → 3 → 4 → 5와 예비 경로 두 개(업로드 거절, Redis 장애)를 실행했다. 2단계(KCP)는 실행하지 않았다.
>
> | 선행 | 이 대본에서 필요한 것 |
> |---|---|
> | NSU-127 | PRIVATE 행사 열람 판정(1·3단계). 2026-12-03 `main` 머지(PR #311) |
> | NSU-128 | PUBLIC 행사 댓글(3단계). 2026-12-03 `main` 머지(PR #301) |
> | NSU-89 | 곡 업로드, 등록 정보 제출, 가상 등록부(3·4단계), B의 곡 시드. 2026-12-03 `main` 머지(PR #323) |
> | NSU-158 | 시연 서버 쓰기 차단 필터. 서버를 외부에 여는 조건이다(2026-12-12부터 공개, [배포 요구사항](./demo_deployment.md) §4). 아래 계정이 모두 허용 목록(`DEMO_WRITE_ALLOWED_EMAILS`)에 있어야 한다 |
> | NSU-129 회차 시드(`DemoRoundSeed`) | 아래 "준비물"의 계정·행사. 실행 순서(회차 시드 → A'·B 본인확인 시드 → B 곡 시드)는 [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §8 |

## 화면 이슈

화면은 이성범 님이 만든다(2026-12-02 사용자 결정). 화면이 준비되지 않은 단계는 이 대본의 API 호출로 한다.

| 시연 단계 | 화면 | 이슈 |
|---|---|---|
| 1·3단계 | 행사 상세 | NSU-197 |
| 1·3단계 | 곡 업로드(화면에서 올릴 때) | NSU-200 |
| 2단계 | 실명 본인확인 | NSU-149 |
| 3단계 | 공개 행사 댓글(NSU-197 화면 위) | NSU-192 |
| 4단계 | 곡 저작권 등록 정보 제출·대조 결과 | NSU-199 |
| 5단계 | EVENT_PARTNER가 보는 Trust Profile | NSU-198 |

가입 화면 수정, 시연 배너, 처리방침 화면, 글꼴, 저장 프로필, 추천 결과 화면의 조건 이름, 체험판의 배지 문구도 이성범 님에게 요청한다(NSU-129 요청). 늦어질 때 대신 하는 것은 [배포 요구사항](./demo_deployment.md) §3에 있다.

등록부 대조 배지의 출처 구분 수정이 배포에 없으면 5단계는 Trust Profile 화면을 열지 않고 아래 API 호출로 보인다([배포 요구사항](./demo_deployment.md) S5).

NSU-197·198·199 화면은 주소에 담은 ID로 연다. 아래 "준비물"의 시드가 출력하는 행사·아티스트·곡 ID를 쓴다.

## 준비물

시드가 만들고 출력하는 값이다. 계정·프로필·일정·행사는 회차 시드(`DemoRoundSeed`, [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md))가 만들고 `artistAId`·`artistAReserveId`·`artistBId`·`eventPartnerId`·`privateEventId`·`publicEventId`를 `키=값` 줄로 출력한다. 출력은 파이프나 파일로 돌리지 않고 화면에서 옮겨 적는다(같은 ADR §3). 회차 시드는 실행하는 팀원이 필수 약관 4종에 `동의`를 입력해야 계정을 만든다(같은 ADR §9). 실행 전의 허용 목록 대조와 주소 확인, 연결이 끊겨 결과를 못 받았을 때의 확인은 [backend README "시연 회차 시드"](../../backend/README.md#시연-회차-시드)의 "실행 전 허용 목록 대조"와 "계정 확인과 결과를 받지 못했을 때"를 따른다. A'와 B의 본인확인은 `IdentitySeed`가, B의 곡은 NSU-89의 곡 시드(ADR `music_upload/04` §9)가 만든다. 4단계가 쓰는 B의 곡 ID는 곡 시드가 성공하면 표준출력에 찍는 `musicId=<UUID>` 한 줄이다(같은 §9, 2026-12-03 결정). 콘솔 로그와 섞이므로 `grep '^musicId=' | cut -d= -f2`로 골라 적어 둔다.

| 값 | 뜻 |
|---|---|
| 아티스트 A | 본인확인 전의 새 계정. 프로필과 일정이 PRIVATE 행사 조건에 맞는다. 리허설마다 새로 만든다 |
| 아티스트 B | 가상 이름으로 Mock 본인확인한 새 계정. 일치용 곡과 불일치용 곡을 미리 가진다. 두 곡은 서로 다른 MP3 파일이다(같은 파일은 곡 시드가 거절한다). 일치용 곡 제목은 가상 제호와 같게, 불일치용은 글자가 다르게 넣는다(앞뒤 공백, 이어진 공백의 개수, 영문 대소문자만 다르면 일치로 본다. 낱말 사이에 공백을 넣거나 빼면 불일치다. NSU-89 계약 04 §3.2). 리허설마다 새로 만든다 |
| EVENT_PARTNER | 두 행사의 등록자. 회차 사이에 재사용한다 |
| PRIVATE 행사, PUBLIC 행사 | A의 프로필·일정이 조건에 맞는 행사 |
| 예비 계정 A' | A와 같은 준비에 Mock 본인확인까지 마친 계정. KCP 창이 열리지 않을 때만 쓴다 |

발표자 준비물:

- 계정 비밀번호: 회차 시드에 넣은 값(16자 이상의 무작위 값)이다. 저장소 밖에 둔다. 이 문서·터미널 기록·화면에 적지 않는다.
- 가상 등록번호: NSU-129 본문의 값. 저장소에는 두지 않는다.
- 모의 등록증 PNG("시연용" 표시)
- 3단계 업로드 음원: AI로 만든 시연 음원 MP3 한 곡(56~60초, 10MiB 이하, CBR이거나 Xing 머리말이 있는 파일. [배포 요구사항](./demo_deployment.md) §3.1). B의 두 곡과 다른 곡이라 화면에서 구분된다. 파일은 저장소에 두지 않는다. 업로드 요청은 "직접 작사·작곡·편곡했고 권리를 가졌다"는 선언을 함께 보내는데, 이 음원에는 사실이 아니다. 2026-12-02 사용자 결정(지휘 세션 전달)으로 시연의 A 업로드 장면에서 이 선언을 보낸다(화면(NSU-200)으로 올릴 때도 같다). 2026-12-03 11:47 사용자 결정(지휘 세션 전달)으로 즉시 추천에 나올 곡을 미리 올릴 때도 보낸다([배포 요구사항](./demo_deployment.md) §2.5 A5). 곡과 선언은 시연 DB에 초기화 날짜까지 남는다. 서버를 외부에 열어도 이 방식을 유지한다(2026-12-03 사용자 결정, 팀 의견 12-05). 결정과 비교는 ADR [identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md#3단계에서-a는-ai-생성-시연-음원을-일반-업로드로-올린다)에 있다.
- `bash`, `curl` 7.76 이상, `jq`
- 시연 서버 접속 자격([배포 요구사항](./demo_deployment.md) N5, 서버가 팀만 접속하는 상태일 때): 브라우저와 터미널의 `curl`이 둘 다 지나가야 한다. 터미널에 필요한 준비는 NSU-150~152가 정한 접속 방식을 따라 0단계 전에 하고, N5 확인 (4)가 통과한 뒤에 시작한다. 아래 명령은 접속 도구용 헤더나 쿠키를 붙이지 않는다. 시연 서버에 보내는 `curl`은 모두 0단계의 `req` 함수를 거치므로, 접속 방식에 그런 값이 필요하면 `req` 한 곳에 먼저 더한다.
- 2단계를 브라우저 콘솔로 할 때: 시연 전에 시연 서버 주소의 팝업을 허용한다. 개발자 도구 콘솔이 붙여 넣기를 막으면 안내대로 `allow pasting`을 입력해 둔다. 둘 다 리허설에서 확인한다.
- 리허설과 시연은 매번 새 터미널에서 시작한다. 앞 회차의 계정 값이 남지 않게 하기 위해서다.

## 0. 터미널 준비

발표 터미널에는 토큰과 비밀번호를 출력하지 않는다. `set -x`를 켜지 않는다.

붙여 넣는 방법(2026-12-07 macOS에서 확인):

- 새 터미널에서 `bash`를 먼저 입력한다. macOS의 기본 셸 `zsh`에서는 아래 블록이 오류가 난다.
- `{`로 시작하는 블록은 `{`부터 `}`까지 한 번에 붙여 넣는다. 묶지 않고 여러 줄을 붙여 넣으면 `read`가 다음 명령 줄을 입력값으로 읽는다. `{ }` 안의 변수와 함수는 현재 셸에 남는다.
- 블록은 하나씩 붙여 넣는다. 한 번에 1KB를 넘게 붙여 넣으면 글자가 깨져 `syntax error`가 날 수 있다(2026-12-07 tmux에서 확인).

```bash
{
set +x
read -r -p '시연 서버 주소(https://…): ' BASE
# 두 행사 ID는 회차 시드가 출력한 privateEventId, publicEventId다.
read -r -p 'PRIVATE 행사 ID: ' PRIVATE_EVENT_ID
read -r -p 'PUBLIC 행사 ID: ' PUBLIC_EVENT_ID
read -r -p 'A의 3단계 업로드 음원 경로: ' A_SONG
read -r -p '업로드 동의 문구 버전(NSU-89 설정 music.rights-warranty.version의 콜론 뒤, 지금 v1): ' WARRANTY_VERSION
}
```

다섯 값을 모두 넣은 뒤 요청 함수를 붙여 넣는다.

```bash
# req <curl 인수…> : 시연 서버에 보내는 요청은 모두 이 함수를 거친다.
# 접속 방식(배포 요구사항 N5)이 헤더나 쿠키를 요구하면 여기 한 곳에만 더한다. 비밀 값은 명령 인수에 남기지 않는다.
req() {
  curl "$@"
}

# api <토큰> <curl 인수…> : 토큰을 명령 인수에 남기지 않고 요청하고, 본문과 상태 코드를 보여 준다.
api() {
  local token=$1; shift
  req -sS -w '\nHTTP %{http_code}\n' -H @<(printf 'Authorization: Bearer %s\n' "$token") "$@"
}
```

```bash
# 로그인: login <이메일> 은 비밀번호를 묻고 TOKEN, USER_ID 를 채운다. 응답은 출력하지 않는다.
login() {
  local email=$1 password response
  unset TOKEN USER_ID # 실패하면 앞 계정의 값이 남지 않게 먼저 지운다
  read -r -s -p "$email 비밀번호: " password; echo
  if response=$(E="$email" P="$password" jq -n '{email: env.E, password: env.P}' |
      req -sS --fail-with-body -H 'Content-Type: application/json' --data-binary @- "$BASE/api/v1/auth/login") &&
    TOKEN=$(jq -er .accessToken <<<"$response") &&
    USER_ID=$(jq -er .userId <<<"$response"); then
    return 0
  fi
  echo '로그인 실패. 이 로그인 줄부터 다시 한다.' >&2
  return 1
}
```

```bash
# 여러 단계에서 쓰는 함수다. 값은 부를 때 읽는다.
upload_a() {
  api "$A_TOKEN" -X POST "$BASE/api/v1/me/music" \
    -F "file=@$A_SONG;type=audio/mpeg" \
    --form-string 'title=AI 생성 시연 음원' \
    --form-string 'isCover=false' \
    --form-string 'isOwnComposition=true' \
    --form-string 'hasThirdPartyRights=false' \
    --form-string 'isCollectivelyManaged=false' \
    --form-string 'isRightsWarranted=true' \
    --form-string "rightsWarrantyVersion=$WARRANTY_VERSION"
}
trust() { # trust <토큰> <artistId> : 확인 항목만 보여 준다. ARTIST는 자기 것만 볼 수 있다
  req -sS --fail-with-body -H @<(printf 'Authorization: Bearer %s\n' "$1") \
    "$BASE/api/v1/artists/$2/trust-profile" | jq .verifications
}
```

## 1. 본인확인 전: A는 PRIVATE 행사를 못 보고 곡을 못 올린다

```bash
read -r -p 'A 이메일: ' A_EMAIL; login "$A_EMAIL" && A_TOKEN=$TOKEN && A_ID=$USER_ID
```

로그인에 실패하면 위 줄만 다시 한다. 성공한 뒤에 아래를 실행한다.

```bash
api "$A_TOKEN" "$BASE/api/v1/events/$PRIVATE_EVENT_ID"        # 404 EVENT_NOT_FOUND

upload_a                                                      # 403 IDENTITY_VERIFICATION_REQUIRED, 곡은 생기지 않는다
```

- 음원 경로에는 `;`와 `,`를 넣지 않는다. `curl -F`가 구분자로 읽는다.
- 음원이 없거나 서버가 거절하면 아래 "예비 경로" 표의 "3단계 업로드 음원이 없거나 거절됨"을 쓴다.

## 2. 본인확인: PortOne 테스트 창(NHN KCP)

어느 방식이든 창을 열기 전에 발표자가 말한다: **"테스트 창입니다. 실제 이름·생년월일·휴대폰 번호를 넣지 않습니다."** 창에는 가짜 정보를 넣고, 휴대폰 인증 번호는 아무 6자리를 넣는다.

- 화면(NSU-149)이 있으면: 브라우저에서 시연 서버 주소를 열고 **A로 로그인한 뒤** 마이페이지에서 본인확인을 한다. 1단계의 터미널 로그인은 브라우저 로그인이 아니다. 다른 계정으로 로그인돼 있으면 로그아웃하고 A로 들어간다. 끝나면 3단계로 넘어간다.
- 화면이 없으면: 아래 1~4처럼 브라우저 콘솔에서 창을 연다. 브라우저 로그인은 필요 없고 터미널의 A 토큰을 쓴다. **이 방식은 아직 실행해 보지 않았다.**

1. 브라우저에서 시연 서버 주소를 연다. 위쪽 시연 배너가 보이는지 확인한다. 배너 화면이 아직 없으면 테스트 본인확인임을 말로 알린다.
2. 인증 시도를 만들고, 창을 여는 코드를 클립보드에 담는다(macOS `pbcopy`). 상점·채널 값은 응답에서 받아 코드에 넣으며, 터미널에는 출력하지 않는다.

```bash
ATTEMPT=$(req -sS --fail-with-body -X POST -H @<(printf 'Authorization: Bearer %s\n' "$A_TOKEN") \
  "$BASE/api/v1/me/identity-verification/attempts")
IV_ID=$(jq -er .identityVerificationId <<<"$ATTEMPT")
jq -r '"const s=document.createElement(\"script\");s.src=\"https://cdn.portone.io/v2/browser-sdk.js\";" +
  "s.onload=()=>PortOne.requestIdentityVerification(" + ({storeId, identityVerificationId, channelKey} | tojson) + ")" +
  ".then(r=>console.log(r?.code??\"창 인증 끝\"));document.head.append(s)"' <<<"$ATTEMPT" | pbcopy
```

3. 브라우저 개발자 도구 콘솔에 붙여 넣어 창을 연다. 팝업이 막히면 그 사이트의 팝업을 허용하고 2번부터 다시 한다.
4. 창이 끝나면 서버에 완료를 요청한다.

```bash
api "$A_TOKEN" -X PUT "$BASE/api/v1/me/identity-verification/attempts/$IV_ID/completion"   # 200 {"isVerified":true,…}
```

- `409 IDENTITY_VERIFICATION_NOT_COMPLETED`이면 창에서 인증을 마친 뒤 완료만 다시 부른다.
- 시도는 15분 뒤 만료된다. 만료되면 2번부터 다시 한다.

## 3. 열린 권한

발표자가 곡을 올리기 전에 말한다: **"지금 올리는 곡은 시연용으로 AI가 만든 음원입니다. 직접 만든 곡이 아니고, 실제 서비스에서는 이런 음원을 받지 않습니다."**

"직접 만든 곡인가?"라는 질문에는 이렇게 답한다: **"아닙니다. 시연용 AI 생성 음원입니다. 업로드의 권리 선언은 시연 서버의 시연용 곡에만 보냈습니다. 실제 서비스는 아티스트가 직접 만든 곡만 받습니다. 서버가 AI 생성 여부를 판별하지는 않고 아티스트의 선언에 맡깁니다."**

"추천에 나오는 곡은 누구의 곡인가?"라는 질문에는 이렇게 답한다: **"팀이 AI로 만든 시연 음원입니다. 실제 아티스트의 곡이 아닙니다. 시연 서버에서 추천 흐름을 보이려고 올렸습니다."**

```bash
api "$A_TOKEN" "$BASE/api/v1/events/$PRIVATE_EVENT_ID"        # 200
api "$A_TOKEN" -X POST "$BASE/api/v1/events/$PUBLIC_EVENT_ID/comments" \
  -H 'Content-Type: application/json' --data-binary '{"body":"리허설은 몇 시부터인가요?"}'   # 201
upload_a                                                      # 201, rights.basis DECLARED, audioStatus PROCESSING
```

- 곡은 `PROCESSING`으로 보인다. `ACTIVE`가 되려면 음원 등록(NSU-63 PR-B, PR #335)이 켜져 있고([배포 요구사항](./demo_deployment.md) S14) A가 AI 추천을 켜야 한다(NSU-201, PR #330).

## 4. 등록부 대조: B (시연용 가상 등록부)

**불일치를 먼저 보이고 일치를 나중에 보인다.** 순서를 바꾸면 일치를 마친 번호를 다른 곡에 낸 것이 되어 불일치(`400`)가 아니라 `409 COPYRIGHT_REGISTRATION_ALREADY_USED`가 난다.

```bash
read -r -p 'B 이메일: ' B_EMAIL; login "$B_EMAIL" && B_TOKEN=$TOKEN && B_ID=$USER_ID
```

5단계는 위 줄의 `B_ID`를 쓴다. 곡 ID 두 개는 곡 시드가 찍은 `musicId=` 값이다("준비물"). 아래는 불일치 블록과 일치 블록 둘로 나뉜다. 모의 등록증 경로에도 음원 경로처럼 `;`와 `,`를 넣지 않는다.

```bash
{
read -r -p 'B의 불일치용 곡 ID: ' B_MISMATCH_ID
read -r -p 'B의 일치용 곡 ID: ' B_MATCH_ID
read -r -p '가상 등록번호(NSU-129): ' REG_NO
read -r -p '모의 등록증 PNG 경로: ' CERT

register() { # register <musicId>
  api "$B_TOKEN" -X PUT "$BASE/api/v1/me/music/$1/copyright-registration" \
    --form-string "registrationNumber=$REG_NO" -F "certificate=@$CERT;type=image/png"
}

trust "$B_TOKEN" "$B_ID"    # 제출 전: IDENTITY만 있고 COPYRIGHT가 없다
register "$B_MISMATCH_ID"   # 400 COPYRIGHT_REGISTRATION_MISMATCH (제호가 다름)
trust "$B_TOKEN" "$B_ID"    # IDENTITY만 있고 COPYRIGHT가 없다. 실패한 시도는 일치를 만들지 않는다
}
```

**불일치 요청의 응답 코드가 `COPYRIGHT_REGISTRATION_MISMATCH`일 때만 아래를 실행한다.**

- `200`이면 불일치 칸에 일치용 곡 ID를 넣은 것이다. 번호가 이미 쓰여 이 회차에서는 불일치를 보일 수 없다. 5단계로 간다.
- 그 밖의 응답(`400 INVALID_MUSIC_ID`, `404 MUSIC_NOT_FOUND` 등)이면 입력한 값을 확인하고 위 블록을 다시 붙여 넣는다.

```bash
register "$B_MATCH_ID"      # 200, rights.isRegistrationMatched true, rights.registrySource "DEMO"
```

발표자가 말한다: **"시연용 가상 등록부와 일치입니다. 번호·분류·제호·이름을 비교하는 판정을 보인 것이고, 실제 저작권 등록이나 실명 일치를 확인한 것이 아닙니다."**

## 5. EVENT_PARTNER가 보는 Trust Profile

```bash
read -r -p 'EVENT_PARTNER 이메일: ' EP_EMAIL; login "$EP_EMAIL" && EP_TOKEN=$TOKEN
```

로그인에 실패하면 위 줄만 다시 한다. 성공한 뒤에 아래를 실행한다.

```bash
trust "$EP_TOKEN" "$A_ID"   # IDENTITY
trust "$EP_TOKEN" "$B_ID"   # IDENTITY와 COPYRIGHT(provider DEMO) 한 항목씩. COPYRIGHT는 "시연용 가상 등록부와 일치"
```

## 예비 경로

| 상황 | 대신 하는 것 | 말해야 하는 것 |
|---|---|---|
| KCP 창이 열리지 않음 | 2단계를 건너뛰고, 아래 "예비 계정 A'로 바꾸기"를 한 뒤 3 → 4 → 5단계를 한다. 4단계를 이미 했으면 B 로그인 줄만 다시 하고 5단계로 간다 | "미리 만든 Mock 본인확인 계정입니다. 테스트 채널(`SANDBOX`) 확인은 이번에 보이지 못했습니다" |
| 3단계 업로드 음원이 없거나 거절됨 | 0단계의 `upload_a`에서 `isRightsWarranted=false`로 바꾼 뒤 1·3단계에서 부른다. 본인확인 전에는 `403`, 뒤에는 `400 VALIDATION_ERROR`다. `A_SONG`에는 글자 몇 개만 든 파일의 경로를 넣는다(비우지 않는다). 서버는 파트 검증까지 파일 내용을 보지 않는다(NSU-89 계약 04 §2.2) | "권리 선언을 하지 않은 요청입니다. 본인확인 문(403)을 지난 뒤 입력 검사(400)에서 멈추는 것을 보입니다. 곡은 생기지 않습니다" |
| 인증 제공자 장애(Slack 알림) | 제공자 상태와 설정을 확인한다. 시연 중이면 미리 가입해 둔 팀 계정으로 넘어간다 | 장애 사실 |
| Redis 장애 | 가입·인증 발송·본인확인·행사 추천 생성·즉시 추천(NSU-122, PR #332)이 `503`이고 로그인은 된다. "예비 계정 A'로 바꾸기"를 한 뒤 3 → 4 → 5단계를 한다. 4단계를 이미 했으면 B 로그인 줄만 다시 하고 5단계로 간다. 3·4단계의 댓글·곡·등록 정보 요청 한도는 Redis 장애 때 서버 메모리로 센다(2026-12-07 로컬에서 Redis를 멈추고 확인했다. 댓글·업로드·등록 정보 대조는 그대로 됐고, 본인확인 시도·행사 추천 생성·즉시 추천·가입 세션은 `503 RATE_LIMIT_UNAVAILABLE`이었다. 인증 발송은 부르지 않았다) | 장애 사실. 본인확인 창은 이번에 보이지 못했습니다 |

### 예비 계정 A'로 바꾸기

3·5단계의 명령은 `A_TOKEN`과 `A_ID`를 쓴다. 새 터미널이면 0단계를 먼저 한다. A'로 로그인만 하면 두 값은 A의 것으로 남으므로 아래처럼 바꾼다.

```bash
{
unset A_TOKEN A_ID # 로그인이 실패해도 A의 값이 남지 않게 먼저 지운다
read -r -p "A' 이메일: " A_EMAIL; login "$A_EMAIL" && A_TOKEN=$TOKEN && A_ID=$USER_ID
echo "$A_ID"       # 회차 시드가 출력한 artistAReserveId여야 한다. 비어 있으면 다음 단계를 하지 않는다
}
```

## 이 대본이 검증하지 않는 것

- 실제 한국저작권위원회 등록, 실명 일치, 외부 API 연동(NSU-195)
- 실제 이름의 본인확인. 시연의 본인확인은 테스트 채널이다
- 화면의 표시. 화면(NSU-198·199)이 생기기 전에는 응답 값(`registrySource`, `provider`)으로 보인다
- 3단계 곡과 추천 곡이 직접 만든 곡이나 실제 아티스트의 곡이라는 것. 둘 다 AI 생성 음원이고 권리 선언은 시연용이다
- 추천 장면. 12-05에 정하며 그때까지 시연 순서에 넣지 않는다(2026-12-02 사용자 결정). 검색창 즉시 추천은 EVENT_PARTNER만 쓰고 첫 구현에는 곡 재생이 없다(NSU-122, PR #332). 방문자에게는 EVENT_PARTNER로 가입하면 써 볼 수 있고, 나오는 곡은 AI 생성 시연 음원이라고 안내한다

## 리허설 완료 기준 (2026-12-02)

- [ ] B로 준비한 가상 등록번호와 모의 등록증을 제출해 네 항목이 맞으면, 대조 결과와 행사 담당자가 보는 프로필에 시연용 일치 표시가 보인다. 제출 전에는 `COPYRIGHT`가 없고, 일치한 뒤에는 `COPYRIGHT`(`DEMO`)가 한 항목이다.
- [ ] 새 대조 시도에서 같은 번호에 다른 제호를 제출하면 불일치가 나온다. 실패한 시도로 새 일치 표시가 생기지 않는다(4단계의 불일치 호출 직후 `trust` 응답에 `COPYRIGHT`가 없다).
- [ ] 발표자는 가상 조회로 검증한 범위를 설명할 수 있다. 실제 위원회 등록·실명 일치·외부 API 연동 성공으로 기록하지 않는다.
- [ ] 3단계에서 A가 AI 생성 시연 음원을 올려 `201`을 받고, 발표자가 AI 생성 음원임을 말하며 "직접 만든 곡인가"에 위 답을 할 수 있다.
- [ ] KCP 창이 열리지 않을 때를 위해, 새 시드와 새 터미널에서 0 → 1 → "예비 계정 A'로 바꾸기" → 3 → 4 → 5를 한 번 해 본다. 5단계의 첫 `trust`는 A'의 `IDENTITY`를, 둘째는 B의 `IDENTITY`와 `COPYRIGHT`(`DEMO`)를 보인다(NSU-129 작업 범위 6).
- [ ] [배포 요구사항](./demo_deployment.md) §2의 "리허설:" 확인을 모두 마쳤다.
- [ ] 발표 슬라이드 1장과 예상 질문 답변이 있다. 발표 자료에 가상 조회로 검증한 범위와 테스트 본인확인임을 적었다(NSU-129 작업 범위 7, AC).

리허설 결과(날짜, 실행한 사람, 단계별 응답 코드, 막힌 것)는 NSU-129에 남긴다. 토큰·비밀번호·이메일·PortOne 값은 남기지 않는다.
