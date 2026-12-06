package co.edu.unipamplona.canchatrack.players.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.audit.api.AuditWriter;
import co.edu.unipamplona.canchatrack.identity.api.StaffDirectory;
import co.edu.unipamplona.canchatrack.players.domain.FieldError;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

/**
 * Panel de tres evaluadores de un jugador asignado por la coordinación (los jugadores digitalizados no pasan por el
 * comité, así que no traen panel). Solo mientras el jugador esté activo: con una ronda abierta el panel no se toca. El
 * panel anterior se cierra con {@code valid_to}; nunca se borra.
 */
@Service
public class EvaluatorPanelService {

    static final String ACTION_ASSIGNED = "EVALUATOR_PANEL_ASSIGNED";

    private final EvaluatorPanelStore store;
    private final StaffDirectory staff;
    private final CommitteeSettings settings;
    private final AuditWriter audit;

    public EvaluatorPanelService(EvaluatorPanelStore store, StaffDirectory staff, CommitteeSettings settings, AuditWriter audit) {
        this.store = store;
        this.staff = staff;
        this.settings = settings;
        this.audit = audit;
    }

    @Transactional
    public List<UUID> assign(AdminActor actor, UUID playerId, List<UUID> evaluatorIds) {
        Set<UUID> distinct = new LinkedHashSet<>();
        List<FieldError> errors = new ArrayList<>();
        if (evaluatorIds == null || evaluatorIds.stream().anyMatch(Objects::isNull)) {
            errors.add(new FieldError("evaluatorIds", "Indique tres evaluadores."));
        } else {
            distinct.addAll(evaluatorIds);
            if (distinct.size() != PlacementService.PANEL_SIZE || evaluatorIds.size() != distinct.size()) {
                errors.add(new FieldError("evaluatorIds",
                        "El panel debe tener exactamente " + PlacementService.PANEL_SIZE + " evaluadores distintos."));
            }
        }
        ValidationFailure.throwIfAny(errors);

        PlayerRecord player = store.lockPlayer(playerId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "El jugador no existe."));
        if (player.status() != PlayerStatus.ACTIVE) {
            throw new DomainException(ErrorCode.PLAYER_STATE_CONFLICT,
                    "El panel solo se cambia con el jugador activo y sin una evaluación en curso (estado actual: "
                            + player.status() + ").");
        }
        Map<UUID, Set<String>> roles = staff.activeRolesOf(distinct);
        for (UUID evaluatorId : distinct) {
            Set<String> evaluatorRoles = roles.getOrDefault(evaluatorId, Set.of());
            if (evaluatorRoles.stream().noneMatch(settings.panelRoles()::contains)) {
                throw ValidationFailure.of("evaluatorIds",
                        "Cada integrante debe ser una cuenta activa con un rol admitido en el panel (" + String.join(", ",
                                settings.panelRoles().stream().sorted().toList()) + ").");
            }
        }

        List<UUID> before = store.currentPanel(playerId);
        List<UUID> requested = distinct.stream().sorted().toList();
        // Se compara como conjunto: PostgreSQL ordena los uuid por bytes y Java por enteros con signo.
        if (Set.copyOf(before).equals(Set.copyOf(requested))) {
            return before;
        }
        store.closeCurrentPanel(playerId);
        for (UUID evaluatorId : requested) {
            store.insertMember(playerId, evaluatorId, actor.id());
        }
        audit.write(AuditRecord.builder(ACTION_ASSIGNED, "player")
                .actor(actor.id(), AdminActor.ROLE)
                .entity(playerId)
                .before(AuditJson.of("evaluatorIds", before.isEmpty() ? null : join(before)))
                .after(AuditJson.of("evaluatorIds", join(requested)))
                .origin(actor.ip(), actor.userAgent())
                .build());
        return requested;
    }

    private static String join(List<UUID> ids) {
        return String.join(",", ids.stream().map(UUID::toString).toList());
    }
}
