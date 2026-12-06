package co.edu.unipamplona.canchatrack.identity.application;

import java.util.Optional;
import java.util.UUID;

import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

/** Puerto de salida: fichas de acudiente (tabla {@code guardians}). La escritura exige una transacción activa. */
public interface GuardianRegistry {

    Optional<UUID> findGuardianId(UUID userId);

    boolean existsById(UUID guardianId);

    boolean existsByDocument(IdDocumentType type, String normalizedNumber);

    /** @throws DuplicateGuardianDocumentException si el documento ya pertenece a otro acudiente */
    UUID create(UUID userId, IdDocumentType type, String normalizedNumber, String phone);

    /** Ficha del acudiente con ese identificador, si existe. */
    Optional<GuardianRecord> findById(UUID guardianId);

    /** Ficha del acudiente con ese documento (coincidencia exacta), si existe. */
    Optional<GuardianRecord> findByDocument(IdDocumentType type, String normalizedNumber);

    /** Ficha de acudiente tal como se guarda; el nombre y el correo viven en la cuenta ({@code userId}). */
    record GuardianRecord(UUID id, UUID userId, IdDocumentType documentType, String documentNumber, String phone) {
    }
}
