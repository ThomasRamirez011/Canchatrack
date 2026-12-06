package co.edu.unipamplona.canchatrack.players.application;

import java.util.UUID;

import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;

/** Puerto de salida de la digitalización de jugadores. Todas las escrituras exigen una transacción activa. */
public interface DigitizationStore {

    /** Categoría vigente del jugador, sin acta ni entrenador (tipo {@code DIGITIZED}). */
    void insertDigitizedAssignment(UUID playerId, UUID categoryId, UUID createdBy);

    /** @return {@code false} si el expediente ya no estaba en el estado {@code from} */
    boolean transition(UUID playerId, PlayerStatus from, PlayerStatus to);

    /** Deja constancia de la transición en {@code state_history}. */
    void recordStateChange(UUID playerId, String transitionCode, PlayerStatus from, PlayerStatus to, String reason, UUID actorId);
}
