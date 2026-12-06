package co.edu.unipamplona.canchatrack.players.application;

import java.util.UUID;

import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;

/** Resultado de digitalizar a un jugador: queda activo en la categoría indicada. */
public record DigitizedPlayer(UUID playerId, String playerCode, PlayerStatus status, UUID categoryId, String categoryName) {
}
