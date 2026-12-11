package co.edu.unipamplona.canchatrack.players.infrastructure;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import co.edu.unipamplona.canchatrack.players.application.DigitizationStore;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;

@Repository
public class JdbcDigitizationStore implements DigitizationStore {

    private final JdbcTemplate jdbc;

    public JdbcDigitizationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertDigitizedAssignment(UUID playerId, UUID categoryId, UUID createdBy) {
        // El entrenador titular es el de la categoría (puede no tener todavía).
        jdbc.update("INSERT INTO category_assignments (player_id, category_id, head_coach_id, kind, created_by) "
                + "SELECT ?, c.id, c.head_coach_id, 'DIGITIZED', ? FROM categories c WHERE c.id = ?",
                playerId, createdBy, categoryId);
    }

    @Override
    public boolean transition(UUID playerId, PlayerStatus from, PlayerStatus to) {
        return jdbc.update("UPDATE players SET status = ?, optimistic_version = optimistic_version + 1 "
                + "WHERE id = ? AND status = ?", to.name(), playerId, from.name()) == 1;
    }

    @Override
    public void recordStateChange(UUID playerId, String transitionCode, PlayerStatus from, PlayerStatus to, String reason, UUID actorId) {
        jdbc.update("INSERT INTO state_history (entity_type, entity_id, transition_code, from_state, to_state, reason, actor_id) "
                + "VALUES ('player', ?, ?, ?, ?, ?, ?)", playerId, transitionCode, from.name(), to.name(), reason, actorId);
    }
}
