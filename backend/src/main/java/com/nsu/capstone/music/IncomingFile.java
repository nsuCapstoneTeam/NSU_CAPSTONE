package com.nsu.capstone.music;

import org.springframework.core.io.InputStreamSource;

/** 업로드로 받은 파일 하나. 크기와 다시 열 수 있는 내용만 안다. 파일 이름과 Content-Type은 쓰지 않는다. */
record IncomingFile(long size, InputStreamSource content) {}
