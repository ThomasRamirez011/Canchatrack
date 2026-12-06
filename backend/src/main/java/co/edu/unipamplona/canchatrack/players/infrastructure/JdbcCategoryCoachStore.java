package co.edu.unipamplona.canchatrack.players.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import co.edu.unipamplona.canchatrack.players.application.CategoryCoachStore;

@Repository
public class JdbcCategoryCoachStore implements CategoryCoachStore {

    private final JdbcTemplate jdbc;

    public JdbcCategoryCoachStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> currentHeadCoach(UUID categoryId) {
        return jdbc.query("SELECT head_coach_id FROM categories WHERE id = ?",
                rs -> rs.next() ? Optional.ofNullable(rs.getObject(1, UUID.class)) : null, categoryId);
    }

    @Override
    public int assign(UUID categoryId, UUID coachId) {
        jdbc.update("UPDATE categories SET head_coach_id = ?, updated_at = now() WHERE id = ?", coachId, categoryId);
        return jdbc.update("""
                UPDATE category_assignments SET head_coach_id = ?
                WHERE category_id = ? AND kind = 'DIGITIZED' AND valid_to IS NULL
                """, coachId, categoryId);
    }
}
