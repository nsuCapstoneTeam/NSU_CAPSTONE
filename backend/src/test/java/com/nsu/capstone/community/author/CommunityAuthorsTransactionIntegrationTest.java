package com.nsu.capstone.community.author;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nsu.capstone.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;

/** 쓰기 자격 확인과 이름 읽기는 호출자의 트랜잭션 안에서만 한다(14 §10 "트랜잭션 경계"). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class CommunityAuthorsTransactionIntegrationTest {

    @Autowired
    CommunityAuthors authors;

    @Test
    void 트랜잭션_밖에서_쓰기_자격을_확인하면_바로_실패한다() {
        assertThatThrownBy(() -> authors.requireWriter(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void 트랜잭션_밖에서_표시_이름을_읽으면_바로_실패한다() {
        assertThatThrownBy(() -> authors.displayOf(List.of(UUID.randomUUID())))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
