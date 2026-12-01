package co.edu.unipamplona.canchatrack.identity.application;

/** Datos con los que la coordinación da de alta a un acudiente que aún no tiene cuenta (inscripción asistida). */
public record CreateAssistedGuardianCommand(String email, String fullName, String documentType, String documentNumber,
                                            String phone) {
}
