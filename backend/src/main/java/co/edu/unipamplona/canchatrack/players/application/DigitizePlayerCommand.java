package co.edu.unipamplona.canchatrack.players.application;

import java.time.LocalDate;
import java.util.UUID;

/** Datos para digitalizar a un jugador que ya se inscribió de forma presencial. */
public record DigitizePlayerCommand(String firstName, String lastName, String documentType, String documentNumber,
                                    LocalDate birthDate, UUID guardianId, String relationship, UUID categoryId) {
}
