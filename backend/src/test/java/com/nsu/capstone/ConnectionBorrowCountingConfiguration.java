package com.nsu.capstone;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * 풀에서 연결을 빌린 횟수를 DataSource 수준에서 센다. 추천의 재확인은 다른 스레드가 빌리므로 스레드를 가리지 않는다. 그래서 이 설정을 쓰는
 * 시험은 {@code app.scheduling.enabled=false}로 예약 작업이 섞이지 않게 한다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ConnectionBorrowCountingConfiguration {

    public static final class BorrowCounter {

        private final AtomicInteger borrows = new AtomicInteger();

        public int count() {
            return borrows.get();
        }
    }

    @Bean
    static BorrowCounter borrowCounter() {
        return new BorrowCounter();
    }

    @Bean
    static BeanPostProcessor borrowCountingDataSourcePostProcessor(BorrowCounter counter) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!(bean instanceof DataSource dataSource)) {
                    return bean;
                }
                return new DelegatingDataSource(dataSource) {
                    @Override
                    public Connection getConnection() throws SQLException {
                        counter.borrows.incrementAndGet();
                        return super.getConnection();
                    }
                };
            }
        };
    }
}
