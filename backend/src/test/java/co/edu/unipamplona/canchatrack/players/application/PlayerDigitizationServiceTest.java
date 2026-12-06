package co.edu.unipamplona.canchatrack.players.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.players.application.CallAdminFakes.InMemoryCategories;
import co.edu.unipamplona.canchatrack.players.application.Fakes.FakeGuardians;
import co.edu.unipamplona.canchatrack.players.application.Fakes.InMemoryPlayers;
import co.edu.unipamplona.canchatrack.players.application.Fakes.RecordingAudit;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

class PlayerDigitizationServiceTest {

    private final InMemoryPlayers players = new InMemoryPlayers();
    private final InMemoryCategories categories = new InMemoryCategories();
    private final FakeGuardians guardians = new FakeGuardians();
    private final RecordingAudit audit = new RecordingAudit();
    private final RecordingDigitization store = new RecordingDigitization();
    private PlayerDigitizationService service;

    private final AdminActor coordinator = new AdminActor(UUID.randomUUID(), null, "JUnit");
    private UUID guardianId;
    private CategoryInfo category;

    @BeforeEach
    void setUp() {
        service = new PlayerDigitizationService(players, categories, store, guardians, audit, Fakes.CLOCK);
        guardianId = guardians.register(UUID.randomUUID());
        category = categories.add("Sub-12", 2014, 2015, 20, 3, true);
    }

    private DigitizePlayerCommand command(String number, UUID categoryId) {
        return new DigitizePlayerCommand("Juan", "Pérez", "TI", number, LocalDate.of(2014, 3, 9), guardianId, "Madre", categoryId);
    }

    @SuppressWarnings("unchecked")
    private static List<String> errorFields(DomainException e) {
        return ((List<Map<String, String>>) e.getExtensions().get("errors")).stream().map(m -> m.get("field")).toList();
    }

    private DomainException thrown(Runnable action) {
        return (DomainException) assertThatThrownBy(action::run).isInstanceOf(DomainException.class).actual();
    }

    @Test
    void digitizesThePlayerAsActiveInTheChosenCategoryLinkedToTheGuardian() {
        DigitizedPlayer result = service.digitize(coordinator, command("TI-1001", category.id()));

        assertThat(result.status()).isEqualTo(PlayerStatus.ACTIVE);
        assertThat(result.categoryId()).isEqualTo(category.id());
        assertThat(result.categoryName()).isEqualTo("Sub-12");
        assertThat(result.playerCode()).isNotBlank();
        assertThat(players.primaryGuardian).containsEntry(result.playerId(), guardianId);
        assertThat(store.assignments).containsExactly(new Assignment(result.playerId(), category.id(), coordinator.id()));
        assertThat(store.transitions).containsExactly(PlayerStatus.SUBMITTED + ">" + PlayerStatus.ACTIVE);
        assertThat(store.history).singleElement().satisfies(h -> {
            assertThat(h).contains("DIGITIZE").contains(coordinator.id().toString());
        });
    }

    @Test
    void auditsTheDigitizationWithoutPersonalData() {
        DigitizedPlayer result = service.digitize(coordinator, command("TI-1001", category.id()));

        assertThat(audit.inTransaction).singleElement().satisfies(record -> {
            assertThat(record.action()).isEqualTo("PLAYER_DIGITIZED");
            assertThat(record.actorId()).isEqualTo(coordinator.id());
            assertThat(record.entityId()).isEqualTo(result.playerId());
            assertThat(record.afterJson()).contains(category.id().toString()).contains(guardianId.toString())
                    .doesNotContain("TI-1001").doesNotContain("Juan").doesNotContain("Pérez");
        });
    }

    @Test
    void reportsEveryValidationErrorTogetherAndWritesNothing() {
        DigitizePlayerCommand bad = new DigitizePlayerCommand(" ", "", "XX", "1", LocalDate.now().plusYears(1),
                UUID.randomUUID(), "x".repeat(41), null);

        DomainException e = thrown(() -> service.digitize(coordinator, bad));

        assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(errorFields(e)).contains("player.firstName", "player.lastName", "player.documentType",
                "player.documentNumber", "guardianId", "categoryId", "relationship");
        assertThat(players.rows).isEmpty();
        assertThat(store.assignments).isEmpty();
        assertThat(audit.inTransaction).isEmpty();
    }

    @Test
    void requiresTheGuardianAndTheCategory() {
        DigitizePlayerCommand missing = new DigitizePlayerCommand("Juan", "Pérez", "TI", "TI-1001",
                LocalDate.of(2014, 3, 9), null, null, null);

        assertThat(errorFields(thrown(() -> service.digitize(coordinator, missing)))).contains("guardianId", "categoryId");
    }

    @Test
    void rejectsAnUnknownOrInactiveCategory() {
        CategoryInfo inactive = categories.add("Sub-14", 2012, 2013, 20, 0, false);

        DomainException unknown = thrown(() -> service.digitize(coordinator, command("TI-1001", UUID.randomUUID())));
        DomainException off = thrown(() -> service.digitize(coordinator, command("TI-1001", inactive.id())));

        assertThat(unknown.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(errorFields(unknown)).containsExactly("categoryId");
        assertThat(off.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(errorFields(off)).containsExactly("categoryId");
        assertThat(players.rows).isEmpty();
    }

    @Test
    void rejectsACategoryWithoutCapacity() {
        CategoryInfo full = categories.add("Sub-10", 2016, 2017, 2, 2, true);

        DomainException e = thrown(() -> service.digitize(coordinator, command("TI-1001", full.id())));

        assertThat(e.getCode()).isEqualTo(ErrorCode.CATEGORY_FULL);
        assertThat(players.rows).isEmpty();
        assertThat(store.assignments).isEmpty();
    }

    @Test
    void reportsAnExistingDocumentAsAConflictWithoutReusingTheRecord() {
        InMemoryPlayers.Row existing = players.seed("TI-1001", PlayerStatus.ACTIVE, null);

        DomainException e = thrown(() -> service.digitize(coordinator, command("TI-1001", category.id())));

        assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT);
        assertThat(e.getMessage()).contains(existing.code());
        assertThat(players.rows).hasSize(1);
        assertThat(store.assignments).isEmpty();
        assertThat(audit.inTransaction).isEmpty();
    }

    @Test
    void failsWhenTheRecordChangedStateConcurrently() {
        store.transitionSucceeds = false;

        DomainException e = thrown(() -> service.digitize(coordinator, command("TI-1001", category.id())));

        assertThat(e.getCode()).isEqualTo(ErrorCode.PLAYER_STATE_CONFLICT);
        assertThat(audit.inTransaction).isEmpty();
    }

    record Assignment(UUID playerId, UUID categoryId, UUID createdBy) {
    }

    static final class RecordingDigitization implements DigitizationStore {

        final List<Assignment> assignments = new ArrayList<>();
        final List<String> transitions = new ArrayList<>();
        final List<String> history = new ArrayList<>();
        boolean transitionSucceeds = true;

        @Override
        public void insertDigitizedAssignment(UUID playerId, UUID categoryId, UUID createdBy) {
            assignments.add(new Assignment(playerId, categoryId, createdBy));
        }

        @Override
        public boolean transition(UUID playerId, PlayerStatus from, PlayerStatus to) {
            transitions.add(from + ">" + to);
            return transitionSucceeds;
        }

        @Override
        public void recordStateChange(UUID playerId, String transitionCode, PlayerStatus from, PlayerStatus to,
                                      String reason, UUID actorId) {
            history.add(transitionCode + ":" + from + ">" + to + ":" + actorId);
        }
    }
}
