package mocksql;

import java.sql.SQLException;
import mocksink.Sink;

/** Stands in for java.sql.Statement: every SQL text it executes is checked. */
public class Statement {
    public static final int RETURN_GENERATED_KEYS = 1;
    public static final int NO_GENERATED_KEYS = 2;

    public boolean execute(String sql) throws SQLException { Sink.check(sql); return false; }
    public boolean execute(String sql, int k) throws SQLException { Sink.check(sql); return false; }
    public boolean execute(String sql, int[] c) throws SQLException { Sink.check(sql); return false; }
    public boolean execute(String sql, String[] c) throws SQLException { Sink.check(sql); return false; }
    public ResultSet executeQuery(String sql) throws SQLException { Sink.check(sql); return new ResultSet(); }
    public int executeUpdate(String sql) throws SQLException { Sink.check(sql); return 0; }
    public int executeUpdate(String sql, int k) throws SQLException { Sink.check(sql); return 0; }
    public int executeUpdate(String sql, int[] c) throws SQLException { Sink.check(sql); return 0; }
    public int executeUpdate(String sql, String[] c) throws SQLException { Sink.check(sql); return 0; }
    public void addBatch(String sql) throws SQLException { Sink.check(sql); }
    public int[] executeBatch() throws SQLException { return new int[0]; }
    public ResultSet getResultSet() throws SQLException { return new ResultSet(); }
    public ResultSet getGeneratedKeys() throws SQLException { return new ResultSet(); }
    public int getUpdateCount() throws SQLException { return -1; }
    public boolean getMoreResults() throws SQLException { return false; }
    public void close() throws SQLException {}
}
