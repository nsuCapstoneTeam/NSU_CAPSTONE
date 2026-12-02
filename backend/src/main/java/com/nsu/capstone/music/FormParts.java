package com.nsu.capstone.music;

import java.util.List;

/** 요청의 파트를 읽는 창구. 파싱은 read()를 부를 때 시작한다(ADR music_upload/04 §2). */
interface FormParts {

    List<FormPart> read();
}
