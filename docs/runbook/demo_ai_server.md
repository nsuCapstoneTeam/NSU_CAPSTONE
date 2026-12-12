# 시연 AI 추천 서버 구축·정리 절차

AI 추천 서버를 시연용 AWS 환경에 올려 Spring이 곡 등록과 추천 검색을 부르게 하고, 평가 뒤에 지우는 순서다(NSU-230). Spring 쪽 서버는 [AWS 환경 구축·정리 절차](./demo_aws_setup.md), AI 서버 프로그램 자체는 AI 저장소의 `docs/guides/AI_SERVER_DEPLOYMENT_HANDOFF.md`를 본다.

- **2026-12-11 기준** ①~⑤를 실행했고, 팀 계정으로 곡을 올려 검색에서 곡 카드가 나오는 것까지 확인했다. 허용 목록 밖 계정의 확인(⑥)과 ⑧ 정리는 하기 전이다(⑧의 DB SQL은 로컬 PostgreSQL 18에서만 확인). 같은 날 리뷰 뒤에 고친 ④의 DB 계정·비밀번호 전달 명령과 DB 연결 확인, ⑦의 데이터 초기화, ⑧의 순서와 SSH 접속 기록 수집은 서버에서 실행하지 않았다.
- 비밀값은 이 문서, 명령 인수, 셸 기록, Slack에 남기지 않는다.
- `<AI 공인 IP>`, `<AI 사설 IP>`, `<Spring 공인 IP>`는 EC2 콘솔에서 본다.

## 0. 구성

| 항목 | 값 |
|---|---|
| AWS 계정 | AI 서버는 Spring·RDS와 다른 계정(서울). 아래에서 "AI 계정", "Spring 계정" |
| 서버 | EC2 c7i-flex.large(2 vCPU, 4GiB), Ubuntu 24.04, gp3 30GiB 암호화, IMDSv2 필수, 기본 VPC(172.31.0.0/16). 켜 두면 시간당 약 $0.096(2026-12-11 조회, 디스크·IP 별도) |
| 두 계정 연결 | VPC 피어링. AI 172.31.0.0/16 ↔ Spring 10.80.0.0/16 |
| Spring → AI | `http://<AI 사설 IP>:8080`. 서버 안에서는 `127.0.0.1:8000` |
| AI → DB | Spring 계정의 RDS, TLS 필수. 전용 계정 `nsu_ai`는 자기 스키마 `ai_embeddings`만 쓰고 Spring의 표는 읽지 못한다 |
| 파일 | `backend/deploy/ai/`(설치 스크립트, compose 덮어쓰기, `.env` 양식), `backend/deploy/ec2/ai-db-user.sql` |

**받아들인 한계(2026-12-11 결정).** Spring과 AI 사이는 HTTPS와 서비스 토큰(NSU-221) 없이 평문 HTTP다. 통신은 피어링 안에만 있고, AI 서버의 8080은 Spring 서버의 사설 IP 하나에만 열려 있다. HTTPS와 토큰은 뒤에 더한다. 토큰을 넣으려면 AI 주소가 `https`여야 한다([배포 요구사항](./demo_deployment.md) S16).

## ① 서버 만들기 (AI 계정 콘솔)

먼저 VPC 피어링을 만든다. AI 계정의 VPC → 피어링 연결에서 요청자를 기본 VPC, 수락자를 "다른 계정"(Spring 계정 ID와 `nsu-demo` VPC ID)으로 요청한다. Spring 계정의 같은 화면에서 수락하고, 두 계정에서 상태가 `Active`인지 본다.

1. 보안 그룹 `nsu-demo-ai`(기본 VPC). 인바운드는 두 줄뿐이다: TCP 8080 ← `<Spring 사설 IP>/32`, TCP 22 ← 운영자 공인 IP `/32`.
2. EC2를 0절의 값으로 만든다. 키 페어 없이 만들고, 사용자 데이터에 운영자 계정과 SSH 공개키를 넣는다([구축 절차](./demo_aws_setup.md) 6-1과 같은 방법). c7i-flex.large가 없는 가용 영역이 있다(2026-12-11에는 2b·2d에만 있었다).
3. 기본 VPC의 라우팅 테이블에 `10.80.0.0/16 → 피어링 연결`이 있는지 보고 없으면 넣는다.

Spring 인스턴스를 새로 만들면 사설 IP가 바뀌므로 1번의 8080 규칙을 고친다.

## ② DB까지 길 열기 (Spring 계정 콘솔)

1. RDS 보안 그룹 `nsu-demo-db`에 인바운드 PostgreSQL(5432) ← `<AI 사설 IP>/32`를 더한다.
2. `nsu-demo` VPC의 라우팅 테이블 **두 곳**에 `172.31.0.0/16 → 피어링 연결`을 더한다.
   - `nsu-demo-public-rt`: Spring 서버의 서브넷이 쓴다. Spring → AI 요청이 이 길로 간다.
   - VPC의 기본(main) 라우팅 테이블: RDS가 있는 사설 서브넷(`nsu-demo-private-a`·`private-c`)이 쓴다. 없으면 RDS의 응답이 AI 서버에 돌아가지 않는다.

RDS는 비공개(`PubliclyAccessible=false`) 그대로다.

## ③ 설치

운영자 PC의 저장소 루트에서:

```bash
(cd backend/deploy/ai && scp setup-server.sh compose.override.yaml ai.env.example <계정>@<AI 공인 IP>:)
ssh -t <계정>@<AI 공인 IP> 'sudo bash setup-server.sh'
```

Docker를 설치하고, `/opt/nsu-ai`에 compose 파일과 `.env`를 두고, 고정한 digest의 AI 이미지를 받고, 모델 캐시(약 1.2GB)를 채운다. 마지막 줄이 `설치 완료`로 시작한다. 끊기면 다시 실행한다.

설치 스크립트는 모델 파일 `CLAP_weights_2023.pth`의 symlink를 hard link로 바꾼다. 지금 고정한 AI 코드는 symlink를 따라간 경로에서 모델 revision을 읽어서, 바꾸지 않으면 검색은 되는데 곡 등록만 모두 실패한다(`audio_checkpoint_revision_mismatch`, 2026-12-11에 서버에서 겪었다). AI 코드가 고쳐지면 그 단계를 지운다.

처음 설치한 뒤에는 서버의 `.env`에 DB 주소를 넣는다. 값은 Spring 계정 RDS 콘솔의 엔드포인트다.

```bash
ssh <계정>@<AI 공인 IP> "sudo sed -i 's/^DB_HOST=.*/DB_HOST=<RDS 엔드포인트>/' /opt/nsu-ai/.env"
```

AI 코드를 바꿔 새 이미지를 낼 때는 `ai.env.example`의 `AI_IMAGE`와 `setup-server.sh`의 `AI_COMMIT`을 함께 바꾸고, 서버의 `/opt/nsu-ai/.env`도 고친다(설치 스크립트는 이미 있는 `.env`를 덮어쓰지 않는다). 그다음 설치 스크립트를 다시 돌린다. 이미지의 커밋이 `AI_COMMIT`과 다르면 멈추고, 모델 revision이 바뀌었으면 새 모델 파일도 hard link로 바꾼다. 설치 스크립트는 서버를 켜지 않으므로 ④의 6번(migration과 `up -d`)을 다시 한다.

## ④ DB 계정을 만들고 켜기

Spring backend를 한 번 배포해 RDS에 DB와 `vector` 확장이 있어야 한다. 운영자 PC의 저장소 루트에서 차례로 실행한다. 명령의 `aws`에는 `--profile nsu-demo --region ap-northeast-2`(Spring 계정)가 붙어 있다.

1. AI DB 비밀번호를 만들어 `/nsu-demo-admin/AI_DB_PASSWORD`에 둔다.

   ```bash
   f="$(umask 077; mktemp)"; openssl rand -hex 24 | tr -d '\n' > "$f"
   aws ssm put-parameter --name /nsu-demo-admin/AI_DB_PASSWORD --type SecureString --value "file://$f" \
     --tags Key=Project,Value=nsu-demo --profile nsu-demo --region ap-northeast-2; rm -f "$f"
   ```

2. SQL을 Spring 서버에 올리고, 그 계정 접속 값을 담은 임시 환경 파일을 만든다.

   ```bash
   scp backend/deploy/ec2/ai-db-user.sql <계정>@<Spring 공인 IP>:/tmp/
   aws ssm get-parameter --name /nsu-demo-admin/AI_DB_PASSWORD --with-decryption --query Parameter.Value --output text \
     --profile nsu-demo --region ap-northeast-2 \
     | ssh <계정>@<Spring 공인 IP> 'sudo sh -c "set -e; umask 077; read -r p; [ -n \"\$p\" ]; { grep -E \"^POSTGRES_(HOST|PORT|DB)=\" /run/nsu-demo/backend.env; echo POSTGRES_USER=nsu_ai; echo SPRING_DATASOURCE_PASSWORD=\$p; } > /run/nsu-demo/ai.env"'
   ```

3. RDS 관리자로 SQL을 실행하고 임시 파일을 지운다. 확인 값이 `f | t | f`(관리자 아님, 스키마 만들기 가능, `public`에는 못 만듦)이고 `exit=0 cleanup=0`이다. `cleanup`이 0이 아니면 비밀번호가 든 `/run/nsu-demo/ai.env`가 남았을 수 있으므로 Spring 서버에서 지운다.

   ```bash
   aws ssm get-parameter --name /nsu-demo-admin/DB_MASTER_PASSWORD --with-decryption --query Parameter.Value --output text \
     --profile nsu-demo --region ap-northeast-2 \
     | ssh <계정>@<Spring 공인 IP> 'sudo env NSU_ENV_FILE=/run/nsu-demo/ai.env /opt/nsu-demo/bin/psql.sh --admin -f /tmp/ai-db-user.sql; rc=$?; sudo rm -f /run/nsu-demo/ai.env /tmp/ai-db-user.sql; rm_rc=$?; echo "exit=$rc cleanup=$rm_rc"; [ $rc -eq 0 ] && exit $rm_rc; exit $rc'
   ```

4. AI 서버의 `.env`에 비밀번호 줄을 더한다. 비밀번호를 받지 못하면 `.env`를 바꾸지 않고 실패로 끝난다.

   ```bash
   aws ssm get-parameter --name /nsu-demo-admin/AI_DB_PASSWORD --with-decryption --query Parameter.Value --output text \
     --profile nsu-demo --region ap-northeast-2 \
     | ssh <계정>@<AI 공인 IP> 'sudo sh -c "set -e; umask 077; read -r p; [ -n \"\$p\" ]; f=/opt/nsu-ai/.env; sed /^DB_PASSWORD=/d \$f > \$f.new; echo DB_PASSWORD=\$p >> \$f.new; mv \$f.new \$f"'
   ```

5. AI 서버에서 RDS까지 연결되는지 본다. `db-ok`가 나오지 않으면 ②를 다시 본다.

   ```bash
   ssh <계정>@<AI 공인 IP> "timeout 5 bash -c '</dev/tcp/<RDS 엔드포인트>/5432' && echo db-ok"
   ```

6. migration을 돌리고 켠다.

   ```bash
   ssh <계정>@<AI 공인 IP> 'cd /opt/nsu-ai && sudo docker compose run --rm --no-deps ai python -m scripts.database.migrate_embeddings && sudo docker compose up -d'
   ```

확인:

- 모델 준비. AI 서버 안에서 없는 곡 하나를 후보로 검색해 `422`면 준비된 것이다. 모델을 읽는 동안은 연결이 안 되거나 `503`이다. 후보를 빈 목록으로 보내면 모델을 보기 전에 `422`가 나와 확인이 되지 않는다. `/health/ready`는 DB만 본다.

  ```bash
  curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:8000/internal/v1/recommendations/search \
    -H 'Content-Type: application/json' \
    -d '{"canonicalText":"calm piano","candidates":[{"musicId":"00000000-0000-7000-8000-000000000000","audioRevision":1}]}'
  ```

- Spring 서버에서 `curl -m 5 http://<AI 사설 IP>:8080/health/ready`가 `200`이다.
- 밖(운영자 PC)에서 `curl -m 8 http://<AI 공인 IP>:8080/health/ready`가 시간 초과다.

## ⑤ Spring 연결

음원 등록을 켜는 것은 사람 승인이다([배포 요구사항](./demo_deployment.md) S14, 2026-12-11 승인). ACTIVE 통지(`notify-active`)는 켜지 않는다.

HTTP로 연결하는 동안에는 `RECOMMENDATION_AI_SERVICE_TOKEN`이 없어야 한다. 있으면 새 backend가 기동하지 못해 API 전체가 멈춘다. 먼저 이름만 조회해 `[]`인지 본다.

```bash
aws ssm describe-parameters --parameter-filters Key=Name,Values=/nsu-demo/RECOMMENDATION_AI_SERVICE_TOKEN \
  --query 'Parameters[].Name' --profile nsu-demo --region ap-northeast-2
```

이름이 나오면 지운 뒤 진행한다(`aws ssm delete-parameter --name /nsu-demo/RECOMMENDATION_AI_SERVICE_TOKEN --profile nsu-demo --region ap-northeast-2`).

1. 운영자 PC에서 값 두 개를 넣는다.

   ```bash
   backend/deploy/aws/put-secret.sh --overwrite RECOMMENDATION_AI_BASE_URL   # http://<AI 사설 IP>:8080
   backend/deploy/aws/put-secret.sh MUSIC_AIREGISTRATION_ENABLED             # true
   ```

2. Spring 서버에서 환경 파일을 다시 만들고 backend를 다시 만든다. 마지막 줄이 `health=200 api-docs=404 api=401`이다.

   ```bash
   sudo /opt/nsu-demo/bin/write-env.sh && sudo /opt/nsu-demo/bin/deploy-backend.sh
   ```

## ⑥ 곡 올리고 확인

1. [배포 요구사항](./demo_deployment.md) A5대로 추천 곡 아티스트가 곡을 올린다(제목은 "AI 생성 시연 음원"으로 시작, MP3 56~60초).
2. "내 곡"에서 그 곡이 "추천에 쓰이는 곡"이 되는지 본다. 2026-12-11에는 거의 바로 바뀌었다.
3. 행사 관계자 계정으로 `/match`에서 검증 범위 안의 조건(예: 결혼식, 재즈, 차분한, 연주곡)을 골라 검색해 곡 카드가 나오는지 본다.
4. §4 "즉시 추천의 배포 기준"은 **허용 목록 밖** EVENT_PARTNER가 곡 카드를 받는 것이다. 3번을 그런 계정으로 한 번 더 한다.

시드 곡(`DemoMusicSeed`)은 추천 후보가 아니다.

**곡이 계속 "분석 중"이면** AI 서버의 로그를 본다.

```bash
cd /opt/nsu-ai && sudo docker compose logs --since 2h ai | grep -v 'GET /health'
```

- `PUT /internal/v1/audio-embeddings/…` 줄이 없으면 요청이 오지 않은 것이다. ⑤의 값 두 개와 ①의 8080 규칙을 본다.
- `500`과 `AUDIO_SERVER_ERROR`면 원인이 로그에 남지 않는다. ③의 모델 파일이 일반 파일인지(`ls -l`) 먼저 본다.

Spring은 실패한 곡을 간격을 늘려 가며(최대 1시간) 다시 보내므로, 고친 뒤에는 기다리면 된다.

## ⑦ 운영

- 작업이 없으면 두 서버의 22번 규칙을 지운다.
- AI 서버는 재부팅하면 컨테이너가 다시 뜬다(`restart: unless-stopped`). 중지했다 켜면 공인 IP가 바뀐다. 사설 IP는 그대로라 Spring 설정은 고치지 않는다.
- 로그: `cd /opt/nsu-ai && sudo docker compose logs --tail 100 ai`

### 시연 중에 데이터를 초기화할 때

초기화 날짜 전에 시연 DB를 비우거나 새로 만들 때는 AI 서버(EC2)를 남긴다.

1. DB를 건드리기 전에 AI 서버의 컨테이너를 지운다(로그와 받은 음원 사본이 함께 사라진다).

   ```bash
   ssh <계정>@<AI 공인 IP> 'cd /opt/nsu-ai && sudo docker compose down'
   ```

2. AI의 곡 데이터를 지운다. DB를 새로 만들면 함께 사라진다. DB를 남기고 비우면 아래를 파일로 만들어 ④의 3번처럼 `psql.sh --admin -f`로 실행한다(임시 환경 파일 없이 기본값).

   ```sql
   SET ROLE nsu_ai;
   DROP SCHEMA IF EXISTS ai_embeddings CASCADE;
   ```

3. Spring의 DB를 다시 준비한 뒤 ④의 2·3·5·6번을 한다(비밀번호는 그대로라 1·4번은 하지 않는다). RDS를 새로 만들어 주소나 보안 그룹이 바뀌었으면 먼저 ③의 `DB_HOST`와 ②의 1번을 고친다.
4. ④의 "확인"을 하고, ⑥으로 곡 등록과 검색을 확인한다.

AI EC2를 새로 만들었으면 사설 IP가 바뀐다. ②의 1번 규칙과 `RECOMMENDATION_AI_BASE_URL`(⑤)을 새 IP로 바꾼 뒤 ⑥을 확인한다.

## ⑧ 정리 (평가 뒤)

데이터를 언제 지우는지와 SSH 접속 기록의 처리는 [초기화 runbook](./demo_reset.md)을 따른다. SSH 접속 기록은 AI 서버의 디스크에만 있으므로 4번 전에 EC2를 종료하지 않는다.

1. Spring의 `RECOMMENDATION_AI_BASE_URL`을 `http://ai.invalid`로 되돌리고 `MUSIC_AIREGISTRATION_ENABLED`를 지운 뒤 ⑤의 2번을 한다.
2. AI 서버의 컨테이너를 지운다(로그와 받은 음원 사본이 함께 사라진다).

   ```bash
   ssh <계정>@<AI 공인 IP> 'cd /opt/nsu-ai && sudo docker compose down'
   ```

3. RDS를 남겨 두면 AI 데이터와 계정을 지운다. 아래를 파일로 만들어 ④의 3번처럼 `psql.sh --admin -f`로 실행한다(임시 환경 파일 없이 기본값).

   ```sql
   SET ROLE nsu_ai;
   DROP SCHEMA IF EXISTS ai_embeddings CASCADE;
   RESET ROLE;
   SELECT current_database() AS db, pg_get_userbyid(datdba) AS db_owner
     FROM pg_database WHERE datname = current_database() \gset
   SET ROLE :"db_owner";
   REVOKE CONNECT, CREATE ON DATABASE :"db" FROM nsu_ai;
   RESET ROLE;
   DROP ROLE nsu_ai;
   ```

4. 초기화 runbook 4-2단계에서 AI 서버의 SSH 접속 기록을 처리한다. 사본을 남기면 아래 [SSH 접속 기록의 사본을 남길 때](#ssh-접속-기록의-사본을-남길-때)를 끝까지 한다(4-2단계에서 이미 끝냈으면 다시 하지 않는다. 그때 떼어 낸 디스크는 지워졌다). 그 뒤 AI 계정에서 EC2를 종료하고(사본 절차를 하지 않았으면 디스크와 모델 캐시가 이때 함께 사라진다) 보안 그룹 `nsu-demo-ai`와 `10.80.0.0/16` 경로를 지운다.
5. Spring 계정: ②에서 더한 RDS 인바운드 규칙과 두 라우팅 테이블의 `172.31.0.0/16` 경로를 지운다. 두 계정의 VPC 피어링 연결도 지운다(한쪽에서 지우면 된다).
6. Parameter Store `/nsu-demo-admin/AI_DB_PASSWORD`를 지운다.

RDS 스냅샷에는 AI 데이터가 남는다. 스냅샷 삭제는 구축 절차의 정리를 따른다.

### SSH 접속 기록의 사본을 남길 때

마지막 접속의 종료 기록은 접속을 끝낸 뒤에야 남는다. 그래서 AI 서버에 접속해 가져오지 않고, 서버를 중지한 뒤 디스크를 다른 서버에 붙여 읽는다.

1. AI 서버의 SSH 접속을 모두 끝내고 보안 그룹 `nsu-demo-ai`의 22번 규칙을 지운다.
2. AI 계정 콘솔에서 AI EC2를 **중지**한다(종료가 아니다). 이 뒤로 다시 켜지 않는다.
3. 같은 가용 영역에 임시 EC2(Ubuntu 24.04, t3.micro, 새 키 페어, 22 ← 운영자 공인 IP `/32`만 여는 새 보안 그룹)를 만든다.
4. 임시 EC2가 켜진 뒤에, 중지한 AI EC2의 루트 볼륨을 분리해 임시 EC2에 연결한다. 켜기 전에 연결하면 그 디스크로 부팅할 수 있다.
5. 임시 EC2에서 읽기 전용으로 마운트한다. 장치 이름은 `lsblk`로 확인한다.

   ```bash
   sudo mount -o ro /dev/nvme1n1p1 /mnt
   ```

6. 운영자 PC에서 기록을 가져와 서버 밖의 접근이 제한된 곳에 둔다.

   ```bash
   (umask 077; ssh -i <키 파일> ubuntu@<임시 EC2 공인 IP> 'cd /mnt/var/log && sudo tar czf - auth.log*' > ai-auth-log.tar.gz)
   ```

7. 대조한다. 1-1단계 뒤 구간의 건수와 가장 이른·늦은 시각이 사본과 디스크에서 같고, 마지막 접속의 `Accepted publickey` 줄과 같은 `sshd[<PID>]`의 `session closed` 줄이 사본에 있어야 한다. 맞지 않으면 디스크를 지우지 않는다.
8. 대조가 끝난 뒤에 임시 EC2를 종료하고, 떼어 낸 볼륨과 임시 보안 그룹·키 페어를 지운다.
