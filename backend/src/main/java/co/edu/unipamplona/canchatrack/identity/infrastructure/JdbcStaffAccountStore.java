package co.edu.unipamplona.canchatrack.identity.infrastructure;

import java.sql.Array;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import co.edu.unipamplona.canchatrack.identity.application.StaffAccountStore;
import co.edu.unipamplona.canchatrack.identity.application.StaffAccountView;
import co.edu.unipamplona.canchatrack.identity.domain.AccountStatus;

@Repository
public class JdbcStaffAccountStore implements StaffAccountStore {

    /** Roles vigentes de personal; una cuenta de acudiente (solo GUARDIAN) no aparece. */
    private static final String SELECT = """
            SELECT u.id, u.email, u.full_name, u.status, u.email_verified_at IS NOT NULL AS email_verified,
                   u.last_login_at,
                   array_agg(r.code ORDER BY r.code) AS roles
            FROM users u
                     JOIN user_roles ur ON ur.user_id = u.id
                          AND ur.valid_from <= now() AND (ur.valid_to IS NULL OR ur.valid_to > now())
                     JOIN roles r ON r.id = ur.role_id AND r.code <> 'GUARDIAN'
            """;
    private static final String GROUP = " GROUP BY u.id";

    private static final RowMapper<StaffAccountView> MAPPER = (rs, rowNum) -> {
        Array roles = rs.getArray("roles");
        return new StaffAccountView(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("full_name"),
                Arrays.asList((String[]) roles.getArray()), rs.getString("status"), rs.getBoolean("email_verified"),
                rs.getTimestamp("last_login_at") == null ? null : rs.getTimestamp("last_login_at").toInstant());
    };

    private final JdbcTemplate jdbc;

    public JdbcStaffAccountStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<StaffAccountView> listStaff() {
        return jdbc.query(SELECT + GROUP + " ORDER BY lower(u.full_name), u.id", MAPPER);
    }

    @Override
    public Optional<StaffAccountView> lockStaff(UUID userId) {
        jdbc.query("SELECT 1 FROM users WHERE id = ? FOR UPDATE", rs -> { }, userId);
        return jdbc.query(SELECT + " WHERE u.id = ?" + GROUP, MAPPER, userId).stream().findFirst();
    }

    @Override
    public void updateStatus(UUID userId, AccountStatus status) {
        jdbc.update("UPDATE users SET status = ?, failed_login_attempts = 0, locked_until = NULL WHERE id = ?",
                status.name(), userId);
    }

    @Override
    public long countActiveCoordinatorsExcluding(UUID excludedUserId) {
        Long count = jdbc.queryForObject("""
                SELECT count(DISTINCT u.id)
                FROM users u
                         JOIN user_roles ur ON ur.user_id = u.id
                              AND ur.valid_from <= now() AND (ur.valid_to IS NULL OR ur.valid_to > now())
                         JOIN roles r ON r.id = ur.role_id AND r.code = 'COORDINATOR'
                WHERE u.status = 'ACTIVE' AND u.id <> ?
                """, Long.class, excludedUserId);
        return count == null ? 0 : count;
    }
}
