package co.edu.unipamplona.canchatrack.players.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import co.edu.unipamplona.canchatrack.players.application.EvaluatorPanelStore;
import co.edu.unipamplona.canchatrack.players.application.PlayerRecord;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;

@Repository
public class JdbcEvaluatorPanelStore implements EvaluatorPanelStore {

    private final JdbcTemplate jdbc;

    public JdbcEvaluatorPanelStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PlayerRecord> lockPlayer(UUID playerId) {
        return jdbc.query("SELECT id, code, status FROM players WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new PlayerRecord(rs.getObject("id", UUID.class), rs.getString("code"),
                        PlayerStatus.valueOf(rs.getString("status"))), playerId).stream().findFirst();
    }

    @Override
    public List<UUID> currentPanel(UUID playerId) {
        return jdbc.queryForList("SELECT evaluator_id FROM evaluator_assignments WHERE player_id = ? AND valid_to IS NULL "
                + "ORDER BY evaluator_id", UUID.class, playerId);
    }

    @Override
    public void closeCurrentPanel(UUID playerId) {
        jdbc.update("UPDATE evaluator_assignments SET valid_to = now() WHERE player_id = ? AND valid_to IS NULL", playerId);
    }

    @Override
    public void insertMember(UUID playerId, UUID evaluatorId, UUID createdBy) {
        jdbc.update("INSERT INTO evaluator_assignments (player_id, evaluator_id, minute_id, created_by) VALUES (?, ?, NULL, ?)",
                playerId, evaluatorId, createdBy);
    }
}
