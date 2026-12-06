package co.edu.unipamplona.canchatrack.identity.application;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.audit.api.AuditWriter;
import co.edu.unipamplona.canchatrack.identity.domain.Emails;
import co.edu.unipamplona.canchatrack.identity.domain.RoleCode;
import co.edu.unipamplona.canchatrack.identity.domain.UserAccount;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentNumber;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

/**
 * Acudientes gestionados por la coordinación (inscripción asistida): buscar uno por su documento y dar de alta a uno
 * que aún no tiene cuenta.
 *
 * <p>La cuenta nace con el rol {@code GUARDIAN}, el correo sin confirmar y una contraseña aleatoria que nadie conoce:
 * la coordinación nunca la ve ni la elige. En la misma transacción se encola el enlace de restablecimiento; al usarlo, el
 * acudiente fija su propia contraseña y el correo queda confirmado (mismo mecanismo que la recuperación). El alta queda
 * auditada con la cuenta de la coordinación como autor.
 */
@Service
public class GuardianAdministrationService {

    static final String ACTION_PROVISIONED = "GUARDIAN_PROVISIONED";
    static final String ACTION_SETUP_LINK = "GUARDIAN_SETUP_LINK_ISSUED";
    private static final int MAX_FULL_NAME = 200;
    private static final Pattern PHONE = Pattern.compile("[0-9+() -]{7,30}");

    private final UserAccountRepository users;
    private final GuardianRegistry guardians;
    private final PasswordHasher hasher;
    private final PasswordRecoveryService recovery;
    private final AuditWriter audit;

    public GuardianAdministrationService(UserAccountRepository users, GuardianRegistry guardians, PasswordHasher hasher,
                                         PasswordRecoveryService recovery, AuditWriter audit) {
        this.users = users;
        this.guardians = guardians;
        this.hasher = hasher;
        this.recovery = recovery;
        this.audit = audit;
    }

    /** Búsqueda exacta por documento; vacío si no hay un acudiente con él. */
    @Transactional(readOnly = true)
    public Optional<GuardianProfile> lookup(String documentType, String documentNumber) {
        List<Map<String, String>> errors = new ArrayList<>();
        Optional<IdDocumentType> type = IdDocumentType.parse(documentType).filter(IdDocumentType::isForAdults);
        if (type.isEmpty()) {
            errors.add(error("documentType", "El tipo de documento de un acudiente debe ser CC, CE o PA."));
        }
        Optional<String> number = IdDocumentNumber.normalize(documentNumber);
        if (number.isEmpty()) {
            errors.add(error("documentNumber", "El número de documento debe tener entre 4 y 30 letras, dígitos o guiones."));
        }
        failIfAny(errors);
        return guardians.findByDocument(type.orElseThrow(), number.orElseThrow()).flatMap(this::profileOf);
    }

    @Transactional
    public GuardianProfile provision(CreateAssistedGuardianCommand command, UUID coordinatorId, ClientOrigin origin) {
        List<Map<String, String>> errors = new ArrayList<>();
        String email = Emails.normalize(command.email());
        if (!Emails.isValid(email)) {
            errors.add(error("email", "El correo no es válido."));
        }
        String fullName = command.fullName() == null ? "" : command.fullName().trim();
        if (fullName.isEmpty() || fullName.length() > MAX_FULL_NAME) {
            errors.add(error("fullName", "El nombre es obligatorio y no puede superar " + MAX_FULL_NAME + " caracteres."));
        }
        Optional<IdDocumentType> type = IdDocumentType.parse(command.documentType()).filter(IdDocumentType::isForAdults);
        if (type.isEmpty()) {
            errors.add(error("documentType", "El tipo de documento de un acudiente debe ser CC, CE o PA."));
        }
        Optional<String> number = IdDocumentNumber.normalize(command.documentNumber());
        if (number.isEmpty()) {
            errors.add(error("documentNumber", "El número de documento debe tener entre 4 y 30 letras, dígitos o guiones."));
        }
        String phone = command.phone() == null || command.phone().isBlank() ? null : command.phone().trim();
        if (phone != null && !PHONE.matcher(phone).matches()) {
            errors.add(error("phone", "El teléfono no es válido."));
        }
        if (errors.isEmpty()) {
            if (users.existsByEmail(email)) {
                errors.add(error("email", "El correo ya está registrado."));
            }
            if (guardians.existsByDocument(type.orElseThrow(), number.orElseThrow())) {
                errors.add(error("documentNumber", "El documento ya está registrado."));
            }
        }
        failIfAny(errors);

        UserAccount created;
        UUID guardianId;
        try {
            created = users.create(new UserAccountRepository.NewUser(email, fullName,
                    hasher.hash(OpaqueToken.generate()), EnumSet.of(RoleCode.GUARDIAN), coordinatorId, false));
            guardianId = guardians.create(created.id(), type.orElseThrow(), number.orElseThrow(), phone);
        } catch (DuplicateEmailException e) {
            throw validation(List.of(error("email", "El correo ya está registrado.")));
        } catch (DuplicateGuardianDocumentException e) {
            throw validation(List.of(error("documentNumber", "El documento ya está registrado.")));
        }

        recovery.requestReset(email, origin);

        ClientOrigin from = origin == null ? ClientOrigin.UNKNOWN : origin;
        audit.write(AuditRecord.builder(ACTION_PROVISIONED, "user")
                .actor(coordinatorId, RoleCode.COORDINATOR.name())
                .entity(created.id())
                .after("{\"guardianId\":\"" + guardianId + "\",\"roles\":[\"GUARDIAN\"]}")
                .origin(from.ip(), from.userAgent())
                .build());
        return new GuardianProfile(guardianId, created.id(), fullName, email, type.orElseThrow().name(),
                number.orElseThrow(), phone, false);
    }

    /**
     * Enlace para que el acudiente fije su primera contraseña, entregado a la coordinación en lugar de enviarse por
     * correo. Solo mientras la cuenta no se haya activado; cada emisión revoca la anterior y queda auditada (sin el
     * token).
     *
     * @throws DomainException 404 si el acudiente no existe; 409 si su cuenta ya está activa
     */
    @Transactional
    public PasswordRecoveryService.SetupLink issueSetupLink(UUID guardianId, UUID coordinatorId, ClientOrigin origin) {
        GuardianRegistry.GuardianRecord record = guardians.findById(guardianId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "El acudiente no existe."));
        PasswordRecoveryService.SetupLink link = recovery.issueSetupLink(record.userId(), origin)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_STATE_CONFLICT,
                        "La cuenta del acudiente ya está activa: debe usar «Olvidé mi contraseña»."));
        ClientOrigin from = origin == null ? ClientOrigin.UNKNOWN : origin;
        audit.write(AuditRecord.builder(ACTION_SETUP_LINK, "user")
                .actor(coordinatorId, RoleCode.COORDINATOR.name())
                .entity(record.userId())
                .after("{\"guardianId\":\"" + guardianId + "\"}")
                .origin(from.ip(), from.userAgent())
                .build());
        return link;
    }

    private Optional<GuardianProfile> profileOf(GuardianRegistry.GuardianRecord record) {
        return users.findById(record.userId()).map(account -> new GuardianProfile(record.id(), account.id(),
                account.fullName(), account.email(), record.documentType().name(), record.documentNumber(),
                record.phone(), account.isEmailVerified()));
    }

    private static void failIfAny(List<Map<String, String>> errors) {
        if (!errors.isEmpty()) {
            throw validation(errors);
        }
    }

    private static DomainException validation(List<Map<String, String>> errors) {
        return new DomainException(ErrorCode.VALIDATION_FAILED, null, Map.of("errors", List.copyOf(errors)));
    }

    private static Map<String, String> error(String field, String message) {
        return Map.of("field", field, "message", message);
    }
}
