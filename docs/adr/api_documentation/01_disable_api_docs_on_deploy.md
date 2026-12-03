# ADR: 배포 서버의 API 문서 끄기

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-03** (NSU-208 설계 세션)
- 관련: [00 Scalar로 구현된 API 전달](00_scalar_api_reference.md), [logging/00](../logging/00_structured_logs_and_request_id.md), [identity_verification/01](../identity_verification/01_identity_verification_attempt_and_record.md), [admin_system/00](../admin_system/00_admin_authentication_and_artist_view.md), [시연 배포 runbook](../../runbook/demo_deployment.md) N8(PR #328, 2026-12-03 현재 머지 전), NSU-208, NSU-152

---

## Decision

시연 배포 서버는 환경 변수 `SPRINGDOC_API_DOCS_ENABLED=false`로 API 문서 기능을 끈다. 로컬 기본 설정은 바꾸지 않는다. 로컬에서는 지금처럼 문서가 열린다.

- 이 값 하나로 JSON 명세, YAML 명세, Scalar 화면이 모두 닫힌다. `SCALAR_ENABLED`는 두지 않는다. [00](00_scalar_api_reference.md)이 함께 적은 `scalar.enabled=false`는 필요 없다.
- springdoc 기본 프로퍼티(`springdoc.api-docs.enabled`)를 쓴다. 설정 파일에 새 줄이나 새 스위치를 만들지 않는다.
- 이 프로퍼티에 값이 있는데 `true`나 `false`(대소문자 무관)가 아니면 앱이 기동을 거절한다. 값이 없으면 지금처럼 문서를 켠다.
- `SecurityConfig`의 인가 규칙은 바꾸지 않는다. 문서 경로 `permitAll` 선언의 `shortcut:` 주석만 실제 동작에 맞춘다. 한계는 "배포 설정에서 이 값을 빠뜨리면 열린다"이고, 다시 볼 시점은 "`app.environment`에 운영 환경 값이 생길 때"다.
- 값이 먹었는지는 backend를 띄우거나 다시 시작할 때마다 서버 안에서 확인한다. 토큰 없는 `GET /v3/api-docs`가 `404`여야 한다(Consequences).
- 배포 서버의 nginx도 `/v3/api-docs`와 `/scalar`로 시작하는 요청을 막는다. backend 설정과 nginx 차단을 둘 다 한다. nginx 차단은 두 번째 방어이고 backend 설정을 대신하지 않는다.
- 배포 때 넣을 설정 이름, nginx 차단, 확인은 시연 배포 runbook의 N8에 둔다. N8은 PR #328이 추가한다.

값을 넣은 서버의 응답은 다음과 같다. 어느 응답에도 명세 본문이 없다.

| 경로 | 로그인 없음 | 로그인 |
|---|---|---|
| `/v3/api-docs` | `404` | `404` |
| `/v3/api-docs.yaml` | `401` | `404` |
| `/scalar` | `404` | `404` |
| `/scalar/scalar.js` | `404` | `404` |

## Context

시연 배포 서버는 API 명세를 밖에 주지 않아야 한다(NSU-208). 2026-12-03 `main`(`972bfada`)을 테스트용 설정으로 실제로 띄워 확인했다.

| 띄운 설정 | `/v3/api-docs` | `/v3/api-docs.yaml` | `/scalar`, `/scalar/scalar.js` |
|---|---|---|---|
| 지금 시연 설정(`APP_ENVIRONMENT=DEMO`, `SPRING_PROFILES_ACTIVE=demo`) | 로그인 없이 `200` | 로그인 없음 `401`, 로그인 `200` | 로그인 없이 `200` |
| 위 설정 + `SPRINGDOC_API_DOCS_ENABLED=false` | `404` | 로그인 없음 `401`, 로그인 `404` | `404` |
| 위 설정 + `SCALAR_ENABLED=false`만 | 로그인 없이 `200` | 로그인 `200` | `404` |

- YAML 경로는 `/v3/api-docs/**` 밖이다. 그래서 `permitAll`이 아니라 `anyRequest().authenticated()`에 걸린다. 시연에서는 가입이 열려 있어 방문자도 로그인할 수 있다.
- 지금 버전은 `demo` 프로필을 읽지 않는다. 배포 설정의 `SPRING_PROFILES_ACTIVE=demo`는 이전 버전으로 되돌릴 때를 위한 값이다(runbook S1).
- springdoc 3.1.1에서 `SpringDocConfiguration`과 `SpringDocWebMvcConfiguration`은 `springdoc.api-docs.enabled=false`면 만들어지지 않는다. `ScalarConfiguration`은 `SpringDocConfiguration` bean이 있어야 만들어진다. 그래서 값 하나로 Scalar까지 닫힌다.
- 값의 표기에 따라 결과가 다르다(2026-12-03, 검증을 더하기 전의 앱을 시연 설정으로 띄워 확인). `false`와 `FALSE`는 닫힌다. `0`, `off`, `no`, 빈 값은 기동이 실패한다. `false` 뒤에 공백이 붙으면 서버가 뜨고 `/v3/api-docs`와 `/scalar`가 `200`이다. springdoc의 조건은 값이 `false`와 같을 때(대소문자 무관)만 끄기 때문이다.
- 로컬과 시연 서버는 앱 안에서 구분되지 않는다. `app.environment`의 값은 `DEMO` 하나이고 로컬 개발도 이 값을 쓴다([identity_verification/01](../identity_verification/01_identity_verification_attempt_and_record.md)). 레포는 Spring 프로필을 쓰지 않는다([logging/00](../logging/00_structured_logs_and_request_id.md)).
- [00](00_scalar_api_reference.md)은 배포 때 끄는 방법을 springdoc 기본 프로퍼티로 정했고, 기본을 끔으로 두는 안은 거절했다.
- 관리자 포트는 `/api/admin/**` 밖의 요청을 `401`·`403`으로 막는다([admin_system/00](../admin_system/00_admin_authentication_and_artist_view.md)). 문서 기능을 끄면 어느 포트에도 문서 핸들러가 없다.
- Scalar 라이브러리 jar(`scalar-core`)에는 정적 파일 `/webjars/scalar/index.html`과 `/webjars/scalar/scalar.js`가 있다. 문서 기능을 꺼도 Spring Boot의 기본 정적 처리기가 로그인한 요청에 준다. `index.html`은 자리표시자만 있는 틀이고 `scalar.js`는 라이브러리 번들이다. 둘 다 API 명세가 없다.

## Rationale

### backend에서 문서 기능을 끈다

| 관점 | backend 설정으로 끔(채택) | `SecurityConfig`에서 문서 경로를 막음 | nginx에서만 막음 |
|---|---|---|---|
| 정확성 | 문서 핸들러가 만들어지지 않는다. 문서 기능 안에 새 경로가 생겨도 함께 닫힌다 | 경로 패턴을 목록으로 관리한다. `/v3/api-docs.yaml`처럼 패턴 밖 경로를 빠뜨리기 쉽다 | 접두어를 막는다. 문서 경로 설정이 바뀌면 따라가야 한다 |
| 보안 | backend에 직접 닿아도 명세가 없다 | 직접 닿아도 막히지만 문서 기능은 켜진 채 남는다 | backend 포트에 직접 닿으면 명세가 나간다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 인스턴스마다 같은 환경 변수를 쓴다 | 같다 | 앞단을 바꿀 때마다 규칙을 옮긴다 |
| 운영 부담 | 배포 설정 한 줄 | 로컬과 배포를 가를 값이 새로 필요하다 | nginx 설정을 맞춘다 |
| 사용자 경험 | 로컬은 그대로이고 시연 서버에는 문서가 없다 | 같다 | 같다 |
| 구현량 | 값 검증 몇 줄, 테스트, 주석 | 인가 규칙과 환경 값 | backend 코드 없음. backend 테스트로 고정할 수 없다 |

nginx에서만 막는 안은 거절하지만 차단 자체는 함께 요구한다. 값이 빠진 backend가 서버 안 확인 전에 떠 있는 동안 밖에서 닿지 않게 하는 것이 이 차단이다.

### 끄는 값은 배포 환경 변수 하나로 준다

| 관점 | `SPRINGDOC_API_DOCS_ENABLED=false`(채택) | `demo` 프로필 + `application-demo.properties` | 앱 전용 `API_DOCS_ENABLED` | 기본은 끄고 로컬에서 켬 | 다른 배포 설정을 보고 끔 |
|---|---|---|---|---|---|
| 정확성 | 값 하나로 닫힌다(실제 서버로 확인) | 프로필을 켠 곳에서 닫힌다 | 설정 파일에서 springdoc 프로퍼티에 이어야 닫힌다 | 값을 주지 않은 곳에서 닫힌다 | 신호와 배포 여부가 어긋날 수 있다 |
| 보안 | 빠뜨리면 열린다 | 시연 배포 설정에 이미 있는 값이라 빠뜨리기 어렵다 | 빠뜨리면 열린다 | 빠뜨려도 닫힌다 | 신호가 되는 설정이 없으면 열린다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 운영 환경이 생기면 기본값을 다시 정한다 | 환경마다 프로필 파일이 늘어난다 | 채택안과 같다 | 새 환경이 기본으로 닫힌다 | 환경마다 신호 규칙을 알아야 한다 |
| 운영 부담 | 배포 설정 한 줄과, 띄울 때마다 하는 확인 | 새 설정은 없다. 되돌리기용 값(S1)에 뜻이 하나 더 붙는다 | 채택안과 같다 | 로컬에서 띄우는 사람이 매번 설정한다 | 서로 다른 설정의 연결을 알아야 한다 |
| 사용자 경험 | 로컬의 프론트는 그대로 본다 | 옛 안내대로 `demo` 프로필을 켠 로컬에서는 문서가 사라진다 | 로컬은 그대로다 | 프론트가 켜야 보인다 | 그 설정을 쓰는 로컬에서 사라질 수 있다 |
| 구현량 | 값 검증, 테스트, 주석 | 설정 파일과 테스트 | 설정 파일 연결과 테스트 | 설정 파일, 안내, 테스트 | 새 코드와 테스트 |
| 기존 결정 | 00이 정한 springdoc 기본 프로퍼티를 쓴다. `scalar.enabled`는 필요 없어 뺀다 | identity_verification/01의 "환경 값은 `app.environment` 하나" 결정과 어긋난다. logging/00이 적은 "프로필을 쓰지 않는" 지금 방식과도 다르다 | 00의 "새 스위치를 만들지 않는다"와 어긋난다 | 로컬에서 그대로 열려야 한다는 NSU-208 조건, 00의 거절과 어긋난다 | 00의 springdoc 프로퍼티로 충분한데 코드가 늘어난다 |

채택안은 기존 결정과 NSU-208 조건을 모두 지키고, 실제로 닫히는 것을 확인했다. 약점은 값을 빠뜨리면 backend가 문서를 연다는 점이다. `demo` 프로필 안은 이 점이 더 낫지만 `app.environment`를 환경 값의 하나뿐인 출처로 둔 결정을 뒤집어야 한다. 값을 빠뜨려도 nginx 차단이 있어 밖에서는 열리지 않는다. 빠뜨림 자체는 backend를 띄울 때마다 하는 서버 안의 확인으로 찾는다(Consequences).

### 잘못 쓴 값은 기동에서 막는다

| 관점 | 기동 거절(채택) | 알려진 한계로 두고 서버 안 확인에 맡김 |
|---|---|---|
| 정확성 | `true`·`false`가 아닌 값은 모두 같은 방식으로 실패한다 | 공백이 붙은 값만 조용히 열린다. `0`이나 빈 값은 지금도 기동이 실패한다 |
| 보안 | 요청을 받기 전에 멈춘다 | 확인할 때까지 열리고, 확인을 빠뜨리면 계속 열린다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 차이 없음 | 차이 없음 |
| 운영 부담 | 오타가 기동 실패와 그 메시지로 드러난다 | 확인에서 `404`가 아닌 것을 보고 원인을 찾는다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 검증 몇 줄과 테스트 | 문서 한 줄 |
| 기존 결정 | `RedisTimeoutValidation`이 잘못 준 환경 변수를 기동에서 막는 방식과 같다 | 운영 코드를 더하지 않는다 |

값이 빠진 것과 달리, 값이 있는데 `true`·`false`가 아닌 것은 어느 환경에서나 잘못이다. 그래서 로컬과 시연을 가르지 않고 막을 수 있다. 서버 안 확인은 값이 빠진 경우를 위해 그대로 둔다.

### Scalar 라이브러리의 정적 파일은 남긴다

`/webjars/scalar/*`는 로그인해야 받고 API 명세가 없다. 막으려면 정적 파일 처리를 모두 끄거나(`spring.web.resources.add-mappings=false`) 인가 규칙을 더해야 한다. 막아도 지키는 정보가 없어 바꾸지 않는다.

## Consequences

- 배포 담당(NSU-152)은 두 가지를 모두 한다. backend에 `SPRINGDOC_API_DOCS_ENABLED=false`를 넣고, nginx에서 `/v3/api-docs`와 `/scalar`로 시작하는 요청을 막는다. 하나가 다른 하나를 대신하지 않는다.
- backend를 띄우거나 다시 시작할 때마다 서버 안에서 backend의 `server.port`(관리자 포트가 아니다)로 `GET /v3/api-docs`를 토큰 없이 부른다. `404`여야 한다.
  - 배포, 롤백, 설정을 바꾼 재시작을 가리지 않는다. 확인은 절차의 목록이 아니라 backend를 띄우는 일에 건다. 다시 시작하는 절차가 새로 생겨도 같은 확인을 한다.
  - 요청을 따로 연결하는 단계가 있으면 연결하기 전에, 없으면 띄운 직후에 확인한다. `404`가 아니면 값을 넣어 다시 띄운다. `404`를 보기 전에는 그 배포나 재시작을 끝난 것으로 보지 않는다.
  - NSU-152의 배포 뒤 확인과 롤백 시험에 넣어 자동으로 돌게 한다. 사람이 설정을 바꿔 다시 시작할 때(runbook의 한도 조정, Redis 재가동)도 같은 요청을 부른다.
  - 공개 전 한 번으로는 부족하다. 값이 빠진 backend도 정상으로 뜨고, nginx가 문서 경로를 backend로 넘기지 않거나 막으면 밖에서 부르는 확인도 통과한다.
- 공개 전에는 밖에서 불러도 명세가 나오지 않는지 확인한다(runbook N8). N8의 서버 안 확인 시점을 위 규칙으로 넓히는 것과, NSU-152에 설정 이름과 이 확인을 남기는 것은 따로 요청한다.
- NSU-208의 "설정 이름이 runbook에 있다" 조건은 N8을 추가하는 PR #328이 머지돼야 채워진다.
- 시연 서버에는 Scalar가 없다. 프론트는 지금처럼 로컬 `http://localhost:8080/scalar`를 본다([00 공통 규칙 §10](../../api/00_conventions.md#10-api-문서화와-프론트-전달)). 00의 "프론트 공지의 링크는 배포 서버가 생기면 그 주소로 바꾼다"는 시연 서버에 적용하지 않는다.
- 알려진 한계
  - 배포 설정에서 값을 빠뜨리면 backend가 문서를 연다. 로컬과 시연이 앱 안에서 구분되지 않아 시작 검사로 막을 수 없다.
  - 위의 서버 안 확인은 배포 절차(NSU-152)와 runbook이 실행한다. backend 테스트는 배포 설정을 고정하지 못한다. 띄운 직후에 확인하는 구성에서는 확인 전까지 값이 빠진 backend가 문서를 열 수 있다. 그동안 밖에서 닿지 않게 하는 것은 nginx 차단이고, 이 차단도 backend 테스트로는 고정하지 못한다.
  - 로그인한 계정은 `/webjars/scalar/*`의 라이브러리 파일을 받는다.
  - `app.environment`에 운영 환경 값을 더할 때 문서의 기본값을 다시 정한다.
- 구현은 다음을 테스트로 고정한다.
  - 환경 변수 `SPRINGDOC_API_DOCS_ENABLED=false`를 준 설정에서 Decision의 응답 표가 맞고, 어느 응답에도 명세 본문이 없다. 프로퍼티 이름이 아니라 환경 변수 이름으로 준다. runbook에 적은 이름이 실제로 먹는지까지 확인하기 위해서다.
  - 같은 설정에서 `org.springdoc`과 `com.scalar` 패키지의 요청 처리 메서드가 하나도 등록되지 않는다. 의존성을 올려 새 문서 처리 메서드가 생기면 실패한다.
  - 값이 `true`나 `false`가 아니면(예: `false` 뒤에 공백) 앱이 기동하지 않는다. `false`, `FALSE`, `true`, 값 없음은 기동한다.
  - 로컬 기본 설정에서 문서가 열리는 것은 기존 `OpenApiDocsIntegrationTest`가 고정한다.
- API 계약, 데이터베이스 마이그레이션, 의존성 변경은 없다.

## Reused

- 끄는 방법: springdoc 기본 프로퍼티([00](00_scalar_api_reference.md)의 Reused).
- 환경 차이를 만드는 방법: 배포 환경 변수([logging/00](../logging/00_structured_logs_and_request_id.md)).
- 로컬에서 문서가 열리는지의 확인: `OpenApiDocsIntegrationTest`.
- 잘못 준 설정을 기동에서 막는 방식: `RedisTimeoutValidation`.
- 배포 확인: 시연 배포 runbook N8의 확인 칸.

## Rejected Alternatives

- **`SecurityConfig`에서 문서 경로 차단**: 로컬과 배포를 가를 값이 필요하고 인가 규칙을 바꿔야 한다. 문서 기능은 켜진 채 남는다.
- **nginx에서만 차단**: backend에 직접 닿으면 명세가 나가고, backend 테스트로 고정할 수 없다.
- **`SCALAR_ENABLED=false`**: 화면만 닫히고 JSON·YAML 명세가 남는다.
- **잘못 쓴 값을 알려진 한계로만 남김**: 확인하기 전까지, 확인을 빠뜨리면 계속 문서가 열린다. 값이 잘못됐다는 것은 앱이 확실히 알 수 있다.
- **공백을 잘라 `false`로 받음**: springdoc의 조건은 원래 값을 읽는다. 값을 바꿔치려면 환경을 고치는 장치가 필요하고, 숨은 동작이 된다.
- **`demo` 프로필과 `application-demo.properties`**: 환경 값을 `app.environment` 하나로 모은 결정에 어긋나고, 프로필을 쓰지 않는 지금 방식과도 다르다.
- **앱 전용 `API_DOCS_ENABLED`**: 새 스위치다. 빠뜨리면 열리는 것은 같다.
- **기본 끔 + 로컬에서 켬**: 로컬에서 문서가 그대로 열려야 한다는 NSU-208 조건에 어긋난다. 운영 환경을 정할 때 다시 본다.
- **`app.environment`나 다른 배포 설정을 보고 자동으로 끔**: 로컬도 `DEMO`다. 다른 설정에 묶으면 숨은 연결과 새 코드가 생긴다.
- **값이 빠졌을 때 앱 시작 거절**: 로컬과 시연이 앱 안에서 구분되지 않는다.
- **`/webjars/scalar/*` 차단**: 명세가 없는 라이브러리 파일을 막으려고 정적 처리 설정이나 인가 규칙을 바꾸지 않는다.
