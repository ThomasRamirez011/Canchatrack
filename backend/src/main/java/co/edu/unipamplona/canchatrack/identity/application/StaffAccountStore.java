package co.edu.unipamplona.canchatrack.identity.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import co.edu.unipamplona.canchatrack.identity.domain.AccountStatus;

/** Puerto de salida: consulta y habilitación de cuentas del personal. Las escrituras exigen una transacción activa. */
public interface StaffAccountStore {

    /** Cuentas con al menos un rol de personal vigente o pasado (excluye a los acudientes). */
    List<StaffAccountView> listStaff();

    /** Bloquea la cuenta (solo del personal) hasta el fin de la transacción. */
    Optional<StaffAccountView> lockStaff(UUID userId);

    void updateStatus(UUID userId, AccountStatus status);

    /** Coordinadores activos con rol vigente, sin contar a {@code excludedUserId}. */
    long countActiveCoordinatorsExcluding(UUID excludedUserId);
}
