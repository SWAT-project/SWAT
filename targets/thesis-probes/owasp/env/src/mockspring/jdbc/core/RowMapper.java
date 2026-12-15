package mockspring.jdbc.core;

public interface RowMapper<T> {
    T mapRow(mocksql.ResultSet rs, int rowNum) throws java.sql.SQLException;
}
