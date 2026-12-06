package co.edu.unipamplona.canchatrack.players.application;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.audit.api.AuditWriter;
import co.edu.unipamplona.canchatrack.identity.api.StaffDirectory;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

/**
 * Entrenador titular de una categoría. Los jugadores digitalizados quedan a cargo del entrenador de su categoría y lo
 * siguen si cambia; sin entrenador la categoría funciona igual (queda «sin asignar»). Solo la coordinación, y solo una
 * cuenta activa con rol COACH.
 */
@Service
public class CategoryCoachService {

    public static final String ACTION = "CATEGORY_COACH_ASSIGNED";
    private static final String COACH = "COACH";

    private final CategoryStore categories;
    private final CategoryCoachStore coaches;
    private final StaffDirectory staff;
    private final AuditWriter audit;

    public CategoryCoachService(CategoryStore categories, CategoryCoachStore coaches, StaffDirectory staff,
                                AuditWriter audit) {
        this.categories = categories;
        this.coaches = coaches;
        this.staff = staff;
        this.audit = audit;
    }

    /** @param coachId entrenador, o {@code null} para dejar la categoría sin entrenador */
    @Transactional
    public CategoryCoachChange assign(AdminActor actor, UUID categoryId, UUID coachId) {
        categories.findByIdForUpdate(categoryId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "La categoría no existe."));
        if (coachId != null && !staff.activeRolesOf(List.of(coachId)).getOrDefault(coachId, Set.of()).contains(COACH)) {
            throw ValidationFailure.of("coachId", "El entrenador no existe, está deshabilitado o no tiene el rol de entrenador.");
        }
        Optional<UUID> previous = coaches.currentHeadCoach(categoryId);
        int updated = coaches.assign(categoryId, coachId);
        audit.write(AuditRecord.builder(ACTION, "category")
                .actor(actor.id(), AdminActor.ROLE)
                .entity(categoryId)
                .before(AuditJson.of("headCoachId", previous.orElse(null)))
                .after(AuditJson.of("headCoachId", coachId, "playersUpdated", updated))
                .origin(actor.ip(), actor.userAgent())
                .build());
        return new CategoryCoachChange(categoryId, coachId, updated);
    }
}
