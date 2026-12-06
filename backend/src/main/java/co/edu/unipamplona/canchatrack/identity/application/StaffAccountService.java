package co.edu.unipamplona.canchatrack.identity.application;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.audit.api.AuditWriter;
import co.edu.unipamplona.canchatrack.identity.domain.AccountStatus;
import co.edu.unipamplona.canchatrack.identity.domain.RoleCode;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

/**
 * Listado y habilitación de cuentas del personal. Deshabilitar impide nuevos inicios de sesión y revoca las sesiones
 * vigentes (los tokens de acceso ya emitidos caducan por su cuenta). Un coordinador no puede deshabilitarse a sí mismo
 * ni dejar al club sin ningún coordinador activo: nadie podría volver a administrar las cuentas.
 */
@Service
public class StaffAccountService {

    static final String ACTION_DISABLED = "USER_DISABLED";
    static final String ACTION_ENABLED = "USER_ENABLED";

    private final StaffAccountStore accounts;
    private final RefreshTokenStore refreshTokens;
    private final AuditWriter audit;
    private final Clock clock;

    public StaffAccountService(StaffAccountStore accounts, RefreshTokenStore refreshTokens, AuditWriter audit,
                               Clock clock) {
        this.accounts = accounts;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<StaffAccountView> list() {
        return accounts.listStaff();
    }

    /** @param target {@code ACTIVE} o {@code DISABLED}; el bloqueo por intentos fallidos no se fija a mano */
    @Transactional
    public StaffAccountView changeStatus(UUID actorId, String actorRole, ClientOrigin origin, UUID userId, String target) {
        AccountStatus status = parse(target);
        StaffAccountView current = accounts.lockStaff(userId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "La cuenta del personal no existe."));
        if (status == AccountStatus.DISABLED) {
            if (userId.equals(actorId)) {
                throw new DomainException(ErrorCode.RESOURCE_STATE_CONFLICT, "No puede deshabilitar su propia cuenta.");
            }
            if (current.roles().contains(RoleCode.COORDINATOR.name()) && accounts.countActiveCoordinatorsExcluding(userId) == 0) {
                throw new DomainException(ErrorCode.RESOURCE_STATE_CONFLICT,
                        "Debe quedar al menos un coordinador activo.");
            }
        }
        if (current.status().equals(status.name())) {
            return current;
        }
        accounts.updateStatus(userId, status);
        if (status == AccountStatus.DISABLED) {
            refreshTokens.revokeAllOfUser(userId, clock.instant(), "ACCOUNT_DISABLED");
        }
        ClientOrigin from = origin == null ? ClientOrigin.UNKNOWN : origin;
        audit.write(AuditRecord.builder(status == AccountStatus.DISABLED ? ACTION_DISABLED : ACTION_ENABLED, "user")
                .actor(actorId, actorRole)
                .entity(userId)
                .before("{\"status\":\"" + current.status() + "\"}")
                .after("{\"status\":\"" + status.name() + "\"}")
                .origin(from.ip(), from.userAgent())
                .build());
        return new StaffAccountView(current.id(), current.email(), current.fullName(), current.roles(), status.name(),
                current.emailVerified(), current.lastLoginAt());
    }

    private static AccountStatus parse(String target) {
        if ("ACTIVE".equals(target)) {
            return AccountStatus.ACTIVE;
        }
        if ("DISABLED".equals(target)) {
            return AccountStatus.DISABLED;
        }
        throw new DomainException(ErrorCode.VALIDATION_FAILED, null,
                Map.of("errors", List.of(Map.of("field", "status", "message", "El estado debe ser ACTIVE o DISABLED."))));
    }
}
