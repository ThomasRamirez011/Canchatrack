package co.edu.unipamplona.canchatrack.players.application;

import java.util.Optional;
import java.util.UUID;

/** Puerto de salida: entrenador titular de una categoría. La escritura exige una transacción activa. */
public interface CategoryCoachStore {

    /** @return el entrenador vigente (vacío si no tiene), o {@code null} si la categoría no existe */
    Optional<UUID> currentHeadCoach(UUID categoryId);

    /**
     * Fija el entrenador de la categoría y lo propaga a los jugadores digitalizados con asignación vigente; las
     * asignaciones decididas por el comité o por un ascenso conservan el entrenador con que se tomaron.
     *
     * @return cantidad de asignaciones digitalizadas actualizadas
     */
    int assign(UUID categoryId, UUID coachId);
}
