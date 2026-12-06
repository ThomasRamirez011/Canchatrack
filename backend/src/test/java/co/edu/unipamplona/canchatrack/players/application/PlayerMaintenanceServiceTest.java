package co.edu.unipamplona.canchatrack.players.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.players.application.Fakes.InMemoryPlayers;
import co.edu.unipamplona.canchatrack.players.application.Fakes.RecordingAudit;
import co.edu.unipamplona.canchatrack.players.domain.PlayerStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;
import co.edu.unipamplona.canchatrack.shared.domain.IdDocumentType;

class PlayerMaintenanceServiceTest {

    private final AdminActor actor = new AdminActor(UUID.randomUUID(), null, "test");
    private final RecordingAudit audit = new RecordingAudit();
    private final InMemoryPlayers players = new InMemoryPlayers();
    private final List<String> history = new ArrayList<>();
    private InMemoryPlayers.Row row;
    private PlayerMaintenanceService service;

    @BeforeEach
    void setUp() {
        row = players.seed("TI-100", PlayerStatus.ACTIVE, null);
        service = new PlayerMaintenanceService(new Placement(), players, new Profiles(), audit, Fakes.CLOCK);
    }

    private UpdatePlayerCommand command(String first, String last, String number) {
        return new UpdatePlayerCommand(first, last, "TI", number, LocalDate.of(2014, 5, 5));
    }

    @Test
    void updatesTheDataAndAuditsOnlyTheChangedFieldNames() {
        PlayerDetail updated = service.update(actor, row.id(), command("  Ana María ", "Previo", "TI-100"));

        assertThat(updated.firstName()).isEqualTo("Ana María");
        AuditRecord record = audit.inTransaction.get(0);
        assertThat(record.action()).isEqualTo("PLAYER_UPDATED");
        assertThat(record.afterJson()).contains("firstName").doesNotContain("Ana");
    }

    @Test
    void anUnchangedUpdateWritesNothing() {
        service.update(actor, row.id(), command("Sembrado", "Previo", "TI-100"));
        assertThat(audit.inTransaction).isEmpty();
    }

    @Test
    void reportsEveryChangedFieldKind() {
        service.update(actor, row.id(), new UpdatePlayerCommand("Otro", "Nombre", "RC", "RC-9", LocalDate.of(2013, 1, 2)));
        assertThat(audit.inTransaction.get(0).afterJson())
                .contains("firstName", "lastName", "documentType", "documentNumber", "birthDate");
    }

    @Test
    void rejectsInvalidDataMissingPlayersAndWithdrawnOnes() {
        assertThatThrownBy(() -> service.update(actor, row.id(), command("", "Previo", "TI-100")))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.update(actor, UUID.randomUUID(), command("Ana", "Previo", "TI-100")))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        row = players.seed("TI-200", PlayerStatus.WITHDRAWN, null);
        UUID withdrawn = row.id();
        assertThatThrownBy(() -> service.update(actor, withdrawn, command("Ana", "Previo", "TI-200")))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PLAYER_STATE_CONFLICT));
    }

    @Test
    void aDuplicateDocumentIsAConflict() {
        players.seed("TI-300", PlayerStatus.ACTIVE, null);
        assertThatThrownBy(() -> service.update(actor, row.id(), command("Sembrado", "Previo", "TI-300")))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT));
    }

    @Test
    void withdrawsFromAnyOpenStatusRecordingHistoryAndAudit() {
        for (PlayerStatus from : List.of(PlayerStatus.ACTIVE, PlayerStatus.SUSPENDED, PlayerStatus.IN_EVALUATION,
                PlayerStatus.PENDING_REGISTRATION, PlayerStatus.SUBMITTED)) {
            InMemoryPlayers.Row player = players.seed("TI-W" + from, from, null);
            PlayerStatusChange change = service.withdraw(actor, player.id(), "  Se mudó  ");
            assertThat(change.previousStatus()).isEqualTo(from);
            assertThat(change.status()).isEqualTo(PlayerStatus.WITHDRAWN);
            assertThat(players.rows.get(player.id()).status()).isEqualTo(PlayerStatus.WITHDRAWN);
        }
        assertThat(history).hasSize(5).allMatch(h -> h.startsWith("WITHDRAW:") && h.contains(":Se mudó:"));
        AuditRecord record = audit.inTransaction.get(0);
        assertThat(record.action()).isEqualTo("PLAYER_WITHDRAWN");
        assertThat(record.reason()).isEqualTo("Se mudó");
    }

    @Test
    void withdrawalNeedsAReasonAndAnOpenPlayer() {
        for (String reason : new String[] {null, "", "  ", "x".repeat(501)}) {
            assertThatThrownBy(() -> service.withdraw(actor, row.id(), reason)).isInstanceOf(DomainException.class);
        }
        for (PlayerStatus closed : List.of(PlayerStatus.WITHDRAWN, PlayerStatus.REJECTED, PlayerStatus.SEASON_CLOSED)) {
            UUID id = players.seed("TI-C" + closed, closed, null).id();
            assertThatThrownBy(() -> service.withdraw(actor, id, "motivo"))
                    .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PLAYER_STATE_CONFLICT));
        }
        assertThatThrownBy(() -> service.withdraw(actor, UUID.randomUUID(), "motivo"))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(audit.inTransaction).isEmpty();
    }

    @Test
    void aConcurrentStateChangeIsReportedAsAConflict() {
        service = new PlayerMaintenanceService(new Placement() {
            @Override
            public boolean transition(UUID id, PlayerStatus from, PlayerStatus to) {
                return false;
            }
        }, players, new Profiles(), audit, Fakes.CLOCK);
        assertThatThrownBy(() -> service.withdraw(actor, row.id(), "motivo"))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PLAYER_STATE_CONFLICT));
    }

    private class Placement implements PlacementStore {

        @Override
        public Optional<PlayerRecord> lockPlayer(UUID id) {
            return Optional.ofNullable(players.rows.get(id)).map(r -> new PlayerRecord(r.id(), r.code(), r.status()));
        }

        @Override
        public Optional<UUID> currentCategoryId(UUID id) {
            return Optional.empty();
        }

        @Override
        public List<UUID> currentPanel(UUID id) {
            return List.of();
        }

        @Override
        public boolean transition(UUID id, PlayerStatus from, PlayerStatus to) {
            InMemoryPlayers.Row r = players.rows.get(id);
            if (r.status() != from) {
                return false;
            }
            players.rows.put(id, new InMemoryPlayers.Row(r.id(), r.code(), r.firstName(), r.lastName(), r.type(),
                    r.number(), r.birthDate(), to, r.createdBy()));
            return true;
        }

        @Override
        public void closeCurrentCategoryAssignment(UUID id) {
        }

        @Override
        public void insertPromotionAssignment(UUID id, UUID categoryId, UUID headCoachId, UUID roundId, UUID createdBy) {
        }

        @Override
        public void recordStateChange(UUID id, String code, PlayerStatus from, PlayerStatus to, String reason, UUID actorId) {
            history.add(code + ":" + from + ">" + to + ":" + reason);
        }
    }

    private class Profiles implements PlayerProfileStore {

        @Override
        public void update(UUID id, String first, String last, IdDocumentType type, String number, LocalDate birthDate) {
            boolean taken = players.rows.values().stream()
                    .anyMatch(r -> !r.id().equals(id) && r.type() == type && r.number().equals(number));
            if (taken) {
                throw new DuplicatePlayerDocumentException();
            }
            InMemoryPlayers.Row r = players.rows.get(id);
            players.rows.put(id, new InMemoryPlayers.Row(r.id(), r.code(), first, last, type, number, birthDate,
                    r.status(), r.createdBy()));
        }
    }
}
