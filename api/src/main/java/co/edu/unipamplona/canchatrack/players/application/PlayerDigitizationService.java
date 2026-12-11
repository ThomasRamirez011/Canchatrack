package co.edu.unipamplona.canchatrack.players.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.audit.api.AuditWriter;
import co.edu.unipamplona.canchatrack.identity.api.GuardianDirectory;
import co.edu.unipamplona.canchatrack.players.domain.FieldError;
import co.edu.unipamplona.canchatrack.players.domain.PlayerDataRules;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentNumber;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

/**
 * Digitalización de jugadores que ya se inscribieron de forma presencial: la coordinación los registra directamente en
 * su categoría y quedan activos. No hay convocatoria, acta del comité, matrícula ni documentos: el trámite ya se hizo en
 * papel y aquí solo se pasa a la base de datos. El entrenador titular queda sin asignar hasta que existan cuentas de
 * entrenador. El cobro mensual alcanza al jugador por estar activo.
 *
 * <p>El jugador queda vinculado al acudiente indicado (que ya debe tener ficha). Se audita {@code PLAYER_DIGITIZED} y se
 * registra la transición en {@code state_history}. Un documento ya registrado se informa como conflicto: nunca se
 * reemplaza ni se reutiliza el expediente de otra persona.
 */
@Service
public class PlayerDigitizationService {

    static final String ACTION = "PLAYER_DIGITIZED";
    static final String TRANSITION_CODE = "DIGITIZE";
    static final String TRANSITION_REASON = "Digitalización de jugador inscrito de forma presencial";
    private static final int MAX_RELATIONSHIP = 40;

    private final PlayerStore players;
    private final CategoryStore categories;
    private final DigitizationStore store;
    private final GuardianDirectory guardians;
    private final AuditWriter audit;
    private final Clock clock;

    public PlayerDigitizationService(PlayerStore players, CategoryStore categories, DigitizationStore store,
                                     GuardianDirectory guardians, AuditWriter audit, Clock clock) {
        this.players = players;
        this.categories = categories;
        this.store = store;
        this.guardians = guardians;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public DigitizedPlayer digitize(AdminActor actor, DigitizePlayerCommand command) {
        validate(command);
        IdDocumentType type = IdDocumentType.parse(command.documentType()).orElseThrow();
        String number = IdDocumentNumber.normalize(command.documentNumber()).orElseThrow();

        CategoryInfo category = categories.findByIdForUpdate(command.categoryId()).orElse(null);
        if (category == null) {
            throw ValidationFailure.of("categoryId", "La categoría no existe.");
        }
        if (!category.active()) {
            throw ValidationFailure.of("categoryId", "La categoría «" + category.name() + "» no está activa.");
        }
        if (category.occupied() >= category.capacity()) {
            throw new DomainException(ErrorCode.CATEGORY_FULL, "La categoría «" + category.name() + "» no tiene cupo.",
                    Map.of("categoryId", category.id().toString(), "capacity", category.capacity(),
                            "occupied", category.occupied()));
        }

        var existing = players.findByDocumentForUpdate(type, number);
        if (existing.isPresent()) {
            throw duplicate(existing.get().code());
        }
        PlayerRecord created;
        try {
            created = players.insert(command.firstName().trim(), command.lastName().trim(), type, number,
                    command.birthDate(), actor.id());
        } catch (DuplicatePlayerDocumentException e) {
            throw duplicate(null);
        }
        String relationship = command.relationship() == null || command.relationship().isBlank()
                ? null : command.relationship().trim();
        players.linkGuardian(created.id(), command.guardianId(), relationship, true, actor.id());
        store.insertDigitizedAssignment(created.id(), category.id(), actor.id());
        if (!store.transition(created.id(), PlayerStatus.SUBMITTED, PlayerStatus.ACTIVE)) {
            throw new DomainException(ErrorCode.PLAYER_STATE_CONFLICT, "El expediente cambió de estado; vuelva a consultarlo.");
        }
        store.recordStateChange(created.id(), TRANSITION_CODE, PlayerStatus.SUBMITTED, PlayerStatus.ACTIVE,
                TRANSITION_REASON, actor.id());

        audit.write(AuditRecord.builder(ACTION, "player")
                .actor(actor.id(), AdminActor.ROLE)
                .entity(created.id())
                .after(AuditJson.of("status", PlayerStatus.ACTIVE, "categoryId", category.id(),
                        "guardianId", command.guardianId()))
                .reason(TRANSITION_REASON)
                .origin(actor.ip(), actor.userAgent())
                .build());
        return new DigitizedPlayer(created.id(), created.code(), PlayerStatus.ACTIVE, category.id(), category.name());
    }

    private void validate(DigitizePlayerCommand command) {
        List<FieldError> errors = new ArrayList<>(PlayerDataRules.violations(command.firstName(), command.lastName(),
                command.documentType(), command.documentNumber(), command.birthDate(), LocalDate.now(clock)));
        if (command.guardianId() == null) {
            errors.add(new FieldError("guardianId", "El acudiente es obligatorio."));
        } else if (!guardians.exists(command.guardianId())) {
            errors.add(new FieldError("guardianId", "El acudiente no existe."));
        }
        if (command.categoryId() == null) {
            errors.add(new FieldError("categoryId", "La categoría es obligatoria."));
        }
        if (command.relationship() != null && command.relationship().trim().length() > MAX_RELATIONSHIP) {
            errors.add(new FieldError("relationship", "El parentesco no puede superar " + MAX_RELATIONSHIP + " caracteres."));
        }
        ValidationFailure.throwIfAny(errors);
    }

    private static DomainException duplicate(String code) {
        return new DomainException(ErrorCode.RESOURCE_STATE_CONFLICT,
                "Ya existe un jugador con ese documento" + (code == null ? "." : " (código " + code + ")."));
    }
}
