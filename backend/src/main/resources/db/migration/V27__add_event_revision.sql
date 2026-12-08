-- 행사의 버전 revision (03 행사 API §3.5·§5.4, ADR event_management/07 결정 9·10).
-- 3초 안에 락을 얻지 못하면 실패시킨다(V14와 같다).
SET LOCAL lock_timeout = '3s';

-- 상수 기본값을 가진 열 추가는 테이블을 다시 쓰지 않는다. 기존 행은 0이다.
-- 이전 서버는 이 열을 올리지 않으므로 이전 서버와 함께 행사를 쓰지 않는다(ADR 07 결정 10의 배포 경계).
ALTER TABLE events ADD COLUMN revision BIGINT NOT NULL DEFAULT 0;
