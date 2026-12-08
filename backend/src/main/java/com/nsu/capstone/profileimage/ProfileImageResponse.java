package com.nsu.capstone.profileimage;

import io.swagger.v3.oas.annotations.media.Schema;

record ProfileImageResponse(
        @Schema(types = {"string", "null"}) ProfileImageUrl profileImageUrl) {}
