# 시연 서버 초기화 runbook

**졸업 작품 최종 평가 다음 날 시연 서버를 통째로 지운다. 되돌릴 수 없다.** MVP 시연에서 가입한 외부 사람의 정보는 그날까지 보관하고 그날 지운다.

- 상태: 초안(2026-12-02). 실행한 적이 없다.
- 날짜: `<초기화 날짜>`(최종 평가 다음 날, 평가 일정 미정). 서버를 외부에 열기 전에 채우고 가입 약관에도 같은 날짜를 적는다.
- 실행자: NSU-129 담당(김동엽). 단계마다 결과를 NSU-129에 남긴다.
- 원본: ADR [identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "초기화 runbook". 이 문서와 다르면 ADR을 따른다.
- 범위: 무엇을 지우고 어떻게 확인하는지 정한다. AWS 리소스의 이름과 삭제 명령은 NSU-150·NSU-151의 정리 절차를 쓴다.

## 공개 전에 해 둘 것

- [ ] NSU-150·151의 구성에서 데이터가 남는 곳을 모두 적는다: DB, Redis(영속 파일 포함), DB 백업·스냅샷, 업로드 버킷, 애플리케이션·프록시·PostgreSQL 로그, 외부 로그 저장소.
- [ ] 삭제 요청 한 건을 지우는 절차를 이 문서에 적는다(NSU-89가 테이블을 정한 뒤).
- [ ] NSU-80(관리자 조회)이 배포됐으면 관리자 접속기록(`admin_access_records`)과 SSH 접속 기록을 평가 뒤에 지울지 보관할지 NSU-203의 결정을 확인한다. 아래 2단계의 DB 삭제는 `admin_access_records`도 지운다. SSH 접속 기록은 아래 단계에 따로 없고 서버를 통째로 지우면 함께 사라진다. 보관하기로 정하면 지우기 전에 옮기고 삭제 범위에서 뺀다.
- [ ] 외부 서비스의 기록을 지울 수 있는지 확인한다. 못 지우면 보존 기간을 아래 표에 적고, 처리방침의 `<외부 서비스 보존 기간>`([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 부록 B)을 채운다.

| 외부 서비스 | 남는 기록 | 지울 수 있나 | 못 지우면 보존 기간 |
|---|---|---|---|
| CoolSMS | 문자 발송 기록 | 확인 전 | |
| Resend | 메일 발송 기록 | 개별 삭제 API는 없다. 보낸 메일은 Resend 계정의 이메일 주소에서 email ID를 적어 support에 요청한다. 받은 메일은 지울 수 없다 | 계정을 쓰는 동안 30일(Free·Pro·Scale), 해지하면 90일 안에 삭제. 2026-12-02 확인([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 부록 C) |
| PortOne | 본인인증 내역 | 확인 전 | |
| NHN KCP | 본인확인 기록 | 확인 전 | |

## 순서

| # | 할 일 | 끝났는지 확인 | 결과(날짜) |
|---|---|---|---|
| 1 | 시연 서버를 내려 새 가입을 막는다 | 시연 주소의 가입 API가 응답하지 않는다 | |
| 2 | DB와 Redis를 지운다. DB 백업과 스냅샷도 지운다 | 인스턴스·볼륨·백업·스냅샷 목록에 남은 것이 없다 | |
| 2-1 | Parameter Store의 `IDENTITY_NAME_ENCRYPTION_KEY`를 지운다. 키가 없으면 어딘가 남은 백업의 이름 암호문도 읽을 수 없다 | 같은 이름의 값을 조회할 수 없고, 다른 곳에 둔 사본이 없다 | |
| 3 | 업로드 버킷의 객체와 이전 버전을 모두 지운다(음원, 이용허락서, 등록증) | 객체 버전 목록에 버전과 삭제 표시(delete marker)가 없다 | |
| 4 | 애플리케이션·프록시·PostgreSQL 서버 로그를 지운다. `log_error_verbosity=terse`를 켜기 전에 쌓인 PostgreSQL 로그는 제약 위반 `DETAIL`에 이메일 같은 값이 남을 수 있다 | 로그 파일과 외부 로그 저장소에 남은 것이 없다 | |
| 4-1 | Mock 시드에 실명을 넣은 적이 있으면 시연 서버의 셸 기록과 일회성 컨테이너를 지운다. 시드 이름은 가상 이름이어야 한다(ADR [identity_verification/01](../adr/identity_verification/01_identity_verification_attempt_and_record.md) "Mock 시드 이름") | 해당 없으면 그렇게 적는다 | |
| 5 | CoolSMS·Resend 발송 기록, PortOne 본인인증 내역, NHN KCP 본인확인 기록에서 지울 수 있는 것을 지운다 | 위 표의 서비스마다 "삭제" 또는 "보존 기간까지 남음"을 적는다 | |
| 6 | 다시 띄우기 전에 1~5가 끝났는지 확인한다 | 위 결과 칸이 모두 찼다 | |

결과에는 토큰, 비밀 값, 이메일, 전화번호를 적지 않는다.

## 평가 전에 받은 삭제 요청

열람·정정·삭제 요청을 받으면 NSU-129 담당자가 10일 안에 처리하고 기록한다(ADR 00 "개인정보"). 창구와 처리 기한은 처리방침에 적는다([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md)). 요청 한 건을 지우는 절차는 위 "공개 전에 해 둘 것"에서 이 문서에 더한다.
