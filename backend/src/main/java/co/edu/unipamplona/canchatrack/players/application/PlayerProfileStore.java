package co.edu.unipamplona.canchatrack.players.application;

import java.time.LocalDate;
import java.util.UUID;

import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

/** Puerto de salida: corrección de los datos de un jugador. La escritura exige una transacción activa. */
public interface PlayerProfileStore {

    /** @throws DuplicatePlayerDocumentException si otro jugador ya tiene ese documento */
    void update(UUID playerId, String firstName, String lastName, IdDocumentType type, String normalizedNumber,
                LocalDate birthDate);
}
