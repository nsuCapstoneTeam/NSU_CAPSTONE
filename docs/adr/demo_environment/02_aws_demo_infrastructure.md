# ADR: 시연 서버의 AWS 구성과 운영 기준

- 상태: **Proposed** (2026-12-05)
- 결정일: **2026-12-05** (NSU-150). 구성과 담당은 같은 날 강석윤 님이 정했다(NSU-150 설계 세션)
- 관련: [시연 배포 요구사항](../../runbook/demo_deployment.md), [ADR demo_environment/01](./01_demo_redis_without_persistence.md)(시연 Redis), [초기화 runbook](../../runbook/demo_reset.md), [ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md)(이미지 저장소), [로그인 토큰 계약](../../api/07_auth_tokens.md) 2절
- 이어 받는 이슈: NSU-151(AWS 기반·비밀값), NSU-152(컨테이너 빌드·배포·롤백), NSU-153(통합 검증)

## 결론

시연 서버는 팀원 소유 AWS 계정(Free 플랜)에 두고, 운영자는 그 계정의 개인 IAM 사용자로 접속한다. 리전은 서울(`ap-northeast-2`)이다.

- nginx와 backend는 EC2 한 대에서 Docker Compose로 띄운다.
- DB는 RDS PostgreSQL, Redis는 ElastiCache(Valkey)를 쓴다.
- AI 서버는 김진솔 님의 계정에 둔다.
- 실제 구성(NSU-151, 2026-12-09): EC2 t3.small + Elastic IP, RDS `nsu-demo-db`, Valkey `nsu-demo-cache`, 도메인 `clapsound.me`. SSH 22번은 평소 닫혀 있고 작업 때만 연다.
- 공개 전·후의 팀 전용 접속은 nginx의 클라이언트 인증서(mTLS)로 막는다.
- 예산 상한은 월 $80이고, 예상 반복 비용은 월 약 $61이다.

ElastiCache는 노드 교체를 끌 수 없어 [ADR 01](./01_demo_redis_without_persistence.md)의 "Redis는 저절로 다시 시작하지 않는다"를 지키지 못한다. ADR 01이 "관리형 Redis라 끌 수 없으면 NSU-150~152가 알려 주고 다시 정한다"고 적은 그 결정이 이 문서다. 노드 교체로 데이터가 사라지는 것은 받아들이고, 재가동 표지 키 감시로 알아채 발송을 닫는다("Redis" 절).

## 배경

- 2026-12-03 결정으로 시연 서버는 12-12~12-25에 누구나 접속하게 열린다. 그 전과 12-25 밤 뒤에는 팀만 접속하고, 닫은 뒤에는 `/privacy` 정적 안내만 남는다. 같은 호스트 이름을 쓴다([배포 요구사항](../../runbook/demo_deployment.md) §1·§3.5, N5).
- 배포 요구 N1~N8, L1~L5, D1~D5, S1~S14, F1~F4는 [배포 요구사항](../../runbook/demo_deployment.md) §2에 있다. 이 문서는 그 요구를 지킬 수 있는 자리를 정하고, 값 설정과 확인은 NSU-151~153이 한다. 요구별 대응은 부록 A에 있다.
- 서버와 데이터는 초기화 날짜(최종 평가 다음 날과 2026-12-26 중 늦은 날, 평가 일정 미정)까지 둔다(배포 요구사항 §3.5).
- AI 서버는 2GiB RAM에서 최대 2,048MiB를 쓰고, AI 담당은 t3.small+Swap을 최소, t3.medium을 안정 운영 후보로 제안했다([#dev 2026-12-04 김진솔 님](https://nsu-capstone.slack.com/archives/C0BUSGZSA0P/p1796373028943149?thread_ts=1796264716.986619&cid=C0BUSGZSA0P)). 프리 티어의 1GiB 인스턴스에는 들어가지 않는다.

## 구성도

```mermaid
flowchart LR
  subgraph NET["인터넷"]
    B["방문자·팀 브라우저, 발표자 curl"]
    OP["운영자 PC (강석윤, 김동엽)"]
  end
  subgraph ACC["AWS 계정 (강석윤, ap-northeast-2)"]
    subgraph VPC["VPC (NAT 없음)"]
      subgraph PUB["공개 서브넷 (2a)"]
        EC2["EC2 t3.small<br/>nginx :443/:80<br/>backend :8080 (호스트 안)<br/>관리자 포트 (루프백)"]
      end
      subgraph PRI["사설 서브넷 (2a·2c, 인터넷 경로 없음)"]
        RDS[("RDS PostgreSQL 18<br/>db.t4g.micro")]
        EC[("ElastiCache Valkey<br/>cache.t4g.micro")]
      end
    end
    S3[("S3 업로드 버킷<br/>비공개, 버전 관리 끔")]
    SSM["Parameter Store<br/>SecureString"]
    CWL["CloudWatch Logs<br/>SSH 접속 기록"]
    R53["Route 53<br/>도메인·DNS"]
  end
  AI["AI 서버<br/>(김진솔 님 계정)"]
  GHCR["GHCR public 이미지"]
  EXT["PortOne·SOLAPI·Resend·Slack webhook"]

  B -- "HTTPS 443 (팀 전용 기간: 클라이언트 인증서)" --> EC2
  OP -- "SSH 22 (운영자 IP만, 공개키)" --> EC2
  OP -. "AWS 콘솔·CLI (개인 IAM 사용자, MFA)" .-> ACC
  EC2 -- "5432 TLS" --> RDS
  EC2 -- "6379 TLS + AUTH" --> EC
  EC2 -- "HTTPS (IAM 역할)" --> S3
  EC2 -- "HTTPS (IAM 역할)" --> SSM
  EC2 -- "HTTPS (IAM 역할)" --> CWL
  EC2 -- "HTTPS (인증서 DNS-01)" --> R53
  EC2 -- "HTTPS (AI는 EC2 고정 IP만 허용, 서비스 토큰 Bearer, 서버 협의 023)" --> AI
  EC2 -- "HTTPS pull (인증 없음)" --> GHCR
  EC2 -- "HTTPS" --> EXT
```

## 서비스 배치

| 구성 요소 | 자리 | 크기·버전 | 이유 |
|---|---|---|---|
| nginx | EC2의 컨테이너 | 공식 이미지, 버전 고정 | 화면과 `/api`를 같은 출처로 낸다(N1·F2). mTLS와 공개 단계 전환이 이 한 곳에 있다 |
| backend | EC2의 컨테이너 | GHCR `sha-<커밋>` 태그([ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md) §8) | 1대로 띄운다(S10). 2GiB에 nginx와 함께 들어간다 |
| 화면(`frontend/dist`) | nginx가 정적 파일로 낸다 | `VITE_AUTH_API=server` 빌드(F1) | 같은 출처(F2·F4) |
| EC2 | 공개 서브넷, Elastic IP 하나 | t3.small(2 vCPU, 2GiB), gp3 20GiB, Ubuntu 24.04 LTS, IMDSv2 필수(hop limit 2) | 업로드 임시 파일 288MiB(S13)와 로그를 넣을 수 있다. 고정 IP는 AI 서버의 허용 목록에 쓴다. hop limit 2는 backend 컨테이너가 인스턴스 역할을 쓰기 위해서다 |
| PostgreSQL | RDS, 사설 서브넷, 공개 접근 끔 | PostgreSQL 18.7 + pgvector 0.8.6, db.t4g.micro, Single-AZ, gp3 20GiB | D5. 백업·스냅샷·삭제가 API 하나로 된다. 서울 리전에서 이 버전과 클래스를 주문할 수 있는지는 NSU-151이 `aws rds describe-orderable-db-instance-options --region ap-northeast-2 --engine postgres --engine-version 18.7 --db-instance-class db.t4g.micro`로 확인한다(실행하지 않음) |
| Redis | ElastiCache(노드 기반, 클러스터 모드 끔, 복제본 없음), 사설 서브넷 | Valkey, cache.t4g.micro | 강석윤 님이 관리형을 골랐다. Valkey는 같은 노드에서 Redis OSS보다 싸다("비용") |
| 업로드 파일 | S3 비공개 버킷 | 버전 관리 끔(D2) | NSU-89 |
| 비밀값 | Parameter Store 표준 SecureString | 이름 접두어 `/nsu-demo/` | S3 |
| SSH 접속 기록 | CloudWatch Logs 로그 그룹 | 보관 400일 | N7(1년 이상) |
| 도메인·DNS | 도메인 `clapsound.me`(GitHub 학생 팩 혜택), DNS는 Route 53 호스팅 영역 | | 같은 계정에서 DNS-01로 인증서를 받는다 |
| AI 서버 | 김진솔 님의 AWS 계정 | AI 담당이 정한다 | 비용과 운영을 AI 담당이 맡는다. 연결 조건은 아래 경계 표 |

모든 리소스에 `Project=nsu-demo` 태그를 단다. 종료할 때 남은 것을 이 태그로 찾는다.

EC2·RDS·ElastiCache는 같은 가용 영역(`2a`)에 둔다. 영역 사이 전송 요금과 지연을 피하기 위해서다. RDS와 ElastiCache의 서브넷 그룹은 두 영역(`2a`·`2c`)의 사설 서브넷으로 만든다(RDS가 두 영역을 요구한다).

## 통신 경계

밖에서 들어오는 길은 EC2의 443·80과 운영자의 22뿐이다. DB와 Redis는 인터넷 경로가 없는 사설 서브넷에 있고 EC2의 보안 그룹에서만 받는다.

| 출발 → 도착 | 포트 | 허용 조건 | 인증 | 관련 요구 |
|---|---|---|---|---|
| 인터넷 → EC2 nginx | 443 | 모두 | 팀 전용 기간은 클라이언트 인증서("팀 전용 접속"), 공개 기간은 없음. 앱의 `Authorization: Bearer`는 그대로 넘긴다 | N1·N5 |
| 인터넷 → EC2 nginx | 80 | 모두 | 없음. HTTPS로 넘기기만 한다 | N1 |
| 운영자 → EC2 sshd | 22 | 운영자의 그때 공인 IP(`/32`)만. 작업이 끝나면 규칙을 지운다 | 운영자별 계정과 공개키, 비밀번호 로그인 끔 | N7 |
| nginx → backend | 8080 | 같은 호스트의 Compose 네트워크. 호스트 밖에 게시하지 않는다 | 없음(신뢰 프록시) | N2 |
| 운영자 → backend 관리자 포트 | `ADMIN_SERVER_PORT` | 호스트 루프백에만 게시, nginx는 넘기지 않는다. SSH 터널로만 | 관리자 인증(NSU-80) | N6 |
| EC2 → RDS | 5432 | RDS 보안 그룹이 EC2 보안 그룹만 허용 | DB 계정 비밀번호, TLS | D5·L1 |
| EC2 → ElastiCache | 6379 | ElastiCache 보안 그룹이 EC2 보안 그룹만 허용 | AUTH 토큰, TLS(ElastiCache는 TLS를 켜야 AUTH를 쓸 수 있다) | D3 |
| EC2 → S3·Parameter Store·CloudWatch Logs·Route 53 | 443 | 인터넷 경유 | EC2 인스턴스 역할(키 환경 변수 없음) | D2·S3·N7 |
| EC2 → AI 서버 | 443 | AI 쪽 보안 그룹이 EC2의 Elastic IP만 허용 | HTTPS와 `Authorization: Bearer` 서비스 토큰(`RECOMMENDATION_AI_SERVICE_TOKEN`, [ADR ai_server_auth/00](../ai_server_auth/00_spring_ai_service_token.md), 서버 협의 023). 켜는 순서와 확인은 runbook S16. **2026-12-11 시연 구성(NSU-230)은 다르다: VPC 피어링 사설망의 8080 `http`, AI 보안 그룹은 EC2의 사설 IP만 허용, 토큰 없음. HTTPS와 토큰은 뒤에 더한다([AI 서버 절차](../../runbook/demo_ai_server.md))** | S10·S16 |
| EC2 → GHCR | 443 | 인터넷 | 없음(public 이미지) | ADR-006 |
| EC2 → PortOne·SOLAPI·Resend·Slack | 443 | 인터넷 | 각 서비스의 키 | S2·S6·S9 |
| 운영자 → AWS API | 443 | | 개인 IAM 사용자(MFA), 짧게 쓰는 자격(`aws login`) | D4 |

API 문서 경로(`/v3/api-docs`·`/scalar`)와 `/actuator/health`는 nginx가 넘기지 않는다(N8, 아래 "health").

## 팀 전용 접속(N5): 클라이언트 인증서

N5는 IP가 아니라 팀원만 가진 자격을 요구한다. 또 같은 호스트 이름에서 공개와 팀 전용을 오가고, 닫은 뒤에는 `/privacy`만 자격 없이 내야 한다. nginx의 클라이언트 인증서가 이 셋을 설정 파일 하나로 해낸다.

- **인증서:** 팀 전용 CA를 하나 만들고 팀원 기기마다 클라이언트 인증서를 발급한다. 클라이언트 인증서의 만료일은 초기화 날짜 뒤로 잡는다(평가 일정이 미정이라 발급 때 넉넉히 잡고, 초기화 날짜가 정해지면 대조한다).
  - CA 개인키는 서버와 Parameter Store에 두지 않고 강석윤 님 컴퓨터에 암호화해 둔다. 잃으면 CA를 새로 만들고 다시 발급한다.
  - 서버에는 CA 인증서와 폐기 목록(CRL)만 둔다. CRL의 다음 갱신 시각(`nextUpdate`)이 지나면 nginx가 모든 클라이언트 인증서를 거절하므로, CRL 유효 기간도 초기화 날짜 뒤로 잡는다. 초기화 날짜가 그보다 늦어지면 그 전에 CRL과 인증서를 다시 발급한다.
  - 인증서 파일(`.p12`)은 직접 건넨다. 파일과 비밀번호를 Slack·메일에 올리지 않는다.
  - 기기를 잃으면 그 인증서를 CRL에 넣고 nginx를 다시 읽힌다.
- **세 단계:** nginx의 접속 설정 파일 하나를 바꾸고 `nginx -t` 뒤 다시 읽혀 오간다. backend는 다시 시작하지 않는다.

| 단계 | 기간 | nginx | 자격 없는 기기 |
|---|---|---|---|
| 팀 전용 | 첫 배포 ~ 공개 시작(배포 요구사항 §4 "여는 순서" 5번) | `ssl_verify_client optional`, 검증이 `SUCCESS`가 아니면 모든 경로 `403` | 화면과 `/api`에 닿지 않는다 |
| 공개 | 공개 시작(배포 요구사항 §4 "여는 순서" 5번, 12-12 09:00 이후) ~ 12-25 밤 | `ssl_verify_client off` | 모두 접속 |
| 닫음 | 12-25 밤 ~ 초기화 | 팀 전용과 같고, `location = /privacy`만 검증 없이 정적 HTML 하나를 낸다 | `/privacy`만 보인다 |

- 발표자 브라우저와 휴대폰은 인증서를 설치해 같은 호스트 이름으로 연다. 본인확인 창은 PortOne 쪽 주소라 영향이 없고, 돌아오는 주소는 같은 브라우저라 인증서를 보낸다. 발표자 기기에서 본인확인 창이 열리는지는 배포 요구사항 §3.3대로 다시 본다(미검증).
- NSU-151이 확인한다(실행하지 않음): 닫음 단계에서 폐기된 인증서를 가진 기기의 `/privacy`. `ssl_verify_client optional`은 인증서를 보냈는데 검증에 실패하면 location에 가기 전에 `400`(495)으로 끝낼 수 있다. 인증서 없음·유효·폐기 세 경우로 `/privacy`를 열어 본다.
- 터미널은 `curl --cert`로 인증서를 붙인다. N5 (4)의 확인처럼 인증서와 아무 `Bearer` 값으로 보호된 API를 부르면 앱의 JSON `401`이 와야 한다.
- 걷는 실행과 닫는 실행은 강석윤 님이 하고, 예비는 김동엽 님이다(배포 요구사항 §3.5의 "결정 필요" 항목 중 하나. 알림과 장애를 볼 사람은 아직 정하지 않았다).

## Redis: ElastiCache와 ADR 01

ADR 01과 D1·D3의 요구 가운데 ElastiCache가 그대로 지키는 것과 바꿔 지키는 것, 지키지 못하는 것을 나눈다. AWS 문서에서 확인한 사실이고, 실제 클러스터에서는 아직 확인하지 않았다.

| ADR 01·D1·D3의 요구 | ElastiCache에서 | 이 구성의 처리 |
|---|---|---|
| 영속화 끔(`save ''`, `appendonly no`) | AOF는 지원하지 않고(`appendonly` 수정 불가) RDB는 자동 백업으로만 만든다 | 자동 백업 끔(`SnapshotRetentionLimit=0`), 수동 백업을 만들지 않는다 |
| `maxmemory 256mb` | cache.t4g.micro의 `maxmemory`는 512MiB로 고정이라 바꿀 수 없다 | 사용자 정의 파라미터 그룹에서 `reserved-memory-percent`를 50으로 둬 데이터에 쓰는 메모리를 약 256MiB로 맞춘다(미검증, NSU-151이 `INFO memory`로 확인) |
| `noeviction` | 파라미터 그룹에서 정할 수 있다(기본은 `volatile-lru`) | 같은 파라미터 그룹에 `maxmemory-policy noeviction` |
| 비밀번호(AUTH)와 backend만 접속 | AUTH 토큰은 전송 중 암호화(TLS)를 켠 클러스터에서만 된다 | TLS와 AUTH 토큰을 켠다. backend에 `SPRING_DATA_REDIS_SSL_ENABLED=true`와 `SPRING_DATA_REDIS_PASSWORD`. 전용 연결(`DedicatedRedis`·`SignupSendRedisConfig`)도 공유 연결의 SSL 설정을 복사한다(코드로 확인, 실행하지 않음) |
| **저절로 다시 시작하지 않는다** | **끌 수 없다.** AWS는 필수 OS 업데이트 때 노드를 교체한다. 예약 시각 전에 직접 교체하거나 유지 관리 창을 옮길 수만 있다. 복제본 없는 노드는 교체 동안 쓸 수 없다. 하드웨어 장애 때의 동작은 문서에서 찾지 못했다 | 받아들인다. 아래 감시로 알아챈다 |
| `CONFIG GET`·데이터 폴더 확인(D1의 확인 방법) | 관리형이라 데이터 폴더가 없다. `CONFIG` 제한 여부는 문서를 읽지 못해 확인하지 못했다 | D1의 확인을 아래 "대체 확인"으로 한다 |

**받아들이는 것.** 노드가 교체되거나 다시 시작되면 ADR 01 "재시작 때 사라지는 것"이 모두 사라질 수 있다. 서버 전체 하루 발송 카운터가 0이 되는 것이 가장 크다. 아래 감시가 알아채기 전(최대 1분)에 들어온 발송은 한도를 한 번 더 쓸 수 있다.

**재가동 표지 키 감시.** EC2에 1분마다 도는 작업을 둔다(구현은 NSU-151·152, 미검증).

- `EXISTS ops:restart-marker`가 `0`이면 backend 컨테이너를 멈추고 `#dev` webhook(S6)으로 알린다. 그 뒤는 사람이 배포 요구사항 §3.4 "Redis 재가동 절차"를 1번부터 한다. 1번이 backend를 멈추는 것이라 절차와 어긋나지 않는다.
- Redis에 연결하지 못해도 backend는 멈추지 않는다(그동안 backend의 발송은 Redis 장애로 이미 `503`이다). 연결 실패가 3번(3분) 이어지면 `#dev`에 한 번 알린다. 앱은 Redis 확인이 실패하면 제공자를 부르기 전에 끝나서 제공자 장애 알림이 나가지 않으므로 이 감시가 유일한 알림이다(`SignupVerificationChallenges`를 코드로 읽었고 실행하지 않았다). 연결이 돌아오면 표지 키를 보고, 없을 때만 backend 정지와 재가동 절차를 한다.
- 표지 키를 넣기 전(첫 배포)에는 감시를 켜지 않는다. 재가동 절차 2번 뒤에 켠다.

**교체 시각 관리.** 유지 관리 창을 KST 새벽(예: 목 03:00~04:00)으로 둔다. 12-11 리허설 전에 예약된 업데이트가 있으면 그 전에 직접 적용하고 재가동 절차를 한다. 공개 기간에 예약 알림이 오면 강석윤 님이 시연 일정이 없는 때로 옮긴다. 통지에 유지 관리 창이 없으면 옮길 수 없다(AWS 문서, 확인하지 않음). 그때는 예정 장애로 `#dev`에 알리고 교체가 끝난 직후 표지 키를 확인한다.

**대체 확인(D1·D3).** NSU-151이 실행한다.

1. 파라미터 그룹 조회(`describe-cache-parameters`)에서 `maxmemory-policy`가 `noeviction`, `reserved-memory-percent`가 50이다. `INFO memory`의 `maxmemory`가 약 256MiB다.
2. 클러스터 조회(`describe-cache-clusters`)에서 `SnapshotRetentionLimit`이 0이고, 백업 목록이 비었다. `INFO persistence`의 `aof_enabled`가 0이다.
3. 시드 전에 backend를 멈추고 확인용 키를 넣은 뒤 노드를 다시 시작(`reboot-cache-cluster`)하면 그 키가 없다. 강제 재부팅은 AWS가 하는 계획 교체와 같은 시험은 아니다.
4. 비밀번호 없이 TLS로 보낸 `PING`이 `NOAUTH`로 거절된다. 서버 밖에서는 6379에 연결되지 않는다. 로그인 응답에 Refresh Token이 있다(배포 요구사항 D3).
5. "저절로 다시 뜨지 않는다"는 지키지 않는다. 대신 감시를 시험한다. 1~4번 뒤 배포 요구사항 §3.4 재가동 절차를 해 표지 키를 넣고, 감시와 backend를 켠다. 그다음 표지 키를 지우고, 감시가 1분 안에 backend를 멈추고 `#dev`에 알리는지 본다. 이어서 표지 키를 다시 넣고 Redis 보안 그룹을 잠시 막아 연결을 끊으면, 3분 뒤 `#dev`에 연결 실패 알림이 한 번만 오고 backend는 멈추지 않는지 본다.

5번 뒤에 재가동 절차를 1번부터 다시 한다(배포 요구사항 D1·D3 확인 뒤 문단과 같다). 1~5번은 인증 코드를 한 통도 보내기 전에 하므로 두 번 모두 그 절차의 첫 배포 예외에 해당한다.

**엔진.** Valkey를 쓴다. backend는 일반 명령과 Lua 스크립트(`EVAL`)만 쓰고, Redis 8에만 있는 명령은 찾지 못했다(코드 검색). 로컬 개발은 `redis:8.10.2`라 Valkey에서 돌려 본 적은 없다. 리허설 전 배포 확인이 그 시험이다. 다른 의견이 나오면 이 절을 다시 정한다(강석윤 님).

## health와 재시작 기준

- `/actuator/health`는 nginx가 넘기지 않는다. 배포 확인은 서버 안에서 backend 포트로 직접 부른다. N8의 `/v3/api-docs` `404` 확인과 같은 때다.
- 루트 health는 DB·Redis를 포함해 Redis 장애 때 `503 DOWN`이다. 그래서 health로 backend를 자동 재시작하지 않는다. backend를 다시 시작해도 Redis는 돌아오지 않는다. liveness·readiness 하위 경로는 열지 않는다.
- 배포 뒤 health가 실패해도 바로 직전 SHA로 되돌리지 않는다([ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md) §19). 먼저 Redis와 DB가 응답하는지 본다(Redis는 감시 작업과 같은 연결로 `PING`과 표지 키, DB는 RDS 상태). 둘 중 하나가 장애면 배포를 그대로 두고 그 장애부터 처리한다(Redis는 배포 요구사항 §3.4 재가동 절차). 직전 SHA도 같은 이유로 `503`이고, 되돌리면 backend만 다시 시작되기 때문이다. 둘 다 정상인데 실패하면 §19대로 직전 SHA로 되돌린다.
- Compose 재시작 정책은 nginx와 backend에만 `unless-stopped`를 둔다(프로세스가 죽었을 때만). Redis는 Compose 밖(ElastiCache)이다.

## 시드 실행

시드(배포 요구사항 A3·A4, NSU-129)는 배포한 커밋에서 운영자가 만든 시드 jar를 SSH로 서버에 올리고, backend 서비스 설정의 일회성 컨테이너(`docker compose run`)로 돌린다. 그래서 backend와 같은 이미지, 환경 파일(RDS·ElastiCache·S3·`RECOMMENDATION_AI_BASE_URL`), 인스턴스 역할을 쓴다. 절차는 [배포 요구사항 "시연 서버에서 시드 jar 실행"](../../runbook/demo_deployment.md#시연-서버에서-시드-jar-실행)에 있다.

- 시드 전용 이미지를 만들지 않는다. GHCR 이미지는 public이고([ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md) §0), 시드 jar에는 서버 jar에서 일부러 뺀 Mock 본인확인 제공자가 들어 있다.
- CI 산출물로 받지 않는다. ADR-006의 CI를 바꿔야 하고, 시드는 리허설과 공개 전에 몇 번만 돈다.
- 일회성 컨테이너는 backend와 같은 비밀값을 가진다. `--rm`으로 끝나면 지우고, 남은 것은 초기화 때 지운다("데이터가 남는 곳과 환경 종료").
- 런타임 이미지의 `PATH`에 `java`가 있어야 하고, 배포 요구사항의 "12-10 점검"(출력을 돌린 실행의 거절)을 하려면 `sh`도 있어야 한다. backend Dockerfile은 아직 없어(ADR-006 구현) NSU-152가 이 조건을 이미지에 맞추고, NSU-151이 시연 서버에서 확인한다.

## 비밀값

- **둘 곳:** 모든 비밀값은 Parameter Store 표준 SecureString(AWS 관리 키 `aws/ssm`)의 `/nsu-demo/` 아래에 둔다(S3).
  - 대상: DB 비밀번호, Redis AUTH 토큰, `JWT_ACCESS_TOKEN_SECRET`, `IDENTITY_NAME_ENCRYPTION_KEY`, `PORTONE_*`, `SOLAPI_*`, `RESEND_*`, Slack webhook, AI 서비스 토큰(`RECOMMENDATION_AI_SERVICE_TOKEN`, 값은 AI 담당이 만든다. runbook S16), OAuth 제공자를 켤 때의 client secret
  - 저장소, 문서, Slack, 로그, 이미지, Compose 파일에 두지 않는다.
- **읽는 길:** backend를 띄울 때 EC2 인스턴스 역할로 `/nsu-demo/`를 읽어 메모리 파일 시스템(`/run`, tmpfs)에 환경 파일을 만들고, Compose가 그 파일을 읽는다. 이 파일은 backend 서비스(와 그 설정으로 띄우는 일회성 컨테이너)에만 준다. nginx는 받지 않는다.
  - 설정을 바꾼 뒤에는 환경 파일을 다시 만들고 `docker compose up -d --no-deps --force-recreate backend`로 컨테이너를 바꾼다. `docker compose restart`는 컨테이너를 새로 만들지 않아 바뀐 환경 변수를 읽지 않는다. 켠 뒤 인증 코드 발송이 `503`인지 본다(발송 채널을 끈 경우).
  - tmpfs의 환경 파일은 디스크에 남지 않는다. 그러나 Docker는 컨테이너를 만들 때 환경 변수 값을 컨테이너 설정 파일(`/var/lib/docker/containers/<id>/config.v2.json`, EBS)에 저장한다. 그래서 비밀값은 컨테이너가 있는 동안 EBS에도 있고, 호스트의 root와 `docker inspect`로 보인다. 운영자 두 명만 호스트에 들어간다. EBS 스냅샷은 만들지 않는다("백업과 복구"). 초기화 때 지우는 순서는 "데이터가 남는 곳과 환경 종료"에 있다.
  - 인스턴스 역할은 이 접두어의 `ssm:GetParametersByPath`만 가진다. 값을 쓰는 것은 운영자다.
  - 값을 명령 인수에 넣지 않는다(배포 요구사항 §2.4 S2 조회와 같다).
- **인스턴스 역할에 주는 것:**
  - D2의 S3 권한
  - SSH 로그 그룹 하나에 CloudWatch 에이전트가 쓰는 `logs:CreateLogStream`·`PutLogEvents`·`DescribeLogStreams`(에이전트에 더 필요한 권한이 있는지는 미검증, NSU-151 확인)
  - 인증서 갱신용으로 이 도메인 호스팅 영역 하나의 `route53:ChangeResourceRecordSets`. 조건 키 `route53:ChangeResourceRecordSetsNormalizedRecordNames`를 `_acme-challenge.<도메인>`으로, `route53:ChangeResourceRecordSetsRecordTypes`를 `TXT`로 제한해 다른 레코드는 바꾸지 못하게 한다. 두 키는 값이 여러 개라 `ForAllValues:StringEquals`로 쓴다. 그리고 `route53:GetChange`·`ListHostedZones`
  - RDS·ElastiCache를 관리하는 권한은 주지 않는다.
- **운영자:** 강석윤, 김동엽 님 두 명이다.
  - 팀원 소유 Free 플랜 계정에 운영자별 개인 IAM 사용자를 만들고 MFA를 켠다. CLI는 짧게 쓰는 자격(`aws login --profile nsu-demo`)으로 쓴다. 오래 쓰는 접근 키를 만들지 않는다. IAM Identity Center는 쓰지 않는다.
  - root 사용자는 MFA를 켜고 일상 작업에 쓰지 않는다.
  - 초기화 권한(D4)은 운영자 IAM 사용자에 둔다.
- **서버 인증서:** Let's Encrypt를 쓴다. EC2의 certbot이 Route 53 DNS-01로 받고 갱신한다. 80번 포트를 인증에 쓰지 않는다.
- **클라이언트 인증서:** "팀 전용 접속" 절을 따른다.

## 백업과 복구

| 대상 | 백업 | 복구 |
|---|---|---|
| RDS | 자동 백업 보관 1일(Free 플랜이 7일을 거부했다). 그래서 마이그레이션이 든 배포와 시드 전에는 수동 스냅샷을 꼭 만든다(운영자 컴퓨터에서 개인 IAM 자격으로 만든다. 서버 역할에는 권한이 없다) | 스냅샷이나 시점 복원으로 새 인스턴스를 만들고, Parameter Store의 DB 호스트를 바꿔 backend를 다시 띄운다. 접속을 닫은 채(팀 전용) 원래 서브넷 그룹·보안 그룹·파라미터 그룹을 지정해 복원하고(지정하지 않으면 기본 파라미터 그룹을 쓴다는 AWS 문서 내용은 실행해 확인하지 않았다) L1의 세 값을 `SHOW`로 다시 본다. 복원한 DB는 그 시점 뒤의 가입·삭제가 빠지고, 복원 시점 뒤에 앱에서 한 탈퇴와 AI 추천 끄기(동의 철회)는 DB에만 있었으므로 되살아난다. 삭제 요청 기록(초기화 runbook "창구 요청 기록")으로 확인되는 건은 다시 반영한다. 앱에서 처리된 건을 가릴 근거가 없으면 그 구간에 로그인한 계정의 곡을 추천에서 빼 둔 뒤 연다 |
| ElastiCache | 없음(ADR 01) | 배포 요구사항 §3.4 재가동 절차 |
| S3 | 없음. 버전 관리를 켜지 않는다(D2) | 되살리지 않는다. 시드와 업로드를 다시 한다 |
| EC2 | 없음. AMI·EBS 스냅샷을 만들지 않는다(로그와 임시 파일만 있다) | NSU-151·152의 구성 절차로 새로 만들고, Elastic IP를 옮긴다. 이미지는 GHCR의 같은 SHA다 |
| backend 버전 | GHCR의 SHA 태그 | 직전 SHA로 되돌린다([ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md) §19). 되돌린 뒤 N8 확인 |
| 비밀값 | Parameter Store 자체(버전 기록) | 값이 틀리면 이전 버전으로 되돌린다. `IDENTITY_NAME_ENCRYPTION_KEY`는 초기화 2-1단계 전에는 지우거나 바꾸지 않는다 |

## 데이터가 남는 곳과 환경 종료

[초기화 runbook](../../runbook/demo_reset.md) "공개 전에 해 둘 것"의 첫 항목을 이 구성으로 채운다.

| 남는 곳 | 무엇이 | 지우는 단계 |
|---|---|---|
| RDS 인스턴스, 자동 백업, 수동 스냅샷 | DB 전체 | 2단계. 인스턴스를 지울 때 자동 백업도 지우고 마지막 스냅샷을 만들지 않는다. 수동 스냅샷을 따로 지운다 |
| RDS의 PostgreSQL 로그 | 오류 로그(L1의 설정 전 것은 `DETAIL`에 값이 남을 수 있다) | 인스턴스와 함께 사라진다(2단계). CloudWatch로 내보내지 않는다 |
| ElastiCache 노드 | 메모리의 가입 세션, 토큰, 카운터 | 2단계. 클러스터를 지울 때 마지막 백업을 만들지 않는다 |
| Parameter Store `/nsu-demo/` | 비밀값 | `IDENTITY_NAME_ENCRYPTION_KEY`는 2-1단계, 나머지는 종료 때 |
| S3 업로드 버킷 | 음원, 이용허락서, 등록증 | 3단계 |
| AI 서버(김진솔 님 계정) | 등록한 곡의 데이터, 받은 음원 사본, 로그 | 3-1단계(방법과 실행자는 AI 담당과 정한다) |
| EC2의 Docker 컨테이너(설정과 json-file 로그)와 `/run`의 환경 파일 | 환경 변수로 넣은 모든 비밀값(`IDENTITY_NAME_ENCRYPTION_KEY` 포함), 앱·nginx 로그 | 초기화 1단계에서는 `docker compose stop backend`로 backend만 멈춘다. nginx는 4-2단계까지 남겨 초기화 동안에도 `/privacy` 안내가 보이게 한다. nginx에는 비밀값이 없다("비밀값"). 2-1단계 직전에 1-2단계의 창구 재확인을 한 뒤 셋을 지운다. ① `docker compose rm -s -f backend`로 backend 컨테이너 ② `docker ps -a`로 찾은 일회성 컨테이너(시드 등) ③ `/run`의 환경 파일. 컨테이너를 지우면 그 설정의 비밀값과 Docker 로그(컨테이너 폴더 안의 json-file)가 함께 지워지므로, 4단계의 앱 로그는 여기서 지워진 것으로 적는다. 확인: `docker ps -a`에 nginx 말고 컨테이너가 없고, `/run`에 환경 파일이 없다. nginx 로그는 4단계에서 `docker compose up -d --no-deps --force-recreate nginx`로 컨테이너를 새로 만들어 지운다(`/privacy`는 잠깐 끊겼다 돌아온다). 이때는 DB·Redis와 환경 파일이 없으므로, Compose 파일은 backend의 환경 파일이 없어도 nginx만 다시 만들 수 있게 둔다(예: `env_file`의 `required: false`, NSU-151·152가 맞추고 리허설 전에 한 번 돌려 본다). 그 뒤의 nginx 로그와 남은 디스크 블록은 4-2단계의 인스턴스·볼륨 삭제로 사라진다 |
| EC2의 업로드 임시 디렉터리, 셸 기록, 일회성 컨테이너 | 임시 파일, 명령 기록 | 4·4-1단계에서 직접 지운다(인스턴스 삭제를 기다리지 않는다). `compose run`으로 만든 일회성 컨테이너가 남았으면 `docker ps -a`로 찾아 지운다. 남은 디스크 블록은 4-2단계의 인스턴스·볼륨 삭제로 사라진다 |
| EC2의 `/var/log/auth.log` | SSH 접속 기록 원본 | 4-2단계(인스턴스와 볼륨 삭제) |
| CloudWatch Logs의 SSH 로그 그룹 | SSH 접속 기록 사본 | 1-1단계에서 사본 처리, 4-2단계에서 지운다 |
| CloudTrail 이벤트 기록(AWS 기본, 90일) | 운영자의 AWS API 호출, 운영자 IP | 지울 수 없다. 90일 뒤 사라진다. 방문자의 정보는 없다 |
| Let's Encrypt 인증서 투명성 기록 | 도메인 이름 | 지울 수 없다. 개인정보는 없다 |

**환경 종료 순서.** 초기화 runbook 1~6단계 뒤에 강석윤 님이 한다.

1. 남은 리소스를 지운다: 서비스 DNS 레코드, EC2(볼륨 포함), Elastic IP 반납(레코드가 남은 채 반납하면 남의 것이 될 수 있는 주소를 가리키므로 레코드 삭제 뒤에 한다), ElastiCache, RDS, S3 버킷, Parameter Store 값, CloudWatch 로그 그룹, 보안 그룹, 서브넷, VPC, IAM 역할, Route 53 호스팅 영역(마지막).
2. 도메인 자동 갱신은 꺼 둔다(학생 팩 1년, 2027-12-08까지). 등록은 만료일까지 남는다.
3. 운영자 IAM 사용자(강석윤·김동엽 님)를 지우거나 계정 소유자에게 정리를 요청한다.
4. 태그 편집기에서 `Project=nsu-demo`를 찾아 남은 것이 없는지 본다. 다음 날 Cost Explorer에서 그날 비용이 도메인 말고 0인지 본다.
5. 마지막 청구를 확인한 뒤 Budgets를 지운다.

## 비용과 예산

단가는 2026-12-05 AWS 공개 가격 데이터(서울, 온디맨드, 미국 달러, 세금 별도)에서 읽었다. 월은 730시간, 24시간 켜 둔 것으로 계산했다.

| 항목 | 단가 | 월 | 출처 |
|---|---|---|---|
| EC2 t3.small | $0.026/시간 | $18.98 | 가격 데이터 |
| EBS gp3 20GiB | $0.0912/GB-월 | $1.82 | 가격 데이터 |
| RDS db.t4g.micro Single-AZ | $0.025/시간 | $18.25 | 가격 데이터 |
| RDS gp3 20GiB | $0.131/GB-월 | $2.62 | 가격 데이터 |
| ElastiCache cache.t4g.micro Valkey | $0.0192/시간 | $14.02 | 가격 데이터(같은 노드의 Redis OSS는 $0.024, 월 $17.52) |
| 공인 IPv4 1개(Elastic IP) | $0.005/시간 | $3.65 | AWS VPC 요금 안내, 이번에 가격 데이터로 확인하지 못함 |
| Route 53 호스팅 영역 | $0.50/월 | $0.50 | 미검증 |
| CloudWatch Logs 수집 | $0.76/GB | $0.10 미만 | 가격 데이터. SSH 기록은 0.1GB 미만으로 본다 |
| S3, 데이터 전송, Parameter Store 표준 | | $1 미만 | 미검증. 업로드는 수 GB 안, 표준 파라미터는 무료로 안다 |
| **합계(반복)** | | **약 $61** | |
| 도메인 등록(1년, 한 번) | TLD마다 다름 | 구입한 달 | 구입 때 확인한다 |

- **예산 상한:** 월 $80(강석윤 님 결정). AWS Budgets 비용 예산 $80에 실제 금액 50%·80%·100%와 예측 100% 알림을 강석윤 님의 메일로 보낸다(2026-12-09 결정, NSU-151 기록). 크레딧을 뺀 실제 사용 금액으로 설정한다.
- **도메인 구입 달:** 이번에는 학생 팩 혜택이라 해당 없다. 새로 사면 그 달은 반복 비용에 도메인 값이 더해져 80% 알림이 올 수 있다.
- **조건이 바뀔 때:** 서버를 초기화 날짜보다 일찍 끄면 그만큼 줄어든다. 인스턴스를 키우거나 Multi-AZ를 켜면 이 표를 다시 계산한다.
- **AI 서버:** 비용은 김진솔 님 계정의 것이라 이 표에 없다.

## 비교

### 배치

| 관점 | A. EC2 + RDS + ElastiCache (채택) | B. EC2 한 대에 Compose로 전부(PostgreSQL·Redis 컨테이너) | C. Lightsail 묶음 |
|---|---|---|---|
| 정확성(요구 대응) | D1·D3의 "저절로 다시 뜨지 않는다"를 못 지킨다. 감시로 바꿔 지킨다 | ADR 01을 그대로 지킨다(재시작 정책 없음, `maxmemory` 직접) | B와 같다 |
| 보안 | DB·Redis가 사설 서브넷, 보안 그룹, TLS | 같은 호스트 안 네트워크. 호스트가 뚫리면 모두 | B와 같다 |
| 성능 | 각자 자원. EC2 2GiB를 backend가 다 쓴다 | 2GiB에 DB·Redis까지 들어가 메모리가 빠듯하다. t3.medium이 필요할 수 있다 | 묶음 크기에 묶인다 |
| 운영 부담 | 백업·복원·삭제가 API 하나 | 볼륨 백업과 복원을 직접 | B와 같고 IAM·S3 연계가 따로다 |
| 비용(월) | 약 $61 | 약 $26(t3.medium이면 약 $45) | 미검증 |
| 되돌리기 | Redis만 EC2 컨테이너로 바꾸기 쉽다 | | 다른 서비스로 옮기기 어렵다 |

A를 고른다(강석윤 님). 예산 안이고, 시연 뒤 운영 구성에 가깝고, 백업과 삭제를 관리형 기능으로 한다. 대신 B보다 월 약 $35를 더 쓰고 ADR 01의 한 줄을 감시로 바꾼다. 팀에서 다른 의견이 나오면 B의 Redis 부분(Redis만 EC2 컨테이너)으로 바꾼다. 그러면 월 약 $14가 줄고 ADR 01을 그대로 지킨다.

### 팀 전용 접속 방식(N5)

| 방식 | 판단 |
|---|---|
| nginx 클라이언트 인증서 (채택) | 같은 호스트 이름에서 설정 파일 하나로 세 단계를 오가고 `/privacy`만 열 수 있다. 추가 비용이 없다. 대신 기기마다 인증서를 설치하고 폐기를 관리한다 |
| VPN(AWS Client VPN) | 엔드포인트가 시간당 약 $0.10(미검증)이라 연결 요금까지 더하면 예산을 넘는다. 공개 때 경로가 달라진다 |
| Tailscale 같은 메시 VPN | 공개 기간의 일반 접속과 같은 호스트 이름을 함께 쓰기 어렵다 |
| 인증하는 접근 프록시(예: Cloudflare Access) | 도메인 DNS를 그 서비스로 옮겨야 하고, 앱의 `Authorization` 헤더와 겹치지 않는지 따로 봐야 한다 |
| IP 허용 | N5가 금지한다 |
| HTTP Basic 인증 | N5가 금지한다(`Authorization` 헤더가 겹친다) |

## 결정 출처

| 항목 | 결정 | 출처 |
|---|---|---|
| 계정 | 팀원 소유 계정, Free 플랜, 운영자 개인 IAM 사용자 + MFA, 백업 1일 | 2026-12-05 강석윤 님 결정(새 개인 계정, Paid)이 NSU-151에서 바뀌었다. 2026-12-08 계정 변경, 12-09 백업 1일(NSU-151 기록) |
| 예산 | 월 $80 | 같은 날 |
| 배치 | EC2 + RDS + ElastiCache. ElastiCache와 ADR 01의 충돌을 알고 골랐다 | 같은 날. ADR 01의 재결정 권한은 결정한 강석윤 님에게 있고, 다른 의견이 나오면 고친다 |
| N5 방식 | nginx 클라이언트 인증서 | 같은 날 |
| 도메인 | `clapsound.me`(GitHub 학생 팩 혜택), DNS는 Route 53 | 2026-12-09 강석윤 님(NSU-151 기록). 원래는 Route 53에서 새로 사기로 했다 |
| AI 서버 자리 | 김진솔 님 계정 | 같은 날(기존 제안 채택). 메모리 근거는 [#dev 2026-12-04](https://nsu-capstone.slack.com/archives/C0BUSGZSA0P/p1796373028943149?thread_ts=1796264716.986619&cid=C0BUSGZSA0P) |
| N7 기록 저장소 | CloudWatch Logs | 2026-12-05 강석윤 님 결정 |
| 운영자 | 강석윤, 김동엽 | 같은 날 |
| 접속 제한을 걷고 닫는 사람 | 강석윤, 예비 김동엽 | 같은 날. 배포 요구사항 §3.5의 "결정 필요" 항목 |
| 이미지 저장소 | GHCR public | [ADR-006](../ADR-006-container-image-registry-and-ghcr-ci.md) 채택 기록 |
| 공개 기간과 닫은 뒤 `/privacy` | 12-12~12-25 | [배포 요구사항](../../runbook/demo_deployment.md) §1·§3.5(2026-12-03 결정) |

## 미결정과 후속

| 항목 | 정할 곳 | 막히는 것 |
|---|---|---|
| 알림과 장애를 볼 사람(배포 요구사항 §3.5) | 팀 | 배포 요구사항 §4 "여는 순서" 1번 |
| 도메인 이름 | 확정: `clapsound.me` | N1·N3, OAuth redirect 주소 |
| 계정 생성 | 강석윤 님 | NSU-151 전체 |
| Redis 제한 시간을 배포망 지연에 맞춰 다시 정하기(NSU-101 후속) | NSU-152 | 없음. ElastiCache는 같은 영역이라 1ms 안팎으로 보지만 TLS 연결 시간과 함께 재야 한다 |
| `reserved-memory-percent` 50으로 데이터 메모리가 256MiB가 되는지 | NSU-151 확인 | D1 |
| Valkey에서 backend가 동작하는지 | 첫 배포 | 리허설 |
| AI 서버의 데이터 삭제 방법과 실행자 | AI 담당(초기화 runbook 3-1) | 초기화 |
| 접속·권한 기록의 보관 여부 | NSU-203 | 초기화 1-1 |
| 서버를 끄는 시점(배포 요구사항 §3.5) | 팀 | 종료 순서의 날짜 |

## 부록 A. 배포 요구 대응

이 구성이 각 요구를 어디서 지키는지 적는다. 설정과 확인은 [배포 요구사항](../../runbook/demo_deployment.md)의 담당 칸을 따른다.

| 요구 | 이 구성에서 |
|---|---|
| N1 | EC2의 nginx가 443으로 화면과 `/api`를 내고, 80은 HTTPS로 넘긴다. Let's Encrypt 인증서 |
| N2 | backend 포트는 호스트 밖에 게시하지 않는다. nginx만 넘긴다 |
| N3 | 도메인 `clapsound.me`로 HTTPS 주소를 정한다 |
| N4 | nginx 설정(NSU-152) |
| N5 | 클라이언트 인증서 세 단계("팀 전용 접속") |
| N6 | 관리자 포트는 호스트 루프백, 보안 그룹에 열지 않는다 |
| N7 | 운영자별 Ubuntu 계정, 공개키만. CloudWatch 에이전트가 `/var/log/auth.log`를 로그 그룹(보관 400일)에 보낸다 |
| N8 | nginx가 `/v3/api-docs`·`/scalar`를 막고, 서버 안 확인은 backend 포트로 |
| L1 | RDS 파라미터 그룹에 세 값 |
| L2·L3 | nginx 설정(NSU-152) |
| L4 | Compose 환경 파일(NSU-152) |
| L5 | Compose의 json-file `max-size`·`max-file`. 로그는 호스트 밖으로 보내지 않는다 |
| D1·D3 | ElastiCache(Valkey)와 대체 확인("Redis" 절) |
| D2 | S3 비공개 버킷, 인스턴스 역할 |
| D4 | 운영자 개인 IAM 사용자 권한 |
| D5 | RDS PostgreSQL 18.7 + pgvector 0.8.6. `transaction_timeout`은 기본 0 |
| S1~S2, S4~S12, S14 | Parameter Store 값과 Compose 환경 파일 |
| S3 | Parameter Store 표준 SecureString |
| S10 | AI 서버(김진솔 님 계정)의 주소. 2026-12-11부터는 사설망 `http`다(위 경계 표). backend 1대 |
| S13 | EBS 20GiB의 임시 디렉터리 |
| F1~F4 | 화면 빌드와 nginx(NSU-152). 같은 출처 |
