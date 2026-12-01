package co.edu.unipamplona.canchatrack.players.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import co.edu.unipamplona.canchatrack.documents.api.EnrollmentDocuments.Attachment;

/**
 * Radicación asistida por la coordinación: el acudiente ya tiene ficha ({@code guardianId}) y su autorización firmada
 * (tratamiento de datos y participación en un mismo formulario) se sube como evidencia ({@code consentEvidenceFileId},
 * un archivo que subió la propia coordinación con {@code POST /files}). Los {@code documents} son opcionales, como en la
 * radicación del acudiente.
 */
public record SubmitAssistedEnrollmentCommand(
        UUID callId,
        UUID guardianId,
        String firstName,
        String lastName,
        String documentType,
        String documentNumber,
        LocalDate birthDate,
        String relationship,
        UUID consentEvidenceFileId,
        List<Attachment> documents) {

    public SubmitAssistedEnrollmentCommand {
        documents = documents == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(documents));
    }
}
