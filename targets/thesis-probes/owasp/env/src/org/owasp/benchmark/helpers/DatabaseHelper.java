package org.owasp.benchmark.helpers;

import java.io.IOException;
import java.sql.SQLException;
import mockx.servlet.http.HttpServletResponse;

/** No database: the statements are the sink stubs of mocksql, results are empty. */
public class DatabaseHelper {
    public static mockspring.jdbc.core.JdbcTemplate JDBCtemplate = new mockspring.jdbc.core.JdbcTemplate();
    public static final boolean hideSQLErrors = true;

    public static mocksql.Statement getSqlStatement() { return new mocksql.Statement(); }
    public static mocksql.Connection getSqlConnection() { return new mocksql.Connection(); }

    public static void outputUpdateComplete(String sql, HttpServletResponse response) throws SQLException, IOException {}
    public static void printResults(mocksql.Statement statement, String sql, HttpServletResponse response)
            throws SQLException, IOException {}
    public static void printResults(mocksql.ResultSet rs, String sql, HttpServletResponse response)
            throws SQLException, IOException {}
    public static void printResults(String query, int[] counts, HttpServletResponse response) throws IOException {}
}
