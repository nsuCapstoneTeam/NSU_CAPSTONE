package com.nsu.capstone.community.author;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nsu.capstone.artist.profile.ArtistProfiles;
import com.nsu.capstone.global.text.LikePattern;
import com.nsu.capstone.identity.application.AccountWriteAccess;
import com.nsu.capstone.identity.repository.UserRepository;
import com.nsu.capstone.partner.profile.application.EventPartnerProfiles;
import com.nsu.capstone.verification.identity.IdentityVerifications;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** 작성자 후보가 1만 명을 넘으면 경고 로그를 남긴다. 검색어와 이름은 넣지 않는다(ADR board_posts/03 "로그와 알림"). */
class CommunityAuthorsCandidateLogTest {

    private static final String SECRET = "비밀검색어표식";

    private final ArtistProfiles artistProfiles = mock(ArtistProfiles.class);
    private final EventPartnerProfiles partnerProfiles = mock(EventPartnerProfiles.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CommunityAuthors authors = new CommunityAuthors(
            mock(AccountWriteAccess.class), mock(IdentityVerifications.class), artistProfiles, partnerProfiles, users);

    private final Logger logger = (Logger) LoggerFactory.getLogger(CommunityAuthors.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void capture() {
        appender.start();
        logger.addAppender(appender);
        when(users.findAllByIdIn(any())).thenReturn(List.of());
    }

    @AfterEach
    void release() {
        logger.detachAppender(appender);
    }

    @Test
    void 후보가_1만_명을_넘으면_후보_수만_담은_경고를_남긴다() {
        when(artistProfiles.idsWithNameLike(any())).thenReturn(ids(6000));
        when(partnerProfiles.idsWithDisplayNameLike(any())).thenReturn(ids(4001));

        authors.idsNamedLike(LikePattern.containing(SECRET));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).isEqualTo("게시글 검색의 작성자 후보가 많다: 10001명");
            assertThat(event.getFormattedMessage()).doesNotContain(SECRET);
        });
    }

    @Test
    void 후보가_정확히_1만_명이면_경고하지_않는다() {
        when(artistProfiles.idsWithNameLike(any())).thenReturn(ids(10000));
        when(partnerProfiles.idsWithDisplayNameLike(any())).thenReturn(List.of());

        authors.idsNamedLike(LikePattern.containing(SECRET));

        assertThat(appender.list).isEmpty();
    }

    private static List<UUID> ids(int count) {
        return Stream.generate(UUID::randomUUID).limit(count).toList();
    }
}
