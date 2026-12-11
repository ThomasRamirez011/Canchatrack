package co.edu.unipamplona.canchatrack.players.application;

import java.util.UUID;

/** Resultado de fijar el entrenador de una categoría; {@code headCoachId} es nulo si quedó sin entrenador. */
public record CategoryCoachChange(UUID categoryId, UUID headCoachId, int playersUpdated) {
}
