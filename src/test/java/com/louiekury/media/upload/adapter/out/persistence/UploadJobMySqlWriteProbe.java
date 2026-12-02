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
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/** Records JDBC calls only during an explicitly observed write on the calling thread. */
final class UploadJobMySqlWriteProbe extends DelegatingDataSource {
    final List<String> events = new ArrayList<>();
    boolean observe;
    boolean loseCommitReply;
    boolean loseRollbackReply;
    volatile CyclicBarrier insertBarrier;
    volatile Runnable beforeCompletionCommit;
    final AtomicBoolean loseCompletionCommitReply = new AtomicBoolean();
    final AtomicBoolean losePublicationCommitReply = new AtomicBoolean();

    UploadJobMySqlWriteProbe(DataSource delegate) {
        super(delegate);
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection connection = super.getConnection();
        var completionUpdated = new AtomicBoolean();
        var publicationInserted = new AtomicBoolean();
        return (Connection) Proxy
            .newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("commit") && publicationInserted.getAndSet(false)) {
                        connection.commit();
                        if (losePublicationCommitReply.getAndSet(false)) {
                            throw new SQLRecoverableException("test publication commit reply lost", "08007");
                        }
                        return null;
                    }
                    if (completionUpdated.get() && method.getName().equals("commit")) {
                        var gate = beforeCompletionCommit;
                        if (gate != null) {
                            gate.run();
                        }
                        connection.commit();
                        if (loseCompletionCommitReply.getAndSet(false)) {
                            throw new SQLRecoverableException("test completion commit reply lost", "08007");
                        }
                        return null;
                    }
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
                    if (result instanceof PreparedStatement statement && method.getName().equals("prepareStatement")) {
                        String sql = ((String) args[0]).stripLeading().toLowerCase(Locale.ROOT);
                        if ((observe || insertBarrier != null) && sql.startsWith("insert into upload_job")) {
                            return observeInsert(statement);
                        }
                        if ((beforeCompletionCommit != null || loseCompletionCommitReply.get())
                            && sql.startsWith("update upload_job")) {
                            return markOnSingleWrite(statement, completionUpdated);
                        }
                        if (losePublicationCommitReply.get() && sql.startsWith("insert into media")) {
                            return markOnSingleWrite(statement, publicationInserted);
                        }
                    }
                    return result;
                }
            );
    }

    private PreparedStatement markOnSingleWrite(PreparedStatement statement, AtomicBoolean writeObserved) {
        return (PreparedStatement) Proxy
            .newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> {
                    Object result = invoke(statement, method, args);
                    if (method.getName().equals("executeUpdate") && Integer.valueOf(1).equals(result)) {
                        writeObserved.set(true);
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
