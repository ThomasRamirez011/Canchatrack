package co.edu.unipamplona.canchatrack.identity.application;

import java.util.UUID;

/** Datos de un acudiente aptos para la coordinación: ficha más nombre y correo de su cuenta (nunca credenciales). */
public record GuardianProfile(UUID id, UUID userId, String fullName, String email, String documentType,
                              String documentNumber, String phone, boolean emailVerified) {
}
