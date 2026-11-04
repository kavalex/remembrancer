package kavalex.remembrancer.storage;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * JDBC-реализация {@link ProfileRepository} (шаг 05-05, DATA_MODEL §3.2).
 *
 * <p>Чтения идут через read-шаблон (D-READ-POOL-JDBCTEMPLATE), записи — через
 * единственный writer-шаблон (D-CONCURRENCY). {@code id = 1} зашит в SQL, потому что
 * обе таблицы одночные (I-3).
 */
@Repository
@RequiredArgsConstructor
public class JdbcProfileRepository implements ProfileRepository {

    private final JdbcTemplate jdbcTemplate;
    @Qualifier("readJdbcTemplate")
    private final JdbcTemplate readJdbcTemplate;

    private static final RowMapper<Profile> PROFILE_MAPPER = (ResultSet rs, int rowNum) ->
            new Profile(rs.getString("content"), Instant.parse(rs.getString("updated")));

    private static final RowMapper<Soul> SOUL_MAPPER = (ResultSet rs, int rowNum) ->
            new Soul(rs.getString("content"), rs.getInt("version"),
                    Instant.parse(rs.getString("updated")));

    @Override
    public Optional<Profile> findProfile() {
        List<Profile> rows = readJdbcTemplate.query(
                "SELECT content, updated FROM user_profile WHERE id = 1", PROFILE_MAPPER);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<Soul> findSoul() {
        List<Soul> rows = readJdbcTemplate.query(
                "SELECT content, version, updated FROM soul WHERE id = 1", SOUL_MAPPER);
        return rows.stream().findFirst();
    }

    @Override
    public int updateProfile(String content, Instant updated) {
        return jdbcTemplate.update(
                "UPDATE user_profile SET content = ?, updated = ? WHERE id = 1",
                content, updated.toString());
    }

    @Override
    public int updateSoul(String content, int version, Instant updated) {
        return jdbcTemplate.update(
                "UPDATE soul SET content = ?, version = ?, updated = ? WHERE id = 1",
                content, version, updated.toString());
    }
}
