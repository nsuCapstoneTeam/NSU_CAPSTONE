package com.nsu.capstone.artist.performancevideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 17 §9 "롤백과 복원". 롤백은 앱만 되돌리고 표와 트리거는 남기므로, 앱 없이 {@code users} UPDATE만으로 탈퇴 트리거가 링크를 지워야 한다. 표만
 * 백업에서 되돌리는 절차(ADR external_links/01 설계 상세, artist_schedule/00의 절차에 지운 링크 제외 단계를 더한 것)를 한 연결의 한 트랜잭션으로
 * 실행한다.
 */
class PerformanceVideoLinkRestoreIntegrationTest extends PerformanceVideoLinkIntegrationTestBase {

    private static final String GUARD_TRIGGER = "trg_performance_video_links_insert_guard";
    private static final String COMMIT_AGE_TRIGGER = "trg_performance_video_links_commit_age";
    private static final AtomicLong BACKUP_SEQ = new AtomicLong(1_000_000);

    @Autowired
    DataSource dataSource;

    @Test
    void 앱_없이_users_UPDATE만으로_탈퇴하면_트리거가_링크를_지운다() {
        insertYoutubeRows(artist, 3);

        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", artist.getId());

        assertThat(linkRows(artist)).isZero();
    }

    @Test
    void 섞인_백업을_복원하면_ACTIVE와_SUSPENDED_아티스트의_행만_옮겨지고_가드가_켜져_있다() throws Exception {
        User suspended = newUser(UserRole.ARTIST, "restore-suspended@example.com");
        changeStatus(suspended, "SUSPENDED");
        User withdrawn = newUser(UserRole.ARTIST, "restore-withdrawn@example.com");
        changeStatus(withdrawn, "WITHDRAWN");

        restore(List.of(
                backupRow(UUID.randomUUID(), artist.getId(), "AAAAAAAAA01"),
                backupRow(UUID.randomUUID(), suspended.getId(), "AAAAAAAAA02"),
                backupRow(UUID.randomUUID(), withdrawn.getId(), "AAAAAAAAA03"),
                backupRow(UUID.randomUUID(), partner.getId(), "AAAAAAAAA04"),
                backupRow(UUID.randomUUID(), UUID.randomUUID(), "AAAAAAAAA05")));

        assertThat(linkRows(artist)).isOne();
        assertThat(linkRows(suspended)).isOne();
        assertThat(totalRows()).isEqualTo(2);
        assertThat(guardTriggerState()).as("삽입 가드 트리거 상태").isEqualTo("O");
    }

    @Test
    void 복원이_끝나면_삽입_가드와_커밋_검사_트리거가_모두_켜져_있고_롤백된_복원도_그렇다() throws Exception {
        restore(List.of(backupRow(UUID.randomUUID(), artist.getId(), "AAAAAAAAA01")));

        assertThat(guardTriggerState()).as("복원 뒤 삽입 가드 트리거 상태").isEqualTo("O");
        assertThat(commitAgeTriggerState()).as("복원 뒤 커밋 검사 트리거 상태").isEqualTo("O");

        List<String> tooMany = new java.util.ArrayList<>();
        for (int n = 0; n < 11; n++) {
            tooMany.add(backupRow(UUID.randomUUID(), artist.getId(), "CCCCCCCCC%02d".formatted(n)));
        }
        assertThatThrownBy(() -> restore(tooMany)).isInstanceOf(SQLException.class);

        assertThat(commitAgeTriggerState()).as("롤백된 복원 뒤 커밋 검사 트리거 상태").isEqualTo("O");
    }

    @Test
    void 아티스트당_11개가_되는_백업은_전체가_롤백되고_가드는_켜진_상태다() {
        List<String> rows = new java.util.ArrayList<>();
        for (int n = 0; n < 11; n++) {
            rows.add(backupRow(UUID.randomUUID(), artist.getId(), "BBBBBBBBB%02d".formatted(n)));
        }

        assertThatThrownBy(() -> restore(rows)).isInstanceOf(SQLException.class).hasMessageContaining("10개");

        assertThat(totalRows()).isZero();
        assertThat(guardTriggerState()).as("롤백된 뒤의 삽입 가드 트리거 상태").isEqualTo("O");
    }

    @Test
    void 백업_뒤에_runbook_신고_처리_SQL로_지운_링크는_표를_복원해도_목록에_나오지_않는다() throws Exception {
        UUID takenDown = insertRow(artist, "YOUTUBE", "CCCCCCCCC01", null, "신고된 영상");
        UUID restored = insertRow(artist, "YOUTUBE", "CCCCCCCCC02", null, "남긴 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.execute(PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", "CCCCCCCCC01", ""));
        jdbcTemplate.execute("TRUNCATE performance_video_links");

        restore(backup);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(restored.toString()));
    }

    @Test
    void 백업_뒤에_아티스트가_API로_지운_링크는_표를_복원해도_목록에_나오지_않는다() throws Exception {
        String deleted = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "지운 영상");
        String kept = addedId(artist, "https://youtu.be/AAAAAAAAA01", "남긴 영상");
        List<String> backup = backupOfTable();
        deleteLink(artist, deleted).andExpect(status().isNoContent());
        jdbcTemplate.execute("TRUNCATE performance_video_links");

        restore(backup);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(kept));
    }

    @Test
    void 사고로_표가_비워진_뒤_아티스트가_API로_지운_링크는_표를_복원해도_목록에_나오지_않는다() throws Exception {
        String deleted = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "지운 영상");
        String kept = addedId(artist, "https://youtu.be/AAAAAAAAA01", "남긴 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.execute("TRUNCATE performance_video_links");
        deleteLink(artist, deleted).andExpect(status().isNoContent());

        restore(backup);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(kept));
    }

    @Test
    void 사고로_표가_비워진_뒤_다른_아티스트가_API로_지운_같은_id는_표를_복원해도_그_링크를_목록에서_빼지_않는다() throws Exception {
        User other = newUser(UserRole.ARTIST, "restore-other-deleter@example.com");
        String link = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "내 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.execute("TRUNCATE performance_video_links");
        deleteLink(other, link).andExpect(status().isNoContent());

        restore(backup);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(link));
    }

    @Test
    void 사고_DELETE_뒤_다른_아티스트가_API로_지운_같은_id는_사고_기록의_시각을_바꾸지_않아_사고를_되돌리면_링크가_돌아온다() throws Exception {
        User other = newUser(UserRole.ARTIST, "restore-other-deleter2@example.com");
        String link = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "내 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE artist_id = ?", artist.getId());
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?::uuid AND artist_id = ?",
                OffsetDateTime.class,
                link,
                artist.getId());
        deleteLink(other, link).andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?::uuid AND artist_id = ?",
                        OffsetDateTime.class,
                        link,
                        artist.getId()))
                .as("사고 기록의 지운 시각")
                .isEqualTo(accidentAt);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(link));
    }

    @Test
    void 사고_DELETE를_되돌리면_사고로_지운_링크는_돌아오고_그_전에_아티스트가_지운_링크는_돌아오지_않는다() throws Exception {
        String deletedByArtist = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "지운 영상");
        String lostByAccident = addedId(artist, "https://youtu.be/AAAAAAAAA01", "사고로 지운 영상");
        List<String> backup = backupOfTable();
        deleteLink(artist, deletedByArtist).andExpect(status().isNoContent());
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE artist_id = ?", artist.getId());
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?::uuid",
                OffsetDateTime.class,
                lostByAccident);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(lostByAccident));
    }

    @Test
    void 사고_DELETE_뒤_아티스트가_API로_다시_지운_링크는_사고를_되돌려도_목록에_나오지_않는다() throws Exception {
        String deletedAgain = addedId(artist, "https://youtu.be/dQw4w9WgXcQ", "다시 지운 영상");
        String lostByAccident = addedId(artist, "https://youtu.be/AAAAAAAAA01", "사고로 지운 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE artist_id = ?", artist.getId());
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?::uuid",
                OffsetDateTime.class,
                lostByAccident);
        deleteLink(artist, deletedAgain).andExpect(status().isNoContent());

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(lostByAccident));
    }

    @Test
    void 사고_DELETE가_일부_행만_지웠으면_남은_행은_그대로고_지운_행만_돌아오며_롤백되지_않는다() throws Exception {
        UUID lost = insertRow(artist, "YOUTUBE", "LLLLLLLLL01", null, "사고로 지운 영상");
        UUID remained = insertRow(artist, "YOUTUBE", "LLLLLLLLL02", null, "남은 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[?(@.id == '%s')]".formatted(lost)).isNotEmpty())
                .andExpect(
                        jsonPath("$.items[?(@.id == '%s')]".formatted(remained)).isNotEmpty());
    }

    @Test
    void 사고_뒤_같은_영상을_새_id로_다시_넣었으면_새_행이_남고_백업_행은_옮기지_않으며_롤백되지_않는다() throws Exception {
        UUID lost = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "사고로 지운 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);
        UUID readded = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "다시 넣은 영상");

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(readded.toString()));
    }

    @Test
    void 백업_뒤_영상이_바뀐_같은_id의_행은_남은_행이_그대로고_기본키_충돌로_롤백되지_않는다() throws Exception {
        UUID changed = insertRow(artist, "YOUTUBE", "NNNNNNNNN01", null, "바뀐 영상");
        insertRow(artist, "YOUTUBE", "NNNNNNNNN02", null, "사고로 지운 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("UPDATE performance_video_links SET video_id = 'NNNNNNNNN03' WHERE id = ?", changed);
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE video_id = 'NNNNNNNNN02'");
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT max(deleted_at) FROM performance_video_link_deletions WHERE artist_id = ?",
                OffsetDateTime.class,
                artist.getId());

        restore(backup, accidentAt);

        assertThat(jdbcTemplate.queryForList(
                        "SELECT video_id FROM performance_video_links WHERE artist_id = ? ORDER BY video_id",
                        String.class,
                        artist.getId()))
                .containsExactly("NNNNNNNNN02", "NNNNNNNNN03");
    }

    @Test
    void 사고_DELETE_동안_남긴_신고_처리_기록의_영상은_사고를_되돌려도_목록에_나오지_않고_다른_영상은_돌아온다() throws Exception {
        insertRow(artist, "YOUTUBE", "FFFFFFFFF01", null, "신고된 영상");
        UUID kept = insertRow(artist, "YOUTUBE", "FFFFFFFFF02", null, "사고로 지운 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE artist_id = ?", artist.getId());
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, kept);
        recordTakedown("FFFFFFFFF01", "");

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(kept.toString()));
    }

    @Test
    void 사칭_대상을_남긴_신고_처리_기록은_그_아티스트의_행만_빼고_같은_영상의_다른_아티스트_행은_돌아온다() throws Exception {
        User other = newUser(UserRole.ARTIST, "restore-takedown-other@example.com");
        insertRow(artist, "YOUTUBE", "GGGGGGGGG01", null, "사칭 영상");
        UUID innocent = insertRow(other, "YOUTUBE", "GGGGGGGGG01", null, "함께 한 공연");
        List<String> backup = backupOfTable();
        jdbcTemplate.execute("TRUNCATE performance_video_links");
        recordTakedown("GGGGGGGGG01", artist.getId().toString());

        restore(backup);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        getLinks(partner, other.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(innocent.toString()));
    }

    @Test
    void 신고_처리_기록_시각이_백업_시각보다_앞서도_기록_이전에_추가된_행은_복원되지_않고_기록은_남는다() throws Exception {
        jdbcTemplate.update("INSERT INTO performance_video_link_takedowns (platform, video_id, artist_id, recorded_at)"
                + " VALUES ('YOUTUBE', 'KKKKKKKKK01', NULL, now() - interval '1 hour')");
        UUID beforeRecord = UUID.randomUUID();
        List<String> backup =
                List.of("('%s', %d, '%s', 'YOUTUBE', 'KKKKKKKKK01', NULL, '백업 영상', now() - interval '2 hours')"
                        .formatted(beforeRecord, BACKUP_SEQ.incrementAndGet(), artist.getId()));

        restore(backup);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM performance_video_link_takedowns WHERE video_id = 'KKKKKKKKK01'",
                        Long.class))
                .as("신고 처리 기록")
                .isOne();
        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void 신고_처리_기록_뒤에_다시_넣은_같은_영상은_표를_복원하면_돌아온다() throws Exception {
        recordTakedown("HHHHHHHHH01", "");
        UUID readded = insertRow(artist, "YOUTUBE", "HHHHHHHHH01", null, "다시 넣은 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.execute("TRUNCATE performance_video_links");

        restore(backup);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(readded.toString()));
    }

    @Test
    void 복원이_표를_잠근_동안_runbook_신고_처리_SQL은_lock_timeout으로_실패하고_교착이_아니며_복원_뒤에는_복원된_행을_지운다() throws Exception {
        String recordSql = PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", "JJJJJJJJJ01", "")
                .replace("lock_timeout = '5s'", "lock_timeout = '1s'");
        assertThat(recordSql).as("runbook 신고 처리 SQL의 잠금 대기를 줄였다").contains("lock_timeout = '1s'");
        AtomicReference<String> duringRestore = new AtomicReference<>();

        restore(
                List.of(backupRow(UUID.randomUUID(), artist.getId(), "JJJJJJJJJ01")),
                "now()",
                null,
                at -> {},
                () -> duringRestore.set(runOnOwnConnection(recordSql)));

        assertThat(duringRestore.get())
                .as("복원 중 신고 처리 SQL의 SQLState(교착은 40P01)")
                .isEqualTo("55P03");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .as("실패한 신고 처리 SQL은 기록을 남기지 않았다")
                .isZero();
        assertThat(totalRows()).as("복원된 행").isOne();
        assertThat(runOnOwnConnection(recordSql)).as("복원 커밋 뒤 다시 실행").isEqualTo("OK");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_link_takedowns", Long.class))
                .isOne();
        assertThat(totalRows()).as("복원된 행을 지웠다").isZero();
    }

    @Test
    void 백업_시각이_34일_1초_넘게_지났으면_35일보다_짧아도_아무것도_옮기지_않고_롤백된다() {
        List<String> rows = List.of(backupRow(UUID.randomUUID(), artist.getId(), "DDDDDDDDD01"));
        OffsetDateTime backupAt = OffsetDateTime.now().minusDays(34).minusSeconds(1);

        assertThatThrownBy(() -> restore(rows, backupAt, null))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("34일");

        assertThat(totalRows()).isZero();
        assertThat(guardTriggerState()).as("롤백된 뒤의 삽입 가드 트리거 상태").isEqualTo("O");
    }

    @Test
    void 시작_검사는_통과했지만_적재_중_34일_경계를_넘긴_백업은_표_잠금_뒤_거절되고_지운_링크가_목록에_나오지_않는다() throws Exception {
        UUID deleted = insertRow(artist, "YOUTUBE", "EEEEEEEEE01", null, "지운 영상");
        insertRow(artist, "YOUTUBE", "EEEEEEEEE02", null, "사고로 잃은 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", deleted);
        jdbcTemplate.execute("TRUNCATE performance_video_links");
        UUID other = insertRow(artist, "YOUTUBE", "EEEEEEEEE03", null, "다른 영상");

        AtomicBoolean reachedLock = new AtomicBoolean();
        Consumer<OffsetDateTime> otherDeletionAfterBoundary = backupAt -> {
            reachedLock.set(true);
            jdbcTemplate.update(
                    "UPDATE performance_video_link_deletions SET deleted_at = ?::timestamptz + interval '0.5 seconds'"
                            + " WHERE id = ?",
                    backupAt,
                    deleted);
            for (int attempt = 0;
                    attempt < 50
                            && !jdbcTemplate.queryForObject(
                                    "SELECT clock_timestamp() > ?::timestamptz + interval '34 days 1 second'",
                                    Boolean.class,
                                    backupAt);
                    attempt++) {
                jdbcTemplate.queryForObject("SELECT pg_sleep(0.2)::text", String.class);
            }
            jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", other);
            assertThat(recordCount(deleted))
                    .as("34일 검사에 하루 여유를 두어 35일 정리가 아직 이 기록을 지우지 않았다")
                    .isOne();
        };

        assertThatThrownBy(() -> restore(
                        backup,
                        "now() - interval '34 days' + interval '2 seconds'",
                        null,
                        otherDeletionAfterBoundary,
                        () -> {}))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("표를 잠근 시각에 백업이 34일 이상 지나");

        assertThat(reachedLock).as("시작 검사를 통과해 표 잠금 직전까지 갔다").isTrue();
        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.items[?(@.id == '%s')]".formatted(deleted)).isEmpty());
        assertThat(guardTriggerState()).as("롤백된 뒤의 삽입 가드 트리거 상태").isEqualTo("O");
    }

    /**
     * ADR 01 설계 상세의 복원 절차. 1·2단계(임시 표와 {@code \copy})는 INSERT로 대신한다. 실패하면 전체를 롤백하고 예외를 다시 던진다.
     *
     * @param backupRows 백업의 행(VALUES 한 줄씩)
     */
    @Test
    void 사고_DELETE_뒤_같은_영상을_새_id로_다시_넣고_API로_지웠으면_사고를_되돌려도_백업의_옛_행은_옮기지_않는다() throws Exception {
        UUID lost = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "사고로 지운 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);
        String readded = addedId(artist, "https://youtu.be/MMMMMMMMM01", "다시 넣은 영상");
        deleteLink(artist, readded).andExpect(status().isNoContent());

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void 아티스트가_영상을_지웠다가_백업_전에_다시_넣은_행은_사고를_되돌리면_옮겨진다() throws Exception {
        String first = addedId(artist, "https://youtu.be/MMMMMMMMM01", "처음 넣은 영상");
        deleteLink(artist, first).andExpect(status().isNoContent());
        UUID again = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "다시 넣은 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", again);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, again);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(again.toString()));
    }

    @Test
    void 다른_아티스트가_같은_영상을_지운_기록은_이_아티스트의_행에_영향이_없다() throws Exception {
        User other = newUser(UserRole.ARTIST, "restore-other-video@example.com");
        UUID mine = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "내 영상");
        UUID othersLink = insertRow(other, "YOUTUBE", "MMMMMMMMM01", null, "남의 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", othersLink);
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", mine);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, mine);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(mine.toString()));
        assertThat(linkRows(other)).as("다른 아티스트의 지운 행").isZero();
    }

    @Test
    void 지운_링크의_0행_재삭제가_그_뒤_다시_넣은_같은_영상의_행을_복원에서_빼지_않는다() throws Exception {
        String first = addedId(artist, "https://youtu.be/MMMMMMMMM01", "처음 넣은 영상");
        deleteLink(artist, first).andExpect(status().isNoContent());
        String again = addedId(artist, "https://youtu.be/MMMMMMMMM01", "다시 넣은 영상");
        deleteLink(artist, first).andExpect(status().isNoContent());
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?::uuid", again);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?::uuid",
                OffsetDateTime.class,
                again);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(again));
    }

    @Test
    void 오래_연_트랜잭션이_사고_뒤_다시_넣은_행을_지워도_그_영상의_백업_행은_복원되지_않는다() throws Exception {
        try (Connection longTransaction = dataSource.getConnection();
                Statement statement = longTransaction.createStatement()) {
            longTransaction.setAutoCommit(false);
            statement.execute("SELECT now()");
            UUID lost = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "사고로 지운 영상");
            List<String> backup = backupOfTable();
            jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
            OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                    "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);
            UUID readded = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "다시 넣은 영상");
            statement.executeUpdate("DELETE FROM performance_video_links WHERE id = '" + readded + "'");
            longTransaction.commit();

            restore(backup, accidentAt);
        }

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void 시퀀스가_되감긴_뒤_복원해도_다음_번호는_복원한_행보다_커서_다시_넣고_지운_영상의_백업_행은_되살아나지_않는다() throws Exception {
        long savedLastValue = jdbcTemplate.queryForObject(
                "SELECT last_value FROM performance_video_links_seq", Long.class);
        try {
            UUID lost = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "사고로 지운 영상");
            List<String> backup = backupOfTable();
            jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
            OffsetDateTime firstAccidentAt = jdbcTemplate.queryForObject(
                    "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);
            jdbcTemplate.queryForObject("SELECT setval('performance_video_links_seq', 1, false)", Long.class);
            restore(backup, firstAccidentAt);
            assertThat(linkRows(artist)).as("첫 복원").isOne();

            jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
            OffsetDateTime secondAccidentAt = jdbcTemplate.queryForObject(
                    "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);
            String readded = addedId(artist, "https://youtu.be/MMMMMMMMM01", "다시 넣은 영상");
            deleteLink(artist, readded).andExpect(status().isNoContent());

            restore(backup, secondAccidentAt);

            getLinks(partner, artist.getId().toString())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(0));
        } finally {
            jdbcTemplate.queryForObject(
                    "SELECT setval('performance_video_links_seq', GREATEST(last_value, ?)) FROM performance_video_links_seq",
                    Long.class,
                    savedLastValue);
        }
    }

    @Test
    void 운영자_SQL이_더_작은_UUID로_다시_넣고_지운_같은_영상도_백업_행을_되살리지_않는다() throws Exception {
        UUID lost = insertRow(artist, "YOUTUBE", "MMMMMMMMM01", null, "사고로 지운 영상");
        List<String> backup = backupOfTable();
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", lost);
        OffsetDateTime accidentAt = jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM performance_video_link_deletions WHERE id = ?", OffsetDateTime.class, lost);
        UUID smallerThanLost = UUID.fromString("00000000-0000-7000-8000-000000000001");
        jdbcTemplate.update(
                "INSERT INTO performance_video_links (id, artist_id, platform, video_id, title, created_at)"
                        + " VALUES (?, ?, 'YOUTUBE', 'MMMMMMMMM01', '다시 넣은 영상', now())",
                smallerThanLost,
                artist.getId());
        jdbcTemplate.update("DELETE FROM performance_video_links WHERE id = ?", smallerThanLost);

        restore(backup, accidentAt);

        getLinks(partner, artist.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    private void restore(List<String> backupRows) throws SQLException {
        restore(backupRows, null);
    }

    private void restore(List<String> backupRows, OffsetDateTime accidentAt) throws SQLException {
        restore(backupRows, OffsetDateTime.now(), accidentAt);
    }

    /** @param accidentAt 되돌릴 사고가 잘못된 DELETE였으면 그 기록의 지운 시각. TRUNCATE처럼 기록이 없는 사고면 null이다. */
    /**
     * @param backupAt 백업을 뜬 시각. 지운 링크 기록은 35일치만 남고 검사에 하루 여유를 두므로 34일 이상 지났으면 멈춘다.
     */
    private void restore(List<String> backupRows, OffsetDateTime backupAt, OffsetDateTime accidentAt)
            throws SQLException {
        restore(backupRows, "'%s'::timestamptz".formatted(backupAt), accidentAt, at -> {}, () -> {});
    }

    /**
     * @param backupAtSql 백업 시각을 내는 SQL 식. 복원 트랜잭션 안에서 한 번 계산해, {@code now()} 기준 식이면 시작 검사가 지연과 관계없이 같은 결과를 낸다.
     * @param beforeLock 임시 표를 채운 뒤 표를 잠그기 전에, 복원 트랜잭션 밖에서 일어나는 일. 계산한 백업 시각을 받는다.
     * @param afterLock 표를 잠근 뒤 커밋하기 전에, 복원 트랜잭션 밖에서 일어나는 일.
     */
    private void restore(
            List<String> backupRows,
            String backupAtSql,
            OffsetDateTime accidentAt,
            Consumer<OffsetDateTime> beforeLock,
            Runnable afterLock)
            throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET LOCAL lock_timeout = '3s'");
                OffsetDateTime backupAt;
                try (ResultSet result = statement.executeQuery("SELECT " + backupAtSql)) {
                    result.next();
                    backupAt = result.getObject(1, OffsetDateTime.class);
                }
                statement.execute("""
                        DO $$
                        BEGIN
                            IF now() - '%s'::timestamptz >= interval '34 days' THEN
                                RAISE EXCEPTION '백업이 34일 이상 지나 지운 링크 기록으로 되살아남을 막을 수 없다';
                            END IF;
                        END $$""".formatted(backupAt));
                statement.execute("CREATE TEMP TABLE performance_video_links_restore (LIKE performance_video_links)"
                        + " ON COMMIT DROP");
                statement.execute("INSERT INTO performance_video_links_restore"
                        + " (id, seq, artist_id, platform, video_id, vimeo_hash, title, created_at) VALUES "
                        + String.join(", ", backupRows));
                statement.execute("""
                        DELETE FROM performance_video_links_restore r
                        WHERE NOT EXISTS (
                            SELECT 1 FROM users u
                            WHERE u.id = r.artist_id AND u.role = 'ARTIST' AND u.status <> 'WITHDRAWN')""");
                statement.execute(
                        "SELECT 1 FROM users WHERE id IN (SELECT artist_id FROM performance_video_links_restore)"
                                + " FOR SHARE");
                beforeLock.accept(backupAt);
                statement.execute("LOCK TABLE performance_video_links IN SHARE ROW EXCLUSIVE MODE");
                statement.execute("LOCK TABLE performance_video_link_takedowns IN SHARE MODE");
                afterLock.run();
                statement.execute("""
                        DO $$
                        BEGIN
                            IF clock_timestamp() - '%s'::timestamptz >= interval '34 days' THEN
                                RAISE EXCEPTION '표를 잠근 시각에 백업이 34일 이상 지나, 그 사이 정리된 지운 링크 기록으로 되살아남을 막을 수 없다';
                            END IF;
                        END $$""".formatted(backupAt));
                if (accidentAt != null) {
                    try (PreparedStatement accident = connection.prepareStatement(
                            "DELETE FROM performance_video_link_deletions WHERE deleted_at = ?")) {
                        accident.setObject(1, accidentAt);
                        accident.executeUpdate();
                    }
                }
                statement.execute("DELETE FROM performance_video_links_restore r"
                        + " USING performance_video_link_deletions d WHERE r.id = d.id AND r.artist_id = d.artist_id");
                statement.execute("""
                        DELETE FROM performance_video_links_restore r USING performance_video_link_deletions d
                        WHERE r.artist_id = d.artist_id AND r.platform = d.platform AND r.video_id = d.video_id
                          AND d.link_seq > r.seq""");
                statement.execute("""
                        DELETE FROM performance_video_links_restore r USING performance_video_link_takedowns t
                        WHERE r.platform = t.platform AND r.video_id = t.video_id
                          AND (t.artist_id IS NULL OR t.artist_id = r.artist_id) AND r.created_at <= t.recorded_at""");
                statement.execute("""
                        DELETE FROM performance_video_links_restore r USING performance_video_links l
                        WHERE r.id = l.id
                           OR (r.artist_id = l.artist_id AND r.platform = l.platform AND r.video_id = l.video_id)""");
                statement.execute("ALTER TABLE performance_video_links DISABLE TRIGGER " + GUARD_TRIGGER);
                statement.execute("ALTER TABLE performance_video_links DISABLE TRIGGER " + COMMIT_AGE_TRIGGER);
                statement.execute("INSERT INTO performance_video_links"
                        + " SELECT id, seq, artist_id, platform, video_id, vimeo_hash, title, created_at"
                        + " FROM performance_video_links_restore");
                statement.execute("SELECT setval('performance_video_links_seq', GREATEST("
                        + "(SELECT last_value FROM performance_video_links_seq),"
                        + " (SELECT coalesce(max(seq), 0) FROM performance_video_links),"
                        + " (SELECT coalesce(max(link_seq), 0) FROM performance_video_link_deletions)))");
                statement.execute("""
                        DO $$
                        BEGIN
                            IF EXISTS (
                                SELECT 1 FROM performance_video_links l JOIN users u ON u.id = l.artist_id
                                WHERE u.role <> 'ARTIST' OR u.status NOT IN ('ACTIVE', 'SUSPENDED')) THEN
                                RAISE EXCEPTION '복원한 행의 사용자가 ARTIST가 아니거나 ACTIVE·SUSPENDED가 아니다';
                            END IF;
                            IF EXISTS (
                                SELECT 1 FROM performance_video_links GROUP BY artist_id HAVING count(*) > 10) THEN
                                RAISE EXCEPTION '복원으로 아티스트당 공연 영상 링크가 10개를 넘는다';
                            END IF;
                        END $$""");
                statement.execute("ALTER TABLE performance_video_links ENABLE TRIGGER " + GUARD_TRIGGER);
                statement.execute("ALTER TABLE performance_video_links ENABLE TRIGGER " + COMMIT_AGE_TRIGGER);
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    /** runbook "공연 영상 링크 신고 처리 SQL"로 YouTube 영상 하나를 신고 처리한다(맞는 행이 있으면 함께 지운다). */
    private void recordTakedown(String videoId, String targetArtistId) throws IOException {
        jdbcTemplate.execute(PerformanceVideoLinkTakedownRunbookTest.takedownSql("YOUTUBE", videoId, targetArtistId));
    }

    /**
     * runbook SQL을 psql처럼 새 연결에서 돌리고 SQLState를 돌려준다. 성공하면 "OK"다. BEGIN 뒤에 실패하면 열린 트랜잭션을 되돌린다.
     */
    private String runOnOwnConnection(String sql) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try {
                statement.execute(sql);
                return "OK";
            } catch (SQLException e) {
                statement.execute("ROLLBACK");
                return e.getSQLState();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 지금 표의 행을 백업 파일의 행처럼 VALUES 한 줄씩 뜬다. */
    private List<String> backupOfTable() {
        return jdbcTemplate.queryForList(
                "SELECT format('(%L, %L, %L, %L, %L, %L, %L, %L)', id, seq, artist_id, platform, video_id, vimeo_hash,"
                        + " title, created_at) FROM performance_video_links",
                String.class);
    }

    private static String backupRow(UUID id, UUID artistId, String videoId) {
        return "('%s', %d, '%s', 'YOUTUBE', '%s', NULL, '백업 영상', now())"
                .formatted(id, BACKUP_SEQ.incrementAndGet(), artistId, videoId);
    }

    private long recordCount(UUID id) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM performance_video_link_deletions WHERE id = ?", Long.class, id);
    }

    private long totalRows() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM performance_video_links", Long.class);
    }

    private String commitAgeTriggerState() {
        return jdbcTemplate.queryForObject(
                "SELECT tgenabled::text FROM pg_trigger WHERE tgname = ? AND tgrelid = 'performance_video_links'::regclass",
                String.class,
                COMMIT_AGE_TRIGGER);
    }

    private String guardTriggerState() {
        return jdbcTemplate.queryForObject(
                "SELECT tgenabled::text FROM pg_trigger WHERE tgname = ? AND tgrelid = 'performance_video_links'::regclass",
                String.class,
                GUARD_TRIGGER);
    }
}
