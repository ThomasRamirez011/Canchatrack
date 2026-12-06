package co.edu.unipamplona.canchatrack.players.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.players.application.CommitteeFakes.FakeStaff;
import co.edu.unipamplona.canchatrack.players.application.Fakes.RecordingAudit;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

class EvaluatorPanelServiceTest {

    private final AdminActor actor = new AdminActor(UUID.randomUUID(), null, "test");
    private final FakeStaff staff = new FakeStaff();
    private final RecordingAudit audit = new RecordingAudit();
    private final UUID playerId = UUID.randomUUID();
    private PlayerStatus status = PlayerStatus.ACTIVE;
    private final List<UUID> panel = new ArrayList<>();
    private int closes;
    private EvaluatorPanelService service;

    @BeforeEach
    void setUp() {
        EvaluatorPanelStore store = new EvaluatorPanelStore() {
            @Override
            public Optional<PlayerRecord> lockPlayer(UUID id) {
                return id.equals(playerId) ? Optional.of(new PlayerRecord(id, "CT-1", status)) : Optional.empty();
            }

            @Override
            public List<UUID> currentPanel(UUID id) {
                return panel.stream().sorted().toList();
            }

            @Override
            public void closeCurrentPanel(UUID id) {
                closes++;
                panel.clear();
            }

            @Override
            public void insertMember(UUID id, UUID evaluatorId, UUID createdBy) {
                panel.add(evaluatorId);
            }
        };
        service = new EvaluatorPanelService(store, staff,
                CommitteeSettings.of(List.of("EVALUATOR", "COACH"), true, ZoneId.of("America/Bogota")), audit);
    }

    private List<UUID> evaluators(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(staff.add("EVALUATOR"));
        }
        return ids;
    }

    @Test
    void assignsThreeDistinctActiveEvaluatorsAndAudits() {
        List<UUID> ids = evaluators(3);
        List<UUID> result = service.assign(actor, playerId, ids);

        assertThat(result).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(panel).containsExactlyInAnyOrderElementsOf(ids);
        AuditRecord record = audit.inTransaction.get(0);
        assertThat(record.action()).isEqualTo("EVALUATOR_PANEL_ASSIGNED");
        assertThat(record.entityId()).isEqualTo(playerId);
        assertThat(record.afterJson()).contains(ids.get(0).toString());
    }

    @Test
    void replacingThePanelClosesThePreviousOneAndResendingTheSameIsANoOp() {
        List<UUID> first = evaluators(3);
        service.assign(actor, playerId, first);
        int closesAfterFirst = closes;
        service.assign(actor, playerId, List.of(first.get(2), first.get(0), first.get(1)));
        assertThat(closes).isEqualTo(closesAfterFirst);
        assertThat(audit.inTransaction).hasSize(1);

        List<UUID> second = evaluators(3);
        service.assign(actor, playerId, second);
        assertThat(closes).isEqualTo(closesAfterFirst + 1);
        assertThat(panel).containsExactlyInAnyOrderElementsOf(second);
        assertThat(audit.inTransaction.get(1).beforeJson()).contains(first.get(0).toString());
    }

    @Test
    void rejectsWrongSizeDuplicatesNullsAndNonPanelRoles() {
        List<UUID> two = evaluators(2);
        UUID guardianLike = staff.add("COMMITTEE");
        List<UUID> three = evaluators(3);

        assertThatThrownBy(() -> service.assign(actor, playerId, two)).isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.assign(actor, playerId, List.of(three.get(0), three.get(0), three.get(1))))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.assign(actor, playerId, null)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.assign(actor, playerId, List.of(three.get(0), three.get(1), guardianLike)))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.assign(actor, playerId, List.of(three.get(0), three.get(1), UUID.randomUUID())))
                .isInstanceOf(DomainException.class);
        assertThat(panel).isEmpty();
        assertThat(audit.inTransaction).isEmpty();
    }

    @Test
    void onlyAnActivePlayerThatExistsCanChangeThePanel() {
        List<UUID> ids = evaluators(3);
        status = PlayerStatus.IN_EVALUATION;
        assertThatThrownBy(() -> service.assign(actor, playerId, ids)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PLAYER_STATE_CONFLICT));
        status = PlayerStatus.ACTIVE;
        assertThatThrownBy(() -> service.assign(actor, UUID.randomUUID(), ids)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(audit.inTransaction).isEmpty();
    }
}
