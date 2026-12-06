package co.edu.unipamplona.canchatrack.players.application;

import java.time.LocalDate;

/** Datos corregidos de un jugador (se envían completos). */
public record UpdatePlayerCommand(String firstName, String lastName, String documentType, String documentNumber,
                                  LocalDate birthDate) {
}
