# 협업 가이드

이 문서는 **Claude와 팀원이 공통으로 읽는 협업 규칙**이다.

제품 요구사항은 평상시 Linear Requirements를 기준 원문으로 관리한다. 다만 기존 문서와 최신 Slack의 사람이 확정한 결정이 충돌하면 최신 Slack 결정을 우선하고, 그 결정을 Linear Requirements에 반영해 다시 동기화한다.

## 1. Agent 컨텍스트 구조

우리 팀은 Agent가 대화 맥락을 기억한다고 가정하지 않는다.

```text
1. Linear Slack 전용 Guidance
        ↓
2. Linear 기본 Issue Template
        ↓
3. GitHub 협업 가이드
```

- Slack의 `@Linear`는 Slack 전용 Guidance와 기본 Issue Template을 따른다.
- Slack의 `@Claude`는 작업 전에 이 문서를 읽고 협업 규칙을 따른다.
- Slack Thread의 `[Human Confirm]` 또는 사람이 명시적으로 최종 확정한 회의 결과만 확정된 결정으로 취급한다.
- Agent는 확정되지 않은 정책, 일정, 담당자, 우선순위를 임의로 만들지 않는다.

## 2. 도구 역할

| 도구 | 역할 |
|---|---|
| Slack `#dev` | 기능, 버그, 정책 논의와 Human Decision 확정 |
| Linear Requirements | 확정된 제품·서비스 요구사항을 정형화하여 관리하는 기준 원문 |
| Linear Issue | 실제 작업, Acceptance Criteria, 담당자, 우선순위, 일정, 상태 관리 |
| GitHub `docs/` | 협업 규칙, 기술 설계, ADR, API 등 개발 문서 |
| GitHub Issue | Linear Issue와 Two-way Sync되는 작업 기록 |
| GitHub PR | 코드 변경, 리뷰, Merge |
| CodeRabbit | PR 자동 리뷰 보조 |

### 2.1 결정 우선순위와 충돌 처리

평상시 구현 작업에서는 최신 Linear Requirements를 기준으로 한다.

하지만 **기존 Linear Requirements 또는 GitHub 문서와 최신 Slack의 사람 확정 결정이 충돌하면 최신 Slack 결정이 우선한다.**

Slack Human Decision으로 인정하는 것은 다음과 같다.

- Slack `#dev` Thread의 `[Human Confirm]`
- 사람이 명시적으로 최종 확정한 회의 결과 또는 결정 메시지

Claude, Linear Agent, 기타 Bot이 생성한 요약이나 제안은 사람이 확정하기 전까지 Human Decision으로 취급하지 않는다.

충돌 시 우선순위는 다음과 같다.

```text
최신 Slack Human Decision
        ↓
Linear Requirements
        ↓
GitHub docs
        ↓
Linear Issue
```

충돌을 발견하면 다음 순서로 처리한다.

1. 최신 Slack Human Decision을 현재 사실로 취급한다.
2. 오래된 Linear Requirements나 GitHub 문서를 근거로 Slack 결정을 되돌리거나 보정하지 않는다.
3. Slack 결정을 Linear Requirements에 반영하고 Revision 및 변경 이력을 갱신한다.
4. 영향을 받는 Linear Issue와 Acceptance Criteria를 갱신한다.
5. 기술 설계 또는 협업 규칙에 영향이 있으면 GitHub `docs/` 또는 ADR을 갱신한다.
6. 동기화 이후에는 갱신된 Linear Requirements를 다시 일반 구현 작업의 기준 원문으로 사용한다.

가능하면 Linear Requirements 변경 이력과 관련 Issue에 결정 날짜와 Slack Thread 링크를 남긴다.

## 3. 실제 작업 흐름

```text
Slack Thread에서 논의
→ Human Decision 확정
→ 기존 문서와 충돌하면 Slack 결정을 최신 사실로 채택
→ Linear Requirements 반영
→ 관련 Issue / AC / 개발 문서 동기화
→ @Linear로 Issue 생성 또는 기존 Issue 갱신
→ Linear Todo
→ 실제 작업 시작 시 In Progress
→ Branch 생성
→ 구현 + 테스트
→ GitHub PR
→ CodeRabbit + Human Review
→ Squash Merge
→ GitHub Issue Closed
→ Linear Done
```

## 4. Linear 상태 규칙

일반 개발 작업에서는 아래 3개 상태만 사용한다.

```text
Todo → In Progress → Done
```

- 새 Issue는 항상 `Todo`
- 실제 개발을 시작할 때 `In Progress`
- 완료 조건을 모두 충족하고 작업이 끝났을 때 `Done`
- Agent가 다른 상태를 임의로 선택하거나 새 상태를 만들지 않는다.

## 5. Linear Issue 생성 규칙

새 Issue에는 아래 내용만 있으면 된다.

```markdown
## 목표

## 작업 범위

## Acceptance Criteria
- [ ]

## 관련 문서
- Linear Requirements:
- GitHub docs:
- Slack Thread:
```

규칙:

- Team: `NSU_CAPSTONE`
- Project: `아티스트-행사 매칭 플랫폼 MVP`
- 초기 상태: `Todo`
- 제목과 Acceptance Criteria는 Human Decision 또는 이미 동기화된 확정 요구사항만 사용한다.
- Slack의 최신 Human Decision과 기존 Requirements가 충돌하면 최신 Slack 결정을 기준으로 Issue를 작성하고 Requirements 동기화가 필요함을 함께 처리한다.
- 담당자, Priority, 일정이 확정되지 않았다면 비워 둔다.
- 같은 작업의 GitHub Issue를 수동으로 하나 더 만들지 않는다. Two-way Sync 결과를 사용한다.

## 6. Claude 호출 규칙

Slack에서 Claude에게 작업을 맡길 때는 다음 원칙을 사용한다.

```text
작업 전에 nsuCapstoneTeam/NSU_CAPSTONE의
`docs/협업-가이드/README.md`를 먼저 읽고 그 규칙을 따라라.

이 Thread에서는 `[Human Confirm]` 또는 사람이 명시적으로
최종 확정한 회의 결과만 확정된 결정으로 취급한다.
결정되지 않은 내용은 임의로 정하지 않는다.

최신 Slack Human Decision과 기존 Linear Requirements 또는
GitHub 문서가 충돌하면 Slack 결정을 최신 사실로 취급하고,
기존 문서를 근거로 Slack 결정을 되돌리지 않는다.
```

## 7. Branch / PR

`main`에 직접 작업하지 않는다. 최신 `main`에서 Branch를 만든다.

```text
feat/NSU-123-user-signup
fix/NSU-124-login-error
docs/update-collaboration-guide
```

PR에는 다음을 적는다.

- 관련 Linear / GitHub Issue
- 변경 내용
- 테스트 또는 검증 결과
- 문서 영향

CodeRabbit과 Codex는 보조 리뷰어다. Squash Merge는 사람이 승인한 뒤에 한다.

다만 아래 PR은 CI 검사를 통과하고 리뷰 지적을 모두 처리했으면, 작성자의 Agent가 사람 승인 없이 Squash Merge할 수 있다.

- 위험도가 낮은 PR: 비즈니스 규칙·데이터·API 계약·보안에 영향이 없는 국소 변경
- 문서 PR. ADR이나 `docs/api/` 계약처럼 결정을 바꾸는 문서는 들어가지 않는다

## 8. 꼭 지킬 것

- `main` 직접 push 금지
- Secret, API Key, 비밀번호 커밋 금지
- 사람의 확정 결정 없는 정책을 Agent가 임의로 확정하지 않기
- 최신 Slack Human Decision과 오래된 문서가 충돌하면 Slack 결정을 우선하고 문서를 동기화하기
- Linear 일반 개발 상태는 `Todo → In Progress → Done`만 사용하기

## 9. Backend 설정 파일 관리

- Spring Boot 설정은 `.properties` 형식을 사용한다.
- `backend/src/main/resources/application.properties`에는 애플리케이션 공통 설정과 설정 파일 import만 둔다.
- 데이터베이스, Redis 등 기능별 설정은 `backend/src/main/resources/config/` 아래의 별도 `.properties` 파일로 분리한다.
- 아직 도입하지 않았거나 설정값이 없는 기능의 빈 설정 파일은 미리 만들지 않는다. 실제 설정이 추가되는 시점에 해당 파일을 생성하고 `application.properties`에서 import한다.
- 예외: 키가 모두 그 모듈의 접두어(`<모듈>.*`)인 설정 파일은, `application.properties`에서 import하는 대신 그 모듈의 `@Configuration`이 `@PropertySource`로 직접 읽어도 된다. 공유 파일인 `application.properties`를 고치지 않아도 되고, 모듈 설정 클래스만 등록해도 기본값이 함께 읽힌다.
  - 지금 이 방식인 파일: `external-account`, `identity-verification`, `user-request-limit`, `operator-alert`.
  - `spring.*`, `server.*`, `logging.*`처럼 모듈 밖의 설정이 든 파일은 `application.properties`에서 import한다. `@PropertySource` 값은 애플리케이션 컨텍스트를 refresh할 때에야 등록되어, `logging.*`·`spring.main.*`처럼 그 전에 읽는 설정에는 늦다.
  - `@PropertySource` 값은 `application.properties`보다 우선순위가 낮다. 환경 변수와 system property는 두 방식 모두에서 파일 값을 덮는다.
- Spring Boot가 자동 인식하지 못하는 Docker 이미지는 `org.springframework.boot.service-connection` 라벨로 서비스 종류를 명시한다.
- 비밀번호 등 민감한 설정에는 저장소에 기본값을 작성하지 않는다.
- 운영 환경의 민감한 설정은 Spring Boot Externalized Configuration 원칙에 따라 실행 환경에서 주입하며 저장소, JAR 및 컨테이너 이미지에 포함하지 않는다.

## 10. Backend 코드 스타일 (Lombok)

- Lombok 사용은 선택이다. 쓸 때는 `@RequiredArgsConstructor`, `@Getter`, `@NoArgsConstructor(access = AccessLevel.PROTECTED)`, `@Slf4j` 4개를 권장한다.
- 권장 4개 밖의 Lombok(`@Data`, `@ToString`, `@EqualsAndHashCode`, `@Setter`, `@Builder`, `@AllArgsConstructor`, `@Value` 등)은 쓰지 않기를 권한다. 특히 `@Data`·`@ToString`·`@EqualsAndHashCode`·`@Setter`는 엔티티의 전화번호·비밀번호 해시가 로그에 남거나, JPA 엔티티 비교가 틀어질 수 있다.
- 김동엽이 만든 운영 코드 파일(`backend/src/main/java`)은 `backend/src/test/resources/lombok-style-files.txt`에 있고, 테스트와 PR 검사(`backend-lint`)가 이 스타일을 검사한다. 이 파일들을 고칠 때는 Lombok 스타일을 따른다. 이 파일들에 권장 4개 밖의 Lombok을 쓰거나, Lombok이 그대로 대신할 수 있는 값 생성자·단순 getter·logger 선언을 손으로 쓰면 테스트가 실패한다.
- 다른 사람이 만든 파일을 고칠 때는 그 파일의 기존 스타일을 따른다. 손으로 쓴 getter가 있는 파일에 Lombok을 섞지 않는다.
- `backend-lint`는 Gradle 컴파일도 한다. 컴파일이 안 되는 PR은 이 검사에서 실패한다.
- 이유와 세부 규칙은 [ADR backend_code_style/00](../adr/backend_code_style/00_lombok_usage.md)에 있다.

---

필요한 규칙이 실제로 생길 때만 이 문서를 확장한다.
