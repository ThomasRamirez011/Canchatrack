package co.edu.unipamplona.canchatrack.identity.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.audit.api.AuditRecord;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.FakeHasher;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.InMemoryAccountTokens;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.InMemoryGuardians;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.InMemoryRefreshTokens;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.InMemoryUsers;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.MutableClock;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.RecordingAudit;
import co.edu.unipamplona.canchatrack.identity.application.Fakes.RecordingQueue;
import co.edu.unipamplona.canchatrack.identity.domain.LockoutPolicy;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;

class GuardianAdministrationServiceTest {

    private final InMemoryUsers users = new InMemoryUsers();
    private final InMemoryGuardians guardians = new InMemoryGuardians();
    private final RecordingAudit audit = new RecordingAudit();
    private final RecordingQueue queue = new RecordingQueue();
    private final UUID coordinator = UUID.randomUUID();
    private final GuardianAdministrationService service;

    GuardianAdministrationServiceTest() {
        MutableClock clock = new MutableClock();
        AuthSettings auth = new AuthSettings(Duration.ofDays(7), Duration.ofDays(30),
                new LockoutPolicy(3, Duration.ofMinutes(15)), false);
        AccountSecuritySettings settings = new AccountSecuritySettings(Duration.ofMinutes(30), Duration.ofHours(48),
                "https://club.test", "/reset-password", "/verify-email", Duration.ofDays(7));
        FakeHasher hasher = new FakeHasher();
        PasswordRecoveryService recovery = new PasswordRecoveryService(users, new InMemoryAccountTokens(),
                new InMemoryRefreshTokens(), hasher, queue, audit, auth, settings, clock);
        service = new GuardianAdministrationService(users, guardians, hasher, recovery, audit);
    }

    private static CreateAssistedGuardianCommand command(String email, String name, String type, String number, String phone) {
        return new CreateAssistedGuardianCommand(email, name, type, number, phone);
    }

    private GuardianProfile provision(String email, String number) {
        return service.provision(command(email, "Ana Gómez", "CC", number, "300 123 4567"), coordinator, ClientOrigin.UNKNOWN);
    }

    @SuppressWarnings("unchecked")
    private static List<String> errorFields(DomainException e) {
        return ((List<Map<String, String>>) e.getExtensions().get("errors")).stream().map(m -> m.get("field")).toList();
    }

    private DomainException rejected(CreateAssistedGuardianCommand command) {
        try {
            service.provision(command, coordinator, ClientOrigin.UNKNOWN);
        } catch (DomainException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            return e;
        }
        throw new AssertionError("se esperaba DomainException");
    }

    @Test
    void provisionsAGuardianAccountWithoutAKnownPasswordAndMailsTheResetLink() {
        GuardianProfile profile = service.provision(
                command("  Ana@Club.TEST ", " Ana Gómez ", "cc", " 1020-304 ", "300 123 4567"), coordinator,
                ClientOrigin.UNKNOWN);

        assertThat(profile.email()).isEqualTo("ana@club.test");
        assertThat(profile.fullName()).isEqualTo("Ana Gómez");
        assertThat(profile.documentType()).isEqualTo("CC");
        assertThat(profile.emailVerified()).isFalse();
        assertThat(users.byEmail("ana@club.test").roles()).extracting(Enum::name).containsExactly("GUARDIAN");
        assertThat(users.byEmail("ana@club.test").passwordHash()).startsWith("hash:").hasSizeGreaterThan(20);
        assertThat(guardians.guardianIdByUser).containsKey(profile.userId());
        assertThat(queue.ofType("PASSWORD_RESET")).hasSize(1);
        assertThat(queue.ofType("PASSWORD_RESET").get(0).recipients()).containsExactly(profile.userId());
        assertThat(queue.ofType("EMAIL_VERIFICATION")).isEmpty();
    }

    @Test
    void everyProvisionedAccountGetsItsOwnRandomPassword() {
        GuardianProfile first = provision("uno@club.test", "1000001");
        GuardianProfile second = provision("dos@club.test", "1000002");

        assertThat(users.byEmail("uno@club.test").passwordHash())
                .isNotEqualTo(users.byEmail("dos@club.test").passwordHash());
        assertThat(first.id()).isNotEqualTo(second.id());
    }

    @Test
    void theProvisioningIsAuditedWithTheCoordinatorAndWithoutPersonalData() {
        GuardianProfile profile = provision("ana@club.test", "1020304050");

        AuditRecord record = audit.records.stream().filter(r -> r.action().equals("GUARDIAN_PROVISIONED")).findFirst()
                .orElseThrow();
        assertThat(record.actorId()).isEqualTo(coordinator);
        assertThat(record.actorRole()).isEqualTo("COORDINATOR");
        assertThat(record.entityId()).isEqualTo(profile.userId());
        assertThat(record.afterJson()).doesNotContain("1020304050").doesNotContain("ana@club.test");
    }

    @Test
    void reportsEveryInvalidFieldTogetherAndStoresNothing() {
        DomainException error = rejected(command("no-es-correo", " ", "TI", "1", "abc"));

        assertThat(errorFields(error)).containsExactlyInAnyOrder("email", "fullName", "documentType", "documentNumber", "phone");
        assertThat(users.count()).isZero();
        assertThat(queue.notices).isEmpty();
        assertThat(audit.count("GUARDIAN_PROVISIONED")).isZero();
    }

    @Test
    void rejectsADuplicatedEmailOrDocument() {
        provision("ana@club.test", "1020304050");

        assertThat(errorFields(rejected(command("ANA@club.test", "Otra Ana", "CC", "9999999", null))))
                .containsExactly("email");
        assertThat(errorFields(rejected(command("otra@club.test", "Otra Ana", "cc", "1020304050", null))))
                .containsExactly("documentNumber");
        assertThat(users.count()).isEqualTo(1);
    }

    @Test
    void lookupFindsAGuardianByExactDocumentWithItsAccountData() {
        GuardianProfile created = provision("ana@club.test", "1020304050");

        Optional<GuardianProfile> found = service.lookup(" cc ", "1020304050");

        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(created.id());
        assertThat(found.get().email()).isEqualTo("ana@club.test");
        assertThat(found.get().fullName()).isEqualTo("Ana Gómez");
        assertThat(found.get().phone()).isEqualTo("300 123 4567");
    }

    @Test
    void lookupIsEmptyForAnUnknownDocumentAndRejectsMalformedOnes() {
        assertThat(service.lookup("CC", "55555555")).isEmpty();

        DomainException error = org.junit.jupiter.api.Assertions.assertThrows(DomainException.class,
                () -> service.lookup("TI", "1"));
        assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(errorFields(error)).containsExactlyInAnyOrder("documentType", "documentNumber");
    }

    @Test
    void issuesAOneTimeSetupLinkForAnAccountThatIsNotActivatedYetAndAuditsWithoutTheToken() {
        GuardianProfile profile = provision("link@club.test", "55001");

        PasswordRecoveryService.SetupLink link = service.issueSetupLink(profile.id(), coordinator, ClientOrigin.UNKNOWN);

        assertThat(link.token()).isNotBlank();
        assertThat(link.url()).startsWith("https://club.test/reset-password?token=");
        assertThat(link.expiresAt()).isNotNull();
        AuditRecord record = audit.records.get(audit.records.size() - 1);
        assertThat(record.action()).isEqualTo("GUARDIAN_SETUP_LINK_ISSUED");
        assertThat(record.actorId()).isEqualTo(coordinator);
        assertThat(record.entityId()).isEqualTo(profile.userId());
        assertThat(String.valueOf(record.afterJson())).doesNotContain(link.token());
    }

    @Test
    void aNewSetupLinkReplacesThePreviousOne() {
        GuardianProfile profile = provision("again@club.test", "55002");
        String first = service.issueSetupLink(profile.id(), coordinator, ClientOrigin.UNKNOWN).token();
        String second = service.issueSetupLink(profile.id(), coordinator, ClientOrigin.UNKNOWN).token();
        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void doesNotIssueALinkForAnUnknownGuardianOrAnAlreadyActiveAccount() {
        try {
            service.issueSetupLink(UUID.randomUUID(), coordinator, ClientOrigin.UNKNOWN);
            throw new AssertionError("se esperaba 404");
        } catch (DomainException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        }

        GuardianProfile profile = provision("active@club.test", "55003");
        users.markEmailVerified(profile.userId(), java.time.Instant.parse("2026-12-05T12:00:00Z"));
        try {
            service.issueSetupLink(profile.id(), coordinator, ClientOrigin.UNKNOWN);
            throw new AssertionError("se esperaba 409");
        } catch (DomainException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.RESOURCE_STATE_CONFLICT);
        }
    }
}
