package com.nsu.capstone.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import tools.jackson.databind.JsonNode;

/** 스레드 목록 한 쪽의 SQL 수는 항목·작성자 수와 관계없이 같다(10 행사 댓글 API §10 "쿼리 수"). */
class CommentThreadListQueryCountIntegrationTest extends CommentIntegrationTestBase {

    private static final AtomicInteger STATEMENTS = new AtomicInteger();
    private static final Set<String> STATEMENT_METHODS = Set.of("prepareStatement", "prepareCall", "createStatement");

    @Test
    void 스레드_목록_한_쪽의_SQL_수는_두_역할_작성자가_한_명씩일_때와_스무_명일_때가_같다() throws Exception {
        giveProfile(partner, "김담당", "남서울문화재단");
        String twoItemsEventId = publicEventId();
        postComment(partner, twoItemsEventId, "담당자 댓글").andExpect(status().isCreated());
        insertRoot("0192f3a4-0000-7000-8000-000000000100", twoItemsEventId, artistWithProfile(0), "아티스트 댓글", NOW);
        String twentyItemsEventId = publicEventId();
        for (int i = 1; i <= 20; i++) {
            User author = i % 2 == 0
                    ? artistWithProfile(i)
                    : partnerWithProfile("author" + i + "@example.com", "담당" + i, "재단" + i);
            insertRoot(
                    String.format("0192f3a4-0000-7000-8000-%012d", i),
                    twentyItemsEventId,
                    author,
                    "댓글 " + i,
                    NOW.plusSeconds(i));
        }
        // 첫 요청에서만 생기는 준비 작업이 세는 값에 섞이지 않게 한 번 불러 둔다
        getThreads(partner, twoItemsEventId).andExpect(status().isOk());

        int twoItems = countStatements(() -> getThreads(partner, twoItemsEventId));
        int twentyItems = countStatements(() -> getThreads(partner, twentyItemsEventId, "size=20"));

        assertThat(twoItems).as("항목 둘(두 역할)일 때 SQL 수").isPositive();
        assertThat(twentyItems).as("항목 스무 개·작성자 스무 명일 때 SQL 수").isEqualTo(twoItems);
    }

    private User artistWithProfile(int number) {
        User artist = newUser(UserRole.ARTIST, "artist" + number + "@example.com");
        giveArtistProfile(artist, "밴드" + number);
        return artist;
    }

    private int countStatements(Request request) throws Exception {
        STATEMENTS.set(0);
        JsonNode page = json(request.send().andExpect(status().isOk()));
        assertThat(page.get("items")).isNotEmpty();
        return STATEMENTS.get();
    }

    @FunctionalInterface
    private interface Request {
        org.springframework.test.web.servlet.ResultActions send() throws Exception;
    }

    /** 응용이 보내는 SQL(prepareStatement·createStatement 호출)을 센다. 트랜잭션 제어는 세지 않는다. */
    @TestConfiguration
    static class StatementCounting {

        @Bean
        static BeanPostProcessor statementCountingDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof DataSource dataSource && !(bean instanceof CountingDataSource)
                            ? new CountingDataSource(dataSource)
                            : bean;
                }
            };
        }
    }

    static final class CountingDataSource extends DelegatingDataSource {

        CountingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return counting(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return counting(super.getConnection(username, password));
        }

        private static Connection counting(Connection target) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (STATEMENT_METHODS.contains(method.getName())) {
                            STATEMENTS.incrementAndGet();
                        }
                        try {
                            return method.invoke(target, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }
    }
}
