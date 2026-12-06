package co.edu.unipamplona.canchatrack.players.infrastructure;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import co.edu.unipamplona.canchatrack.players.application.DuplicatePlayerDocumentException;
import co.edu.unipamplona.canchatrack.players.application.PlayerProfileStore;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

@Repository
public class JdbcPlayerProfileStore implements PlayerProfileStore {

    private final JdbcTemplate jdbc;

    public JdbcPlayerProfileStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void update(UUID playerId, String firstName, String lastName, IdDocumentType type, String normalizedNumber,
                       LocalDate birthDate) {
        try {
            jdbc.update("""
                    UPDATE players SET first_name = ?, last_name = ?, document_type = ?, document_number = ?, birth_date = ?,
                                       optimistic_version = optimistic_version + 1
                    WHERE id = ?
                    """, firstName, lastName, type.name(), normalizedNumber, birthDate, playerId);
        } catch (DuplicateKeyException e) {
            throw new DuplicatePlayerDocumentException();
        }
    }
}
