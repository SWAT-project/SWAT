package mockspring.jdbc.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mocksink.Sink;
import mockspring.jdbc.support.rowset.SqlRowSet;

/** Stands in for Spring's JdbcTemplate: the SQL text is checked, the result is empty or null. */
public class JdbcTemplate {
    public <T> T queryForObject(String sql, Class<T> type) { Sink.check(sql); return null; }
    public <T> T queryForObject(String sql, Object[] args, Class<T> type) { Sink.check(sql); return null; }
    public <T> T queryForObject(String sql, RowMapper<T> m) { Sink.check(sql); return null; }
    public <T> T queryForObject(String sql, Object[] args, RowMapper<T> m) { Sink.check(sql); return null; }
    public int[] batchUpdate(String... sql) { Sink.check(sql); return new int[0]; }
    public List<Map<String, Object>> queryForList(String sql) { Sink.check(sql); return new ArrayList<Map<String, Object>>(); }
    public <T> List<T> queryForList(String sql, Class<T> type) { Sink.check(sql); return new ArrayList<T>(); }
    public <T> List<T> query(String sql, RowMapper<T> m) { Sink.check(sql); return new ArrayList<T>(); }
    public <T> List<T> query(String sql, Object[] args, RowMapper<T> m) { Sink.check(sql); return new ArrayList<T>(); }
    public void execute(String sql) { Sink.check(sql); }
    public SqlRowSet queryForRowSet(String sql) { Sink.check(sql); return new SqlRowSet(); }
    public Map<String, Object> queryForMap(String sql) { Sink.check(sql); return new HashMap<String, Object>(); }
    public int update(String sql) { Sink.check(sql); return 0; }
    public int update(String sql, Object... args) { Sink.check(sql); return 0; }
}
