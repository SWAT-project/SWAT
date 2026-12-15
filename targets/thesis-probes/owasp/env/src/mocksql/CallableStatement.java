package mocksql;

import java.sql.SQLException;

public class CallableStatement extends PreparedStatement {
    public void registerOutParameter(int i, int type) throws SQLException {}
    public String getString(int i) throws SQLException { return ""; }
}
