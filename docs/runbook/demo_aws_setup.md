# 시연 AWS 환경 구축·정리 절차

시연 서버의 AWS 자리(네트워크, RDS, ElastiCache, S3, 비밀값, EC2)를 만들고 확인하고 지우는 순서다(NSU-151). 구성과 이유는 ADR demo_environment/02 "시연 서버의 AWS 구성과 운영 기준"(NSU-150, PR #342)에 있고, 요구와 확인 방법은 [배포 요구사항](./demo_deployment.md) §2에 있다. backend 배포·롤백은 NSU-152가 이어서 쓴다.

- 스크립트는 `backend/deploy/`에 있다. 계정 ID·이름을 넣지 않아 다른 계정에서도 그대로 다시 돌릴 수 있다.
- **2026-12-08 기준** ③ 네트워크와 ⑤의 인스턴스 역할은 콘솔에서 만들었고 AWS CLI 조회로 확인했다. 이 스크립트들을 AWS에서 실행한 적은 없다. 나머지 단계는 하기 전이다. 실행하면 각 단계의 "확인" 결과를 날짜와 함께 적는다.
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
3. Budgets: 월 비용 예산 $80, 실제 50·80·100%와 예측 100% 알림을 운영자 두 명에게. 크레딧과 환불을 뺀 금액으로 설정한다.
4. IAM Identity Center를 켜고(서울 리전) 운영자 사용자 두 명을 만든다. MFA를 요구한다. 권한 세트 `nsu-demo-admin`(AdministratorAccess, 세션 4시간)을 이 계정에 할당한다. D4의 초기화 권한은 이 권한 세트에 들어 있다.
5. 운영자 PC에 AWS CLI v2를 설치하고 `aws configure sso --profile nsu-demo`(리전 `ap-northeast-2`)로 프로필을 만든다. 오래 쓰는 접근 키는 만들지 않는다.
6. 확인: `aws sso login --profile nsu-demo` 뒤 `aws sts get-caller-identity --profile nsu-demo`가 운영자 역할을 보인다.

## ② 도메인 (콘솔)

Route 53에서 도메인을 산다. 호스팅 영역이 함께 생긴다. 구입 금액과 자동 갱신 상태를 적는다. 도메인 이름이 정해지면 N3의 HTTPS 주소가 된다.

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

- RDS: PostgreSQL 18.7, db.t4g.micro, gp3 20GiB, Single-AZ(2a), 공개 접근 끔, 자동 백업 7일, 삭제 보호 켬. 파라미터 그룹에 L1의 세 값을 넣는다. 관리자 비밀번호는 스크립트가 만들어 `/nsu-demo-admin/DB_MASTER_PASSWORD`에 둔다. 서버의 인스턴스 역할은 이 경로를 읽지 못한다.
- ElastiCache: Valkey 노드 1개(2a), TLS와 AUTH 토큰, 자동 백업 없음, 파라미터 그룹에 `noeviction`·`reserved-memory-percent 50`, 유지 관리 창 목 03:00 KST. AUTH 토큰은 `/nsu-demo/SPRING_DATA_REDIS_PASSWORD`에 둔다.
- 끝나면 접속 주소를 `/nsu-demo/POSTGRES_HOST`·`REDIS_HOST` 등에 넣는다.

확인: `status.sh`에서 RDS `public False`, `backup 7`, ElastiCache `tls True`, `auth True`, `snapshots 0`, 백업 목록이 비었다. 나머지(L1·D1·D3·D5)는 ⑦에서 본다.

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
# PORTONE_*, SOLAPI_*, RESEND_*, SIGNUP_VERIFICATION_HMAC_SECRET, RECOMMENDATION_AI_BASE_URL, 그 밖의 값은
# 배포 요구사항 §2.4를 따라 NSU-152가 목록을 정한다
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

### 6-2. 패키지

```bash
sudo apt-get update && sudo apt-get -y upgrade
sudo apt-get -y install redis-tools certbot python3-certbot-dns-route53 unzip
```

- Docker는 [Docker 공식 Ubuntu 설치 문서](https://docs.docker.com/engine/install/ubuntu/)의 apt 저장소 방법으로 `docker-ce`와 `docker-compose-plugin`을 설치한다. Ubuntu 기본 `docker-compose-v2` 패키지는 `env_file`의 `format: raw`를 모를 수 있다(6-4의 확인이 실패하면 이것부터 본다).
- AWS CLI v2는 [AWS 공식 설치 문서](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html)의 Linux x86_64 방법으로 설치한다. 자격 증명은 설정하지 않는다(인스턴스 역할을 쓴다).
- CloudWatch 에이전트는 [AWS 공식 문서](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/download-cloudwatch-agent-commandline.html)의 Ubuntu `.deb` 방법으로 설치한다.

### 6-3. 파일 올리기

운영자 PC의 저장소 루트에서:

```bash
H=kang@<Elastic IP>
ssh $H 'sudo install -d -o root -m 755 /opt/nsu-demo/{bin,sql,nginx,rds-ca} && sudo install -d -m 700 /opt/nsu-demo/nginx/tls /opt/nsu-demo/nginx/client-ca'
ssh $H 'mkdir -p /tmp/nsu-demo-upload'
scp -r backend/deploy/compose.yaml backend/deploy/nginx backend/deploy/ec2 $H:/tmp/nsu-demo-upload/
ssh $H 'cd /tmp/nsu-demo-upload && sudo cp compose.yaml /opt/nsu-demo/ \
  && sudo cp -r nginx/demo.conf.template nginx/access nginx/html nginx/privacy /opt/nsu-demo/nginx/ \
  && sudo install -m 755 ec2/*.sh /opt/nsu-demo/bin/ && sudo install -m 755 nginx/set-access-stage.sh /opt/nsu-demo/bin/ \
  && sudo install -m 644 ec2/db-bootstrap.sql /opt/nsu-demo/sql/ \
  && sudo install -D -m 644 ec2/cloudwatch-agent.json /opt/aws/amazon-cloudwatch-agent/etc/nsu-demo.json \
  && sudo install -m 644 ec2/nsu-demo-marker-watch.cron /etc/cron.d/nsu-demo-marker-watch \
  && sudo cp nginx/access/team.conf /opt/nsu-demo/nginx/access/current.conf \
  && rm -rf /tmp/nsu-demo-upload'
scp ~/.nsu-demo-ca/ca.crt ~/.nsu-demo-ca/crl.pem $H:/tmp/ && ssh $H 'sudo install -m 644 /tmp/ca.crt /tmp/crl.pem /opt/nsu-demo/nginx/client-ca/ && rm /tmp/ca.crt /tmp/crl.pem'
```

- 팀 CA는 운영자 PC에서 `backend/deploy/ca/team-ca.sh init`으로 만든다(CA 개인키는 PC에만, 서버에는 `ca.crt`·`crl.pem`만).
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

`db-bootstrap.sql`이 하는 일: 앱 계정(`POSTGRES_USER`)을 만들고 비밀번호를 Parameter Store 값으로 맞춘다. 확장 `vector`·`btree_gist`를 만들고, 앱 계정을 DB 소유자로 한다(Flyway가 앱 계정으로 돈다, S11). 마지막에 확인 값을 출력한다. 다시 돌려도 된다. 비밀번호를 바꾼 뒤 `write-env.sh`와 함께 다시 돌리면 따라간다.

출력에서 아래를 적는다.

| 요구 | 기대 | 결과 |
|---|---|---|
| D5 | `server_version` 18로 시작, `pgvector` 0.8.6, 역할·DB별 `transaction_timeout` 설정 없음, 기본 `0` | |
| L1 | `terse`, `none`, `-1` | |
| PR #344 | `max_connections` 값(NSU-152의 `music.write-wait` 범위에 씀) | |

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

### 7-4. 비밀값 주입(AC2)과 Redis 대체 확인(D1·D3)

- 서버에서 `sudo ls -l /run/nsu-demo/`가 `backend.env` 600 root를 보이고 `df /run`이 tmpfs다.
- 인스턴스 역할로 `aws ssm get-parameters-by-path --path /nsu-demo --query 'Parameters[].Name'`이 되고, `--path /nsu-demo-admin`은 `AccessDenied`다.
- backend 문자 로캘(S5, 첫 배포 때): 서버에서 `sudo docker compose -f /opt/nsu-demo/compose.yaml run --rm --no-deps --entrypoint java backend -XshowSettings:properties -version 2>&1 | grep sun.jnu.encoding`이 `UTF-8`이다.
- 저장소 검사: `git ls-files | grep -E '(^|/)\.env$|\.p12$|\.key$'`와 `git grep -nE '(PASSWORD|SECRET|TOKEN|KEY)=[^$ ]{8,}'`가 비었다. 이미지·로그 검사는 NSU-152 첫 배포 때 한다.
- ADR 02 "대체 확인" 1~4: `describe-cache-parameters`(`noeviction`·`50`), `describe-cache-clusters`(`SnapshotRetentionLimit` 0), 서버에서 아래 `rcli INFO memory`(`maxmemory` 약 256MiB)·`rcli INFO persistence`(`aof_enabled:0`), `reboot-cache-cluster` 뒤 확인 키 없음, 비밀번호 없는 `PING`이 `NOAUTH`. 5번(감시 시험)은 NSU-152 첫 배포 때.

비밀번호를 명령에 쓰지 않고 환경 파일에서 읽어 붙는 방법(서버, root 셸):

```bash
sudo -i
rcli() { REDISCLI_AUTH="$(grep -m1 '^SPRING_DATA_REDIS_PASSWORD=' /run/nsu-demo/backend.env | cut -d= -f2-)" \
  redis-cli --tls -h "$(grep -m1 '^REDIS_HOST=' /run/nsu-demo/backend.env | cut -d= -f2-)" --no-auth-warning "$@"; }
rcli INFO memory
redis-cli --tls -h "$(grep -m1 '^REDIS_HOST=' /run/nsu-demo/backend.env | cut -d= -f2-)" PING   # NOAUTH
```

### 7-5. 백업 복구(AC4, 한 번만)

1. `aws rds create-db-snapshot --db-instance-identifier nsu-demo-db --db-snapshot-identifier nsu-demo-restore-test`
2. `aws rds restore-db-instance-from-db-snapshot --db-instance-identifier nsu-demo-db-restore --db-snapshot-identifier nsu-demo-restore-test --db-instance-class db.t4g.micro --db-subnet-group-name nsu-demo-db-subnets --vpc-security-group-ids <db 보안 그룹> --no-publicly-accessible --tags Key=Project,Value=nsu-demo`
3. `available`이 되면 서버에서 복원본 주소로 `psql`을 붙여 표 수를 원본과 비교한다(환경 파일의 `POSTGRES_HOST`를 잠깐 바꾼 사본으로 `NSU_ENV_FILE`을 주어 `psql.sh`를 돌린다).
4. 바로 지운다: `aws rds delete-db-instance --db-instance-identifier nsu-demo-db-restore --skip-final-snapshot --delete-automated-backups`, `aws rds delete-db-snapshot --db-snapshot-identifier nsu-demo-restore-test`.
5. 걸린 시간과 결과를 적는다.

## ⑧ 정리

| 때 | 명령 | 남는 것 |
|---|---|---|
| 크레딧을 아낄 때 | `backend/deploy/aws/teardown.sh compute` | 네트워크, S3, Parameter Store, IAM, 로그 그룹 |
| 환경 종료(초기화 runbook 1~6단계 뒤) | `backend/deploy/aws/teardown.sh all` | Route 53 호스팅 영역·도메인, Identity Center 사용자, Budgets(콘솔에서) |

- `all`은 S3 버킷이 비어 있지 않으면 멈춘다. 객체 삭제는 [초기화 runbook](./demo_reset.md) 3단계가 확인과 함께 한다.
- 두 명령 모두 지울 목록을 보여 주고 `nsu-demo compute` 또는 `nsu-demo all`을 입력받는다.
- 끝나면 태그 편집기에서 `Project=nsu-demo`를 찾고, 다음 날 Cost Explorer에서 그날 비용을 본다(ADR 02 종료 순서 4번).

## 로컬 시험

AWS 없이 Docker로 돌린다. 실행한 결과는 NSU-151 PR에 적는다.

```bash
CURL=/opt/homebrew/opt/curl/bin/curl OPENSSL=/opt/homebrew/bin/openssl backend/deploy/test/nginx-access-test.sh
OPENSSL=/opt/homebrew/bin/openssl backend/deploy/test/restart-marker-watch-test.sh
OPENSSL=/opt/homebrew/bin/openssl backend/deploy/test/write-env-compose-test.sh
backend/deploy/test/psql-bootstrap-test.sh
```

로컬 시험이 다루지 못하는 것: 실제 AWS 호출(스크립트는 문법 검사만), RDS에서 `rds_superuser`가 pgvector를 만드는 것(로컬 pgvector는 trusted가 아니라 시험이 미리 만든다), ElastiCache TLS·인증서, 실제 Slack 전송, 기기의 `.p12` 가져오기.
