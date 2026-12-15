package mocksql;

import java.sql.SQLException;

/** Bound parameters are data, not SQL: they are not checked (the text was, by prepareStatement). */
public class PreparedStatement extends Statement {
    public void setString(int i, String s) throws SQLException {}
    public void setInt(int i, int v) throws SQLException {}
    public void setLong(int i, long v) throws SQLException {}
    public void setObject(int i, Object o) throws SQLException {}
    public void setBoolean(int i, boolean b) throws SQLException {}
    public boolean execute() throws SQLException { return false; }
    public ResultSet executeQuery() throws SQLException { return new ResultSet(); }
    public int executeUpdate() throws SQLException { return 0; }
    public void addBatch() throws SQLException {}
}
