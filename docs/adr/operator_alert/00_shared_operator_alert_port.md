# ADR: 공용 운영자 알림 포트와 ID 확인 작업 경고

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-02** (NSU-154 설계 세션). 제품·정책·법 판단이 필요한 항목이 없어 설계 세션이 권장안으로 정했다.
- 관련: NSU-154(GitHub #233), [external_links/00](../external_links/00_external_account_links.md) 14번 "작업 실패를 드러낸다", [06 외부 계정 API §11.1](../../api/06_external_accounts.md), SSOT `AUTH-011`(v1.22 초안)의 30일 삭제, PR #219(가입 인증 Slack Webhook)

---

## Decision

가입 인증 모듈의 Slack Webhook 전송기를 `global/alert`의 공용 운영자 알림 포트로 옮긴다. YouTube ID 확인 작업이 멈춘 것으로 보이면 지금의 `ERROR` 로그에 더해 이 포트로 알림을 보낸다.

| # | 정한 것 | 결정 |
|---|---|---|
| 1 | 포트 | `global/alert`에 `OperatorAlertSender` 인터페이스를 둔다. 구현은 `identity.verification`의 `SlackWebhookClient`를 이름 그대로 옮긴 것이다. 포트는 한 건을 보내는 일만 한다. 중복 제거, 비동기 처리, 재시도는 호출자가 맡는다 |
| 2 | 설정 | 키 `operator-alert.slack-webhook-url`, `operator-alert.timeout`을 `config/operator-alert.properties`에 둔다. 환경 변수 이름은 그대로 `VERIFICATION_SLACK_WEBHOOK_URL`, `VERIFICATION_ALERT_TIMEOUT`이다. 옛 키 `auth.verification.alert.webhook-url`, `auth.verification.timing.alert-timeout`은 없앤다 |
| 3 | 받는 곳 | 가입 발송 알림과 작업 경고는 같은 Webhook으로 간다. 팀은 `#dev` Webhook을 쓴다(`backend/README.md`) |
| 4 | 전송 제한 시간 | 알림 설정 한 곳에 둔다. 가입 알림의 중복 방지 점유 시간은 `OperatorAlertSender.timeout()` + 3초다 |
| 5 | 보낼 경고 | 작업이 멈춘 것을 알리는 세 조건([06 §11.1](../../api/06_external_accounts.md))만 보낸다 |
| 6 | 보내는 때와 방식 | 판정, `ERROR` 로그, 본문 값은 실행 시작 시점의 것이다. 전송은 그 실행의 확인·삭제를 마친 뒤(중간에 예외가 나도) 작업 스레드에서 한 번 한다. 실패는 `WARN`만 남긴다. 따로 재시도하거나 중복을 막지 않는다 |
| 7 | 본문 | 고정 문장에 마지막 성공 시각, 가장 오래된 `refreshed_at`, 대상 행 수만 넣는다. 아티스트·채널·영상 ID, 개인정보, 비밀 값은 넣지 않는다. JSON 직렬화와 Slack 문법 문자 escape는 Slack 구현이 한다 |

### 범위 밖

포트에 비동기·중복 제거·재시도 두기, 불완전 응답 보류와 DB 반영 오류의 `ERROR`를 알림으로 보내기, 용도별 Webhook(채널 나누기), 환경 변수 이름 바꾸기, 본문에 서버 환경 이름 넣기, 다른 장애의 알림. PortOne 인증 실패([identity_verification/01](../identity_verification/01_identity_verification_attempt_and_record.md))와 요청 한도의 Redis 장애([user_request_limit/00](../user_request_limit/00_per_account_request_limits.md)) 알림은 그 문서가 필요하다고 정할 때 이 포트를 쓴다. identity_verification/01이 PortOne 알림을 뺀 이유 가운데 "알림이 가입 OTP 패키지 안에 있다"는 이 이동으로 사라진다.

## Context

- ID 확인 작업이 계속 실패하면 30일 뒤 YouTube 연결이 지워진다. 지금은 `ERROR` 로그뿐이라 로그를 보지 않으면 모른다.
- external_links/00 14번은 NSU-37에서 Slack을 잇지 않았다. 전송기의 설정과 채널이 가입 인증 전용이었고, 외부 계정 모듈이 `identity`에 기대게 되기 때문이다.
- 지금 전송기에는 호출자가 하나라서 드러나지 않은 두 가지 한계가 있다.
  - Webhook이 설정되지 않았을 때 `send`를 부르면 예외가 난다. 가입 알림 서비스는 `enabled()`를 먼저 확인해 그 길에 닿지 않는다.
  - 본문을 문자열 연결로 JSON에 넣는다. 지금 호출자는 고정 라벨, 시각, 숫자만 넘긴다.
- 확인 작업은 멈춤 판정을 가장 먼저 한다. 이 자리에서 알림 전송이 예외를 던지면 그날의 확인과 30일 삭제가 모두 건너뛰어진다.

## 설계

### 포트

```java
package com.nsu.capstone.global.alert;

public interface OperatorAlertSender {

    boolean enabled();

    boolean send(String text);

    Duration timeout();
}
```

| 메서드 | 계약 |
|---|---|
| `enabled()` | 보낼 곳이 설정돼 있으면 `true`다. 서버가 도는 동안 바뀌지 않는다 |
| `send(text)` | 평문 한 건을 보낸다. 호출 스레드를 길어야 `timeout()` 동안 막는다. 받는 쪽이 받았다고 답했을 때만 `true`다(Slack 구현은 HTTP `200`이고 본문이 `ok`일 때). 설정 없음, 거절, redirect, 시간 초과, 연결 오류, interrupt는 `false`다. 예외를 던지지 않는다. interrupt를 받으면 스레드의 interrupt 상태를 다시 켠다. 실패해도 Webhook 주소나 예외 원문을 로그에 남기지 않는다. 여러 스레드가 함께 불러도 된다 |
| `timeout()` | `send` 한 번의 전체 상한이다. 연결부터 응답 본문까지다. 항상 1ms 이상이다 |

- `false`는 전달을 확인하지 못했다는 뜻이다. 시간 초과면 실제로는 전달됐을 수 있어, 다시 보내면 같은 알림이 두 번 갈 수 있다. 알림은 두 번 가도 해가 없어 그대로 둔다.
- 호출자는 본문에 개인정보, 식별자, 비밀 값을 넣지 않는다. 중복 제거와 요청 스레드 분리도 호출자가 한다.
- `global/alert` 밖에 공개하는 타입은 `OperatorAlertSender` 하나다. 구현과 설정 타입은 package-private로 둔다.

### 설정

```properties
# config/operator-alert.properties (OperatorAlertConfig가 @PropertySource로 읽는다)
operator-alert.slack-webhook-url=${VERIFICATION_SLACK_WEBHOOK_URL:}
operator-alert.timeout=${VERIFICATION_ALERT_TIMEOUT:3s}
```

- `OperatorAlertProperties`는 지금 `VerificationAlertProperties`의 검증을 그대로 옮긴다. 값이 비었거나 `https://hooks.slack.com/services/` 주소(userinfo, query, fragment 없음)만 받고, `toString`은 설정 여부만 보인다. timeout은 1ms 이상이다.
- Webhook이 없으면 서버를 시작할 때 `WARN` 한 줄을 남기고 알림만 생략한다.
- `VerificationTimingProperties`에서 `alertTimeout`을 뺀다.

### 확인 작업의 순서

1. 실행 잠금을 잡는다.
2. 멈춤 조건을 판정한다. 맞으면 `ERROR` 로그를 남기고 알림 본문을 만든다.
3. 채널·영상 확인과 30일 삭제를 한다.
4. 본문이 있고 `enabled()`면 `send`한다. 3에서 예외가 나도 보낸다.
5. `send`가 `false`면 `WARN`을 남긴다.

본문의 틀은 계약([06 §11.1](../../api/06_external_accounts.md))에 있다.

### 선택지 비교

**포트의 모양(1번)**

| 관점 | A. `global/alert` 인터페이스 + Slack 구현 (선택) | B. 전송기 클래스만 `global`로 이동 | C. 두꺼운 포트(비동기, 중복 제거, 재시도까지) |
|---|---|---|---|
| 정확성 | 호출자별 중복 제어는 그대로다. 예외를 던지지 않는다는 계약이 인터페이스에 남는다 | 동작은 A와 같다. 계약이 Slack 클래스에 묶인다 | 가입 알림의 Redis 점유 방식을 다시 짜야 해 회귀 위험이 있다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 호출자가 기다리지 않는다. 지금 호출자 둘은 이미 요청 스레드 밖이다 |
| 메모리 | 차이 없음 | 차이 없음 | 큐와 중복 제거 상태가 는다 |
| 확장성 | 호출자와 전송 수단을 더하기 쉽다 | 호출자가 Slack 클래스를 알게 된다 | 호출자마다 다른 중복 기준을 포트가 떠안는다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 점검할 Redis 키와 상태가 는다 |
| 사용자 경험(운영자) | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 인터페이스 하나가 는다 | 가장 적다 | 가입 알림 서비스를 다시 쓴다 |

**설정 키와 환경 변수(2번)**

| 관점 | A. 새 키 + 새 환경 변수만 | B. 새 키 + 지금 환경 변수 이름 (선택) | C. 새 키 + 새 환경 변수, 없으면 옛 이름 |
|---|---|---|---|
| 정확성 | 옛 이름만 둔 서버는 가입 발송 알림이 조용히 꺼진다(시작 때 `WARN`뿐) | 지금 서버가 그대로 동작한다 | 새 이름을 빈 값으로 두면 옛 값을 가려 알림이 꺼진다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 이름이 중립이다 | 이름에 `VERIFICATION`이 남는다 | 중립 이름이지만 이름이 둘이다 |
| 운영 부담 | 모든 배포 설정을 바꿔야 한다 | 배포 설정 변경이 없다 | 두 이름의 우선순위를 설명하고 나중에 정리해야 한다 |
| 사용자 경험(팀) | 이름이 명확하다 | 이름이 용도를 좁게 말한다 | 어느 이름을 써야 할지 헷갈린다 |
| 구현량 | `backend/README.md`와 `.env.example`을 고쳐야 한다 | 가장 적다(`backend/README.md` 설명 한 줄) | `backend/README.md`와 `.env.example`을 고쳐야 한다 |

**전송 제한 시간의 소유(4번)**

| 관점 | A. 알림 설정이 갖고 포트가 `timeout()`으로 알려 준다 (선택) | B. 호출자가 `send(text, timeout)`으로 넘긴다 |
|---|---|---|
| 정확성 | 전송 상한과 가입 알림의 점유 시간이 같은 값에서 나온다 | 호출자가 두 값을 따로 정하면 점유가 먼저 풀려 같은 알림이 두 번 갈 수 있다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 새 호출자는 시간 설정이 필요 없다 | 새 호출자마다 값을 정한다 |
| 운영 부담 | 설정이 한 곳이다 | 호출자마다 값이 흩어진다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | `VerificationTimingProperties`와 그 생성자를 쓰는 테스트 두 곳을 더 고친다 | 확인 작업에 새 설정이 필요하다 |

**보낼 경고(5번)**

| 관점 | A. 멈춤 조건 세 가지만 (선택) | B. 모든 `ERROR`(불완전 응답 보류, 반영 오류 포함) |
|---|---|---|
| 정확성 | 나머지 두 오류는 그 실행을 성공으로 기록하지 않아 마지막 성공 3일 조건(성공 기록이 없으면 10일 조건)으로 드러난다 | 바로 알지만 한 번의 일시 오류도 알린다 |
| 보안 | 본문에 식별자가 없다 | 반영 오류 로그에는 아티스트 ID가 있어 본문을 따로 설계해야 한다 |
| 성능 | 실행마다 전송은 많아야 1건이다 | 배치·행마다 보내 장애 때 전송이 쌓이고 Slack 제한에 걸릴 수 있다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 계정 수와 무관하다 | 계정 수에 비례한다 |
| 운영 부담 | 조용하다 | 알림이 많아 무시하게 된다 |
| 사용자 경험(운영자) | 사흘 넘게 이어지는 문제를 알린다 | 첫날부터 세부를 본다 |
| 구현량 | 호출 한 곳 | 중복 제거가 필요하다 |

**보내는 때(6번)**

| 관점 | A. 판정 직후(확인 전)에 보낸다 | B. 확인·삭제 뒤에 보낸다(예외가 나도) (선택) | C. 별도 스레드로 보낸다 |
|---|---|---|---|
| 정확성 | 전송 구현의 결함으로 예외가 나면 그날 확인과 30일 삭제가 모두 건너뛰어진다 | 구현에 결함이 있어도 확인과 삭제는 이미 끝났다 | 작업을 막지 않지만 서버가 내려가면 알림이 사라지고 실패를 작업이 모른다 |
| 보안 | 30일 삭제(YouTube 정책)가 알림 코드에 기댄다 | 기대지 않는다 | 기대지 않는다 |
| 성능 | 확인이 길어야 `timeout()`만큼 늦게 시작한다 | 실행 끝이 길어야 `timeout()`만큼 늦어진다 | 작업이 기다리지 않는다. 하루 한 번 도는 작업이라 차이가 작다 |
| 메모리 | 차이 없음 | 차이 없음 | 실행기와 큐가 는다 |
| 확장성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 운영 부담 | 차이 없음 | 차이 없음 | 실행기 종료와 큐를 챙겨야 한다 |
| 사용자 경험(운영자) | 바로 온다 | 실행 시간만큼 늦게 온다. 하루 단위 문제라 영향이 없다 | A와 같다 |
| 구현량 | 가장 적다 | `try`/`finally` 한 겹 | 실행기와 종료 처리 |

## 원칙을 지키는 테스트

| # | 원칙 | 테스트 |
|---|---|---|
| 1 | 알림 전송은 ID 확인과 30일 삭제를 막지 않는다 | 전송이 `false`를 돌려주거나 설정이 없어도 31일 지난 행은 지워지고 멈춤 `ERROR`는 한 줄 남는다. `send`를 부르는 시점에는 삭제가 끝나 있다. 확인 중에 예외가 나도 알림은 보낸다 |
| 2 | `send`는 예외를 던지지 않고 `timeout()` 안에 끝난다. 실패 경로에서는 아무것도 로그에 남기지 않아 Webhook 주소가 로그로 갈 길이 없다(실패 `WARN`은 호출자가 고정 문장으로 남긴다) | 설정 없음, `429`, redirect, 느린 응답 본문에서 `false`다. 그동안 캡처한 로그에 Webhook 주소가 없다 |
| 3 | 본문에 식별자, 개인정보, 비밀 값이 없다 | 채널 ID와 아티스트가 있는 행으로 알림을 일으키면, 보낸 문자열이 계약의 틀에 시각과 행 수를 넣은 것과 정확히 같다 |
| 4 | 본문의 Slack 문법 문자는 해석되지 않는다 | `&`, `<!channel>`, 따옴표, 줄바꿈이 든 본문을 보내면 요청 JSON의 `text`가 escape된 평문이다 |
| 5 | 중복 방지 점유는 전송보다 오래간다 | 가입 알림이 보내는 동안 점유 키의 남은 시간이 `timeout()`보다 길다 |
| 6 | 지금 환경 변수를 둔 서버는 알림이 그대로 켜진다 | `VERIFICATION_SLACK_WEBHOOK_URL`과 `VERIFICATION_ALERT_TIMEOUT`만 준 설정에서 `enabled()`가 `true`고 `timeout()`이 그 값이다 |
| 7 | 알림 포트는 업무 모듈에 기대지 않는다 | `global/alert` 소스에 `global` 밖의 `com.nsu.capstone` import가 있으면 실패하는 소스 검사 |

ID 확인 작업의 통합 테스트는 가짜 전송기를 쓴다. 실행 환경에 실제 Webhook이 있어도 테스트가 알림을 보내지 않게 하기 위해서다.

## 외부 API 검토

새 외부 서비스가 없다. Slack Incoming Webhook은 PR #219부터 쓴다. 그래서 public-apis 목록은 찾지 않았다.

## Consequences

- 작업이 멈춘 것으로 보이면 알림이 하루 한 건씩 온다. 조건이 남아 있는 동안 계속 온다. YouTube를 꺼 두었어도 확인하지 못한 행이 있으면 온다.
- 가입 발송 알림의 동작은 같다. 본문의 `&`, `<`, `>`를 escape하는 것만 새롭고, 지금 본문에는 그 문자가 없다.
- `backend/README.md`의 `VERIFICATION_SLACK_WEBHOOK_URL` 설명에 확인 작업 경고에도 쓴다는 말을 구현할 때 더한다.
- 설정 키가 바뀐다. 환경 변수로 설정하는 서버는 바꿀 것이 없다. 옛 키를 직접 지정한 곳은 새 키로 바꿔야 한다.
- 알려진 한계
  - Redis·DB 장애나 서버 정지로 작업이 판정까지 가지 못하면 알림도 없다. 작업 자체를 밖에서 감시하는 일은 이 ADR 밖이다.
  - 서버가 여러 대이고 실행 시각이 어긋나면 같은 날 두 번 갈 수 있다. 서버를 늘릴 때 다시 본다.
  - 본문에 어느 서버가 보냈는지 없다. 개발 PC에 실제 Webhook을 넣고 켜 두면 그 PC의 경고도 같은 채널로 간다.
  - 환경 변수 이름이 `VERIFICATION_`으로 시작해 용도를 좁게 말한다. 배포 설정을 정할 때 다시 본다.
  - 전송에 실패하면 같은 날 다시 보내지 않는다. 조건이 남아 있으면 다음 날 실행이 보낸다. 첫 조건은 30일 삭제까지 10일 넘게 남았을 때 걸린다.

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 포트의 비동기·중복 제거·재시도 | 호출자 둘의 필요가 다르다. 가입 알림은 Redis 점유로, 확인 작업은 하루 한 번 실행으로 이미 해결한다 |
| 불완전 응답 보류, 반영 오류 알림 | 5번 비교 |
| 용도별 Webhook | 받는 사람이 같은 팀이다. 채널을 나눌 필요가 생기면 설정을 더한다 |
| 환경 변수 이름 바꾸기 | 2번 비교 |
| 본문의 서버 환경 이름 | 지금 알림에도 없다. 배포 서버가 둘 이상이 되면 다시 본다 |
| 전송 라이브러리(Slack SDK) | 한 건을 보내는 데 새 의존성이 필요 없다 |

## Reused

- 전송 방식(`sendAsync`, 전체 timeout, redirect를 따라가지 않음): 지금 `SlackWebhookClient`.
- Webhook 주소 검증과 `toString` 마스킹: 지금 `VerificationAlertProperties`.
- 모듈 설정 파일을 `@PropertySource`로 읽기: `UserRequestLimitConfig`. 공유 `application.properties`를 고치지 않는다.
- JSON 직렬화: 이미 쓰는 Jackson 3(`tools.jackson`).
- 멈춤 조건, Redis 실행 잠금, 마지막 성공 기록: external_links/00 14번.
