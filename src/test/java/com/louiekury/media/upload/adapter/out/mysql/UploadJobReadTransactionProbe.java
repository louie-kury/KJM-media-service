package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import jakarta.persistence.EntityManagerFactory;
import java.util.Locale;
import java.util.function.Supplier;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.aop.AfterReturningAdvice;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Observes the real SQL and mapper on the thread calling the Spring-managed read port. */
public class UploadJobReadTransactionProbe implements StatementInspector {
    private static final ThreadLocal<UploadJobReadTransactionProbe> ACTIVE = new ThreadLocal<>();
    private EntityManagerFactory entityManagerFactory;
    private Object queryResource;
    private int mappedRows;

    static void installMapper(ConfigurableApplicationContext context) {
        context.addBeanFactoryPostProcessor(factory -> factory.addBeanPostProcessor(new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!(bean instanceof UploadJobPersistenceMapper)) {
                    return bean;
                }
                var proxy = new ProxyFactory(bean);
                proxy.setProxyTargetClass(true);
                proxy.addAdvice((AfterReturningAdvice) (result, method, args, target) -> {
                    var probe = ACTIVE.get();
                    if (probe != null && method.getName().equals("toDomain")) {
                        assertSame(probe.queryResource, probe.readOnlyResource());
                        probe.mappedRows++;
                    }
                });
                return proxy.getProxy();
            }
        }));
    }

    static <T> T observe(EntityManagerFactory factory, int expectedRows, Supplier<T> query) {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        var probe = new UploadJobReadTransactionProbe();
        probe.entityManagerFactory = factory;
        ACTIVE.set(probe);
        try {
            T result = query.get();
            assertNotNull(probe.queryResource, "expected an upload_job SELECT");
            assertEquals(expectedRows, probe.mappedRows);
            return result;
        } finally {
            ACTIVE.remove();
        }
    }

    @Override
    public String inspect(String sql) {
        var probe = ACTIVE.get();
        String normalized = sql.stripLeading().toLowerCase(Locale.ROOT);
        if (probe != null && normalized.startsWith("select") && normalized.contains("upload_job")) {
            Object resource = probe.readOnlyResource();
            if (probe.queryResource != null) {
                assertSame(probe.queryResource, resource);
            }
            probe.queryResource = resource;
        }
        return sql;
    }

    private Object readOnlyResource() {
        assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
        Object resource = TransactionSynchronizationManager.getResource(entityManagerFactory);
        assertNotNull(resource, "expected a transaction-bound EntityManager");
        return resource;
    }
}
