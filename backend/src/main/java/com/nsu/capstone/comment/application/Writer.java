package com.nsu.capstone.comment.application;

import com.nsu.capstone.identity.domain.UserRole;
import java.util.UUID;

/** 쓰기 자격을 갖춘 사용자. {@link CommentWriters#require}만 만든다. */
record Writer(UUID id, UserRole role) {}
