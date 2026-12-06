package co.edu.unipamplona.canchatrack.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.identity.application.Fakes.InMemoryRefreshTokens;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.RecordingAudit;
import co.edu.unipamplona.canchatrack.identity.domain.AccountStatus;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

class StaffAccountServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC);
    private final RecordingAudit audit = new RecordingAudit();
    private final Map<UUID, StaffAccountView> accounts = new LinkedHashMap<>();
    private final UUID me = add("COORDINATOR");
    private StaffAccountService service;

    private UUID add(String... roles) {
        UUID id = UUID.randomUUID();
        accounts.put(id, new StaffAccountView(id, id + "@club.test", "Cuenta " + roles[0], List.of(roles), "ACTIVE", true, null));
        return id;
    }

    @BeforeEach
    void setUp() {
        service = new StaffAccountService(new StaffAccountStore() {
            @Override
            public List<StaffAccountView> listStaff() {
                return List.copyOf(accounts.values());
            }

            @Override
            public Optional<StaffAccountView> lockStaff(UUID userId) {
                return Optional.ofNullable(accounts.get(userId));
            }

            @Override
            public void updateStatus(UUID userId, AccountStatus status) {
                StaffAccountView v = accounts.get(userId);
                accounts.put(userId, new StaffAccountView(v.id(), v.email(), v.fullName(), v.roles(), status.name(),
                        v.emailVerified(), v.lastLoginAt()));
            }

            @Override
            public long countActiveCoordinatorsExcluding(UUID excluded) {
                return accounts.values().stream().filter(v -> !v.id().equals(excluded) && v.status().equals("ACTIVE")
                        && v.roles().contains("COORDINATOR")).count();
            }
        }, new InMemoryRefreshTokens(), audit, clock);
    }

    private StaffAccountView change(UUID target, String status) {
        return service.changeStatus(me, "COORDINATOR", null, target, status);
    }

    @Test
    void listsTheAccounts() {
        assertThat(service.list()).hasSize(1);
    }

    @Test
    void disablesAndEnablesAnAccountAuditingEachChangeOnce() {
        UUID coach = add("COACH");

        assertThat(change(coach, "DISABLED").status()).isEqualTo("DISABLED");
        assertThat(change(coach, "DISABLED").status()).isEqualTo("DISABLED"); // idempotente
        assertThat(audit.count("USER_DISABLED")).isEqualTo(1);

        assertThat(change(coach, "ACTIVE").status()).isEqualTo("ACTIVE");
        assertThat(audit.count("USER_ENABLED")).isEqualTo(1);
    }

    @Test
    void protectsTheOwnAccountAndTheLastActiveCoordinator() {
        assertThatThrownBy(() -> change(me, "DISABLED"))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT));

        UUID other = add("COORDINATOR");
        // con otro coordinador activo, deshabilitar a un segundo sí procede
        assertThat(service.changeStatus(me, "COORDINATOR", null, other, "DISABLED").status()).isEqualTo("DISABLED");

        // ahora «me» es el único activo: un tercero no puede deshabilitarlo
        assertThatThrownBy(() -> service.changeStatus(UUID.randomUUID(), "COORDINATOR", null, me, "DISABLED"))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT));
    }

    @Test
    void rejectsUnknownAccountsAndStatusesOtherThanActiveOrDisabled() {
        assertThatThrownBy(() -> change(UUID.randomUUID(), "DISABLED"))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        UUID coach = add("COACH");
        for (String bad : new String[] {"LOCKED", "", null, "active"}) {
            assertThatThrownBy(() -> change(coach, bad))
                    .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        assertThat(audit.records).isEmpty();
    }
}
