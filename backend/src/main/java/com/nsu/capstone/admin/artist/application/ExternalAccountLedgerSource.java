package com.nsu.capstone.admin.artist.application;

import com.nsu.capstone.admin.artist.domain.ExternalAccountStanding;
import java.util.List;
import java.util.UUID;

/** 외부 계정 모듈 안에서 구현한다. 플랫폼 계정 ID와 URL을 돌려주지 않는다(ADR admin_system/00 10번). */
public interface ExternalAccountLedgerSource {

    /** 지금 있는 연결. 없으면 빈 목록이다. */
    List<ExternalAccountStanding> standing(UUID artistId);
}
