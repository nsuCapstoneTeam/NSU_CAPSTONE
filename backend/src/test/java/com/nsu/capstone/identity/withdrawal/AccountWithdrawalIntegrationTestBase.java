package com.nsu.capstone.identity.withdrawal;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;

/** 탈퇴가 지우는 표에 회원의 데이터를 운영자 SQL처럼 직접 넣는다. */
public abstract class AccountWithdrawalIntegrationTestBase extends EventIntegrationTestBase {

    /** 기반 클래스가 지우지 않는 표를 FK 순서로 지워 다른 테스트의 users 정리가 막히지 않게 한다. */
    @AfterEach
    void deleteWithdrawalData() {
        for (String table : new String[] {
            "offers",
            "saved_artists",
            "profile_images",
            "profile_image_deletions",
            "board_posts",
            "event_comments",
            "ai_analysis_consents",
            "ai_recommendation_revisions",
            "audio_url_issuances",
            "recommendation_result_items",
            "recommendation_results",
            "music_rights_licenses",
            "music_audio_revisions",
            "music",
            "identity_verifications",
            "identity_verification_attempts",
            "evidence_verifications",
            "evidence_verification_audit_events",
            "evidence_verification_wishes",
            "external_accounts",
            "external_account_audit_events",
            "artist_schedules",
            "artist_profiles",
            "event_partner_profiles",
            "user_terms_agreements",
            "oauth_accounts",
            "events"
        }) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }

    protected String withdraw(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT withdraw_account(?)", String.class, userId);
    }

    protected void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    protected long count(String table, String column, User user) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, user.getId());
    }

    /** 탈퇴가 처리하는 모든 표에 데이터가 있는 ACTIVE 아티스트 */
    protected User seededArtist(String name) {
        User artist = newUser(UserRole.ARTIST, name + "@example.com");
        UUID id = artist.getId();
        loginData(artist);
        jdbcTemplate.update("""
                INSERT INTO artist_profiles (user_id, name, artist_types, genres, region_codes, updated_at)
                VALUES (?, '밴드', '{BAND}', '{ROCK}', '{11}', now())
                """, id);
        jdbcTemplate.update("""
                INSERT INTO artist_schedules (id, user_id, start_at, end_at, status)
                VALUES (?, ?, '2026-12-12 18:00:00+09', '2026-12-12 19:00:00+09', 'AVAILABLE')
                """, uuidV7Generator.generate(), id);
        externalAccount(artist);
        evidence(artist);
        evidenceVerificationWish(artist);
        UUID verification = identityVerification(artist);
        UUID live = registeredSong(artist, verification);
        UUID deleted = registeredSong(artist, verification);
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now() - interval '1 day', deleted_reason = 'ARTIST_DELETED'"
                        + " WHERE id = ?",
                deleted);
        jdbcTemplate.update("""
                INSERT INTO ai_analysis_consents (id, artist_id, consent_version, consented_at)
                VALUES (?, ?, 'v1', now())
                """, uuidV7Generator.generate(), id);
        jdbcTemplate.update("INSERT INTO ai_recommendation_revisions (artist_id, revision) VALUES (?, 1)", id);
        jdbcTemplate.update("""
                INSERT INTO profile_images (user_id, object_key, width, height, byte_size, updated_at)
                VALUES (?, ?, 100, 100, 100, now())
                """, id, "private/profile-images/" + UUID.randomUUID());

        User host = newUser(UserRole.EVENT_PARTNER, name + "-host@example.com");
        UUID event = event(host, null);
        saveArtist(host, artist);
        UUID result = recommendationResult(event, host, live);
        jdbcTemplate.update("""
                INSERT INTO offers (id, event_id, event_partner_id, artist_id, initiator, status, fee, message,
                                    event_revision, created_at, closed_at)
                VALUES (?, ?, ?, ?, 'ARTIST', 'SENT', 500000, '안녕하세요', 0, now(), NULL)
                """, uuidV7Generator.generate(), event, host.getId(), id);
        // 아티스트 자신이 받은 재생 주소 기록(탈퇴 트리거가 user_id로 지운다)
        jdbcTemplate.update("""
                INSERT INTO audio_url_issuances
                    (id, source, user_id, recommendation_result_id, music_id, audio_revision, issued_at, expires_at)
                VALUES (?, 'EVENT_RECOMMENDATION', ?, ?, ?, 1, now(), now() + interval '10 minutes')
                """, uuidV7Generator.generate(), id, result, live);
        comment(event, artist);
        boardPost(artist);
        return artist;
    }

    /** 활성 행사 하나, 삭제한 행사 하나, 프로필이 있는 ACTIVE 행사 담당자 */
    protected User seededEventPartner(String name) {
        User owner = newUser(UserRole.EVENT_PARTNER, name + "@example.com");
        loginData(owner);
        jdbcTemplate.update("""
                INSERT INTO event_partner_profiles (user_id, name, event_types, region_codes, updated_at)
                VALUES (?, '담당자', '{CONCERT}', '{11}', now())
                """, owner.getId());
        event(owner, null);
        event(owner, "2026-10-01 00:00:00+09");
        return owner;
    }

    protected void loginData(User user) {
        jdbcTemplate.update(
                """
                INSERT INTO oauth_accounts (id, user_id, provider, provider_user_id, created_at)
                VALUES (?, ?, 'GOOGLE', ?, now())
                """, uuidV7Generator.generate(), user.getId(), UUID.randomUUID().toString());
        jdbcTemplate.update("""
                INSERT INTO user_terms_agreements (id, user_id, term_id, version, agreed_at)
                VALUES (?, ?, 'service', 'v1', now())
                """, uuidV7Generator.generate(), user.getId());
    }

    protected void externalAccount(User artist) {
        UUID accountId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO external_accounts (id, artist_id, provider, provider_account_id, connected_at, refreshed_at)
                VALUES (?, ?, 'YOUTUBE', ?, now(), now())
                """, accountId, artist.getId(), UUID.randomUUID().toString());
        jdbcTemplate.update("""
                INSERT INTO external_account_works
                    (external_account_id, artist_id, provider_work_id, position, refreshed_at)
                VALUES (?, ?, 'video', 0, now())
                """, accountId, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO external_account_audit_events
                    (id, artist_id, external_account_id, provider, event_type, actor, occurred_at)
                VALUES (?, ?, ?, 'YOUTUBE', 'CONNECTED', 'ARTIST', now())
                """, uuidV7Generator.generate(), artist.getId(), accountId);
    }

    protected void evidence(User artist) {
        UUID evidenceId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO evidence_verifications (id, artist_id, verification_type, verified_at)
                VALUES (?, ?, 'OFFICIAL_ACTIVITY', now())
                """, evidenceId, artist.getId());
        jdbcTemplate.update("""
                INSERT INTO evidence_verification_audit_events
                    (id, artist_id, evidence_verification_id, verification_type, event_type, operator, occurred_at)
                VALUES (?, ?, ?, 'OFFICIAL_ACTIVITY', 'GRANTED', 'octocat', now())
                """, uuidV7Generator.generate(), artist.getId(), evidenceId);
    }

    protected void evidenceVerificationWish(User artist) {
        jdbcTemplate.update("""
                INSERT INTO evidence_verification_wishes (artist_id, verification_type, wished_at)
                VALUES (?, 'BUSINESS_REGISTRATION', now())
                """, artist.getId());
    }

    protected UUID identityVerification(User owner) {
        UUID attemptId = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verification_attempts (id, user_id, status, created_at, expires_at, closed_at)
                VALUES (?, ?, 'VERIFIED', now(), now() + interval '15 minutes', now())
                """, attemptId, owner.getId());
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO identity_verifications (id, user_id, attempt_id, source, verified_at)
                VALUES (?, ?, ?, 'SANDBOX', now())
                """, id, owner.getId(), attemptId);
        return id;
    }

    protected UUID registeredSong(User artist, UUID verificationId) {
        UUID id = uuidV7Generator.generate();
        byte[] sha256 = new byte[32];
        ThreadLocalRandom.current().nextBytes(sha256);
        jdbcTemplate.update(
                """
                INSERT INTO music (id, artist_id, title, is_cover, is_own_composition, has_third_party_rights,
                    is_collectively_managed, rights_basis, rights_warranty_version, rights_warranted_at,
                    upload_sha256, audio_revision, registration_number, registration_matched_at,
                    registration_identity_verification_id, registration_certificate_key, registration_registry,
                    created_at)
                VALUES (?, ?, '곡', false, true, false, false, 'VERIFIED', 'v1', now(), ?, 1, ?, now(), ?, ?, 'DEMO',
                    now())
                """,
                id,
                artist.getId(),
                sha256,
                "DEMO-" + id.toString().substring(24),
                verificationId,
                "private/rights-evidence/" + UUID.randomUUID());
        return id;
    }

    protected UUID event(User owner, String deletedAt) {
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO events (id, event_partner_id, status, name, event_type, start_at, end_at,
                    performance_minutes, venue, region_code, genres, budget_min, budget_max, expected_audience,
                    description, visibility, rehearsal, stage_size, microphones, instruments, other_conditions,
                    created_at, updated_at, deleted_at, idempotency_key, request_hash)
                VALUES (?, ?, 'OPEN', '축제', 'CONCERT', '2026-11-06 18:00:00+09', '2026-11-06 19:00:00+09', 40,
                    '대운동장', '11680', '{ROCK}', 0, 1000, 100, '담당자 010-0000-0000', 'PUBLIC', '리허설', '8m', '2개',
                    '드럼', '기타', '2026-09-01 00:00:00+09', '2026-09-01 00:00:00+09', CAST(? AS timestamptz), ?,
                    repeat('a', 64))
                """, id, owner.getId(), deletedAt, UUID.randomUUID());
        return id;
    }

    /** {@code musicId}가 있으면 그 곡 한 줄을 담은 추천 결과 */
    protected UUID recommendationResult(UUID eventId, User requester, UUID musicId) {
        UUID id = uuidV7Generator.generate();
        jdbcTemplate.update("""
                INSERT INTO recommendation_results (id, event_id, requested_by, created_at, event_type, genres,
                    keyphrase, mapping_version, event_fingerprint, fingerprint_version)
                VALUES (?, ?, ?, now(), 'CONCERT', '{ROCK}', 'rock', 1, repeat('a', 64), 1)
                """, id, eventId, requester.getId());
        if (musicId != null) {
            jdbcTemplate.update("""
                    INSERT INTO recommendation_result_items
                        (result_id, rank, music_id, audio_revision, music_similarity, passed_conditions)
                    VALUES (?, 1, ?, 1, 50, '{ACCOUNT_ACTIVE}')
                    """, id, musicId);
        }
        return id;
    }

    protected void saveArtist(User eventPartner, User artist) {
        jdbcTemplate.update(
                "INSERT INTO saved_artists (event_partner_id, artist_id, saved_at) VALUES (?, ?, now())",
                eventPartner.getId(),
                artist.getId());
    }

    protected void comment(UUID eventId, User author) {
        jdbcTemplate.update("""
                INSERT INTO event_comments (id, event_id, author_id, body, created_at, edited_at)
                VALUES (?, ?, ?, '댓글', now(), now())
                """, uuidV7Generator.generate(), eventId, author.getId());
    }

    protected void boardPost(User author) {
        jdbcTemplate.update("""
                INSERT INTO board_posts (id, author_id, category, title, body, created_at, idempotency_key, request_hash)
                VALUES (?, ?, 'FREE', '제목', '본문', now(), ?, repeat('a', 64))
                """, uuidV7Generator.generate(), author.getId(), UUID.randomUUID());
    }
}
