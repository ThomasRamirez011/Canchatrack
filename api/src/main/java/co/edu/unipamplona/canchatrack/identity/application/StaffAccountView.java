package co.edu.unipamplona.canchatrack.identity.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cuenta del personal para el listado de la coordinación (nunca incluye el hash de la contraseña). */
public record StaffAccountView(UUID id, String email, String fullName, List<String> roles, String status,
                               boolean emailVerified, Instant lastLoginAt) {
}
