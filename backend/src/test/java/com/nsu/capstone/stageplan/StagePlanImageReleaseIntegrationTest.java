package com.nsu.capstone.stageplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import com.nsu.capstone.event.application.EventAccess;
import com.nsu.capstone.event.application.EventAccess.Operation;
import com.nsu.capstone.global.image.NormalizedImage;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 정규화한 이미지는 저장소 PUT이 끝나면 놓는다. 이후 DB 트랜잭션과 응답 만들기에는 길이만 쓴다(ADR event_stage_plan/00 D4 "메모리"). */
@Import(StagePlanImageReleaseIntegrationTest.WatchedStore.class)
class StagePlanImageReleaseIntegrationTest extends StagePlanUploadTestBase {

    /** 저장소가 받은 이미지를 약한 참조로만 기억한다. 목 객체는 호출 인자를 붙들어 수거를 가리므로 손으로 감싼다. */
    static final AtomicReference<WeakReference<NormalizedImage>> UPLOADED = new AtomicReference<>();

    @MockitoSpyBean
    EventAccess access;

    @Test
    void 저장소_PUT이_끝나면_짧은_트랜잭션이_시작될_때_정규화한_이미지를_놓았다() throws Exception {
        UUID eventId = newEvent();
        UPLOADED.set(null);
        AtomicBoolean checked = new AtomicBoolean();
        AtomicBoolean released = new AtomicBoolean();
        AtomicBoolean collectorRan = new AtomicBoolean();
        doAnswer(call -> {
                    WeakReference<NormalizedImage> image = UPLOADED.get();
                    if (image != null) {
                        for (int i = 0; i < 5 && image.get() != null; i++) {
                            WeakReference<Object> control = unreferenced();
                            System.gc();
                            Thread.sleep(50);
                            collectorRan.compareAndSet(false, control.get() == null);
                        }
                        released.set(image.get() == null);
                        checked.set(true);
                    }
                    return call.callRealMethod();
                })
                .when(access)
                .load(any(), any(), eq(Operation.UPDATE));

        ResponseEntity<String> response = upload(partner, eventId.toString(), photo(64, 64));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(checked).as("PUT 뒤에 짧은 트랜잭션이 시작됐다").isTrue();
        // -XX:+DisableExplicitGC 같은 설정이면 System.gc()가 약한 참조를 비우지 않는다. 제어 객체도 남았으면 판정하지 않는다
        assumeTrue(released.get() || collectorRan.get(), "System.gc()가 약한 참조를 비우지 않아 수거 여부를 판정할 수 없다");
        assertThat(released).as("짧은 트랜잭션 안에서 정규화한 이미지가 수거 가능했다").isTrue();
    }

    /** 만들자마자 강한 참조를 놓는 제어 객체. System.gc()가 실제로 약한 참조를 비우는지 가린다. */
    private static WeakReference<Object> unreferenced() {
        return new WeakReference<>(new Object());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class WatchedStore {

        @Bean
        static BeanPostProcessor watchPuts() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof StagePlanStore store ? new Watching(store) : bean;
                }
            };
        }
    }

    private record Watching(StagePlanStore delegate) implements StagePlanStore {

        @Override
        public void put(String objectKey, NormalizedImage image) {
            delegate.put(objectKey, image);
            UPLOADED.set(new WeakReference<>(image));
        }

        @Override
        public void requirePermanentDeletes() {
            delegate.requirePermanentDeletes();
        }

        @Override
        public Optional<SignedUrl> presign(String objectKey, Duration ttl) {
            return delegate.presign(objectKey, ttl);
        }

        @Override
        public Set<String> deleteAll(Collection<String> objectKeys) {
            return delegate.deleteAll(objectKeys);
        }
    }
}
