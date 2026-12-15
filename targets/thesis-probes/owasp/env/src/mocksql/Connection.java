package mocksql;

import java.sql.SQLException;
import mocksink.Sink;

/** Stands in for java.sql.Connection: the SQL text is checked where it is prepared. */
public class Connection {
    public Statement createStatement() throws SQLException { return new Statement(); }
    public Statement createStatement(int a, int b) throws SQLException { return new Statement(); }
    public Statement createStatement(int a, int b, int c) throws SQLException { return new Statement(); }
    public PreparedStatement prepareStatement(String sql) throws SQLException { Sink.check(sql); return new PreparedStatement(); }
    public PreparedStatement prepareStatement(String sql, int k) throws SQLException { Sink.check(sql); return new PreparedStatement(); }
    public PreparedStatement prepareStatement(String sql, int[] c) throws SQLException { Sink.check(sql); return new PreparedStatement(); }
    public PreparedStatement prepareStatement(String sql, String[] c) throws SQLException { Sink.check(sql); return new PreparedStatement(); }
    public PreparedStatement prepareStatement(String sql, int a, int b) throws SQLException { Sink.check(sql); return new PreparedStatement(); }
    public PreparedStatement prepareStatement(String sql, int a, int b, int c) throws SQLException { Sink.check(sql); return new PreparedStatement(); }
    public CallableStatement prepareCall(String sql) throws SQLException { Sink.check(sql); return new CallableStatement(); }
    public CallableStatement prepareCall(String sql, int a, int b) throws SQLException { Sink.check(sql); return new CallableStatement(); }
    public CallableStatement prepareCall(String sql, int a, int b, int c) throws SQLException { Sink.check(sql); return new CallableStatement(); }
    public void close() throws SQLException {}
}
