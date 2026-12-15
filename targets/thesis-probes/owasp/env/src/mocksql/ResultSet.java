package mocksql;

import java.sql.SQLException;

/** Always empty. */
public class ResultSet {
    public static final int TYPE_FORWARD_ONLY = 1003;
    public static final int TYPE_SCROLL_INSENSITIVE = 1004;
    public static final int TYPE_SCROLL_SENSITIVE = 1005;
    public static final int CONCUR_READ_ONLY = 1007;
    public static final int CONCUR_UPDATABLE = 1008;
    public static final int HOLD_CURSORS_OVER_COMMIT = 1;
    public static final int CLOSE_CURSORS_AT_COMMIT = 2;
    public boolean next() throws SQLException { return false; }
    public String getString(int i) throws SQLException { return ""; }
    public String getString(String c) throws SQLException { return ""; }
    public int getInt(int i) throws SQLException { return 0; }
    public int getInt(String c) throws SQLException { return 0; }
    public long getLong(int i) throws SQLException { return 0; }
    public Object getObject(int i) throws SQLException { return null; }
    public void close() throws SQLException {}
}
