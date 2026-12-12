-- 행사의 장소 주소 venue_address (03 행사 API §3.1·§3.5, ADR event_management/09 결정 6).
-- NULL 허용이고 NULL이 "주소 없음"이다. 이 마이그레이션 전에 만든 행은 NULL이다. 채워 넣지 않는다.
-- 긴 트랜잭션 뒤에 줄을 서서 다른 요청까지 멈추지 않도록 3초 안에 락을 얻지 못하면 실패시킨다(V26과 같다).
SET LOCAL lock_timeout = '3s';

-- 기본값이 없는 NULL 허용 열 추가는 테이블을 다시 쓰지 않는 메타데이터 변경이다. 인덱스는 더하지 않는다(주소로 찾지 않는다).
-- 배포 뒤 문제가 생기면 고쳐서 앞으로 배포하고, 서버는 NSU-257 전으로 되돌리지 않는다(ADR 09 결정 5).
ALTER TABLE events ADD COLUMN venue_address VARCHAR(200);
