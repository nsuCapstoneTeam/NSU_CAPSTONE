package com.nsu.capstone.comment.application;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** 작성자 여러 명의 표시 이름을 한 번에 읽는 입구(10 행사 댓글 API §4.1). 이름은 댓글에 복사하지 않는다. */
interface AuthorNames {

    Map<UUID, AuthorName> find(Collection<UUID> authorIds);
}
