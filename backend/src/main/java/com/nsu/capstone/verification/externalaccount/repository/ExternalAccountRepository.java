package com.nsu.capstone.verification.externalaccount.repository;

import com.nsu.capstone.verification.externalaccount.domain.AuditActor;
import com.nsu.capstone.verification.externalaccount.domain.AuditEvent;
import com.nsu.capstone.verification.externalaccount.domain.AuditEventType;
import com.nsu.capstone.verification.externalaccount.domain.AuditReason;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccount;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountException;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountFailure;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountProvider;
import com.nsu.capstone.verification.externalaccount.domain.SelectedWork;
import com.nsu.capstone.verification.externalaccount.domain.StaleWork;
import com.nsu.capstone.verification.externalaccount.domain.YoutubeRefreshBacklog;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Repository
@RequiredArgsConstructor
public class ExternalAccountRepository {

    private static final String YOUTUBE_CHANNEL_UNIQUE_INDEX = "uk_external_accounts_youtube_channel";
    /** PostgreSQL SQL state {@code lock_not_available}: {@code lock_timeout}을 넘겨 끊긴 대기 */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private static final String COLUMNS = "id, artist_id, provider, provider_account_id, connected_at, refreshed_at";

    private static final RowMapper<ExternalAccount> ACCOUNT_MAPPER = (rs, rowNum) -> new ExternalAccount(
            rs.getObject("id", UUID.class),
            rs.getObject("artist_id", UUID.class),
            ExternalAccountProvider.valueOf(rs.getString("provider")),
            rs.getString("provider_account_id"),
            rs.getObject("connected_at", OffsetDateTime.class).toInstant(),
            rs.getObject("refreshed_at", OffsetDateTime.class).toInstant());

    private static final RowMapper<AuditEvent> AUDIT_MAPPER = (rs, rowNum) -> {
        String reason = rs.getString("reason");
        return new AuditEvent(
                rs.getObject("id", UUID.class),
                rs.getObject("artist_id", UUID.class),
                rs.getObject("external_account_id", UUID.class),
                ExternalAccountProvider.valueOf(rs.getString("provider")),
                AuditEventType.valueOf(rs.getString("event_type")),
                AuditActor.valueOf(rs.getString("actor")),
                reason == null ? null : AuditReason.valueOf(reason),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant());
    };

    private final JdbcClient jdbc;

    /**
     * 현재 트랜잭션이 끝날 때까지 이 아티스트의 외부 계정 행을 바꾸는 다른 트랜잭션을 줄 세운다.
     * 키는 runbook의 운영자 삭제 SQL과 같다: {@code pg_advisory_xact_lock(hashtextextended('extacct:' || artist_id, 0))}.
     */
    // 트랜잭션 밖에서 잡은 advisory xact 잠금은 문장이 끝나는 즉시 풀려 아무것도 막지 못한다. MANDATORY가 트랜잭션 밖 호출을 거절한다.
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedArtist lockArtist(UUID artistId) {
        // 잠금을 쥔 쪽이 풀리지 않을 때 대기하는 요청이 DB 연결을 하나씩 잡고 쌓이지 않게 기다리는 시간에 상한을 둔다.
        // SET LOCAL이라 이 트랜잭션에만 적용되고, 잠금을 쥐는 트랜잭션은 DB 작업만 하는 짧은 것이다(외부 호출은 밖에서 한다).
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
        try {
            // 탈퇴는 계정 행을 먼저 잠그고 이 advisory 잠금을 잡는다. 같은 순서로 잡아야 교착하지 않는다.
            // 상태는 여기서 보지 않는다. 연결을 새로 저장하는 쪽만 탈퇴를 거절한다.
            jdbc.sql("SELECT 1 FROM users WHERE id = :artistId FOR SHARE")
                    .param("artistId", artistId)
                    .query()
                    .listOfRows();
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('extacct:' || :artistId, 0))")
                    .param("artistId", artistId.toString())
                    .query()
                    .singleRow();
        } catch (DataAccessException e) {
            // 대기 초과만 503으로 옮기고, 다른 DB 오류는 그대로 올려 500과 오류 로그로 남긴다(06 §10, §11.3)
            if (isLockTimeout(e)) {
                // 전역 핸들러는 BusinessException을 기록하지 않는다. 여기서 남기지 않으면 DB 지연을 서버 로그로 알 수 없다
                log.warn("아티스트 잠금을 3초 안에 잡지 못했다: 아티스트 {}", artistId);
                throw new ExternalAccountException(
                        ExternalAccountFailure.EXTERNAL_ACCOUNT_BUSY, "아티스트 잠금을 3초 안에 잡지 못했다");
            }
            throw e;
        }
        return new LockedArtist(artistId);
    }

    /**
     * PostgreSQL이 {@code lock_timeout}으로 끊었는지. Spring이 이 오류를 어떤 예외로 옮기든(지금은
     * {@code UncategorizedSQLException}) 원인 {@link SQLException}의 SQL state로 구분한다.
     */
    private static boolean isLockTimeout(DataAccessException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return LOCK_NOT_AVAILABLE.equals(sql.getSQLState());
            }
        }
        return false;
    }

    public void insert(LockedArtist locked, ExternalAccount account) {
        locked.requireOwnerOf(account.artistId());
        try {
            jdbc.sql("""
                    INSERT INTO external_accounts
                        (id, artist_id, provider, provider_account_id, connected_at, refreshed_at)
                    VALUES (:id, :artistId, :provider, :providerAccountId, :connectedAt, :refreshedAt)""")
                    .param("id", account.id())
                    .param("artistId", account.artistId())
                    .param("provider", account.provider().name())
                    .param("providerAccountId", account.providerAccountId())
                    .param("connectedAt", OffsetDateTime.ofInstant(account.connectedAt(), ZoneOffset.UTC))
                    .param("refreshedAt", OffsetDateTime.ofInstant(account.refreshedAt(), ZoneOffset.UTC))
                    .update();
        } catch (DuplicateKeyException e) {
            // 다른 아티스트가 같은 YouTube 채널을 먼저 연결했다. 어느 아티스트인지는 드러내지 않는다(06 §5.2).
            if (isYoutubeChannelDuplicate(e)) {
                throw new ExternalAccountException(
                        ExternalAccountFailure.EXTERNAL_ACCOUNT_ALREADY_LINKED, "이미 다른 아티스트가 연결한 YouTube 채널이다");
            }
            throw e;
        }
    }

    /**
     * 위반한 제약이 YouTube 채널 유일 인덱스인지. 오류 메시지를 읽지 않고 PostgreSQL이 알려 주는 제약 이름으로 구분한다.
     * 구조화 로그 도입 뒤에는 드라이버가 오류 DETAIL을 빼므로 메시지 모양에 기대면 안 된다.
     */
    static boolean isYoutubeChannelDuplicate(DuplicateKeyException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres && postgres.getServerErrorMessage() != null) {
                return YOUTUBE_CHANNEL_UNIQUE_INDEX.equals(
                        postgres.getServerErrorMessage().getConstraint());
            }
        }
        return false;
    }

    /**
     * 잠근 아티스트의 이 계정을 지운다(작업물은 cascade). 지운 행이 1개일 때만 {@code true}다.
     * 교체의 조건부 삭제(06 §5.2의 6)가 이 반환값으로 "승인하지 않은 연결을 지우지 않음"을 확인한다.
     */
    public boolean deleteById(LockedArtist locked, UUID accountId) {
        return jdbc.sql("DELETE FROM external_accounts WHERE id = :id AND artist_id = :artistId")
                        .param("id", accountId)
                        .param("artistId", locked.getArtistId())
                        .update()
                == 1;
    }

    /** 고른 작업물 전체를 바꾼다. 목록 안의 위치가 표시 순서(position)다. */
    public void replaceWorks(LockedArtist locked, UUID accountId, List<SelectedWork> works) {
        jdbc.sql("DELETE FROM external_account_works WHERE external_account_id = :accountId AND artist_id = :artistId")
                .param("accountId", accountId)
                .param("artistId", locked.getArtistId())
                .update();
        for (int position = 0; position < works.size(); position++) {
            SelectedWork work = works.get(position);
            jdbc.sql("""
                    INSERT INTO external_account_works
                        (external_account_id, artist_id, provider_work_id, position, refreshed_at)
                    VALUES (:accountId, :artistId, :workId, :position, :refreshedAt)""")
                    .param("accountId", accountId)
                    .param("artistId", locked.getArtistId())
                    .param("workId", work.providerWorkId())
                    .param("position", position)
                    .param("refreshedAt", OffsetDateTime.ofInstant(work.refreshedAt(), ZoneOffset.UTC))
                    .update();
        }
    }

    public List<SelectedWork> findWorks(UUID accountId) {
        return jdbc.sql("""
                        SELECT provider_work_id, refreshed_at FROM external_account_works
                        WHERE external_account_id = :accountId ORDER BY position""")
                .param("accountId", accountId)
                .query((rs, rowNum) -> new SelectedWork(
                        rs.getString("provider_work_id"),
                        rs.getObject("refreshed_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** 감사 기록을 추가한다. 추가만 하고 고치거나 지우지 않는다. */
    public void appendAudit(LockedArtist locked, AuditEvent event) {
        locked.requireOwnerOf(event.artistId());
        jdbc.sql("""
                INSERT INTO external_account_audit_events
                    (id, artist_id, external_account_id, provider, event_type, actor, reason, occurred_at)
                VALUES (:id, :artistId, :accountId, :provider, :type, :actor, :reason, :occurredAt)""")
                .param("id", event.id())
                .param("artistId", event.artistId())
                .param("accountId", event.externalAccountId())
                .param("provider", event.provider().name())
                .param("type", event.type().name())
                .param("actor", event.actor().name())
                .param("reason", event.reason() == null ? null : event.reason().name())
                .param("occurredAt", OffsetDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC))
                .update();
    }

    /** 감사 기록 한 페이지를 최근 것부터, 같은 시각이면 ID 역순으로 돌려준다. */
    public List<AuditEvent> findAuditEvents(UUID artistId, int limit, long offset) {
        return jdbc.sql("""
                SELECT id, artist_id, external_account_id, provider, event_type, actor, reason, occurred_at
                FROM external_account_audit_events
                WHERE artist_id = :artistId
                ORDER BY occurred_at DESC, id DESC
                LIMIT :limit OFFSET :offset""")
                .param("artistId", artistId)
                .param("limit", limit)
                .param("offset", offset)
                .query(AUDIT_MAPPER)
                .list();
    }

    public long countAuditEvents(UUID artistId) {
        return jdbc.sql("SELECT count(*) FROM external_account_audit_events WHERE artist_id = :artistId")
                .param("artistId", artistId)
                .query(Long.class)
                .single();
    }

    public Optional<ExternalAccount> findByArtistAndProvider(UUID artistId, ExternalAccountProvider provider) {
        return jdbc.sql("SELECT " + COLUMNS
                        + " FROM external_accounts WHERE artist_id = :artistId AND provider = :provider")
                .param("artistId", artistId)
                .param("provider", provider.name())
                .query(ACCOUNT_MAPPER)
                .optional();
    }

    public List<ExternalAccount> findByArtist(UUID artistId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM external_accounts WHERE artist_id = :artistId")
                .param("artistId", artistId)
                .query(ACCOUNT_MAPPER)
                .list();
    }

    /** 주어진 아티스트 중 YouTube 연결이 있는 아티스트를 쿼리 한 번으로 찾는다(API 01 §7: 아티스트 수와 무관한 쿼리 수). */
    public Set<UUID> findArtistIdsWithYoutube(Collection<UUID> artistIds) {
        if (artistIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(
                jdbc.sql("""
                        SELECT DISTINCT artist_id FROM external_accounts
                        WHERE provider = 'YOUTUBE' AND artist_id IN (:artistIds)""").param("artistIds", artistIds).query(UUID.class).list());
    }

    /** 확인한 지 {@code cutoff}보다 오래된 YouTube 채널 연결을 가장 오래된 것부터 돌려준다(06 §11.1). */
    public List<ExternalAccount> findYoutubeAccountsRefreshedBefore(Instant cutoff) {
        return jdbc.sql("SELECT " + COLUMNS
                        + " FROM external_accounts WHERE provider = 'YOUTUBE' AND refreshed_at < :cutoff"
                        + " ORDER BY refreshed_at")
                .param("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .query(ACCOUNT_MAPPER)
                .list();
    }

    public List<StaleWork> findWorksRefreshedBefore(Instant cutoff) {
        return jdbc.sql("""
                        SELECT external_account_id, artist_id, provider_work_id, refreshed_at
                        FROM external_account_works WHERE refreshed_at < :cutoff ORDER BY refreshed_at""")
                .param("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .query((rs, rowNum) -> new StaleWork(
                        rs.getObject("external_account_id", UUID.class),
                        rs.getObject("artist_id", UUID.class),
                        rs.getString("provider_work_id"),
                        rs.getObject("refreshed_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /**
     * 실패 감시(06 §11.1)가 쓰는 값을 SQL 한 번으로 읽는다: 가장 오래된 YouTube 채널·영상 행의 확인 시각과, {@code cutoff}보다
     * 오래된 행의 수(감시 로그의 "대상 행 수").
     */
    public YoutubeRefreshBacklog findYoutubeRefreshBacklog(Instant cutoff) {
        return jdbc.sql("""
                        SELECT min(refreshed_at) AS oldest, count(*) FILTER (WHERE refreshed_at < :cutoff) AS due FROM (
                            SELECT refreshed_at FROM external_accounts WHERE provider = 'YOUTUBE'
                            UNION ALL
                            SELECT refreshed_at FROM external_account_works) rows""")
                .param("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .query((rs, rowNum) -> new YoutubeRefreshBacklog(
                        Optional.ofNullable(rs.getObject("oldest", OffsetDateTime.class))
                                .map(OffsetDateTime::toInstant),
                        rs.getInt("due")))
                .single();
    }

    /** 그 채널의 연결일 때만 확인 시각을 바꾼다. 그사이 다른 채널로 교체됐으면 {@code false}다. */
    public boolean refreshAccount(LockedArtist locked, UUID accountId, String channelId, Instant now) {
        return jdbc.sql("""
                                UPDATE external_accounts SET refreshed_at = :now
                                WHERE id = :id AND artist_id = :artistId AND provider_account_id = :channelId""")
                        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                        .param("id", accountId)
                        .param("artistId", locked.getArtistId())
                        .param("channelId", channelId)
                        .update()
                == 1;
    }

    /**
     * 그 채널의 연결이고 확인 시각이 {@code observedRefreshedAt}과 같을 때만 지운다(작업물은 cascade). 그사이 교체·해제됐거나
     * 같은 채널로 다시 연결해 확인 시각이 바뀌었으면 {@code false}다(ADR 8번 일반 규칙).
     *
     * @param observedRefreshedAt 작업이 잠금 밖에서 이 행을 읽었을 때의 확인 시각
     */
    public boolean deleteAccountOfChannel(
            LockedArtist locked, UUID accountId, String channelId, Instant observedRefreshedAt) {
        return jdbc.sql("""
                                DELETE FROM external_accounts
                                WHERE id = :id AND artist_id = :artistId AND provider_account_id = :channelId
                                  AND refreshed_at = :observed""")
                        .param("id", accountId)
                        .param("artistId", locked.getArtistId())
                        .param("channelId", channelId)
                        .param("observed", OffsetDateTime.ofInstant(observedRefreshedAt, ZoneOffset.UTC))
                        .update()
                == 1;
    }

    public boolean refreshWork(LockedArtist locked, UUID accountId, String videoId, Instant now) {
        return jdbc.sql("""
                                UPDATE external_account_works SET refreshed_at = :now
                                WHERE external_account_id = :accountId AND artist_id = :artistId
                                  AND provider_work_id = :videoId""")
                        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                        .param("accountId", accountId)
                        .param("artistId", locked.getArtistId())
                        .param("videoId", videoId)
                        .update()
                == 1;
    }

    /**
     * 확인 시각이 {@code observedRefreshedAt}과 같을 때만 지운다. 작업이 읽은 뒤 아티스트가 그 영상을 뺐다가 다시 골라
     * 확인 시각이 바뀐 행은 {@code false}로 남긴다(ADR 8번 일반 규칙).
     *
     * @param observedRefreshedAt 작업이 잠금 밖에서 이 행을 읽었을 때의 확인 시각
     */
    public boolean deleteWork(LockedArtist locked, UUID accountId, String videoId, Instant observedRefreshedAt) {
        return jdbc.sql("""
                                DELETE FROM external_account_works
                                WHERE external_account_id = :accountId AND artist_id = :artistId
                                  AND provider_work_id = :videoId AND refreshed_at = :observed""")
                        .param("accountId", accountId)
                        .param("artistId", locked.getArtistId())
                        .param("videoId", videoId)
                        .param("observed", OffsetDateTime.ofInstant(observedRefreshedAt, ZoneOffset.UTC))
                        .update()
                == 1;
    }

    public Optional<ExternalAccount> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM external_accounts WHERE id = :id")
                .param("id", id)
                .query(ACCOUNT_MAPPER)
                .optional();
    }
}
