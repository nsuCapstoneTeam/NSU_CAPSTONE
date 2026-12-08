package com.nsu.capstone.community.author;

import com.nsu.capstone.identity.domain.UserRole;
import org.jspecify.annotations.Nullable;

/** 작성자의 역할과 표시 이름. 프로필이 없거나 탈퇴했으면 이름이 없다(10 행사 댓글 API §4.1, 14 게시판 API §4.1). */
public record AuthorDisplay(UserRole role, @Nullable String name) {}
