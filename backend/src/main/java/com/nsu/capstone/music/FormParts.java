package com.nsu.capstone.music;

import java.util.List;

/** 요청의 파트를 읽는 창구. 파싱은 read()를 부를 때 시작한다(ADR music_upload/04 §2). */
interface FormParts extends AutoCloseable {

    List<FormPart> read();

    /** 받은 파트의 임시 파일을 지운다. 파싱 자리를 놓기 전에 닫아야 임시 파일 합계가 자리 수에 묶인다(ADR §5). */
    @Override
    void close();
}
