package com.nsu.capstone.verification.externalaccount.application;

import com.nsu.capstone.admin.artist.application.ExternalAccountLedgerSource;
import com.nsu.capstone.admin.artist.application.HistoryPage;
import com.nsu.capstone.admin.artist.application.HistoryWindow;
import com.nsu.capstone.admin.artist.domain.ExternalAccountActor;
import com.nsu.capstone.admin.artist.domain.ExternalAccountEvent;
import com.nsu.capstone.admin.artist.domain.ExternalAccountEventType;
import com.nsu.capstone.admin.artist.domain.ExternalAccountRemovalReason;
import com.nsu.capstone.admin.artist.domain.ExternalAccountStanding;
import com.nsu.capstone.admin.artist.domain.ExternalPlatform;
import com.nsu.capstone.verification.externalaccount.domain.AuditActor;
import com.nsu.capstone.verification.externalaccount.domain.AuditEvent;
import com.nsu.capstone.verification.externalaccount.domain.AuditEventType;
import com.nsu.capstone.verification.externalaccount.domain.AuditReason;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccount;
import com.nsu.capstone.verification.externalaccount.domain.ExternalAccountProvider;
import com.nsu.capstone.verification.externalaccount.repository.ExternalAccountRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 관리자 API에 외부 계정 연결을 내주는 입구(ADR admin_system/00 10번). 플랫폼 계정 ID는 내주지 않는다. */
@Component
@RequiredArgsConstructor
class AdminExternalAccountLedger implements ExternalAccountLedgerSource {

    private final ExternalAccountRepository accounts;

    @Override
    public List<ExternalAccountStanding> standing(UUID artistId) {
        return accounts.findByArtist(artistId).stream()
                .map(AdminExternalAccountLedger::standingOf)
                .toList();
    }

    @Override
    public HistoryPage<ExternalAccountEvent> history(UUID artistId, HistoryWindow window) {
        List<ExternalAccountEvent> items = accounts.findAuditEvents(artistId, window.size(), window.offset()).stream()
                .map(AdminExternalAccountLedger::eventOf)
                .toList();
        return HistoryPage.of(items, window, accounts.countAuditEvents(artistId));
    }

    private static ExternalAccountEvent eventOf(AuditEvent event) {
        return new ExternalAccountEvent(
                event.id(),
                event.externalAccountId(),
                platformOf(event.provider()),
                eventTypeOf(event.type()),
                actorOf(event.actor()),
                reasonOf(event.reason()),
                event.occurredAt());
    }

    private static ExternalAccountStanding standingOf(ExternalAccount account) {
        return new ExternalAccountStanding(
                platformOf(account.provider()), account.connectedAt(), account.refreshedAt());
    }

    // default를 두지 않는다. 플랫폼이 늘면 여기서 컴파일이 깨진다
    private static ExternalPlatform platformOf(ExternalAccountProvider provider) {
        return switch (provider) {
            case YOUTUBE -> ExternalPlatform.YOUTUBE;
            case SPOTIFY -> ExternalPlatform.SPOTIFY;
        };
    }

    private static ExternalAccountEventType eventTypeOf(AuditEventType type) {
        return switch (type) {
            case CONNECTED -> ExternalAccountEventType.CONNECTED;
            case DISCONNECTED -> ExternalAccountEventType.DISCONNECTED;
        };
    }

    private static ExternalAccountActor actorOf(AuditActor actor) {
        return switch (actor) {
            case ARTIST -> ExternalAccountActor.ARTIST;
            case SYSTEM -> ExternalAccountActor.SYSTEM;
            case OPERATOR -> ExternalAccountActor.OPERATOR;
        };
    }

    private static ExternalAccountRemovalReason reasonOf(AuditReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case CHANNEL_NOT_PUBLIC -> ExternalAccountRemovalReason.CHANNEL_NOT_PUBLIC;
            case UNVERIFIED_30_DAYS -> ExternalAccountRemovalReason.UNVERIFIED_30_DAYS;
            case TAKEDOWN_RIGHTS -> ExternalAccountRemovalReason.TAKEDOWN_RIGHTS;
            case TAKEDOWN_IMPERSONATION -> ExternalAccountRemovalReason.TAKEDOWN_IMPERSONATION;
        };
    }
}
