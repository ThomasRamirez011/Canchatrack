package co.edu.unipamplona.canchatrack.players.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.players.application.CallAdminFakes.InMemoryCategories;
import co.edu.unipamplona.canchatrack.players.application.CommitteeFakes.FakeStaff;
import co.edu.unipamplona.canchatrack.players.application.Fakes.RecordingAudit;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

class CategoryCoachServiceTest {

    private final AdminActor actor = new AdminActor(UUID.randomUUID(), null, "test");
    private final InMemoryCategories categories = new InMemoryCategories();
    private final FakeStaff staff = new FakeStaff();
    private final RecordingAudit audit = new RecordingAudit();
    private final Map<UUID, UUID> coachByCategory = new HashMap<>();
    private CategoryInfo category;
    private CategoryCoachService service;

    @BeforeEach
    void setUp() {
        category = categories.add("Sub-12", 2014, 2015, 20, 0, true);
        service = new CategoryCoachService(categories, new CategoryCoachStore() {
            @Override
            public Optional<UUID> currentHeadCoach(UUID categoryId) {
                return Optional.ofNullable(coachByCategory.get(categoryId));
            }

            @Override
            public int assign(UUID categoryId, UUID coachId) {
                if (coachId == null) {
                    coachByCategory.remove(categoryId);
                } else {
                    coachByCategory.put(categoryId, coachId);
                }
                return 3;
            }
        }, staff, audit);
    }

    @Test
    void assignsAnActiveCoachAndAuditsTheChange() {
        UUID coach = staff.add("COACH");
        CategoryCoachChange change = service.assign(actor, category.id(), coach);

        assertThat(change.headCoachId()).isEqualTo(coach);
        assertThat(change.playersUpdated()).isEqualTo(3);
        assertThat(coachByCategory).containsEntry(category.id(), coach);
        AuditRecord record = audit.inTransaction.get(0);
        assertThat(record.action()).isEqualTo("CATEGORY_COACH_ASSIGNED");
        assertThat(record.entityId()).isEqualTo(category.id());
    }

    @Test
    void replacingAndClearingTheCoachKeepsThePreviousOneInTheAudit() {
        UUID first = staff.add("COACH");
        UUID second = staff.add("COACH", "EVALUATOR");
        service.assign(actor, category.id(), first);
        service.assign(actor, category.id(), second);
        assertThat(audit.inTransaction.get(1).beforeJson()).contains(first.toString());

        CategoryCoachChange cleared = service.assign(actor, category.id(), null);
        assertThat(cleared.headCoachId()).isNull();
        assertThat(coachByCategory).doesNotContainKey(category.id());
    }

    @Test
    void rejectsNonCoachesAndMissingCategories() {
        UUID evaluator = staff.add("EVALUATOR");
        assertThatThrownBy(() -> service.assign(actor, category.id(), evaluator))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.assign(actor, category.id(), UUID.randomUUID()))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.assign(actor, UUID.randomUUID(), null))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(audit.inTransaction).isEmpty();
    }
}
