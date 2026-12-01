package com.louiekury.media.upload.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UploadJobTestDataSourceTest {
    @Test
    @DisplayName("테스트 데이터베이스를 지정하면 JDBC 주소의 호스트와 포트와 쿼리를 유지한다")
    void preservesHostPortAndQueryWhenSelectingDatabase() {
        assertEquals(
            "jdbc:mysql://127.0.0.1:13306/media_test_x",
            UploadJobMySqlIntegrationTest.withDatabase("jdbc:mysql://127.0.0.1:13306/", "media_test_x")
        );
        assertEquals(
            "jdbc:mysql://localhost:13306/media_test_x?useSSL=false",
            UploadJobMySqlIntegrationTest
                .withDatabase("jdbc:mysql://localhost:13306/mysql?useSSL=false", "media_test_x")
        );
        assertEquals(
            "jdbc:mysql://localhost/media_test_x?x=1",
            UploadJobMySqlIntegrationTest.withDatabase("jdbc:mysql://localhost?x=1", "media_test_x")
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> UploadJobMySqlIntegrationTest.withDatabase("jdbc:fake://host", "x")
        );
    }

    @Test
    @DisplayName("JDBC 주소에 데이터베이스가 지정됐는지와 관계없이 격리 카탈로그를 선택한다")
    void selectsIsolatedCatalogWithAndWithoutUrlDatabase() throws Exception {
        for (String url : new String[]{"jdbc:fake://localhost:13306", "jdbc:fake://localhost:13306/mysql?x=1"}) {
            var catalog = new AtomicReference<String>();
            Driver driver = driver(catalog, new AtomicBoolean(), false);
            DriverManager.registerDriver(driver);
            try {
                var ds = new UploadJobMySqlIntegrationTest.TestDataSource(url, "u", "p", "media_test_example");
                try (Connection ignored = ds.getConnection()) {
                    assertEquals("media_test_example", catalog.get());
                }
            } finally {
                DriverManager.deregisterDriver(driver);
            }
        }
    }

    @Test
    @DisplayName("격리 카탈로그를 선택하지 못하면 연결을 닫고 오류를 전달한다")
    void closesConnectionWhenCatalogSelectionFails() throws Exception {
        var closed = new AtomicBoolean();
        Driver driver = driver(new AtomicReference<>(), closed, true);
        DriverManager.registerDriver(driver);
        try {
            var ds = new UploadJobMySqlIntegrationTest.TestDataSource(
                "jdbc:fake://localhost:13306",
                "u",
                "p",
                "media_test_example"
            );
            assertThrows(SQLException.class, ds::getConnection);
            assertTrue(closed.get());
        } finally {
            DriverManager.deregisterDriver(driver);
        }
    }

    private static Driver driver(AtomicReference<String> catalog, AtomicBoolean closed, boolean fail) {
        return new Driver() {
            public Connection connect(String url, Properties info) {
                if (!acceptsURL(url)) {
                    return null;
                }
                return (Connection) Proxy
                    .newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class}, (p, m, a) -> {
                        if (m.getName().equals("setCatalog")) {
                            if (fail) {
                                throw new SQLException("catalog failed");
                            }
                            catalog.set((String) a[0]);
                        }
                        if (m.getName().equals("close")) {
                            closed.set(true);
                        }
                        return null;
                    });
            }

            public boolean acceptsURL(String url) {
                return url.startsWith("jdbc:fake:");
            }

            public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
                return new DriverPropertyInfo[0];
            }

            public int getMajorVersion() {
                return 1;
            }

            public int getMinorVersion() {
                return 0;
            }

            public boolean jdbcCompliant() {
                return false;
            }

            public Logger getParentLogger() {
                return Logger.getGlobal();
            }
        };
    }
}
