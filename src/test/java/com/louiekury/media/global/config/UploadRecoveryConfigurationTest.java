package com.louiekury.media.global.config;

import com.louiekury.media.upload.adapter.in.scheduler.UploadRecoverySchedulerAdapter;
import com.louiekury.media.upload.adapter.out.mysql.entity.UploadRecoveryCheckpointEntity;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadRecoveryCheckpointRepository;
import com.louiekury.media.upload.application.port.in.command.RecoverUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import com.louiekury.media.upload.application.port.out.RecordUploadRecoveryObservationPort;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class UploadRecoveryConfigurationTest {
    @Test
    @DisplayName("활성 설정이 없거나 거짓이면 자동 재검사가 등록되지 않는다")
    void leavesSchedulingDisabledByDefault() {
        for (var properties : List
            .of(Map.<String, Object>of(), Map.<String, Object>of("media.upload-recovery.enabled", "false"))) {
            try (var context = contextWith(properties)) {
                context.refresh();

                assertTrue(context.getBeansOfType(UploadRecoverySchedulerAdapter.class).isEmpty());
                assertTrue(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class).isEmpty());
            }
        }
    }

    @Test
    @DisplayName("재검사를 켜면 조립된 스케줄러가 설정한 크기의 페이지를 자동 호출한다")
    void invokesOneScheduledPageWhenEnabled() throws InterruptedException {
        try (var context = contextWith(
            Map
                .of(
                    "media.upload-recovery.enabled",
                    "true",
                    "media.upload-recovery.fixed-delay",
                    "1h",
                    "media.upload-recovery.grace-period",
                    "0s",
                    "media.upload-recovery.page-size",
                    "100"
                )
        )) {
            var queries = new ArrayBlockingQueue<GetPreparedUploadJobsRequestDto>(2);
            context.registerBean(RecoverUploadJobUseCase.class, () -> new RecoverUploadJobUseCase() {
                @Override
                public RecoverUploadJobResultDto recoverUploadJob(UUID jobId) {
                    return fail("자동 재검사는 한 페이지를 처리해야 합니다");
                }

                @Override
                public RecoverPreparedUploadJobsResultDto recoverPreparedUploadJobs(
                    GetPreparedUploadJobsRequestDto query
                ) {
                    queries.add(query);
                    return new RecoverPreparedUploadJobsResultDto(List.of(), null);
                }
            });

            context.refresh();

            assertNotNull(context.getBean(UploadRecoverySchedulerAdapter.class));
            assertNotNull(context.getBean(RecordUploadRecoveryObservationPort.class));
            var query = queries.poll(10, TimeUnit.SECONDS);
            assertNotNull(query, "스케줄러가 첫 페이지를 호출해야 합니다");
            assertEquals(100, query.getLimit());
            assertTrue(queries.isEmpty());
        }
    }

    @ParameterizedTest
    @CsvSource({"fixed-delay, 0ms", "fixed-delay, -1s", "grace-period, -1s", "grace-period, 400000d", "page-size, 0",
            "page-size, 101"})
    @DisplayName("활성화한 재검사의 설정이 범위를 벗어나면 스프링 조립에 실패한다")
    void rejectsOutOfRangeProperties(String property, String value) {
        try (var context = contextWith(
            Map.of("media.upload-recovery.enabled", "true", "media.upload-recovery." + property, value)
        )) {
            context.registerBean(RecoverUploadJobUseCase.class, () -> new RecoverUploadJobUseCase() {
                @Override
                public RecoverUploadJobResultDto recoverUploadJob(UUID jobId) {
                    return fail("잘못된 설정으로 실행할 수 없습니다");
                }

                @Override
                public RecoverPreparedUploadJobsResultDto recoverPreparedUploadJobs(
                    GetPreparedUploadJobsRequestDto query
                ) {
                    return fail("잘못된 설정으로 실행할 수 없습니다");
                }
            });

            assertThrows(BeanCreationException.class, context::refresh);
        }
    }

    private static AnnotationConfigApplicationContext contextWith(Map<String, Object> properties) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
        context.register(UploadRecoveryConfiguration.class);
        context.registerBean(UploadJobPersistenceMapper.class);
        context.registerBean(UploadJobJpaRepository.class, UploadRecoveryConfigurationTest::uploadJobRepository);
        context
            .registerBean(
                UploadRecoveryCheckpointRepository.class,
                UploadRecoveryConfigurationTest::checkpointRepository
            );
        return context;
    }

    private static UploadJobJpaRepository uploadJobRepository() {
        var type = UploadJobJpaRepository.class;
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            return switch (method.getName()) {
                case "toString" -> "Test upload job repository";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> fail("예상하지 못한 업로드 작업 호출: " + method.getName());
            };
        }));
    }

    private static UploadRecoveryCheckpointRepository checkpointRepository() {
        var type = UploadRecoveryCheckpointRepository.class;
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            return switch (method.getName()) {
                case "findById" -> Optional.of(new InitialCheckpoint());
                case "updatePosition" -> 1;
                case "toString" -> "Test checkpoint repository";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> fail("예상하지 못한 체크포인트 호출: " + method.getName());
            };
        }));
    }

    private static final class InitialCheckpoint extends UploadRecoveryCheckpointEntity {
    }
}
