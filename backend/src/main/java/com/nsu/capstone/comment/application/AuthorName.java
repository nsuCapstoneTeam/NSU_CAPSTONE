package com.nsu.capstone.comment.application;

import com.nsu.capstone.identity.domain.UserRole;
import org.jspecify.annotations.Nullable;

/** 작성자의 역할과 표시 이름. 프로필이 없거나 탈퇴했으면 이름이 없다. */
record AuthorName(UserRole role, @Nullable String name) {}
