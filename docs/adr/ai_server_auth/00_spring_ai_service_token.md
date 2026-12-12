# ADR: Spring이 AI 서버로 보내는 모든 요청에 서비스 토큰을 붙인다 (NSU-221)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-07** (김동엽, 설계 세션 design-nsu-221)
- 관련: 서버 협의 010·017(C12)·019·021, 023(이 ADR과 함께 쓰는 서버 협의. 2026-12-08 일부 Accepted: 머리글, `401` 확인 규칙과 검사 순서(인증 확인을 경로·본문 검사보다 먼저), 길이 96~512자, `401`·`retryable = false`, 값 비노출. 값 하나·환경 변수, 켠 뒤 확인 절차, b64token 문자 집합, 오류 본문 형식, https, 켜는 순서(Decision 8), 교체, 값 관리, "`401` 전에 남은 본문 읽기"는 아직 Proposed. 켜는 순서 가운데 "Spring이 먼저 보낸 뒤 AI가 켠다"는 선후는 12-07 사용자 결정이다(§9)), [recommendation_generation/00](../recommendation_generation/00_recommendation_generation.md) §7.1·§7.2, [music_upload/06](../music_upload/06_ai_audio_registration.md) §8·§14·§15, [logging/00](../logging/00_structured_logs_and_request_id.md) 결정 7·10, [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md)(PortOne secret 선례), [runbook](../../runbook/demo_deployment.md) S10·S14, NSU-221(GitHub #361)·151·63

---

## 1. 결정 요약

**Spring은 AI 서버로 보내는 모든 요청(곡 검색, 음원 등록, 등록 상태 조회, ACTIVE 통지)에 `Authorization: Bearer <서비스 토큰>`을 붙인다. 토큰은 환경 변수 `RECOMMENDATION_AI_SERVICE_TOKEN` 하나에서 읽고, `global.aiserver` 한 곳이 값을 가진다. 두 AI client는 그곳에서 받은 인터셉터만 붙이고 토큰 문자열을 보지 않는다.**

| 항목 | 결정 |
|---|---|
| 머리글 | `Authorization: Bearer <토큰>`(12-01 답글 3-⑥, AI 담당 12-07 수용). 요청마다 `set`으로 덮어쓴다 |
| 설정 | `ai-server.service-token=${RECOMMENDATION_AI_SERVICE_TOKEN:}`(`config/ai-server.properties`). 기본값은 빈 값이다 |
| 자리 | `com.nsu.capstone.global.aiserver`. 설정 레코드, 인터셉터를 내주는 `AiServerAuth` 빈, 설정 클래스 |
| 토큰이 없을 때 | 머리글을 붙이지 않고 요청을 보낸다. 시작할 때 `WARN` 한 줄을 남긴다. 있으면 `INFO` 한 줄(값 없음) |
| 형식 검사 | 빈 값은 "없음"이다. 값이 있으면 RFC 6750 `b64token` 문자만, 끝의 `=`를 뺀 96자 이상·전체 512자 이하로 받는다. 공백·줄바꿈은 거절하고 다듬지 않는다. 어기면 서버가 시작하지 않고, 메시지에는 속성 이름만 담는다 |
| 로컬 로그 모드 | `nsu.logging.local-mode=true`(로그 보호 장치를 끄는 개발용 모드)에서는 토큰이 있으면 서버가 시작하지 않는다(§8.1) |
| https | 토큰이 있으면 각 AI 주소(음원 등록이 꺼져 있으면 등록 주소는 쓰지 않으므로 보지 않는다)는 `https`이거나 이 컴퓨터의 `http`(`127.0.0.1`, `localhost`)여야 한다. 아니면 서버가 시작하지 않는다. 토큰이 없으면 지금처럼 `http`도 받는다 |
| 리다이렉트 | 따라가지 않는다(JDK `HttpClient` 기본 `NEVER` 유지) |
| 프록시 | 두 AI client는 JVM 프록시 설정을 따르지 않고 AI 주소로 직접 연결한다(`HttpClient.Builder.NO_PROXY`, §6) |
| 401·403 | 처리를 바꾸지 않는다. 검색은 다시 보내지 않고 `503 RECOMMENDATION_UNAVAILABLE`, 등록은 `PROCESSING` 유지 + Slack "설정 오류" 알림 |
| 공개 API | 바뀌지 않는다(§11) |

---

## 2. 배경

- 지금 `main`의 Spring은 AI 서버에 인증 머리글을 보내지 않는다. AI 호출 지점은 두 client의 네 호출이다.
  - `recommendation/result/AiMusicSearch`: `POST /internal/v1/recommendations/search`
  - `music/HttpAudioEmbeddingClient`: 등록 `PUT`, 상태 `GET`, ACTIVE 통지 `PUT`
  - `/health/*`는 Spring이 부르지 않고, 서버 협의 021이 토큰 없음으로 둔다.
- 12-01 Backend 제안(`Authorization: Bearer`, 값은 양쪽 환경 변수, 없거나 틀리면 `401`)을 AI 담당이 12-07에 원칙적으로 받았다. 12-07 사용자 결정은 다음과 같다.
  - 켜는 시점(처음엔 "12-11 리허설 전")과 순서(Spring 배포 → 서버 협의 스레드에 알림 → AI가 `401` 확인을 켠다)는 AI 추천 서버의 위치·주소가 정해지면 확정한다. 시연 서버는 AWS EC2로 확정됐다(12-07 저녁 사용자 결정, §6.1).
  - 값은 하나다. 시연 기간(12-12~12-25)에는 정기 교체를 하지 않고, 유출이 의심될 때만 바꾼다. 몇 분 끊김을 받아들인다.
- 두 client는 같은 주소 환경 변수(`RECOMMENDATION_AI_BASE_URL`)를 각자 속성으로 읽는다. 검색은 기본값이 없고, 등록은 빈 기본값에 켤 때만 주소를 검사한다.
- `app.environment`는 `DEMO` 하나뿐이라 로컬과 시연 서버를 설정으로 가를 수 없다.

---

## 3. 토큰을 두는 자리 (열린 축)

**`global.aiserver` 한 곳에 값 하나를 두고, 두 client는 `AiServerAuth.interceptorFor(baseUrl, property)`가 돌려준 인터셉터만 붙인다.**

| 관점 | A. global 한 곳 + 인터셉터 (채택) | B. 모듈 속성마다 같은 환경 변수 (주소 선례) |
|---|---|---|
| 정확성 | 값이 하나라 두 client가 다른 토큰을 보낼 수 없다 | 한쪽 속성 파일만 고치면 두 값이 갈라질 수 있다 |
| 보안 | 토큰 문자열이 `global.aiserver` 밖으로 나가지 않는다(게터 없음). 가림·검증·https 검사가 한 곳이다 | 두 설정 레코드 모두 `toString`을 가려야 한다. `AiSearchProperties`는 지금 기본 `toString`이라 컴포넌트를 더하면 값이 그대로 찍힌다. 검증 규칙도 두 벌이다 |
| 성능 | 차이 없음(요청마다 머리글 한 줄, 문자열 한 번 붙임) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 세 번째 AI client가 생겨도 같은 빈을 받으면 된다 | client마다 속성·검증·테스트를 다시 쓴다 |
| 운영 부담 | 환경 변수 하나, 기동 로그 한 줄 | 환경 변수는 하나지만 속성 두 줄과 로그 두 줄을 맞춰야 한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 새 파일 3개(설정 레코드, `AiServerAuth`, 설정 클래스) + 속성 파일, client 생성 인자 1개씩 | 속성 두 곳 수정과 같은 검증 복사 |

- 머리글 장치는 `ClientHttpRequestInterceptor`다. `RestClient.Builder.defaultHeader`는 토큰 문자열을 client 쪽 코드가 들고 있어야 해서 쓰지 않는다. 인터셉터 안에서 `HttpHeaders.setBearerAuth`(`Bearer ` 접두어를 붙여 `set`)를 쓴다(Context7과 spring-web 7.0.11 소스로 확인).
- `interceptorFor`가 https 검사도 한다. 인터셉터를 받으려면 주소 검사를 거쳐야 하므로, 검사를 빠뜨린 client가 생길 수 없다.
- `RequestIdInterceptor`(`global.logging`)가 같은 방식으로 두 client에 붙는 선례다.

### 3.1 공개 타입 (다른 모듈이 쓰는 것)

```java
package com.nsu.capstone.global.aiserver;

/** AI 서버 요청의 서비스 토큰. 토큰 문자열을 밖으로 내주지 않는다. */
public final class AiServerAuth {
    /** 토큰이 있으면 이 주소가 https이거나 이 컴퓨터의 http인지 확인하고 머리글 인터셉터를 준다. 토큰이 없으면 아무것도 붙이지 않는 인터셉터다. */
    public ClientHttpRequestInterceptor interceptorFor(String baseUrl, String property);
    /** 토큰 없이 도는 단위 테스트용. 운영 설정 클래스는 부르지 않는다(T1이 운영 조립을 지킨다). */
    public static AiServerAuth withoutToken();
    @Override public String toString(); // "AiServerAuth[serviceToken=설정됨|없음]"
}
```

- 공개 타입은 `AiServerAuth` 하나다. 설정 레코드(`AiServerProperties`)와 인터셉터 구현은 package-private이다.
- `baseUrl`이 비어 있으면 검사하지 않는다. 등록이 꺼진 환경(`music.ai-registration.enabled=false`)은 빈 주소로 client를 만들고 부르지 않기 때문이다(`MusicConfig`).
- 주소를 읽을 수 없으면 https 위반과 같은 메시지로 실패한다. 메시지에는 `property`만 담고 주소와 토큰은 담지 않는다. 예외는 `IllegalStateException`이다(빈을 만들 때의 설정 조합 오류, `AiRegistrationProperties` 선례). 형식 오류는 레코드 생성자의 `IllegalArgumentException`이다.
- 인터셉터는 요청 주소의 scheme·host·port가 검사한 `baseUrl`과 같을 때만 머리글을 붙인다. 다르면 머리글 없이 보낸다. 지금 두 client는 상대 경로만 부르지만, 나중에 누가 `.uri("https://다른-호스트/...")`처럼 절대 주소를 부르면 토큰이 다른 호스트로 가기 때문이다. 판정은 인터셉터를 만들 때 정규화한 값과 비교하는 몇 줄이다.
- 계약 검토(`api-and-interface-design`, 2026-12-07)에서 정한 것:
  - 다른 모듈이 아는 개념은 "주소를 주면 인터셉터를 받는다" 하나다. 토큰 문자열, 설정 레코드, https 규칙은 밖에 보이지 않는다.
  - `interceptorFor`의 두 인자는 모두 `String`이라 순서를 바꿔 넘길 수 있다. 바꿔 넘기면 토큰이 있을 때 시작이 실패하고(주소가 아님), 없을 때는 검사가 없어 동작이 같다. 피해가 없어 값 타입을 새로 만들지 않는다.
  - 설정 계약은 환경 변수 `RECOMMENDATION_AI_SERVICE_TOKEN` 하나만 문서에 적는다. 명령행 인수(`--ai-server.service-token=`)로는 넘기지 않는다. 프로세스 목록에 값이 남기 때문이다(runbook에 적는다).
- 쓰는 곳:
  - `RecommendationAiConfig` → `AiMusicSearch.create(properties, auth)`가 `interceptorFor(properties.baseUrl(), "recommendation.ai.base-url")`를 붙인다.
  - `MusicConfig` → `new HttpAudioEmbeddingClient(baseUrl, register, status, auth.interceptorFor(registration.baseUrl(), "music.ai-registration.base-url"))`. 등록 client 두 개(등록·상태)에 같은 인터셉터를 붙인다.
  - 인증 인자 없이 client를 만드는 운영 경로를 남기지 않는다. 지금의 `AiMusicSearch.create(properties)` 한 인자 버전은 없앤다.

---

## 4. 토큰이 없을 때

**선택 사항이다. 없으면 머리글 없이 보내고 시작할 때 `WARN`을 남긴다.**

| 관점 | 가. 선택 + 기동 WARN (채택) | 나. 원격 주소면 필수 | 다. 항상 필수 |
|---|---|---|---|
| 정확성 | 없을 때 AI가 `401`을 켰으면 요청이 실패한다. 틀린 토큰도 어차피 실행 중 `401`로만 드러나므로, 시작 검사가 막을 수 있는 것은 "빈 값" 하나다 | 빈 값은 막지만 틀린 값은 못 막는다 | 같음 |
| 보안 | 차이 없음. 막는 곳은 AI의 `401`이다. Spring이 토큰을 빠뜨려도 AI 쪽 문이 열리지 않는다 | 차이 없음 | 차이 없음 |
| 성능·메모리·확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 토큰 전달(NSU-151)이 늦어도 시연 서버를 지금처럼 띄울 수 있다. §9 순서(Spring 먼저)에도 맞다 | 값 전달이 늦으면 시연 서버 전체(검색과 무관한 화면 포함)가 뜨지 않는다. AI가 `127.0.0.1` 밖이면 시드 jar도 막힌다 | 로컬·자동 테스트·시드 jar 모두 값이 필요하다(인계 조건 "로컬·테스트는 토큰 없이" 위반) |
| 사용자 경험 | 토큰을 빠뜨리면 AI 기능만 `503`이고 나머지 화면은 된다 | 토큰을 빠뜨리면 사이트 전체가 안 뜬다 | 같음 |
| 구현량 | 작다 | 주소 판정 추가 | 테스트 설정 7곳 이상 수정(`RECOMMENDATION_AI_BASE_URL`을 넣는 시드·기동 테스트와 `TestcontainersConfiguration`) |

- 빠뜨림은 runbook 확인으로 잡는다. 배포 뒤 기동 로그의 `INFO` 한 줄("설정했다")을 본 다음에만 AI 담당에게 `401` 확인을 켜 달라고 알린다(§9).
- 기동 로그 문구(값 없음):
  - 있음: `INFO` "AI 서버 서비스 토큰을 설정했다. AI 요청마다 Authorization 머리글을 붙인다"
  - 없음: `WARN` "AI 서버 서비스 토큰이 없다. AI 요청에 Authorization 머리글을 붙이지 않는다. 시연 서버라면 RECOMMENDATION_AI_SERVICE_TOKEN을 넣는다"

---

## 5. 형식 검사

- 빈 문자열(환경 변수가 없거나 비어 있음)은 "없음"이다.
- 값이 있으면 다음을 모두 만족해야 한다. 어기면 서버가 시작하지 않는다.
  - 정규식 `[A-Za-z0-9._~+/-]+=*`(RFC 6750 `b64token`)
  - 길이: 끝의 `=`(패딩)를 뺀 길이 96자 이상, 전체 길이 512자 이하. 512자는 머리글 크기의 상한이다.
  - 하한 96자의 이유: Spring이 로그에 남기는 AI 응답의 글자 값(검색 `code`와 `resultVersion`, 등록 `code`·`reason`·`requestId`)은 모두 64자 이하만 통과한다(`AiMusicSearch.AI_CODE`, `Ranking.RESULT_VERSION`, `AiAudioWire`의 `CODE`·`REASON`·`REQUEST_ID`, 모두 `{1,64}` 전체 일치). AI가 토큰을 그 칸에 그대로 되돌려도 64자를 넘어 통과하지 못한다. 앞 64자만 잘라 되돌려도 남은 32자 이상(16진수 기준 128비트 이상)은 로그에 나오지 않는다. 토큰 값의 문자 종류와 상관없이 길이로 막으므로, 소문자 16진수 토큰(`[a-z0-9_]`에 맞음)이나 base64url 토큰(`[A-Za-z0-9_-]`에 맞음)도 같다. 하한을 `=`를 뺀 길이로 재는 것은 `=`가 정보를 담지 않기 때문이다. 무작위 64자 뒤에 `=` 32자를 붙인 값은 앞 64자가 곧 무작위 부분 전체라서 "남은 32자 이상은 로그에 나오지 않는다"가 성립하지 않는다(PR #371 CodeRabbit 지적).
  - 앞으로 AI 응답의 글자 값을 로그에 남기는 칸을 더하면 그 상한은 64자 이하로 둔다. T9가 지금 칸을 모두 확인한다.
  - **경계(설계 리뷰 2회차, 같은 종류의 지적이 두 번 나와 경계를 적는다).** 이 길이 규칙이 막는 것은 AI가 실수로 토큰을 응답의 한 칸에 되돌리는 경우(통째로, 또는 칸 상한에서 잘린 앞부분)다. AI가 토큰을 조각내 여러 칸에 나눠 넣는 경우는 막을 대상이 아니다. 그런 응답은 우연한 버그로 생기지 않고, 값을 이미 가진 AI가 일부러 만들어야만 나온다. 그때 유출 지점은 Spring 로그가 아니라 AI 자신이다. 이 경우는 023 Decision 6(응답에 값을 넣지 않음)이 맡는다.
  - 이 경계 때문에 AI 응답 글자 값의 로그(`HttpAudioEmbeddingClient.logFailure`의 `reason`·`requestId` 등)는 바꾸지 않는다. 바꾸면 기존 등록 운영 로그의 원인 정보가 줄어 이 이슈 범위를 넘는다.
  - 권장 생성 명령은 `openssl rand -hex 48`(96자, 줄바꿈 없음)이다. `openssl rand -base64`는 64자마다 줄을 바꿔 96자 이상이면 거절되므로 쓰지 않는다.
- 공백만 있는 값, 앞뒤 공백, 줄바꿈은 위 정규식에서 거절된다. 조용히 다듬지 않는다. 다듬으면 AI 쪽 값과 달라져 원인을 찾기 어려운 `401`이 되기 때문이다.
- 오류 메시지: "ai-server.service-token은 끝의 =를 뺀 96자 이상, 전체 512자 이하의 b64token 문자(영문, 숫자, -._~+/, 끝의 =)여야 한다. 앞뒤 공백과 줄바꿈도 안 된다. 값은 RECOMMENDATION_AI_SERVICE_TOKEN에서 읽는다". 값은 담지 않는다.
- 검사는 설정 레코드의 생성자에서 한다(`backend/src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationProperties.java` 선례). Spring Boot 4.1.1 소스로 확인했다.
  - `ValueObjectBinder`는 생성자를 부르기 직전에 `context.clearConfigurationProperty()`를 부른다. 그래서 생성자가 던진 예외의 `BindException`에는 속성 값이 없고, `BindFailureAnalyzer`가 `Value:` 줄을 찍지 않는다.
  - `Value:` 줄은 변환 실패 때 나온다. 토큰은 `String` 속성이라 변환 실패가 없다. 그래서 토큰을 별도 값 타입과 `Converter`로 묶지 않는다.
  - 이 확인은 §8의 기동 출력 테스트가 계속 강제한다.

---

## 6. https

**토큰이 있으면 AI 주소는 `https`이거나 이 컴퓨터의 `http`여야 한다. 스위치로 끌 수 없다.**

- 근거: 017 C12와 12-01 정정 답글이 AI 주소를 https로 합의했다. 평문 http로 보낸 토큰은 경로 위에서 읽히고, 받는 쪽이 진짜 AI 서버인지도 보장하지 못한다. PortOne API secret과 같은 규칙이다(`backend/src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationProperties.java`의 `requireSecureUrl`, `PortOne` 레코드 생성자가 `identity-verification.portone.base-url`에 쓴다).
- 이 컴퓨터의 `http` 판정은 호스트 문자열이 `127.0.0.1` 또는 `localhost`인지로 한다(같은 선례). 테스트의 가짜 AI 서버와 로컬 개발이 쓴다.
- JDK 기본 `HttpClient`가 요구하는 인증서(2026-12-07 로컬 실험, JDK 25):

| 실험 | 결과 |
|---|---|
| 자체 서명 인증서, 신뢰 목록에 없음 | 실패(`SSLHandshakeException`, 인증 경로 없음) |
| 신뢰한 인증서, SAN은 DNS 이름, IP로 접속 | 실패(접속 IP와 맞는 SAN 없음) |
| 신뢰한 인증서, SAN에 접속 IP | 성공 |
| 신뢰한 인증서, SAN은 IP만, `localhost`로 접속 | 실패(이름 불일치) |

  - 그래서 AI 주소는 공개 인증 기관 인증서에 든 호스트 이름(`https://호스트`)이어야 한다. IP 주소는 그 IP가 SAN에 든 공개 인증서가 있을 때만 된다. 신뢰 목록을 바꾸지 않는다(범위 밖).
- AI 주소가 `https`가 아닐 때 토큰을 어떻게 할지는 AI 추천 서버의 위치·주소(AI 담당 답)가 정해질 때까지 보류다(2026-12-07 지휘 세션). 그동안 스위치는 넣지 않는다. 토큰을 비우면 지금처럼 머리글 없이 뜬다.
- 음원 등록이 꺼져 있으면(`music.ai-registration.enabled=false`) 등록 주소는 검사하지 않고, 등록 client에는 머리글을 붙이지 않는 인터셉터를 준다. 꺼진 환경은 등록 client로 요청을 보내지 않으므로 쓰지 않는 주소가 서버 시작을 막지 않게 한다. 머리글을 붙이지 않으므로 검사하지 않은 주소로 토큰이 나갈 길도 없다(PR #371 리뷰).
- 두 AI client는 JVM 프록시 설정을 따르지 않고 직접 연결한다(`HttpClient.Builder.NO_PROXY`). JDK `HttpClient`는 `proxy(...)`를 부르지 않으면 기본 `ProxySelector`를 쓴다. 그러면 JVM 프록시 설정(`http.proxyHost`와 `http.nonProxyHosts`, `java.net.useSystemProxies`)에 따라 `http://127.0.0.1` 요청도 프록시를 거쳐 `Authorization` 머리글이 평문으로 프록시에 닿는다. 주소 검사는 요청 주소만 보고 실제 연결 경로는 보지 않으므로, 연결 경로를 client에서 고정한다(PR #371 리뷰). 토큰 유무와 상관없이 고정한다. AI 쪽 보안 그룹은 Spring EC2의 Elastic IP만 받으므로(§6.1) 프록시를 거치는 배포는 처음부터 쓸 수 없다. `https` 요청은 프록시를 거쳐도 터널 안에서 암호화되지만, 규칙을 하나로 두려고 같이 고정한다.
- `AiSearchProperties`의 `shortcut:`("017 C12를 정할 때 https를 강제할지 본다")은 이 결정으로 닫는다. 주소 검사 자체는 그대로 두고, 주석을 이 ADR을 가리키게 바꾼다.

### 6.1 시연 서버 위치와 토큰·AI 주소

**시연 서버는 AWS로 확정됐다(2026-12-07 저녁 사용자 결정): EC2 한 대 안에 nginx 컨테이너와 Spring Boot 컨테이너를 둔다. 화면(`frontend/dist`)은 nginx가 정적 파일로 낸다(PR #342 설계). AI 추천 서버의 위치와 주소(`https` 여부)는 AI 담당 답을 기다린다.** 이 절의 규칙(토큰이 있으면 `https` 또는 `http://127.0.0.1`·`http://localhost`만, 토큰이 비면 제한 없음)은 그대로다.

| AI 주소(Spring 컨테이너에서 부르는 값) | 토큰을 넣었을 때 | 토큰을 비웠을 때 |
|---|---|---|
| `https://<공개 이름>` | 뜬다. 공개 인증 기관 인증서와 이름 일치가 필요하다(위 실험) | 뜬다. 머리글 없이 보낸다 |
| `http://<다른 호스트>` | 시작하지 않는다 | 뜬다. 머리글 없이 보낸다 |

- Spring 컨테이너 안의 `127.0.0.1`은 Spring 컨테이너 자신이라, AI가 다른 호스트에 있으면 루프백 예외는 쓰이지 않는다.
- AI 주소가 `https`가 아닐 때 토큰을 어떻게 할지는 AI 담당 답이 올 때까지 보류다. 앞서 검토한 "Docker 서비스 이름 `http` 예외"는 노트북 Docker 안을 접으면서 지웠다(2026-12-07 지휘 세션).
- 허용 IP는 토큰과 겹쳐 쓴다. AI 쪽 보안 그룹이 EC2의 Elastic IP만 받는 것은 배포 ADR `demo_environment/02`(PR #342)가 맡는다(§10).
- **2026-12-11(NSU-230 사용자 결정):** AI 서버는 다른 AWS 계정의 EC2이고 Spring은 VPC 피어링의 사설 IP를 `http`로 부른다. 공개는 토큰을 비우고 한다(위 표의 둘째 줄, 마지막 칸). `https`와 토큰은 뒤에 더한다. 지금 AI 보안 그룹이 받는 것은 Elastic IP가 아니라 Spring의 사설 IP다([AI 서버 절차](../../runbook/demo_ai_server.md)).

---

## 7. 401·403

**재시도와 사용자 응답은 바꾸지 않는다. 검색 쪽에 운영 알림을 더하지 않는다.**

- 검색: `AiRetryPolicy.NEVER_RESENT`(400·401·403·413·415·422)라 다시 보내지 않고 `503 RECOMMENDATION_UNAVAILABLE`이다(010 "서버 간 인증·인가 실패 401·403 재시도 안 함"). 시도마다 `WARN`("결과 HTTP 401")과 최종 `ERROR`가 남는다.
- 등록: `SetupAlert.AUTH` → `PROCESSING` 유지, Slack "설정 오류" 알림이 서버마다 10분에 1건이다(music_upload/06 §8·§14).
- 검색 쪽 Slack 알림을 더하지 않는 이유:
  - 토큰 오류는 켜는 순간이나 교체 순간에 생긴다. 두 순간 모두 §9의 확인 절차가 검색 한 번으로 바로 드러낸다.
  - 같은 토큰을 쓰므로 등록이 켜져 있으면 등록 쪽 알림이 같은 원인을 알린다.
  - 추천 모듈이 `OperatorAlertSender`와 알림 간격 장치를 새로 가져야 하고, 추천 흐름을 고치면 다른 세션(NSU-159)과 겹친다.
  - 시연 뒤 운영에서 다시 본다.
- 한계(구현 뒤 `backend-verify` 조건부 LOW, 12-07): 파일을 실은 등록 `PUT`에 AI(또는 앞단 프록시)가 본문을 다 읽지 않고 `401`을 보내고 연결을 닫으면, JDK `HttpClient`가 `401` 대신 `IOException`을 낼 수 있다(로컬 실험 8회 중 3회). 그러면 `HttpAudioEmbeddingClient`가 시간 초과로 분류해 Slack "설정 오류" 알림이 빠지고, 곡 정체 알림(30분)에서야 드러난다. 데이터 손실은 없다.
  - Spring 코드는 바꾸지 않는다. 토큰 오류가 생기는 순간(켤 때, 교체할 때)은 §9의 네 경로 `401` 확인이 곧바로 드러내므로 알림이 늦어도 놓치지 않는다. 대신 023에 "AI는 `401`을 보낼 때 남은 요청 본문을 읽은 뒤 응답한다"를 AI 쪽 조건으로 적는다.
  - 버린 안: Spring이 `Expect: 100-continue`로 본문 전송 전에 응답을 받는다. 요청마다 왕복이 한 번 늘고, AI 서버(uvicorn)와 프록시가 지원하는지 확인해야 해 별도 설계가 필요하다. 시연 뒤 운영에서 다시 본다.
- AI의 오류 본문 글자 값(`code`·`reason`·`requestId`)은 지금처럼 정해진 모양(모두 64자 이하)일 때만 로그에 남는다. 토큰 하한 96자가 이 값들과 겹치지 않게 한다(§5). AI가 응답에 토큰을 넣지 않는 것도 023에 적는다.
- 알려진 `code`·`reason` 값만 로그에 남기는 방법은 쓰지 않는다. 추천 오류의 `code` 목록이 아직 미정이고(017 C11), 등록 오류 목록도 019에서 협의 중이라 목록을 지금 고정할 수 없다. 길이 규칙은 목록 없이 모든 값을 막는다.

---

## 8. 토큰이 새지 않게 하는 장치와 그것을 강제하는 테스트

**원칙 1(값이 새지 않는다). 장치: 토큰 문자열은 `global.aiserver`의 설정 레코드와 `AiServerAuth` 안에만 있고, 밖으로 나가는 길은 인터셉터가 쓰는 `Authorization` 머리글 하나다. 게터가 없고 `toString`은 가리며, 검사 메시지는 값을 담지 않는다. 테스트: 형식 검사를 통과하는 가짜 토큰 표식(소문자 16진수 96자, 대소문자가 섞인 base64url 96자 두 가지)을 넣고, 기동(정상·실패)과 모든 실패 응답 시나리오에서 캡처한 콘솔 출력 전체와 예외 메시지 사슬에 표식이 없는지 검색한다(T4·T5·T7·T9·T11). 경로를 하나씩 막는 목록이 아니라 표식 검색이 기준이다.**

**원칙 2(모든 AI 요청에 붙는다). 장치: AI client는 `AiServerAuth.interceptorFor`가 준 인터셉터 없이는 만들 수 없다(인증 인자 없는 생성 경로를 없앤다). 테스트: 운영 설정 클래스로 만든 빈을 거쳐 네 호출 모두 가짜 AI 서버에서 머리글을 확인한다(T1).**

아래 표는 원칙 1의 장치가 우리 코드 밖(JDK, Spring, AI 응답, 운영 도구)에서도 지켜지는지의 참고 목록이다.

| 새는 곳 | 장치 | 강제하는 테스트 |
|---|---|---|
| 설정 출력(`toString`) | `AiServerProperties`·`AiServerAuth`의 `toString`은 "설정됨/없음"만 | T5 |
| 기동 실패 출력 | 검사를 레코드 생성자에서, 메시지에 속성 이름만(§5) | T4 |
| client 쪽 코드 | 토큰 게터가 없다. 문자열은 `global.aiserver` 안 인터셉터만 가진다 | T1이 운영 빈 조립을 거쳐 머리글을 본다 |
| 로그(우리 코드) | 토큰을 로그 인자로 넘기는 코드가 없다. 기동 로그는 설정 여부만 | T4·T7 |
| 로그(JDK·Spring) | `LogSafetyListener`가 `jdk.internal.httpclient.*`·`jdk.httpclient.HttpClient.log`·`javax.net.debug`가 있으면 시작을 막고, `jdk.httpclient.HttpClient` 로거 하한을 `WARN`, 외부 로거 하한을 `INFO`로 둔다(logging/00 결정 7). 머리글을 찍는 로그는 모두 `DEBUG` 이하다 | 기존 테스트. 이 ADR은 바꾸지 않는다 |
| 예외 메시지·사슬 | JDK `HttpClient`와 `ResourceAccessException`의 메시지는 방법과 주소만 담는다. JSON 로그는 예외 메시지를 뺀다(`MessagelessStackTracePrinter`) | T7 |
| 사용자 오류 응답 | `BusinessException`의 `ErrorCode`만 응답한다 | 미실행. T7은 출력과 예외 사슬만 보고 사용자 HTTP 응답 본문은 단언하지 않는다 |
| 리다이렉트 | 따라가지 않아 다른 호스트로 머리글이 가지 않는다 | T8 |
| JVM 프록시 설정 | 두 AI client가 `NO_PROXY`로 직접 연결한다(§6) | T12 |
| 다른 호스트로 보내는 절대 주소 | 인터셉터가 검사한 주소와 같은 곳에만 붙인다(§3.1) | T10 |
| AI가 응답에 토큰을 되돌림 | 로그에 남기는 AI 글자 값은 64자 이하, 토큰은 96자 이상(§5). 023 약속 | T9 |
| 로컬 로그 모드(보호 장치 꺼짐) | 토큰과 함께 쓸 수 없다(§8.1) | T11 |
| actuator | 노출은 `health`뿐이고 값 표시는 Boot 기본(가림)이다. `management.*` 설정을 더하지 않는다 | 기존 `ActuatorHealthSecurityIntegrationTest`·`AdminPortSecurityIntegrationTest` |

테스트 목록(가짜 토큰만 쓴다. 대소문자가 섞인 표식 문자열로 출력 검색이 헛돌지 않게 한다):

- T1 머리글: 토큰이 있으면 네 호출(검색 `POST`, 등록 `PUT`, 상태 `GET`, ACTIVE `PUT`) 모두 `Authorization: Bearer <가짜 토큰>`이 가짜 AI 서버에 닿는다. 적어도 한 경로는 `RecommendationAiConfig`·`MusicConfig`의 빈을 Spring 컨텍스트로 만들어 확인한다(운영 조립에서 인터셉터가 빠지면 실패해야 한다).
- T2 없음: 토큰이 비면 네 호출 모두 `Authorization` 머리글이 없다.
- T3 형식: 빈 값은 없음, 96자 미만·끝의 `=`를 빼면 96자 미만(무작위 64자 + `=` 32자)·512자 초과·허용 밖 문자·앞뒤 공백·줄바꿈·공백만 있는 값은 거절, `openssl rand -hex 48` 모양(96자)과 base64url 96자는 받는다.
- T4 기동 출력: 잘못된 토큰, 토큰 + 원격 `http` 주소, 토큰은 맞고 다른 AI 속성이 틀린 경우에 `SpringApplication`을 띄워 실제 콘솔 출력(평문과 `logstash` 형식 둘 다)에 속성 이름은 있고 토큰 값은 없다(`IdentityVerificationStartupOutputTest` 방식). 정상 기동의 `INFO`·`WARN` 줄에도 값이 없다.
- T5 `toString`: 두 타입 모두 값 대신 "설정됨"이다.
- T6 https: 토큰 + `https` 통과, 토큰 + `http://127.0.0.1`·`http://localhost` 통과, 토큰 + 원격 `http` 시작 실패, 토큰 없음 + 원격 `http` 통과, 등록 꺼짐 + 빈 주소 통과, 토큰 + 등록 꺼짐 + 원격 `http` 등록 주소 통과(검색 주소는 `https`이고, 등록 client는 머리글을 붙이지 않는다). 토큰 + 등록 켜짐 + 원격 `http` 등록 주소는 지금처럼 시작 실패.
- T7 실패 경로: `401`·`403`·`500`·읽기 시간 초과·연결 거부에서, 캡처한 출력과 던진 예외의 메시지 사슬(검색은 `BusinessException`의 cause까지, 등록은 관찰 결과와 로그)에 가짜 토큰이 없다.
- T8 리다이렉트: 가짜 AI가 `302`로 다른 로컬 서버를 가리켜도 그 서버는 요청을 받지 않는다.
- T9 되돌림: 가짜 AI가 로그에 남는 모든 글자 칸(검색 오류의 `code`, 등록·상태·ACTIVE 실패의 `code`·`reason`·`requestId`, 상태 `failed`의 `failure.reason`·`requestId`)에 형식을 통과하는 가짜 토큰 두 가지를 넣어도 출력에 토큰이 없다. 앞 64자만 넣은 경우에는 토큰 전체가 없다. 여러 칸에 조각을 나눠 넣는 경우는 §5 경계에 따라 시험하지 않는다.
- T10 다른 호스트: 검사한 주소와 scheme·host·port가 다른 절대 주소로 보낸 요청에는 머리글이 없다.
- T11 로컬 로그 모드: `LOG_LOCAL_MODE=true`와 토큰을 함께 주면 서버가 시작하지 않고, 출력에 토큰이 없다. `LOG_LOCAL_MODE=true`이고 토큰이 없으면 지금처럼 시작한다. 별도 JVM으로 띄우는 기존 방식(`ForkedJvm`, `JdkHttpClientLogTest`)을 쓴다.
- T12 프록시: JVM 기본 `ProxySelector`가 모든 주소를 가짜 프록시로 보내도록 바꾼 뒤 만든 두 client(검색, 등록)가 토큰과 함께 `http://127.0.0.1`의 가짜 AI 서버로 바로 보낸다. 가짜 AI 서버는 머리글을 받고, 가짜 프록시는 연결을 받지 않는다. 테스트가 끝나면 기본 `ProxySelector`를 되돌린다.

### 8.1 로컬 로그 모드와 토큰은 함께 쓰지 않는다

**`nsu.logging.local-mode=true`(`LOG_LOCAL_MODE`)이고 토큰이 있으면 `AiServerAuth` 빈을 만들 때 서버 시작을 멈춘다. 메시지: "로컬 로그 모드에서는 AI 서버 서비스 토큰을 쓰지 않는다. LOG_LOCAL_MODE나 RECOMMENDATION_AI_SERVICE_TOKEN 중 하나를 비운다".**

- 이유: 로컬 모드에서는 `LogSafetyListener`가 JVM 디버그 옵션 거부와 로거 하한을 건너뛴다. 그래서 `-Djdk.httpclient.HttpClient.log=headers`를 주면 JDK가 `Authorization` 값을 그대로 찍는다(기존 `JdkHttpClientLogTest`의 "하한이_없는_로컬_모드에서는_Authorization_값이_출력된다"가 이것을 보인다).
- 막는 시점: 빈을 만드는 때는 AI 요청보다 앞이다. 머리글을 찍는 JDK 로그는 요청을 보낼 때 나오므로, 값이 나가기 전에 멈춘다.
- 판정은 `LogSafetyListener.isLocalMode(Environment)`를 쓴다. 지금 package-private이라 `global.logging`에서 공개 메서드 하나로 연다(같은 판정을 두 곳에 쓰지 않는다).
- 버린 안: 토큰이 있으면 로컬 모드에서도 보호 장치를 켠다. 로컬 모드의 목적(개발 중 원문 로그)을 깨고 `LogSafetyListener`의 순서(빈보다 앞)에 AI 설정을 끌어들인다. 토큰과 로컬 모드를 함께 쓸 일(시연 AI 서버를 로컬에서 디버깅)은 토큰 없이 AI 쪽 `401` 확인을 끈 로컬 AI 서버로 한다.

---

## 9. 배포와 켜는 순서

**순서(12-07 사용자 결정, GitHub #361): Spring 배포 → 확인 → 서버 협의 스레드에 알림(지휘 세션) → AI가 `401` 확인을 켠다 → 확인.** 이 선후(Spring이 먼저 보내고 확인한 뒤 AI가 켠다)는 정해졌다. 023에서는 Decision 8로 AI 담당 확인을 기다린다(Proposed). 아직 정하지 않은 것은 켜는 시점(12-11 리허설 전이라는 기한만 정해짐), AI 주소의 인증서, 두 서버 사이 통신 경로이고, AI 추천 서버의 위치·주소가 정해지면 확정한다(§6.1). 아래 확인 기준은 위치와 상관없다.

1. AI 담당이 값을 만든다(`openssl rand -hex 48`, §5). 전달 길과 보관은 NSU-151이 정한다. 값은 Slack·이슈·PR에 적지 않는다.
2. 시연 서버에 `RECOMMENDATION_AI_SERVICE_TOKEN`을 넣고 배포한다. AI 주소(S10)가 `https`도 이 컴퓨터의 `http`도 아니면 서버가 시작하지 않는다(주소별 결과는 §6.1).
   - 켜기 전에 시험 곡 한 곡을 준비한다. 조건은 AI에 그 곡의 `audioRevision`과 호환 임베딩이 준비된 상태(AI 상태 조회가 `ready`)다. 등록이 켜져 있으면 `ACTIVE` 곡 하나를 쓰고, 꺼져 있으면 AI 담당이 시험용 곡을 넣는다. 시험 곡이 없으면 (가)를 할 수 없으므로 `401` 확인을 켜지 않는다.
3. 기동 로그에 `INFO` "AI 서버 서비스 토큰을 설정했다"가 있는지 본다. `WARN`이면 값이 빠진 것이다.
4. 지휘 세션이 서버 협의 스레드에 알리고, AI 담당이 `401` 확인을 켠다.
5. 켠 뒤 확인. 아래 세 가지가 모두 맞아야 끝난다. 하나라도 다르면 AI 담당에게 `401` 확인을 다시 꺼 달라고 하고 원인을 찾는다. 끄면 켜기 전 상태(Spring은 머리글을 보내고 AI는 확인하지 않음)로 돌아간다. 이 되돌림은 처음 켤 때만 쓴다. 교체 때는 아래 교체 절차를 따른다.
   - 요청 방법: Spring 컨테이너 안에서 Spring과 같은 환경 변수로 보낸다. 값은 명령 인수에 쓰지 않고 표준입력으로 머리글에 넣는다(`printf 'Authorization: Bearer %s\n' "$RECOMMENDATION_AI_SERVICE_TOKEN" | curl -H @- ...`, `printf`는 셸 내장이라 프로세스 목록에 남지 않는다). 리다이렉트는 따라가지 않는다(`curl` 기본).
   - (가) Spring의 값이 받아들여진다. 즉시 추천 `200`만으로는 증거가 아니다. 후보 곡이 없거나 검증된 매핑 버전이 없으면 AI를 부르기 전에 끝나기 때문이다(`Recommendations`, `KeyphraseVocabulary.VERIFIED_MAPPING_VERSION`).
     - 합격은 정해진 요청에 정해진 응답이 올 때뿐이다. runbook S16에 017 계약의 예시 형식대로 고정한 검색 요청 본문을 두고, 후보에는 시험 곡 한 곡(`musicId`, `audioRevision`)만 넣는다. Spring의 값으로 `POST /internal/v1/recommendations/search`에 보낸다.
     - 합격은 `200`이고 결과가 그 시험 곡 한 건일 때뿐이다. 빈 결과나 다른 곡은 불합격이다. 실제 Spring의 `Ranking.fromAi`도 결과 수가 후보 수와 다르면 받지 않기 때문이다.
     - `401`·`403`·`3xx`·`4xx`·`5xx`, 연결 실패, 시간 초과는 모두 불합격이다. `403`을 받은 실제 `AiMusicSearch`는 사용자에게 `503`을 주기 때문이다.
     - 시연 데이터가 준비됐으면 runbook §4의 즉시 추천 성공 기준(검증 범위 안의 선택지로 곡 카드 1건 이상)도 본다. 등록이 켜져 있으면(S14) 켠 뒤 올린 곡이 `ACTIVE`가 되고 Slack "설정 오류" 알림이 없는 것도 본다.
   - (나) 네 경로 모두 머리글이 없으면 `401`이다. (다) 네 경로 모두 형식은 맞지만 값이 다른 토큰(그 자리에서 만든 `openssl rand -hex 48`)도 `401`이다. AI가 머리글이 있는지만 보는 구현이나 일부 경로만 확인하는 구현이 여기서 드러난다.

     | 경로 | 보내는 요청 |
     |---|---|
     | 검색 | `POST /internal/v1/recommendations/search`, 본문 `{}` |
     | 등록 | `PUT /internal/v1/audio-embeddings/{musicId}`, 본문 `{}` |
     | 상태 | `GET /internal/v1/audio-embeddings/{musicId}?audioRevision=1&generationProfileSha256=<64개의 0>` |
     | ACTIVE 통지 | `PUT /internal/v1/audio-embeddings/{musicId}/active`, 본문 `{}` |

     - `{musicId}`는 그 자리에서 만든 무작위 UUID다. Spring에 없는 곡이고 본문도 비어 있어, AI가 그 경로에서 인증을 빠뜨렸더라도 곡 상태가 바뀌지 않는다.
     - 합격은 `401`뿐이다. `400`·`404`·`422`가 오면 그 경로의 인증 확인이 빠졌거나 본문 검사보다 늦은 것이므로 불합격이다(023 Decision 3: 인증 확인은 경로·본문 검사보다 먼저).

유출이 의심될 때의 교체(12-07 사용자 결정, 몇 분 끊김). **교체 중에는 AI의 `401` 확인을 끄지 않는다.** 끄면 유출이 의심된 값 없이도 누구나 AI 업무 API를 부를 수 있게 되기 때문이다. 사용자가 받아들인 끊김은 확인을 켠 채 값을 맞추는 시간이다.

1. AI 담당이 새 값을 만들어 같은 길로 전달한다.
2. AI와 Spring의 값을 바꾸고 둘 다 다시 시작한다. 두 쪽이 다른 값인 동안 검색은 `503`, 등록은 `PROCESSING`에 머물다 다시 시도한다.
3. 위 5번의 (가)·(나)·(다)를 다시 한다.
4. 이전 값도 `401`인지 본다. 이전 값은 보관 위치의 이전 버전에서 꺼내 같은 표준입력 방식으로 검색 경로에 한 번 보낸다. 확인 뒤 이전 값의 사본을 지운다. 이전 값을 꺼낼 수 없으면 AI 담당이 AI 서버 안에서 이전 값으로 같은 확인을 하고 결과만 서버 협의 스레드에 알린다.
5. 3·4 가운데 하나라도 불합격이면 `401` 확인을 켠 채로 고친다. 두 쪽이 보관 위치의 새 값을 그대로 읽는지 다시 넣고 다시 시작한 뒤 3·4를 반복한다. 복구 완료는 새 값 합격, 네 경로 `401`, 이전 값 `401`이 모두 맞을 때다.

문서 변경(이 PR에 넣는다):

- runbook `docs/runbook/demo_deployment.md` §2.4 표에 S10 바로 아래 새 행을 넣는다. 번호는 다른 브랜치(NSU-87)가 S15를 쓰므로 S16이다. 같은 줄을 고치지 않아 병합 충돌이 없다. 내용: 환경 변수, 형식, https 조건, 위 켜는 순서와 확인, 교체 절차, 값은 남기지 않는다는 것. §4 "필요한 것(AI 서버와 연결)" 줄의 "서비스 인증은 서버 협의 017 C12"를 S16과 023으로 바꾼다.
- `backend/README.md` 환경 변수 표에 `RECOMMENDATION_AI_SERVICE_TOKEN` 행, `backend/.env.example`에 빈 줄 하나와 설명 주석(값 없음). 둘 다 강석윤 님 파일이라 PR 특이사항에 적는다.
- [recommendation_generation/00](../recommendation_generation/00_recommendation_generation.md) §7.1 "헤더" 행에 `Authorization`(이 ADR)을, "주소" 행의 https 미룸을 이 ADR §6으로 고친다.
- 배포 ADR `demo_environment/02` 102행("토큰을 쓰기로 하면 backend에 토큰 전송을 구현한 뒤 연다")은 강석윤 님 PR #342 범위라 고치지 않고 지휘 세션에 알린다.

---

## 10. 범위 밖

| 항목 | 이유 |
|---|---|
| 끊김 없는 교체(값 두 개를 함께 받기) | 12-07 사용자 결정. 시연 뒤 별도 이슈 |
| AI 쪽 구현(`401` 확인, 값 비교) | AI 담당. 023에 약속만 적는다 |
| 허용 IP·보안 그룹 | 배포 구성(NSU-150·151) |
| AI 서버 인증서 발급 | AI 추천 서버의 위치·주소가 정해지면 확정(서버 협의 스레드 5-5). §6에 Spring 쪽 조건만 적는다 |
| 값 전달 길과 보관 위치 | NSU-151, PR #342·#350 |
| 신뢰 목록 변경(자체 서명 허용) | 공개 인증서로 충분하고, 신뢰 목록을 바꾸면 모든 외부 호출에 영향이 있다 |
| 검색 쪽 Slack 알림 | §7 |

---

## 11. 외부 공개 API 검토

해당 없음. 화면이 부르는 `/api/v1/**`의 요청·응답·상태 코드·오류 형식이 바뀌지 않는다. AI가 `401`을 줄 때의 사용자 응답은 이미 있는 `503 RECOMMENDATION_UNAVAILABLE`이다. 새 `ErrorCode`도 없다. 서버 간 약속은 서버 협의 023(일부 Accepted, 나머지 Proposed. 범위는 머리말 "관련" 줄)에 적는다. 외부 데이터·서비스를 새로 쓰지 않아 `public-api-scout`는 해당 없음이다.

---

## 12. 재사용과 뺀 것

재사용:

- `RequestIdInterceptor`와 같은 인터셉터 방식, `HttpHeaders.setBearerAuth`
- PortOne secret의 https·이 컴퓨터 판정과 메시지 방식(`backend/src/main/java/com/nsu/capstone/verification/identity/IdentityVerificationProperties.java`의 `requireSecureUrl`), 기동 출력 테스트 방식(`backend/src/test/java/com/nsu/capstone/verification/identity/IdentityVerificationStartupOutputTest.java`)
- `OperatorAlertProperties`의 "설정 여부만 찍는" `toString`
- 기존 401·403 처리(`AiRetryPolicy`, `SetupAlert.AUTH`), `LogSafetyListener`의 로그 장치

뺀 것:

- 토큰 값 타입 + `Converter`: 변환 실패 때 Boot가 값을 찍는다(§5).
- `defaultHeader`: client 코드가 토큰 문자열을 들고 있어야 한다(§3).
- 시작할 때 AI에 인증 확인 요청 보내기: AI가 늦게 뜨면 Spring도 못 뜨고, `/health`는 토큰을 받지 않는다(021).
- 토큰 앞뒤 공백 다듬기(§5), 임시 http 허용 스위치(§6, AI 주소가 정해질 때까지 보류).

---

## 13. 공유 파일 영향

| 파일 | 영향 |
|---|---|
| `backend/src/test/resources/lombok-style-files.txt` | 새 운영 파일 3개를 더한다. 머지 직전 한 커밋(공유 파일 규칙) |
| `TestcontainersConfiguration` | 바꾸지 않는다. 토큰이 선택이라 테스트 설정이 그대로 돈다 |
| `docs/runbook/demo_deployment.md` | S16 새 행과 §4 한 줄(§9). NSU-87은 S15 행을 더하므로 다른 줄이다. 늦게 머지되는 쪽이 `main`을 병합한다 |
| `backend/README.md`, `backend/.env.example` | 행 하나씩. 강석윤 님 파일 |
| `AiMusicSearch`, `HttpAudioEmbeddingClient`, `RecommendationAiConfig`, `MusicConfig`, `AiSearchProperties` | client 생성 인자와 `shortcut:` 주석. 추천 흐름(`MappingGate` 등)은 고치지 않는다 |
