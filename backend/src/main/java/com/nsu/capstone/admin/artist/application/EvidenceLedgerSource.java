package com.nsu.capstone.admin.artist.application;

import com.nsu.capstone.admin.artist.domain.EvidenceEvent;
import com.nsu.capstone.admin.artist.domain.EvidenceStanding;
import java.util.List;
import java.util.UUID;

/** 증빙 모듈 안에서 구현한다. 관리자 쪽이 증빙 기록에 닿는 유일한 길이다(ADR admin_system/00 10번). */
public interface EvidenceLedgerSource {

    /** 지금 있는 기록. 없으면 빈 목록이다. */
    List<EvidenceStanding> standing(UUID artistId);

    /** 감사 기록을 최근 것부터, 같은 시각이면 `eventId` 역순으로 준다. */
    HistoryPage<EvidenceEvent> history(UUID artistId, HistoryWindow window);
}
