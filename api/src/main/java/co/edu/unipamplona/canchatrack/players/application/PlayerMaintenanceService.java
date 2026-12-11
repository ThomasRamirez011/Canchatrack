package co.edu.unipamplona.canchatrack.players.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.audit.api.AuditWriter;
import co.edu.unipamplona.canchatrack.players.domain.FieldError;
import co.edu.unipamplona.canchatrack.players.domain.PlayerDataRules;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentNumber;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

/**
 * Corrección de los datos de un jugador y su retiro (E10, estado final de solo lectura). Solo la coordinación. El
 * expediente se bloquea; el retiro se condiciona al estado de origen. El retiro conserva la categoría y el historial: el
 * jugador deja de ocupar plaza (el cupo no cuenta retirados) y sale de plantilla, asistencia y cobro. La auditoría
 * registra qué campos cambiaron, no sus valores (son datos personales de un menor).
 */
@Service
public class PlayerMaintenanceService {

    static final String WITHDRAW = "WITHDRAW";
    static final String ACTION_UPDATED = "PLAYER_UPDATED";
    static final String ACTION_WITHDRAWN = "PLAYER_WITHDRAWN";
    static final int MAX_REASON = 500;
    /** Estados desde los que no tiene sentido retirar: ya terminó o nunca fue aceptado. */
    private static final Set<PlayerStatus> NOT_WITHDRAWABLE =
            EnumSet.of(PlayerStatus.WITHDRAWN, PlayerStatus.REJECTED, PlayerStatus.SEASON_CLOSED);

    private final PlacementStore placement;
    private final PlayerStore players;
    private final PlayerProfileStore profiles;
    private final AuditWriter audit;
    private final Clock clock;

    public PlayerMaintenanceService(PlacementStore placement, PlayerStore players, PlayerProfileStore profiles,
                                    AuditWriter audit, Clock clock) {
        this.placement = placement;
        this.players = players;
        this.profiles = profiles;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public PlayerDetail update(AdminActor actor, UUID playerId, UpdatePlayerCommand command) {
        List<FieldError> errors = new ArrayList<>(PlayerDataRules.violations(command.firstName(), command.lastName(),
                command.documentType(), command.documentNumber(), command.birthDate(), LocalDate.now(clock)));
        ValidationFailure.throwIfAny(errors);
        IdDocumentType type = IdDocumentType.parse(command.documentType()).orElseThrow();
        String number = IdDocumentNumber.normalize(command.documentNumber()).orElseThrow();

        PlayerRecord player = lock(playerId);
        if (player.status() == PlayerStatus.WITHDRAWN) {
            throw new DomainException(ErrorCode.PLAYER_STATE_CONFLICT, "Un jugador retirado es de solo lectura.");
        }
        PlayerDetail before = players.findDetail(playerId).orElseThrow();
        String first = command.firstName().trim();
        String last = command.lastName().trim();
        List<String> changed = new ArrayList<>();
        if (!before.firstName().equals(first)) {
            changed.add("firstName");
        }
        if (!before.lastName().equals(last)) {
            changed.add("lastName");
        }
        if (!before.documentType().equals(type.name())) {
            changed.add("documentType");
        }
        if (!before.documentNumber().equals(number)) {
            changed.add("documentNumber");
        }
        if (!before.birthDate().equals(command.birthDate())) {
            changed.add("birthDate");
        }
        if (changed.isEmpty()) {
            return before;
        }
        try {
            profiles.update(playerId, first, last, type, number, command.birthDate());
        } catch (DuplicatePlayerDocumentException e) {
            throw new DomainException(ErrorCode.RESOURCE_STATE_CONFLICT, "Ya existe otro jugador con ese documento.");
        }
        audit.write(AuditRecord.builder(ACTION_UPDATED, "player")
                .actor(actor.id(), AdminActor.ROLE)
                .entity(playerId)
                .after(AuditJson.of("changedFields", String.join(",", changed)))
                .origin(actor.ip(), actor.userAgent())
                .build());
        return players.findDetail(playerId).orElseThrow();
    }

    @Transactional
    public PlayerStatusChange withdraw(AdminActor actor, UUID playerId, String reason) {
        String clean = reason == null ? "" : reason.strip();
        if (clean.isEmpty()) {
            throw ValidationFailure.of("reason", "El motivo es obligatorio.");
        }
        if (clean.length() > MAX_REASON) {
            throw ValidationFailure.of("reason", "El motivo no puede superar " + MAX_REASON + " caracteres.");
        }
        PlayerRecord player = lock(playerId);
        PlayerStatus from = player.status();
        if (NOT_WITHDRAWABLE.contains(from)) {
            throw new DomainException(ErrorCode.PLAYER_STATE_CONFLICT,
                    "El jugador no puede retirarse (estado actual: " + from + ").");
        }
        if (!placement.transition(playerId, from, PlayerStatus.WITHDRAWN)) {
            throw new DomainException(ErrorCode.PLAYER_STATE_CONFLICT, "El estado del expediente cambió; vuelva a consultarlo.");
        }
        placement.recordStateChange(playerId, WITHDRAW, from, PlayerStatus.WITHDRAWN, clean, actor.id());
        audit.write(AuditRecord.builder(ACTION_WITHDRAWN, "player")
                .actor(actor.id(), AdminActor.ROLE)
                .entity(playerId)
                .before(AuditJson.of("status", from))
                .after(AuditJson.of("status", PlayerStatus.WITHDRAWN))
                .reason(clean)
                .origin(actor.ip(), actor.userAgent())
                .build());
        return new PlayerStatusChange(playerId, from, PlayerStatus.WITHDRAWN);
    }

    private PlayerRecord lock(UUID playerId) {
        return placement.lockPlayer(playerId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "El jugador no existe."));
    }
}
