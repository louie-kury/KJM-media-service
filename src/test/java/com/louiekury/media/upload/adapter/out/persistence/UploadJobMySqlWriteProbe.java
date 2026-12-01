package com.louiekury.media.upload.adapter.out.persistence;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/** Records JDBC calls only during an explicitly observed write on the calling thread. */
final class UploadJobMySqlWriteProbe extends DelegatingDataSource {
    final List<String> events = new ArrayList<>();
    boolean observe;
    boolean loseCommitReply;
    boolean loseRollbackReply;
    volatile CyclicBarrier insertBarrier;

    UploadJobMySqlWriteProbe(DataSource delegate) {
        super(delegate);
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection connection = super.getConnection();
        return (Connection) Proxy
            .newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (observe && method.getName().equals("commit")) {
                        events.add("JDBC commit");
                        connection.commit();
                        if (loseCommitReply) {
                            throw new SQLRecoverableException("test commit reply lost", "08007");
                        }
                        events.add("commit returned");
                        return null;
                    }
                    if (observe && loseRollbackReply && method.getName().equals("rollback")
                        && method.getParameterCount() == 0) {
                        events.add("JDBC rollback");
                        connection.rollback();
                        throw new SQLRecoverableException("test rollback reply lost", "08006");
                    }
                    Object result = invoke(connection, method, args);
                    if ((observe || insertBarrier != null) && result instanceof PreparedStatement statement
                        && method.getName().equals("prepareStatement")
                        && ((String) args[0]).toLowerCase(Locale.ROOT).startsWith("insert into upload_job")) {
                        return observeInsert(statement);
                    }
                    return result;
                }
            );
    }

    private PreparedStatement observeInsert(PreparedStatement statement) {
        return (PreparedStatement) Proxy
            .newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("execute")) {
                        var barrier = insertBarrier;
                        if (barrier != null) {
                            barrier.await(5, TimeUnit.SECONDS);
                            return invoke(statement, method, args);
                        }
                        boolean commitFlush = StackWalker
                            .getInstance()
                            .walk(
                                frames -> frames
                                    .anyMatch(
                                        frame -> frame
                                            .getClassName()
                                            .equals("org.springframework.orm.jpa.JpaTransactionManager")
                                            && frame.getMethodName().equals("doCommit")
                                    )
                            );
                        events.add(commitFlush ? "INSERT during commit flush" : "INSERT before JDBC commit");
                        try {
                            return invoke(statement, method, args);
                        } catch (SQLException ex) {
                            events.add("INSERT failed " + ex.getErrorCode());
                            throw ex;
                        }
                    }
                    return invoke(statement, method, args);
                }
            );
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException ex) {
            throw ex.getCause();
        }
    }
}
