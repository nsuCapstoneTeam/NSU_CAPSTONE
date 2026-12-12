# 시연 AWS 환경 구축·정리 절차

시연 서버의 AWS 자리(네트워크, RDS, ElastiCache, S3, 비밀값, EC2)를 만들고 확인하고 지우는 순서다(NSU-151). 구성과 이유는 ADR demo_environment/02 "시연 서버의 AWS 구성과 운영 기준"(NSU-150, PR #342)에 있고, 요구와 확인 방법은 [배포 요구사항](./demo_deployment.md) §2에 있다. backend 배포·롤백은 NSU-152가 이어서 쓴다.

- 스크립트는 `backend/deploy/`에 있다. 계정 ID·이름을 넣지 않아 다른 계정에서도 그대로 다시 돌릴 수 있다.
- **2026-12-09 기준** 실제 시연 서버(팀원 소유 AWS Free 플랜 계정, 서울)는 ③~⑦을 **콘솔로 만들고 AWS CLI 조회와 서버 확인으로 검증**했다. 이 스크립트들(`10-network.sh`~`40-ec2.sh`)을 그 계정에서 실행한 적은 없다. 각 단계의 "실제 구성"과 "확인" 결과를 날짜와 함께 적었다. 시드·메일 등 값 입력과 backend 배포(NSU-152)는 아직이다.
- 비밀값은 이 문서, 명령 인수, 셸 기록, Slack에 남기지 않는다. 스크립트는 값을 화면에 보이지 않게 입력받고 `file://`나 표준 입력으로 넘긴다.
- 실행자는 운영자(강석윤, 예비 김동엽)다.

## 0. 비용 원칙

- 무료 크레딧 안에서 쓴다. 요금이 드는 리소스(RDS, ElastiCache, EC2, Elastic IP)를 만드는 스크립트는 금액을 보여 주고 `yes`를 받은 뒤 만든다.
- 크레딧이 모자라면 `backend/deploy/aws/teardown.sh compute`로 요금이 드는 것만 지운다. 네트워크·S3·비밀값·IAM은 남아 다시 만들 때 그대로 쓴다(DB·Redis 데이터는 사라진다).
- 남은 크레딧과 만료일은 결제 콘솔의 Credits에서 본다. Budgets는 크레딧·환불을 계산에서 뺀 사용 금액으로 둔다. 크레딧을 넣으면 사용액이 상쇄돼 알림이 울리지 않는다.
- 복구 시험(AC4)은 한 번만, 가장 작은 크기로 하고 확인하자마자 지운다(⑦-5).

## ① 계정 준비 (콘솔, 계정 주인)

1. root 사용자에 MFA를 켠다. 이후 root로 일상 작업을 하지 않는다.
2. 결제 콘솔에서 받은 크레딧과 만료일을 적는다(값은 이 문서에 금액만).
3. Budgets: 월 비용 예산 $80, 실제·예측 각 50·80·100% 알림. 크레딧과 환불을 뺀 금액으로 설정한다. 실제 구성(2026-12-09): `nsu-demo-monthly`, 알림 6개 조회로 확인, 수신은 운영자 한 명의 메일.
4. (설계) IAM Identity Center를 켜고(서울 리전) 운영자 사용자 두 명을 만든다. 실제 구성: 팀원 소유 계정에 운영자 개인 IAM 사용자 + MFA를 만들고 `aws login --profile nsu-demo`로 접속한다. 아래 설계는 Identity Center를 쓸 때의 방법이다. MFA를 요구한다. 권한 세트 `nsu-demo-admin`(AdministratorAccess, 세션 4시간)을 이 계정에 할당한다. D4의 초기화 권한은 이 권한 세트에 들어 있다.
5. (설계, Identity Center일 때) 운영자 PC에 AWS CLI v2를 설치하고 `aws configure sso --profile nsu-demo`(리전 `ap-northeast-2`)로 프로필을 만든다. 오래 쓰는 접근 키는 만들지 않는다.
6. 확인: `aws sso login --profile nsu-demo` 뒤 `aws sts get-caller-identity --profile nsu-demo`가 운영자 역할을 보인다. 실제 구성(개인 IAM 사용자)에서는 `aws login --profile nsu-demo` 뒤 같은 `sts get-caller-identity`가 그 사용자를 보인다.

## ② 도메인 (콘솔)

도메인 이름이 N3의 HTTPS 주소가 된다. 설계는 Route 53에서 사는 것이었다.

**실제 구성(2026-12-09):** 도메인 `clapsound.me`는 GitHub 학생 팩의 Namecheap 혜택으로 받았다(첫 1년 무료, 2027-12-08까지, 자동 갱신 끔, 등록 정보 보호 켬). GitHub Pages 선택 항목은 필수라 고른 것이고 쓰지 않는다.

1. Route 53에서 퍼블릭 호스팅 영역 `clapsound.me`를 만들고(월 $0.50) `Project=nsu-demo` 태그를 단다.
2. 영역 안에 A 레코드(apex) → Elastic IP를 만든다.
3. 영역이 알려 주는 NS 4개를 Namecheap의 도메인 관리 → Nameservers를 **Custom DNS**로 바꿔 넣고 저장한다(초록 체크 확인).
4. 반영 확인: `dig +norec NS clapsound.me @a0.nic.me`가 awsdns 4개를 보인다(처음엔 `registrar-servers.com`이다. 이번에는 몇 분~한 시간 걸렸다).
5. 서버 인증서용 Route 53 권한은 정책 `NSU-Demo-Ec2Runtime`에 `_acme-challenge` TXT만 바꾸는 문장을 더했다(⑤).
6. 메일 발송(Resend)은 같은 영역에 DKIM TXT(`resend._domainkey`), CNAME(`rsend`, `send`), `_dmarc` TXT를 넣어 인증했다. 수신과 추적 하위 도메인은 끈다.

## ③ 네트워크 (요금 없음)

```bash
backend/deploy/aws/10-network.sh
```

VPC(`10.80.0.0/16`), 공개 서브넷 1개(2a), 사설 서브넷 2개(2a·2c), 인터넷 게이트웨이, 보안 그룹 셋(ec2·db·cache)을 만든다. NAT는 없다. 밖에서 들어오는 규칙은 EC2의 443·80뿐이고, 22번은 작업할 때만 연다(⑥).

확인: `backend/deploy/aws/status.sh`의 "보안 그룹" 절에서 db는 5432, cache는 6379를 ec2 그룹에서만 받는다.

## ④ RDS와 ElastiCache (요금 있음)

```bash
backend/deploy/aws/20-data.sh db
backend/deploy/aws/20-data.sh cache
```

- RDS: PostgreSQL 18.7, db.t4g.micro, gp3 20GiB, Single-AZ(2a), 공개 접근 끔, 자동 백업 `NSU_PG_BACKUP_DAYS`일(기본 1, 아래 "실제 구성" 참고), 삭제 보호 켬. 파라미터 그룹에 L1의 세 값을 넣는다. 관리자 비밀번호는 스크립트가 만들어 `/nsu-demo-admin/DB_MASTER_PASSWORD`에 둔다. 서버의 인스턴스 역할은 이 경로를 읽지 못한다.
- ElastiCache: Valkey 노드 1개(2a), TLS와 AUTH 토큰, 자동 백업 없음, 파라미터 그룹에 `noeviction`·`reserved-memory-percent 50`, 유지 관리 창 목 03:00 KST. AUTH 토큰은 `/nsu-demo/SPRING_DATA_REDIS_PASSWORD`에 둔다.
- 끝나면 접속 주소를 `/nsu-demo/POSTGRES_HOST`·`REDIS_HOST` 등에 넣는다.

확인: `status.sh`에서 RDS `public False`, `backup 1`(Free 플랜) 또는 `backup 7`(유료), ElastiCache `tls True`, `auth True`, `snapshots 0`, 백업 목록이 비었다. 나머지(L1·D1·D3·D5)는 ⑦에서 본다.

**실제 구성(2026-12-09, 콘솔):**

- RDS `nsu-demo-db`: 18.7, db.t4g.micro, 관리자 `nsu_admin`, DB `capstone_db`, 사설, 삭제 보호, 파라미터 그룹 `nsu-demo-pg`, 서브넷 그룹 `nsu-demo-db-subnets`. **자동 백업은 1일이다.** Free 플랜이 7일을 거부했다(ADR 02의 7일과 다름). 시드·마이그레이션 전에는 수동 스냅샷으로 보완한다.
- Valkey `nsu-demo-cache`: 9.1, cache.t4g.micro, TLS와 AUTH, 백업 0, 노드 1개. Valkey는 중지할 수 없고 삭제만 된다(RDS는 7일까지 중지 가능).
- 콘솔로 만들면 `20-data.sh`가 돌지 않아 Parameter Store의 `/nsu-demo/POSTGRES_DB`와 `/nsu-demo-admin/DB_MASTER_PASSWORD`가 자동으로 생기지 않는다. 7-1의 관리자 접속과 `write-env.sh` 전에 직접 넣는다. DB 이름은 `put-secret.sh POSTGRES_DB`(값 `capstone_db`)로 넣는다. 관리자 비밀번호는 `put-secret.sh`가 `/nsu-demo-admin`에 쓰지 못하므로 콘솔에서 정한 실제 값을 아래로 넣는다(값은 화면에 보이지 않고 명령 인수에 남지 않는다).

  ```bash
  f="$(umask 077; mktemp)"; printf 'RDS 관리자 비밀번호: '; read -rs pw; echo; printf '%s' "$pw" > "$f"; unset pw
  aws ssm put-parameter --name /nsu-demo-admin/DB_MASTER_PASSWORD --type SecureString --value "file://$f" \
    --tags Key=Project,Value=nsu-demo --profile nsu-demo; rm -f "$f"
  ```
- 겪은 일: 관리자 이름 오타(`nsu_admon`)는 이름을 바꿀 수 없어 삭제 후 `nsu_admin`으로 다시 만들었다. 콘솔로 만든 리소스는 `Project=nsu-demo` 태그를 직접 달아야 하고(EC2 인스턴스·볼륨은 처음에 빠졌다), 태그가 없으면 `teardown.sh`와 태그 편집기가 찾지 못한다.

## ⑤ S3·SSH 로그 그룹·인스턴스 역할·비밀값

```bash
backend/deploy/aws/30-access.sh
NSU_DOMAIN=<도메인> backend/deploy/aws/30-access.sh   # 도메인을 산 뒤 한 번 더(인증서용 Route 53 권한)
```

- S3 `nsu-demo-uploads-<계정 ID>`: 공개 차단, 버전 관리 켜지 않음(D2), `MUSIC_STORAGE_*` 값을 넣는다.
- 로그 그룹 `/nsu-demo/ssh`, 보관 400일(N7).
- 역할 `nsu-demo-ec2`: `/nsu-demo/` 읽기, D2의 S3 권한(`private/ai-samples/`에는 `GetObject`도, PR #335), 로그 쓰기, `_acme-challenge` TXT만 바꾸는 Route 53 권한.
- 지금 계정의 역할은 콘솔에서 만들어 관리형 정책 `NSU-Demo-Ec2Runtime`을 연결했다. 이 계정에서는 `30-access.sh`를 돌리지 않는다(돌리면 인라인 정책이 하나 더 붙는다). 버킷·로그 그룹·`MUSIC_STORAGE_*`는 콘솔에서 위 값대로 만들고, 도메인이 정해지면 Route 53 문장을 그 정책에 더한다.

비밀값은 운영자가 하나씩 넣는다. 이름은 backend 환경 변수 이름 그대로다.

```bash
backend/deploy/aws/put-secret.sh SPRING_DATASOURCE_PASSWORD   # 32자 이상 무작위(예: openssl rand -hex 32를 붙여 넣기)
backend/deploy/aws/put-secret.sh POSTGRES_USER                # 예: capstone (비밀은 아니지만 같은 방법)
backend/deploy/aws/put-secret.sh VERIFICATION_SLACK_WEBHOOK_URL
backend/deploy/aws/put-secret.sh JWT_ACCESS_TOKEN_SECRET
backend/deploy/aws/put-secret.sh IDENTITY_NAME_ENCRYPTION_KEY
# 아래는 시드 실행 전에 넣는다
backend/deploy/aws/put-secret.sh DEMO_WRITE_ALLOWED_EMAILS     # 쓰기를 허용할 시드 계정 주소, 쉼표 구분(NSU-158)
backend/deploy/aws/put-secret.sh MUSIC_REGISTRY_PROVIDER       # DEMO (배포 요구사항 S5)
# MUSIC_REGISTRY_DEMO_로 시작하는 네 값은 NSU-129 본문
backend/deploy/aws/put-secret.sh MUSIC_REGISTRY_DEMO_REGISTRATION_NUMBER
backend/deploy/aws/put-secret.sh MUSIC_REGISTRY_DEMO_CLASSIFICATION
backend/deploy/aws/put-secret.sh MUSIC_REGISTRY_DEMO_TITLE
backend/deploy/aws/put-secret.sh MUSIC_REGISTRY_DEMO_HOLDER_NAME
# AI 서버 서비스 토큰(NSU-221, PR #371). 운영자 PC에서 `openssl rand -hex 48`로 만든 96자 값을 붙여 넣고,
# AI 서버 쪽 비밀 저장소에도 같은 값을 먼저 둔 뒤 넣는다(안 그러면 AI 요청이 401). 값이 있으면 RECOMMENDATION_AI_BASE_URL은 https여야 한다
# (이 컴퓨터의 http는 예외). 켠 뒤 확인은 ADR ai_server_auth/00의 "켠 뒤 확인"을 따른다
# AI 서버에 http로 연결하는 시연 구성(demo_ai_server.md ⑤)에서는 넣지 않는다. https로 바꾼 뒤에 아래 줄의 #을 지우고 넣는다
# backend/deploy/aws/put-secret.sh RECOMMENDATION_AI_SERVICE_TOKEN
backend/deploy/aws/put-secret.sh RECOMMENDATION_AI_BASE_URL
# PORTONE_*, SIGNUP_*, 메일·문자 등 나머지 값과 넣지 않을 값은 ⑨-2가 정한다
```

- 값을 바꿀 때는 `--overwrite`를 붙인다. Parameter Store가 이전 버전을 남긴다.
- `IDENTITY_NAME_ENCRYPTION_KEY`는 초기화 2-1단계 전에는 지우거나 바꾸지 않는다.
- 확인: `status.sh`의 "Parameter Store" 절에 이름과 종류만 보인다.

## ⑥ EC2와 호스트 설정

### 6-1. 인스턴스

운영자의 SSH 공개키를 한 폴더에 `<계정>.pub`로 모은다(예: `kang.pub`, `dongyeop.pub`). 개인키는 각자 PC에만 둔다.

```bash
NSU_SSH_KEYS_DIR=<공개키 폴더> backend/deploy/aws/40-ec2.sh
backend/deploy/aws/ssh-allow.sh add kang        # 지금 내 공인 IP만 22번 허용
ssh kang@<Elastic IP>
```

t3.small(CPU 크레딧 standard: 초과 요금 없음), gp3 20GiB, Ubuntu 24.04, IMDSv2 필수(hop limit 2), Elastic IP. 운영자마다 계정을 따로 만들고 비밀번호 로그인은 끈다. 작업이 끝나면 `ssh-allow.sh remove kang`.

**실제 구성(2026-12-09, 콘솔):** `i-…` t3.small, Ubuntu 24.04, 암호화한 gp3 20GiB, IMDSv2 필수(hop 2), CPU 크레딧 standard, Elastic IP(`Project` 태그), 역할 `nsu-demo-ec2`. **AWS 키 페어는 쓰지 않았다.** 고급 세부 정보의 사용자 데이터(cloud-init)로 운영자 계정(`kang`)과 운영자 PC의 공개키(`~/.ssh/id_ed25519.pub`)를 넣었다(개인키는 PC에만 있다). 22번은 `ssh-allow.sh` 대신 콘솔에서 보안 그룹 `nsu-demo-ec2`에 SSH 규칙(소스 내 IP)을 더했다 지웠다 한다. 작업이 없을 때는 22번을 닫아 둔다(밖에서 `nc -z <Elastic IP> 22`가 실패해야 한다).

### 6-2. 패키지

```bash
sudo apt-get update && sudo apt-get -y upgrade
sudo apt-get -y install redis-tools certbot python3-certbot-dns-route53 unzip
```

- Docker는 [Docker 공식 Ubuntu 설치 문서](https://docs.docker.com/engine/install/ubuntu/)의 apt 저장소 방법으로 `docker-ce`와 `docker-compose-plugin`을 설치한다. Ubuntu 기본 `docker-compose-v2` 패키지는 `env_file`의 `format: raw`를 모를 수 있다(6-4의 확인이 실패하면 이것부터 본다).
- AWS CLI v2는 [AWS 공식 설치 문서](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html)의 Linux x86_64 방법으로 설치한다. 자격 증명은 설정하지 않는다(인스턴스 역할을 쓴다).
- CloudWatch 에이전트는 [AWS 공식 문서](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/download-cloudwatch-agent-commandline.html)의 Ubuntu `.deb` 방법으로 설치한다.

### 6-3. 파일 올리기

**첫 설치 전용이다.** `nginx/html`("준비 중" 화면)과 `current.conf`(팀 전용 단계)를 덮어쓴다. 화면을 배포하거나 공개 단계로 바꾼 뒤에 다시 돌리면 화면이 "준비 중"으로, 단계가 팀 전용으로 되돌아간다. 이후 갱신은 9-4·9-6의 바뀐 파일만 올리는 명령을 쓴다.

운영자 PC의 저장소 루트에서:

```bash
H=kang@<Elastic IP>
ssh $H 'sudo install -d -o root -m 755 /opt/nsu-demo/{bin,sql,nginx,rds-ca} && sudo install -d -m 700 /opt/nsu-demo/nginx/tls /opt/nsu-demo/nginx/client-ca'
ssh $H 'mkdir -p /tmp/nsu-demo-upload'
scp -r backend/deploy/compose.yaml backend/deploy/nginx backend/deploy/ec2 $H:/tmp/nsu-demo-upload/
ssh $H 'cd /tmp/nsu-demo-upload && sudo cp compose.yaml /opt/nsu-demo/ \
  && sudo cp -r nginx/demo.conf.template nginx/forwarded-headers.conf nginx/access nginx/html nginx/privacy /opt/nsu-demo/nginx/ \
  && sudo install -m 755 ec2/*.sh /opt/nsu-demo/bin/ && sudo install -m 755 nginx/set-access-stage.sh /opt/nsu-demo/bin/ \
  && sudo install -m 644 ec2/db-bootstrap.sql /opt/nsu-demo/sql/ \
  && sudo install -D -m 644 ec2/cloudwatch-agent.json /opt/aws/amazon-cloudwatch-agent/etc/nsu-demo.json \
  && sudo install -m 644 ec2/nsu-demo-marker-watch.cron /etc/cron.d/nsu-demo-marker-watch \
  && { [ -f /opt/nsu-demo/nginx/access/current.conf ] || sudo cp /opt/nsu-demo/nginx/access/team.conf /opt/nsu-demo/nginx/access/current.conf; } \
  && rm -rf /tmp/nsu-demo-upload'
# CA가 아직 없으면 먼저 backend/deploy/ca/team-ca.sh init (아래 첫 항목)
scp ~/.nsu-demo-ca/ca.crt ~/.nsu-demo-ca/crl.pem $H:/tmp/ && ssh $H 'sudo install -m 644 /tmp/ca.crt /tmp/crl.pem /opt/nsu-demo/nginx/client-ca/ && rm /tmp/ca.crt /tmp/crl.pem'
```

- 위 업로드는 `current.conf`가 없을 때(처음)만 `team.conf`를 복사하고, 있으면 건드리지 않는다. nginx가 이미 떠 있는 재배포에서 단계 파일을 고쳤다면 `sudo /opt/nsu-demo/bin/set-access-stage.sh <지금 단계>`(지금 단계는 `current.conf` 첫 줄)가 새 내용으로 교체·검사·다시 읽기를 하고(nginx를 띄운 뒤에 실행한다), 검사나 reload가 실패하면 이전 설정으로 되돌린다.
- 팀 CA는 운영자 PC에서 `backend/deploy/ca/team-ca.sh init`으로 만든다(CA 개인키는 PC에만, 서버에는 `ca.crt`·`crl.pem`만).
- 기기마다 `team-ca.sh issue <이름>`(예: `kang-macbook`)으로 `.p12`를 만든다. CA 비밀번호를 먼저 묻고 이어서 `.p12` 비밀번호를 새로 정해 두 번 입력한다(4자 이상, CA 비밀번호와 다르게). Mac은 `open <이름>.p12`로 로그인 키체인에 설치한다. 서명 전에 실패하면(예: CA 비밀번호 오입력) 스크립트가 만든 폴더를 지우므로 같은 이름으로 다시 실행하면 된다. 서명 뒤 `.p12` 단계에서 실패하면(두 번 입력한 비밀번호가 다름 등) 이미 발급 기록이 있어 폴더가 남는다. 그때는 `team-ca.sh revoke <이름>` 뒤 새 이름으로 발급한다.
- `/opt/nsu-demo/.env`에 비밀이 아닌 값만 둔다: `NSU_DEMO_DOMAIN=<도메인>`, `NSU_BACKEND_TAG=sha-<커밋>`(NSU-152).
- RDS 인증서 묶음: `sudo curl -fsSo /opt/nsu-demo/rds-ca/global-bundle.pem https://truststore.pki.rds.amazonaws.com/global/global-bundle.pem`. 있으면 psql이 `verify-full`로 붙는다.

### 6-4. 환경 파일, 인증서, 로그 전송

```bash
sudo /opt/nsu-demo/bin/write-env.sh             # /run/nsu-demo/backend.env (재부팅 뒤 다시)
sudo docker compose -f /opt/nsu-demo/compose.yaml config -q && echo compose-ok
sudo certbot certonly --dns-route53 -d <도메인> -m <운영 메일> --agree-tos -n \
  --deploy-hook /opt/nsu-demo/bin/certbot-deploy-hook.sh
sudo docker compose -f /opt/nsu-demo/compose.yaml up -d nginx
```

CloudWatch 에이전트(N7). 6-3에서 올린 설정으로 `/var/log/auth.log`를 `/nsu-demo/ssh`에 보낸다.

```bash
sudo /opt/aws/amazon-cloudwatch-agent/bin/amazon-cloudwatch-agent-ctl -a fetch-config -m ec2 -s \
  -c file:/opt/aws/amazon-cloudwatch-agent/etc/nsu-demo.json
```

- certbot 갱신은 패키지의 타이머가 한다. `sudo certbot renew --dry-run`으로 확인한다.
- 접속 단계는 `sudo /opt/nsu-demo/bin/set-access-stage.sh status`로 본다. 처음은 팀 전용(team)이다.
- 재가동 표지 키 감시는 `/etc/cron.d`에 있지만 켜기 파일이 없어 아무것도 하지 않는다. 배포 요구사항 §3.4 "Redis 재가동 절차" 2번 뒤에 `sudo install -D -m 644 /dev/null /etc/nsu-demo/marker-watch.enabled`로 켠다.

## ⑦ 확인

### 7-1. DB 첫 준비

운영자 PC에서 관리자 비밀번호를 파이프로 넘긴다. 서버 디스크에 남지 않는다.

```bash
aws ssm get-parameter --name /nsu-demo-admin/DB_MASTER_PASSWORD --with-decryption \
  --query Parameter.Value --output text --profile nsu-demo \
  | ssh kang@<Elastic IP> sudo /opt/nsu-demo/bin/psql.sh --admin -f /opt/nsu-demo/sql/db-bootstrap.sql
```

`db-bootstrap.sql`이 하는 일: 앱 계정(`POSTGRES_USER`)을 만들고 비밀번호를 Parameter Store 값으로 맞춘다. 확장 `vector`·`btree_gist`를 만들고, 앱 계정을 DB 소유자로 한다(Flyway가 앱 계정으로 돈다, S11). 마지막에 확인 값을 출력한다. 다시 돌려도 된다. 비밀번호를 바꾼 뒤 `write-env.sh`와 함께 다시 돌리면 DB 계정은 따라간다. 이미 떠 있는 backend 컨테이너는 이전 비밀번호를 그대로 쓰므로 비밀번호를 바꾸기 전에 재사용할 정상 태그를 정한다(`/opt/nsu-demo/.env`의 `NSU_BACKEND_LAST_GOOD_TAG`, 9-4. 직전 배포가 실패했다면 `NSU_BACKEND_TAG`는 실패한 이미지일 수 있어 쓰지 않는다). 환경 파일을 다시 만들고 이 SQL을 돌린 뒤 `sudo /opt/nsu-demo/bin/deploy-backend.sh <그 정상 태그>`로 다시 만든다. 이 스크립트가 이미지 대조와 health·API 확인까지 하므로 마지막 줄(`health=200 api-docs=404 api=401`)로 새 비밀번호 연결을 확인한다.

출력에서 아래를 적는다.

| 요구 | 기대 | 결과 |
|---|---|---|
| D5 | `server_version` 18로 시작, `pgvector` 0.8.6, 역할·DB별 `transaction_timeout` 설정 없음, 기본 `0` | 2026-12-09 충족: 18.7, pgvector 0.8.6, 설정 없음·기본 0 |
| L1 | `terse`, `none`, `-1` | 2026-12-09 충족: terse, none, -1 |
| PR #344 | `max_connections` 값(NSU-152의 `music.write-wait` 범위에 씀) | **78**(db.t4g.micro) → NSU-152에 전달 |

### 7-2. psql로 결과 확인 SQL 돌리기

서버에서 운영자가 쓴다. 앱 계정으로 접속하고 **기본은 읽기 전용**이라 확인용 SQL이 데이터를 바꾸지 못한다.

```bash
sudo /opt/nsu-demo/bin/psql.sh                         # 대화형
sudo /opt/nsu-demo/bin/psql.sh -f /opt/nsu-demo/sql/<확인 SQL>.sql
sudo /opt/nsu-demo/bin/psql.sh --write ...             # 쓰기가 꼭 필요할 때만
```

- 호스트에 PostgreSQL 클라이언트를 설치하지 않고 `pgvector/pgvector:0.8.6-pg18` 이미지의 psql 18을 일회성 컨테이너로 띄운다(`--rm`).
- 비밀번호는 `/run` 환경 파일에서 읽어 환경 변수 이름으로만 넘긴다. 명령 인수와 셸 기록에 남지 않는다.
- SQL 파일은 `/opt/nsu-demo/sql/`에 올려 `-f`로 준다. 배포 요구사항 §3.6의 `\set` 주의는 그대로다.

### 7-3. 통신 경계(AC1)

운영자 PC(22번을 열지 않은 다른 IP 포함)에서:

```bash
nc -vz -w 5 <Elastic IP> 22      # ssh-allow 하지 않은 IP: 시간 초과
nc -vz -w 5 <Elastic IP> 8080    # 시간 초과
nc -vz -w 5 <RDS 주소> 5432       # 사설 주소라 연결 안 됨
nc -vz -w 5 <Redis 주소> 6379     # 같음
curl -sI http://<도메인>/         # 301 https://<도메인>/
curl -sI https://<도메인>/        # 403(팀 전용), Strict-Transport-Security max-age=31536000
curl -sI --cert ~/.nsu-demo-ca/issued/<이름>/client.crt --key ~/.nsu-demo-ca/issued/<이름>/client.key https://<도메인>/   # 200
```

결과(2026-12-09, `clapsound.me`): 22번은 규칙을 지운 뒤 연결 안 됨, 8080·5432·6379 연결 안 됨, `http`는 301 → `https://clapsound.me/`, 인증서 없이 `https`는 403이고 `strict-transport-security: max-age=31536000`, 인증서(Let's Encrypt, 2027-03-08까지)를 주면 200, 브라우저에 `.p12`를 설치하고 접속하면 "시연 서버 준비 중입니다.", 서버의 `sudo certbot renew --dry-run` 성공. 8080은 서버에 듣는 것이 없어 약한 근거이고 backend 배포 뒤 다시 본다. 미검증: 팀 전용에서 폐기한 인증서, 휴대폰의 `.p12` 설치.

SSH 접속 기록(N7). **사람 단계**(`aws`·`ssh`·`ssh-allow.sh`는 사람 확인 명령이다). 이미 구성된 EC2에서 시험 접속 한 건과 비밀번호 인증 거절을 확인하고, 그 기록이 호스트와 CloudWatch에 같은 계정·출발 IP·접속·종료 시각으로 남는지 본다. 개인 식별값(계정명·IP)은 기록에 옮기지 않고 결과(같음·다름)만 적는다.

로그를 읽는 SSH 연결도 로그인 기록을 남기므로 "마지막 몇 줄"로는 시험 세션을 고를 수 없고, 종료 줄(`session closed`)에는 출발지 IP가 없어 IP로 거르면 사라진다. 그래서 로그인 줄에서 내 IP의 sshd PID를 먼저 찾고, 그 PID로 로그인·종료 줄을 함께 고른다.

```bash
backend/deploy/aws/ssh-allow.sh add <운영자 이름>                              # 22번을 지금 내 IP에만 연다(콘솔에서 '내 IP' 규칙을 더해도 된다)
ssh -o PubkeyAuthentication=no -o PreferredAuthentications=password $H true   # 비밀번호 인증은 거절(Permission denied)
date -u +%FT%TZ; ssh $H true; date -u +%FT%TZ                                 # 공개키 로그인·종료 한 번. 두 시각과 내 IP(curl -s https://checkip.amazonaws.com)를 적어 둔다
# 서버 1: 시험 시각 근처의 내 IP 로그인 줄에서 PID를 찾는다(로그를 읽는 연결도 보이므로 시각으로 시험 세션을 고른다)
ssh $H 'sudo grep "Accepted publickey" /var/log/auth.log | grep "<내 IP>" | tail -5'      # sshd[<PID>]를 적는다
# 서버 2: 그 PID의 로그인·종료 줄을 함께 본다
ssh $H 'sudo grep -F "sshd[<PID>]" /var/log/auth.log'
# CloudWatch: 같은 PID 줄을 찾는다. 시각 범위는 시험 전후로 넉넉히 잡는다
aws logs filter-log-events --profile nsu-demo --log-group-name /nsu-demo/ssh \
  --start-time <시작 epoch ms - 10분> --end-time <종료 epoch ms + 10분> --filter-pattern '"sshd[<PID>]"' --query 'events[].message' --output text
backend/deploy/aws/ssh-allow.sh remove <운영자 이름>                           # 22번을 닫는다(스크립트로 연 규칙만 지운다. 콘솔에서 더했다면 콘솔에서 그 규칙을 지운다). 밖에서 nc -z <Elastic IP> 22가 실패해야 한다
```

예상 결과: 비밀번호 인증은 `Permission denied`. 호스트와 CloudWatch 모두에서 같은 PID의 `Accepted publickey`(계정·IP)와 `session closed`가 보인다. 확인 방법: CloudWatch 에이전트에는 `timestamp_format`이 없어(`backend/deploy/ec2/cloudwatch-agent.json`) 이벤트 시각이 줄에 적힌 시각이 아니라 에이전트가 읽은 시각일 수 있다. 이벤트 시각은 검색 범위를 잡는 데만 쓰고, 호스트와 CloudWatch 로그 **메시지 본문**의 접속·종료 원래 시각이 서로 같고 위에서 적어 둔 시험 시각 안에 드는지 대조한다. 결과: **미검증**(N7 실제 대조는 첫 배포 때 석윤이 수행한다. 수신 확인은 12-09에 로그 그룹에 SSH 로그가 들어오는 것까지만 봤다).

### 7-4. 비밀값 주입(AC2)과 Redis 대체 확인(D1·D3)

- 서버에서 `sudo ls -l /run/nsu-demo/`가 `backend.env` 600 root를 보이고 `df /run`이 tmpfs다.
- 인스턴스 역할로 `aws ssm get-parameters-by-path --path /nsu-demo --query 'Parameters[].Name'`이 되고, `--path /nsu-demo-admin`은 `AccessDenied`다. 결과(2026-12-09): 환경 파일 14개, `/nsu-demo` 읽기 성공, `/nsu-demo-admin` `AccessDenied`.
- backend 문자 로캘(S5, 첫 배포 때): 서버에서 `sudo docker compose -f /opt/nsu-demo/compose.yaml run --rm --no-deps --entrypoint java backend -XshowSettings:properties -version 2>&1 | grep sun.jnu.encoding`이 `UTF-8`이다.
- 저장소 검사: `git ls-files | grep -E '(^|/)\.env$|\.p12$|\.key$'`는 비어야 한다. `git grep -nE '(PASSWORD|SECRET|TOKEN|KEY)=[^$ ]{8,}'`는 비밀이 아닌 일치가 나온다. 일치한 줄을 하나씩 읽고 값이 실제 비밀이 아닌지 판단한다(결과 2026-12-09: 3줄, 모두 비밀 아님 — `backend/README.md`의 `비밀번호` 자리 표시, `restart-marker-watch.sh`의 공개 키 이름 `MARKER_KEY="ops:restart-marker"`, `admin_operator_keys.md`의 키를 만드는 명령). 이미지·로그 검사는 NSU-152 첫 배포 때 한다.
- ADR 02 "대체 확인" 1~4: `describe-cache-parameters`(`noeviction`·`50`), `describe-cache-clusters`(`SnapshotRetentionLimit` 0), 서버에서 아래 `rcli INFO memory`(`maxmemory` 약 256MiB)·`rcli INFO persistence`(`aof_enabled:0`), `reboot-cache-cluster` 뒤 확인 키 없음, 비밀번호 없는 `PING`이 `NOAUTH`. 5번(감시 시험)은 NSU-152 첫 배포 때.
- 결과(2026-12-09): `PONG`, `maxmemory` 256.00M, `noeviction`, `aof_enabled:0`, 비밀번호 없이 `NOAUTH`, 콘솔에서 노드 재부팅 뒤 시험 키가 없다(`EXISTS`=0). 미확인: `describe-cache-parameters`·`describe-cache-clusters`로 한 조회(위 `INFO` 값이 같은 설정을 보여 준다).

비밀번호를 명령에 쓰지 않고 환경 파일에서 읽어 붙는 방법(서버, root 셸):

```bash
sudo -i
rcli() { REDISCLI_AUTH="$(grep -m1 '^SPRING_DATA_REDIS_PASSWORD=' /run/nsu-demo/backend.env | cut -d= -f2-)" \
  redis-cli --tls -h "$(grep -m1 '^REDIS_HOST=' /run/nsu-demo/backend.env | cut -d= -f2-)" --no-auth-warning "$@"; }
rcli INFO memory
redis-cli --tls -h "$(grep -m1 '^REDIS_HOST=' /run/nsu-demo/backend.env | cut -d= -f2-)" PING   # NOAUTH
```

### 7-5. 백업 복구(AC4, 한 번만)

먼저 `export AWS_PROFILE=nsu-demo AWS_REGION=ap-northeast-2`로 이전 단계와 같은 프로필·서울 리전을 쓴다(없으면 기본 프로필이나 다른 계정에서 실행될 수 있다).

1. `aws rds create-db-snapshot --db-instance-identifier nsu-demo-db --db-snapshot-identifier nsu-demo-restore-test` 뒤 `aws rds wait db-snapshot-available --db-snapshot-identifier nsu-demo-restore-test`(스냅샷이 `available`이 되기 전에는 복원할 수 없다)
2. `aws rds restore-db-instance-from-db-snapshot --db-instance-identifier nsu-demo-db-restore --db-snapshot-identifier nsu-demo-restore-test --db-instance-class db.t4g.micro --db-subnet-group-name nsu-demo-db-subnets --vpc-security-group-ids <db 보안 그룹> --no-publicly-accessible --tags Key=Project,Value=nsu-demo`
3. `available`이 되면 서버에서 복원본 주소로 `psql`을 붙여 표 수를 원본과 비교한다(환경 파일의 `POSTGRES_HOST`를 잠깐 바꾼 사본으로 `NSU_ENV_FILE`을 주어 `psql.sh`를 돌린다).
4. 바로 지운다: `aws rds delete-db-instance --db-instance-identifier nsu-demo-db-restore --skip-final-snapshot --delete-automated-backups`, `aws rds delete-db-snapshot --db-snapshot-identifier nsu-demo-restore-test`.
5. 걸린 시간과 결과를 적는다.

결과(2026-12-09, 콘솔로 진행): 원본에 시험 표 `restore_check`(1행)를 만들고 수동 스냅샷 → 복원본 `nsu-demo-db-restore`(db.t4g.micro, 사설, 단일 AZ)를 만들어 서버에서 `POSTGRES_HOST`만 바꾼 환경 파일 사본으로 `psql.sh`를 돌렸다. 복원본과 원본 모두 `count`=1. 확인 뒤 복원본·수동 스냅샷·시험 표를 지웠다. 걸린 시간은 기록하지 못했다.

주의: 콘솔로 복원하면 **보안 그룹이 `default`로 붙는다.** `nsu-demo-db`로 바꾸고(수정 → 즉시 적용) 나서야 서버가 접속한다. 복원본이 만든 자동 스냅샷(`rds:nsu-demo-db-restore-…`)은 인스턴스를 지운 뒤에도 잠시 남을 수 있어 조회로 확인하고 남으면 지운다. 시험 표는 Flyway가 빈 DB로 보도록 시험 뒤 지운다.

게시판이 있는 서버를 복원본으로 다시 열 때는 그 전에 [runbook board_post_takedown](./board_post_takedown.md)의 "백업에서 복원한 뒤"로 삭제·정정한 게시글을 다시 적용한다. 복원 기준점 뒤에 지우거나 고친 글이 이전 내용으로 돌아오기 때문이다.

## ⑧ 정리

| 때 | 명령 | 남는 것 |
|---|---|---|
| 크레딧을 아낄 때 | `backend/deploy/aws/teardown.sh compute` | 네트워크, S3, Parameter Store, IAM, 로그 그룹 |
| 환경 종료(초기화 runbook 1~6단계 뒤) | `backend/deploy/aws/teardown.sh all` | Route 53 호스팅 영역·도메인, Identity Center 사용자, Budgets(콘솔에서) |

- `compute`는 DB를 지우고 S3는 남기므로 업로드 파일이 DB 기록 없이 남는다. 시연 데이터를 다시 쓰지 않을 때는 먼저 [초기화 runbook](./demo_reset.md)의 3단계(S3 객체)와 3-1단계(AI 서버 데이터)를 한다.
- `all`은 S3 버킷이 비어 있지 않으면 멈춘다. 객체 삭제는 [초기화 runbook](./demo_reset.md) 3단계가 확인과 함께 한다.
- 두 명령 모두 Route 53의 A 레코드가 지울 Elastic IP를 가리키면 아무것도 지우기 전에 멈춘다. 주소가 반납돼 다른 곳에 재할당되면 도메인이 남의 서버를 가리키기 때문이다. **먼저 콘솔에서 서비스 도메인의 A 레코드를 지운 뒤** 실행한다(인증서 갱신용 TXT 레코드는 상관없다). 서버를 잠시만 끄고 같은 주소를 계속 쓰려면 `teardown.sh`가 아니라 콘솔에서 인스턴스만 중지한다.
- 두 명령 모두 지울 목록(Project 태그가 있는 리소스, 수동 스냅샷, `all`이면 S3 버킷과 IAM 정책)을 보여 주고 `nsu-demo compute` 또는 `nsu-demo all`을 입력받는다. 이름만 같고 `Project` 태그가 없는 S3 버킷과 IAM 정책은 지우지 않는다(정책은 역할에서 떼기만 한다. 필요하면 콘솔에서 지운다). 콘솔로 만든 버킷·정책에는 `Project=nsu-demo` 태그가 있어야 지워진다.
- 삭제 중에 멈췄다면(대기 시간 초과 등) 같은 명령을 다시 실행하면 된다. 이미 지우는 중인 RDS·Valkey는 삭제를 다시 요청하지 않고 끝나기를 기다린다.
- 끝나면 태그 편집기에서 `Project=nsu-demo`를 찾고, 다음 날 Cost Explorer에서 그날 비용을 본다(ADR 02 종료 순서 4번).

## ⑨ backend 배포·롤백·확인 (NSU-152)

### 9-1. 이미지와 커밋의 대응(AC1)

- main에 병합되면 `.github/workflows/backend-image.yml`이 `backend/Dockerfile`로 이미지를 만들고 Trivy로 검사한 뒤 `ghcr.io/nsucapstoneteam/nsu-capstone-backend:sha-<커밋 7자>`와 `latest`로 올린다. 서버는 `sha-` 태그만 쓴다(`latest`는 배포 스크립트가 거절한다). 이미지를 올리는 워크플로는 전체 시험(ci.yml의 `backend-test`)을 기다리지 않으므로, 배포할 커밋은 그 커밋의 `backend-test`가 통과했는지 GitHub에서 먼저 본다. Trivy는 수정 버전이 있는 HIGH·CRITICAL이 있으면 push를 막는다(ADR-006 채택 변경). 막히면 의존성을 패치 수준으로 올린다(처음에는 Spring Boot 4.1.1→4.1.3 올림이 그렇게 했다). OS 패키지가 걸리면 Dockerfile의 `apt-get upgrade` 줄이 보통 해결한다.
- 이미지에는 전체 커밋이 라벨 `org.opencontainers.image.revision`으로 찍힌다. 배포 스크립트가 태그와 이 라벨을 맞춰 보고, 맞지 않으면 아무것도 바꾸지 않는다.
- **사람 단계(처음 한 번):** 첫 push 뒤 GitHub 조직의 Packages에서 `nsu-capstone-backend`를 public으로 바꾼다(ADR-006 §0, 서버가 인증 정보 없이 받는다). 확인: 로그아웃한 곳에서 `docker pull ghcr.io/nsucapstoneteam/nsu-capstone-backend:sha-<커밋>`이 된다.

### 9-2. 남은 비밀값과 넣지 않을 값

⑤의 값 외에 backend가 기본값 없이 요구하는 값을 넣는다(`write-env.sh`가 아래 이름이 하나라도 없으면 환경 파일을 만들지 않는다). 형식은 [backend README](../../backend/README.md)와 [배포 요구사항 §2.4](./demo_deployment.md)를 따른다.

```bash
backend/deploy/aws/put-secret.sh IDENTITY_VERIFICATION_PROVIDER   # PORTONE_TEST (S2)
backend/deploy/aws/put-secret.sh PORTONE_API_SECRET
backend/deploy/aws/put-secret.sh PORTONE_STORE_ID
backend/deploy/aws/put-secret.sh PORTONE_CHANNEL_KEY
backend/deploy/aws/put-secret.sh PORTONE_TEST_CHANNEL_PG_PROVIDER
backend/deploy/aws/put-secret.sh PORTONE_TEST_CHANNEL_PG_MERCHANT_ID
backend/deploy/aws/put-secret.sh SIGNUP_REQUIRED_TERMS            # 배포 커밋의 signup-terms.js와 같은 id:버전 네 쌍(S4)
backend/deploy/aws/put-secret.sh SIGNUP_VERIFICATION_HMAC_SECRET  # 32자 이상 무작위
```

- 메일·문자 발송(`RESEND_ENABLED`·`RESEND_API_KEY`·`RESEND_FROM_EMAIL`, `SOLAPI_ENABLED`·`SOLAPI_API_KEY`·`SOLAPI_API_SECRET`·`SOLAPI_FROM_NUMBER`)은 [Redis를 켜는 절차](./demo_deployment.md)를 끝낸 뒤 넣는다. 기본값이 꺼짐이라 그 전에는 넣지 않아도 서버가 뜬다(인증 코드 발송은 `503`).
- 이미 compose가 고정하는 값은 Parameter Store에 넣지 않는다: `APP_ENVIRONMENT`, `SPRING_PROFILES_ACTIVE`, `SPRINGDOC_API_DOCS_ENABLED`, `SERVER_FORWARD_HEADERS_STRATEGY`, `LC_ALL`(compose의 `environment`가 환경 파일보다 우선한다).
- **넣지 않을 값:** `SPRING_FLYWAY_URL`·`SPRING_FLYWAY_USER`(S11, 마이그레이션은 앱 연결로 돈다), `JAVA_TOOL_OPTIONS`·`JDK_JAVA_OPTIONS`·`LOG_*`·`LOGGING_(STRUCTURED_FORMAT_CONSOLE|FILE_NAME|FILE_PATH|CONFIG)`·`NSU_LOGGING_LOCAL_MODE`·`SPRING_APPLICATION_JSON`·`DEBUG`·`TRACE`(L4, logging ADR Decision 9. `com.nsu.capstone` 밖 로거의 `LOGGING_LEVEL_*`(`LOGGING_LEVEL_ROOT` 포함)도 넣지 않는다. 앱 패키지 레벨 `LOGGING_LEVEL_COM_NSU_CAPSTONE*`는 ADR이 허용하므로 둘 수 있다), `APP_SCHEDULING_ENABLED`(S8), `notify-active`를 켜는 값(T42). `write-env.sh`가 이 이름이 Parameter Store에 있으면 환경 파일을 만들지 않고 이름만 알린다. 만든 파일을 사람이 한 번 더 이름만 세어 본다(값은 나오지 않는다). 결과는 0이어야 한다.

```bash
sudo cut -d= -f1 /run/nsu-demo/backend.env | grep -c -E '^(SPRING_FLYWAY_(URL|USER)|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|LOG_[A-Z_]*|LOGGING_(STRUCTURED_FORMAT_CONSOLE|FILE_NAME|FILE_PATH|CONFIG)|NSU_LOGGING_LOCAL_MODE|SPRING_APPLICATION_JSON|DEBUG|TRACE|APP_SCHEDULING_ENABLED|.*NOTIFY.?ACTIVE.*)$'
sudo cut -d= -f1 /run/nsu-demo/backend.env | grep -E '^LOGGING_LEVEL_' | grep -c -v -E '^LOGGING_LEVEL_COM_NSU_CAPSTONE(_|$)'   # 0
```

### 9-3. DB가 바뀌는 배포(AC4)

마이그레이션(Flyway)은 backend가 시작할 때 앱 연결로 돈다. 새 이미지가 마이그레이션을 더하는지는 배포 전에 운영자 PC에서 본다.

```bash
git diff --name-only <지금 배포한 커밋> <새 커밋> -- backend/src/main/resources/db/migration
```

- **스냅샷은 필수다.** RDS 자동 백업은 1일뿐이라(⑥ 실제 구성), 위 명령에 파일이 나오면, 그리고 첫 배포(빈 DB)와 시드 전에는 수동 스냅샷을 만든다. `aws rds create-db-snapshot --db-snapshot-identifier nsu-demo-pre-<태그> --db-instance-identifier nsu-demo-db` 뒤 `aws rds wait db-snapshot-available --db-snapshot-identifier nsu-demo-pre-<태그>`(사람 단계). 만든 스냅샷은 보관한 뒤 시연이 끝나면 지운다.
- **롤백 가능한 변경:** 표·컬럼을 더하거나 NULL을 허용하는 컬럼을 더하는 등 옛 이미지가 그대로 도는 변경. 이때는 이미지만 직전 태그로 되돌린다(9-4).
- **이미지만 되돌리면 안 되는 변경:** 표·컬럼 삭제나 이름 변경, 제약 강화, 데이터 변환. 되돌리려면 스냅샷으로 복원하고(7-5의 절차와 보안 그룹 주의) `POSTGRES_HOST`를 새 인스턴스로 바꾼 뒤 직전 태그를 배포한다. 사람이 승인한 뒤에만 한다.
- **본문 해시에 선택 필드를 더한 배포(NSU-121, NSU-191, NSU-257)는 그 이전 태그로 되돌리지 않는다. 문제가 생기면 고쳐서 앞으로 배포한다.** 되돌리면 선택 필드 값이 조용히 사라지고 같은 멱등 키로 다시 등록하면 422가 된다(ADR event_management/05 R5, 08 결정 7, NSU-257 ADR 09 결정 5).
- **확인하지 못한 것:** DB에 이미지보다 새 마이그레이션이 이미 적용돼 있을 때 옛 이미지가 시작하는지(Flyway가 이를 허용하는지)는 실행하지 않았다. 9-5의 롤백 시험에서 처음으로 본다.

### 9-4. 배포와 롤백

스크립트·설정이 바뀌었으면 바뀐 파일만 올린다(6-3을 다시 돌리지 않는다). 운영자 PC에서:

```bash
ssh $H 'mkdir -p /tmp/nsu-demo-upload'
scp backend/deploy/compose.yaml backend/deploy/nginx/demo.conf.template backend/deploy/nginx/forwarded-headers.conf \
  backend/deploy/ec2/deploy-backend.sh backend/deploy/ec2/write-env.sh $H:/tmp/nsu-demo-upload/
ssh $H 'cd /tmp/nsu-demo-upload && sudo cp compose.yaml /opt/nsu-demo/ && sudo cp demo.conf.template forwarded-headers.conf /opt/nsu-demo/nginx/ \
  && sudo install -m 755 deploy-backend.sh write-env.sh /opt/nsu-demo/bin/ && rm -rf /tmp/nsu-demo-upload'
```

이 목록에 없는 파일(`certbot-deploy-hook.sh`, `nginx/access/*.conf`, `set-access-stage.sh` 등)이 바뀌었으면 같은 방식으로 그 파일만 더한다(스크립트는 `install -m 755 … /opt/nsu-demo/bin/`, 설정은 `cp`).

서버에서:

```bash
sudo /opt/nsu-demo/bin/write-env.sh                           # 재부팅했거나 값을 바꾼 뒤
# 롤백 경계 태그(NSU-121·191·257을 처음 담는 태그)를 배포하기 전이면 아래 '롤백 경계 기록'을 먼저 한다
sudo /opt/nsu-demo/bin/deploy-backend.sh sha-<커밋 7자>        # 배포
```

기대 출력의 마지막 줄: `<UTC 시각> tag=sha-… revision=<40자 커밋> previous=sha-… health=200 api-docs=404 api=401`. 같은 줄이 `/opt/nsu-demo/deploy.log`에 남는다(AC2의 서버 쪽 기록). 이 줄은 `/actuator/health` 200, `/v3/api-docs` 404(N8), 로그인 없는 API 401을 backend 포트(`127.0.0.1:8080`)로 직접 확인한 결과다.

- **롤백**은 같은 명령에 확인을 통과한 마지막 태그를 준다: `sudo /opt/nsu-demo/bin/deploy-backend.sh <통과한 태그>`. 그 태그는 `/opt/nsu-demo/.env`의 `NSU_BACKEND_LAST_GOOD_TAG`(지금 태그와 같으면 `NSU_BACKEND_PREVIOUS_TAG`)에 있고 실패 때 출력되는 안내와 성공 줄의 `previous=`도 같은 값이다(롤백 경계 기록이 있으면 `.env` 값이 아니라 출력된 안내와 `previous=`를 따른다). 배포가 연속으로 실패해도 실패한 태그로는 갱신되지 않는다. NSU-167(회원 탈퇴)이 없는 이미지로 되돌릴 때는 조건 없이 서명 키를 새 값으로 바꾸고, 같은 재시작에서 그 이미지를 올린다(올릴 태그는 위 규칙으로 정한 것이다. 롤백 경계 기록이 있으면 출력된 안내와 `previous=`가 `없음`일 때 되돌릴 곳이 없으므로 이 절차도 하지 않고 고쳐서 앞으로 배포한다). 탈퇴한 계정을 401로 막는 필터가 그 이미지에 없어서, 키를 두면 탈퇴한 계정의 기존 토큰이 다시 통과한다. 토큰 수명이 지났는지 기다리거나 마지막 탈퇴 시각을 따로 확인하는 방식은 쓰지 않는다. 서명 키를 바꾸면 이전 토큰이 모두 거절되어 회원이 다시 로그인한다. 키 교체 절차는 [demo_reset.md](./demo_reset.md)의 "창구로 받은 탈퇴 요청" 2단계에서 서명 키를 새 값으로 바꾸는 부분과 같다.
- **롤백 경계 기록:** 위 배포(NSU-121·191·257)를 서버에 처음 올리는 태그를 **배포하기 전에** `/opt/nsu-demo/.env`에 적는다(새 `deploy-backend.sh`를 올린 뒤, 그 태그를 배포하는 명령보다 먼저). 셋 중 가장 나중 배포의 첫 태그를 쓴다(NSU-257을 담은 첫 태그가 정해지면 그 태그로 바꾼다). 롤백 대상이 그 태그보다 앞이면 롤백 대상으로 쓰지 않고 성공 줄 `previous=`에도 적지 않는다(`없음`). 앞으로 이전 이미지가 새 데이터를 지키지 못하는 배포가 또 생기면, 그 변경을 처음 담은 태그를 배포하기 전에 `NSU_BACKEND_BOUNDARY_TAG`를 그 태그로 바꾼다(NSU-121·191·257은 그 예다).

  ```bash
  # 이미 줄이 있으면 새로 더하지 않고 그 줄을 고친다
  sudo grep -q '^NSU_BACKEND_BOUNDARY_TAG=' /opt/nsu-demo/.env && sudo sed -i 's/^NSU_BACKEND_BOUNDARY_TAG=.*/NSU_BACKEND_BOUNDARY_TAG=sha-<경계 태그>/' /opt/nsu-demo/.env \
    || echo 'NSU_BACKEND_BOUNDARY_TAG=sha-<경계 태그>' | sudo tee -a /opt/nsu-demo/.env
  sudo grep '^NSU_BACKEND_BOUNDARY_TAG=' /opt/nsu-demo/.env   # 정확히 한 줄이어야 한다
  ```

  이 값이 있으면 `deploy-backend.sh`는 `deploy.log`의 기록 순서로 경계 이전 태그를 되돌릴 곳으로 내지 않는다(실패 안내와 성공 줄 `previous=`가 `없음`이 되고 '고쳐서 앞으로 배포' 안내가 나온다). 경계 태그를 처음 배포하려는 순간 `deploy.log`에 `boundary-pre`(그때의 통과 태그)와 `boundary-start` 줄이 남아, 그 배포가 health에서 실패해도 경계에 닿은 것으로 보고 로그 이력이 없던 서버의 기존 태그도 경계 이전으로 기억한다. 경계 이전에 배포된 태그는 경계 뒤에 다시 배포해도 되돌릴 곳으로 나오지 않는다. 경계 태그가 `deploy.log`에 없고 배포하는 중도 아니면(예: 경계 태그의 첫 이미지 받기가 실패한 뒤 수정 태그를 배포) 후보가 경계 이전인지 확인할 수 없어 되돌릴 곳을 내지 않는다. 이 경우 수정 태그 C를 처음 배포하기 전에 `NSU_BACKEND_BOUNDARY_TAG`를 C로 바꾸고 위 확인 명령으로 한 줄인지 본다. C를 B 설정 그대로 먼저 배포한 뒤 바꾸면 그 전 성공 태그가 경계 이전으로 기록되지 않아 되돌릴 곳으로 다시 나올 수 있다. 키 줄이 있는데 값이 비었거나 `sha-<커밋>` 형식이 아니면 스크립트가 배포 전에 멈추므로(아무것도 바꾸지 않는다) 위 확인 명령으로 값을 본다. 키 이름을 틀리면 키가 없는 것과 같아 보호가 꺼지므로 확인 명령의 출력이 한 줄인지 본다.

  이 판정은 `deploy.log`의 기록에만 기댄다. 그래서 (1) 경계 뒤에는 이 서버의 `deploy.log`에 없는 옛 커밋의 태그를 새로 배포하지 않는다(기록이 없는 태그는 경계 이전인지 알 수 없어 다음 배포에서 되돌릴 곳으로 나올 수 있다). (2) `deploy.log`를 지우거나 비우지 않는다(비운 뒤 경계 태그를 다시 배포하면 그때의 통과 태그가 경계 이전으로 기록된다).
- **환경 값을 바꾼 재시작**은 인수 없이 부른다(`restart`는 바뀐 값을 읽지 않는다). 같은 확인이 돈다.
- **health가 실패하면** 스크립트가 자동으로 되돌리지 않는다(ADR 02). 루트 health는 DB·Redis를 포함하므로 먼저 Redis와 RDS가 정상인지 본다(`status.sh`, 7-4의 Redis 확인). 둘 다 정상이고 이번 이미지가 원인일 때만 롤백한다. 컨테이너는 health로 자동 재시작하지 않는다(재시작 정책은 프로세스 종료에만 반응한다).
- **503이 잦으면(#381)** RDS `max_connections`가 78이다. `SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT=30000`을 `put-secret.sh --overwrite`로 넣고 `write-env.sh` 뒤 인수 없는 `deploy-backend.sh`로 backend만 다시 만든다.
- 값이 한 곳에서만 쓰이므로 이 스크립트는 `nginx`를 다시 만들지 않는다. nginx 설정을 바꾸면 `sudo docker compose -f /opt/nsu-demo/compose.yaml up -d --no-deps --force-recreate nginx`를 따로 한다.

### 9-5. 배포 직후 확인(사람 단계, 결과는 NSU-152 PR에 적는다)

```bash
sudo docker compose -f /opt/nsu-demo/compose.yaml ps backend                               # running
sudo docker exec nsu-demo-backend-1 java -XshowSettings:properties -version 2>&1 | grep -E 'sun.jnu.encoding|file.encoding '   # 둘 다 UTF-8
sudo docker compose -f /opt/nsu-demo/compose.yaml logs backend | grep -c '로그 보호 장치 확인 완료'  # 1 이상(L4)
sudo docker inspect nsu-demo-backend-1 --format '{{.HostConfig.LogConfig.Config}}'          # max-size·max-file(L5)
sudo docker inspect nsu-demo-backend-1 --format '{{range .Config.Env}}{{println .}}{{end}}' | cut -d= -f1 | grep -c -E '^(JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|LOG_[A-Z_]*|LOGGING_(STRUCTURED_FORMAT_CONSOLE|FILE_NAME|FILE_PATH|CONFIG)|NSU_LOGGING_LOCAL_MODE|SPRING_APPLICATION_JSON|DEBUG|TRACE)$'   # 0
sudo docker inspect nsu-demo-backend-1 --format '{{range .Config.Env}}{{println .}}{{end}}' | cut -d= -f1 | grep -E '^LOGGING_LEVEL_' | grep -c -v -E '^LOGGING_LEVEL_COM_NSU_CAPSTONE(_|$)'   # 0
sudo ss -ltn 'sport = :8080'                                                                  # 로컬 주소가 127.0.0.1:8080뿐
nc -vz -w 5 <Elastic IP> 8080                                                                # 운영자 PC에서: 시간 초과
sudo docker history --no-trunc ghcr.io/nsucapstoneteam/nsu-capstone-backend:sha-<커밋> | grep -c -i -E 'password|secret|token'   # 기반 이미지의 공개 키 줄 외에는 없다(0이 아니면 줄을 본다)
```

- 8080의 강한 근거는 세 가지가 함께 맞는 것이다: 서버에서 backend가 그 포트에 듣고(배포 스크립트의 health 200), 듣는 주소가 `127.0.0.1`뿐이고(`ss`), 밖에서는 닿지 않는다(`nc`). 보안 그룹만 막은 것이 아니라 host 쪽 게시 범위도 좁다는 뜻이다. 7-3의 "듣는 것이 없어 약한 근거"는 이것으로 대체한다.
- **롤백 시험(AC3):** main에 병합된 서로 다른 두 커밋의 이미지가 생긴 뒤, 새 태그 → 직전 태그 → 새 태그 순으로 `deploy-backend.sh`를 부르고 각 마지막 줄을 기록한다. DB를 바꾸는 커밋이 낀 쌍으로도 한 번 해 본다(9-3의 확인하지 못한 것). 태그 쌍은 9-4의 롤백 경계(`NSU_BACKEND_BOUNDARY_TAG`)를 넘지 않게 고른다. 새 태그와 직전 태그가 모두 경계 태그 이후여야 한다.

| 때 | 태그 | 확인 줄(`deploy.log`) | 결과 |
|---|---|---|---|
| 첫 배포 | | | |
| 롤백 | | | |
| 다시 배포 | | | |

### 9-6. 화면 배포와 nginx 확인

화면은 배포하는 커밋에서 운영자 PC가 서버 모드로 빌드해 `nginx/html`에 올린다(F1). 이미지에 넣지 않는다(ADR-006 밖, 이후 과제).

```bash
# 운영자 PC, 배포한 커밋을 체크아웃한 저장소에서 (Node 24)
cd frontend && npm ci && VITE_AUTH_API=server npm run build   # 값을 npm run build 앞에 둔다. 깨끗한 checkout에서 빌드한다(.env.local의 개발 값이 섞이지 않게)
ssh $H 'rm -rf /tmp/nsu-demo-dist' && scp -r dist $H:/tmp/nsu-demo-dist
# 서버: 자산을 먼저, index.html을 마지막에 둔다(옛 index가 없어진 자산을 가리키는 시간을 줄인다). html 폴더를 통째로 바꾸지 않는다
ssh $H 'cd /tmp/nsu-demo-dist && for f in $(ls | grep -v "^index.html$"); do sudo cp -r "$f" /opt/nsu-demo/nginx/html/; done \
  && sudo cp index.html /opt/nsu-demo/nginx/html/ && sudo chmod -R a+rX /opt/nsu-demo/nginx/html && rm -rf /tmp/nsu-demo-dist'
```

- 서버 모드로 빌드됐는지는 번들의 문자열로 가려내지 못한다(체험 모드 번들에도 같은 API 경로 문자열이 있다). 배포 뒤 브라우저에서 가입 화면에 체험 모드 안내가 없는 것으로 본다(F1, `sign-up-flow.jsx`가 체험 모드에서만 안내를 보인다).
- 같은 출처라 화면은 `/api/...`를 상대 경로로 부른다. 글꼴은 번들(`@fontsource`)에 들어 있어 외부 글꼴 서버를 부르지 않는다(F4, 브라우저 개발자 도구의 Network에서 외부 요청이 없는지 본다).
- 옛 해시 파일이 `assets`에 쌓인다. 시연 기간에는 두고 초기화 때 비운다.
- nginx 설정이 바뀌었으면 `demo.conf.template`·`forwarded-headers.conf`를 9-4의 명령으로 올리고 `sudo docker compose -f /opt/nsu-demo/compose.yaml up -d --no-deps --force-recreate nginx`로 다시 만든다(템플릿은 시작할 때만 읽는다). backend 없이도 nginx는 시작한다(`/api`는 502).

nginx 확인(사람 단계, 팀 인증서가 있는 운영자 PC에서. 결과는 NSU-152 PR에 적는다). `D=<도메인>`(위의 `H`는 ssh 대상이라 따로 둔다), `C=(--cert ~/.nsu-demo-ca/issued/<이름>/client.crt --key ~/.nsu-demo-ca/issued/<이름>/client.key)`로 둔다.

| 요구 | 명령 | 기대 |
|---|---|---|
| N8 | `for p in /v3/api-docs /v3/api-docs.yaml /scalar /scalar/scalar.js /actuator/health; do curl -s -o /dev/null -w "$p %{http_code}\n" "${C[@]}" https://$D$p; done` | 모두 404 |
| N2 알 수 없는 Host | ① `curl -sk -o /dev/null -w '%{http_code}\n' --resolve evil.test:443:<Elastic IP> https://evil.test/` ② 먼저 `curl -s -o /dev/null -w '%{http_code}\n' "${C[@]}" --resolve $D:443:<Elastic IP> https://$D/`, 이어서 같은 명령에 `-H 'Host: evil.test'`만 더한다(정상 SNI로 TLS를 맺고 Host만 바꾼다) | ① `000`(핸드셰이크 거절). ② 첫 응답은 정상 Host의 `200`, 둘째는 `421`. 둘이 다르면 서버가 정상 SNI를 받은 뒤 잘못된 Host를 거절한 것이다 |
| N2 전달 헤더 | `sudo docker exec nsu-demo-nginx-1 nginx -T 2>/dev/null \| grep -c forwarded-headers.conf` | 1 이상. 위조 헤더가 덮어써지는 것은 `nginx-proxy-test.sh`(가짜 upstream)가 보이고, 서버에서는 서로 다른 IP의 한도 분리를 README "프록시 IP 신뢰 경계"의 방법으로 본다 |
| N4 업로드 | `head -c 36700160 /dev/zero > /tmp/35m.bin; head -c 39845888 /dev/zero > /tmp/38m.bin;` 토큰 없이 `curl -s -o /dev/null -w '%{http_code}\n' "${C[@]}" -H 'Content-Type: multipart/form-data; boundary=x' -X POST --data-binary @/tmp/35m.bin https://$D/api/v1/me/music`, 같은 방식으로 `PUT .../api/v1/me/music/<id>/copyright-registration`, 그리고 38MiB | 35MiB는 앱의 JSON `401`(nginx를 지나 앱의 `max-swallow-size`까지 통과), 38MiB는 nginx `413`(HTML). `Content-Type`을 multipart로 두는 이유: 그렇지 않으면 앱의 본문 필터(64KiB)가 인증보다 먼저 JSON `413`을 낸다. 이 `401`은 코드를 읽고 정한 기대값이고 실제 앱으로는 확인하지 못했다. 다르면 `-D -`로 응답 머리글(`X-Request-Id` 유무)을 보고 어느 쪽이 답했는지 가린다 |
| N4 | `head -c 2097152 /dev/zero > /tmp/2m.bin; curl -s -o /dev/null -w '%{http_code}\n' "${C[@]}" -X POST --data-binary @/tmp/2m.bin https://$D/api/v1/auth/login` | 413(nginx) |
| HSTS | `curl -sI "${C[@]}" https://$D/api/v1/auth/login \| grep -ci strict-transport-security` | 1(`max-age=31536000`, `includeSubDomains` 없음) |
| L2 | 위 요청 뒤 `sudo docker logs --tail 5 nsu-demo-nginx-1` | `시각 메서드 경로 상태 upstream상태 처리시간 요청ID` 한 줄, 쿼리·Referer 없음 |
| L3 | `curl -s -o /dev/null "${C[@]}" "https://$D/api/v1/auth/oauth/callback/google?code=FAKE-CODE&state=FAKE-STATE"`, `curl -s -o /dev/null "${C[@]}" "https://$D/events/1?code=FAKE-CODE"`, 그리고 `sudo docker compose -f /opt/nsu-demo/compose.yaml stop backend` 뒤 같은 콜백 요청(502 또는 504), `deploy-backend.sh`(인수 없이)로 되살린 뒤 `sudo docker logs nsu-demo-nginx-1 2>&1 \| grep -c FAKE-` | 0 |
| F1·F2 | 브라우저(팀 인증서)로 `https://$D/` 를 열고 로그인 화면이 보이는지, `/events/1` 같은 모르는 경로에서 새로 고침해도 화면이 나오는지 | 화면 표시, `Referrer-Policy: no-referrer` 응답 헤더 |

- L3의 나머지 공개 전 시나리오(logging ADR Decision 9)는 같은 `FAKE-` 코드로 하나씩 확인하고, 마지막에 `sudo docker logs nsu-demo-nginx-1 2>&1 | grep -c FAKE-`(접근·오류 로그 전체)가 0인지 본다. 공개 전 격리된 검증 환경(팀 인증서만 통과)에서 하고 결과를 결과 칸에 적는다. 각 시나리오는 실제로 그 실패가 일어났다는 기준도 함께 적는다.
  - ① upstream 소켓 생성 실패: 콜백 location은 `error_log /dev/null`이라 이 실패는 nginx 오류 로그에 남지 않는다. 로그 설정과 독립적인 근거로 입증한다. 검증용 nginx 컨테이너를 낮은 `--ulimit nofile`과 `--cap-add SYS_PTRACE`로 띄우고, 컨테이너 안에서 `strace -f -e trace=socket -p <worker pid>`(필요하면 `strace` 설치)를 켠 채 콜백 요청을 보낸다. 기대 응답은 500이다(nginx 1.30.8은 upstream `socket()` 실패를 오류로 반환해 500으로 처리한다. 502는 연결 실패 때의 응답이라 이 시나리오의 기대값이 아니다). 근거는 같은 요청 시간대에 찍힌 `socket(AF_INET 또는 AF_INET6, SOCK_STREAM, ...) = -1 EMFILE`(또는 `ENFILE`) 줄이다. 이름 해석(resolver)은 `SOCK_DGRAM`(UDP) 소켓을 쓰므로 `SOCK_DGRAM` 실패 줄은 이 근거가 아니다. 응답 코드만으로는 단순 upstream 연결 실패와 구분되지 않는다. nginx가 아예 뜨지 않거나 클라이언트 수락이 실패하는 경우는 이 시나리오가 아니다.
  - ② 화면 자산 읽기 실패: 없는 자산 URL은 `try_files` 때문에 `index.html`로 폴백해 200이 될 수 있어 입증이 안 된다. 검증용 컨테이너에서 실제 자산 파일(`/assets/<해시>.js`) 권한을 빼고 `?code=FAKE-CODE`로 요청해 5xx(또는 403)가 나오는지 본다.
  - ③ SPA 폴백 파일 읽기 실패: 같은 방식으로 `index.html` 권한을 빼고 `/events/1?code=FAKE-CODE`가 5xx(또는 403)인지 본다.
  ①~③ 모두 요청 전후의 `docker logs`(접근·오류 로그 전체, `2>&1`)를 같은 요청 기준으로 나란히 비교해 새로 생긴 줄에 `FAKE-`가 없는지 본다(총 0건). 공개 전(12-12 09:00 전)에 실행하고 실행 날짜·시나리오별 결과(상태 코드, `strace` 줄, `FAKE-` 건수)를 NSU-152 기록에 남긴다. 12-10 첫 배포의 조건은 아니다.
  로컬 시험(`nginx-proxy-test.sh`)이 다루는 것은 OAuth 콜백·화면 location의 502·504와 가짜 `code`가 로그에 없는 것뿐이다. 위 ①~③은 로컬 시험에 없고 이 절차로만 확인한다. 서버 모드 화면에는 OAuth 결과 화면이 없어(N3) 결과 코드 화면은 화면 경로의 가짜 `code`로 대신한다.
- 폐기한 인증서가 400을 받는지와 휴대폰의 `.p12` 설치는 NSU-151이 첫 배포 때 확인하기로 남긴 것이다: `team-ca.sh revoke <이름>` 뒤 CRL을 올리고(6-3) 그 기기로 `https://$D/`가 `400`인지, 새 이름으로 발급해 휴대폰에 설치한 `.p12`로 화면이 열리는지 본다.

## 로컬 시험

AWS 없이 Docker로 돌린다. 실행한 결과는 NSU-151 PR에 적는다.

macOS(Homebrew)에서만 필요한 준비(시험 명령 앞에 한다). 시험 스크립트는 `CURL`·`OPENSSL`이 없으면 PATH의 `curl`·`openssl`을 쓰는데, macOS 기본 curl은 PEM 클라이언트 인증서를 못 쓸 수 있어(`nginx-access-test.sh` 머리 주석) OpenSSL 기반 curl이 필요하고, 기본 `openssl`이 맞지 않으면 Homebrew의 것을 지정한다. `restart-marker-watch.sh`는 호스트에서 `timeout`을 쓰므로 `timeout`이 없는 호스트(macOS 기본)에서는 GNU `timeout`이 PATH에 있어야 한다. 없으면 Redis 조회가 종료 코드 127로 실패해 "backend 멈춤"·"알림" 검사가 Redis 장애처럼 보이며 실패한다. `brew install coreutils`만으로는 `gtimeout`으로 설치되므로 `gnubin`을 PATH 앞에 둔다(운영 서버에는 해당 없음).

```bash
brew install coreutils curl openssl   # 이미 있으면 건너뛴다
export PATH="$(brew --prefix coreutils)/libexec/gnubin:$PATH"
export CURL=$(brew --prefix curl)/bin/curl OPENSSL=$(brew --prefix openssl)/bin/openssl   # 아래 시험 명령 앞에 둔다
```

```bash
backend/deploy/test/nginx-access-test.sh
backend/deploy/test/restart-marker-watch-test.sh
backend/deploy/test/write-env-compose-test.sh
backend/deploy/test/psql-bootstrap-test.sh
backend/deploy/test/status-test.sh
backend/deploy/test/deploy-backend-test.sh
CURL=/opt/homebrew/opt/curl/bin/curl OPENSSL=/opt/homebrew/bin/openssl backend/deploy/test/nginx-proxy-test.sh
```

`nginx-access-test.sh`는 인증서 만들기(팀 CA·서버 인증서)의 출력을 숨기지만, 실패하면 그 명령의 종료 코드와 stderr를 보인다. 단계 전환 출력은 여전히 숨긴다. 간헐로 멈추면 그 출력을 그대로 남긴다.

로컬 시험이 다루지 못하는 것: 실제 AWS 호출(스크립트는 문법 검사만), RDS에서 `rds_superuser`가 pgvector를 만드는 것(로컬 pgvector는 trusted가 아니라 시험이 미리 만든다), ElastiCache TLS·인증서, 실제 Slack 전송, 기기의 `.p12` 가져오기.
