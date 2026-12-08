-- 행사의 장소 종류 venue_type (03 행사 API §3.1·§3.3, ADR event_management/08 결정 8).
-- NULL 허용이고 NULL이 "정하지 않음"이다. 이 마이그레이션 전에 만든 행은 NULL이다. 채워 넣지 않는다.
-- 긴 트랜잭션 뒤에 줄을 서서 다른 요청까지 멈추지 않도록 3초 안에 락을 얻지 못하면 실패시킨다(V14와 같다).
SET LOCAL lock_timeout = '3s';

-- 기본값이 없는 NULL 허용 열 추가는 테이블을 다시 쓰지 않는 메타데이터 변경이다.
ALTER TABLE events ADD COLUMN venue_type VARCHAR(32);

-- CHECK는 ACCESS EXCLUSIVE 잠금을 쥔 채 표를 한 번 읽는다(다시 쓰지는 않는다). 새 열은 모두 NULL이라 통과한다.
-- 행이 많은 DB에 적용하게 되면 NOT VALID로 더한 뒤 다른 파일에서 VALIDATE CONSTRAINT한다(ADR 08 결정 8).
-- lock_timeout은 잠금을 얻으려고 기다리는 시간만 끊는다. 배포 뒤 문제가 생기면 고쳐서 앞으로 배포하고,
-- 서버는 NSU-191 전으로 되돌리지 않는다(ADR 08 결정 7).
ALTER TABLE events
    ADD CONSTRAINT ck_events_venue_type CHECK (
        venue_type IS NULL OR venue_type IN (
            'PERFORMANCE_HALL', 'OUTDOOR', 'CAFE_BAR', 'HOTEL_WEDDING_HALL', 'SCHOOL_AUDITORIUM', 'OTHER'
        )
    );
