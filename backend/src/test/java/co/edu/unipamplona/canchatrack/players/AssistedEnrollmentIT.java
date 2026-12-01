package co.edu.unipamplona.canchatrack.players;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import co.edu.unipamplona.canchatrack.TestcontainersConfiguration;

/**
 * Inscripción asistida por la coordinación contra PostgreSQL real: alta de un acudiente sin contraseña conocida, búsqueda
 * por documento y radicación con la autorización firmada como evidencia del consentimiento (RN-02). No es transaccional
 * a propósito: se verifica lo que cada caso de uso confirma (o revierte).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class AssistedEnrollmentIT {

    private static final String PASSWORD = "Clave-Segura-123";
    private static final String NEW_PASSWORD = "Clave-Propia-456";
    private static final String API = "/api/v1";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private ObjectMapper json;

    // ---------- utilidades ----------

    private record Staff(String token, UUID userId) {
    }

    private record Guardian(String email, String token, UUID userId, UUID guardianId, String documentNumber) {
    }

    private ResultActions postJson(String path, Object body, String bearer) throws Exception {
        var request = post(API + path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (bearer != null) {
            request = request.header("Authorization", "Bearer " + bearer);
        }
        return mvc.perform(request);
    }

    private ResultActions getJson(String path, String bearer) throws Exception {
        var request = get(API + path);
        if (bearer != null) {
            request = request.header("Authorization", "Bearer " + bearer);
        }
        return mvc.perform(request);
    }

    private JsonNode body(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private ResultActions login(String email, String password) throws Exception {
        return postJson("/auth/login", Map.of("email", email, "password", password), null);
    }

    private String loginToken(String email, String password) throws Exception {
        return body(login(email, password).andExpect(status().isOk())).get("accessToken").asString();
    }

    private static String randomDigits() {
        return String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L));
    }

    private Staff staff(String roleCode) throws Exception {
        String email = "staff-" + UUID.randomUUID() + "@club.test";
        UUID id = jdbc.queryForObject("INSERT INTO users (email, full_name, password_hash) VALUES (?, ?, ?) RETURNING id",
                UUID.class, email, "Personal de prueba", encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = ?", id, roleCode);
        return new Staff(loginToken(email, PASSWORD), id);
    }

    /** Autorregistro público (el camino del acudiente) con sesión abierta. */
    private Guardian selfRegisteredGuardian() throws Exception {
        String email = "g-" + UUID.randomUUID() + "@club.test";
        String number = randomDigits();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("email", email);
        request.put("fullName", "Ana Acudiente");
        request.put("password", PASSWORD);
        request.put("documentType", "CC");
        request.put("documentNumber", number);
        request.put("phone", "300 123 4567");
        UUID userId = UUID.fromString(body(postJson("/guardians", request, null).andExpect(status().isCreated())).get("id").asString());
        UUID guardianId = jdbc.queryForObject("SELECT id FROM guardians WHERE user_id = ?", UUID.class, userId);
        return new Guardian(email, loginToken(email, PASSWORD), userId, guardianId, number);
    }

    private UUID openCall() {
        return newCall("-1 day", "1 day");
    }

    private UUID newCall(String startsIn, String endsIn) {
        UUID season = jdbc.queryForObject(
                "INSERT INTO seasons (name, start_at, end_at) VALUES (?, now() - interval '30 days', now() + interval '1 year') RETURNING id",
                UUID.class, "T-" + UUID.randomUUID());
        return jdbc.queryForObject("""
                INSERT INTO calls (season_id, name, start_at, end_at, status)
                VALUES (?, ?, now() + ?::interval, now() + ?::interval, 'PUBLISHED') RETURNING id
                """, UUID.class, season, "Convocatoria " + UUID.randomUUID(), startsIn, endsIn);
    }

    /** Archivo ya subido (como lo deja {@code POST /files}) por la cuenta indicada. */
    private UUID storedFile(UUID uploadedBy) {
        return jdbc.queryForObject("""
                INSERT INTO stored_files (storage_key, original_name, content_type, size_bytes, sha256, uploaded_by)
                VALUES (?, 'autorizacion.pdf', 'application/pdf', 1024, repeat('a', 64), ?) RETURNING id
                """, UUID.class, "assisted-it/" + UUID.randomUUID(), uploadedBy);
    }

    private static String newPlayerDocument() {
        return "TI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private Map<String, Object> assistedRequest(UUID callId, UUID guardianId, String playerDocument, UUID evidence) {
        Map<String, Object> player = new LinkedHashMap<>();
        player.put("firstName", "Juan");
        player.put("lastName", "Pérez");
        player.put("documentType", "TI");
        player.put("documentNumber", playerDocument);
        player.put("birthDate", "2014-03-09");
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("callId", callId);
        request.put("guardianId", guardianId);
        request.put("player", player);
        request.put("relationship", "Madre");
        request.put("consentEvidenceFileId", evidence);
        return request;
    }

    private Map<String, Object> newGuardianRequest(String email, String documentNumber) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("email", email);
        request.put("fullName", "Rosa Acudiente");
        request.put("documentType", "CC");
        request.put("documentNumber", documentNumber);
        request.put("phone", "310 555 0000");
        return request;
    }

    private long countAudit(String action, UUID actor, String reason) {
        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM audit_events WHERE action = ? AND actor_id = ? AND (?::text IS NULL OR reason = ?)",
                Long.class, action, actor, reason, reason);
        return total == null ? 0 : total;
    }

    private String pendingToken(String type, String email) {
        return jdbc.queryForObject("""
                SELECT payload->>'token' FROM notifications
                WHERE notification_type = ? AND lower(recipient_email) = lower(?) AND payload->>'token' IS NOT NULL
                ORDER BY created_at DESC LIMIT 1
                """, String.class, type, email);
    }

    private int notices(String type, String email) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE notification_type = ? AND lower(recipient_email) = lower(?)",
                Integer.class, type, email);
    }

    // ---------- acudiente asistido ----------

    @Test
    void theCoordinatorProvisionsAGuardianWithoutAKnownPasswordWhoThenSetsItAndSeesTheEnrolledPlayer() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        String email = "asistido-" + UUID.randomUUID() + "@club.test";

        JsonNode created = body(postJson("/guardians/assisted", newGuardianRequest(email, randomDigits()), coordinator.token())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.emailVerified").value(false)));
        UUID userId = UUID.fromString(created.get("userId").asString());
        UUID guardianId = UUID.fromString(created.get("id").asString());

        assertThat(jdbc.queryForList("SELECT r.code FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?",
                String.class, userId)).containsExactly("GUARDIAN");
        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NULL FROM users WHERE id = ?", Boolean.class, userId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT created_by FROM users WHERE id = ?", UUID.class, userId)).isEqualTo(coordinator.userId());
        assertThat(countAudit("GUARDIAN_PROVISIONED", coordinator.userId(), null)).isEqualTo(1L);
        assertThat(notices("PASSWORD_RESET", email)).isEqualTo(1);

        // Nadie conoce la contraseña inicial: sin el enlace no se puede entrar.
        login(email, PASSWORD).andExpect(status().isUnauthorized());

        // La coordinación inscribe al jugador a su nombre.
        UUID evidence = storedFile(coordinator.userId());
        JsonNode receipt = body(postJson("/enrollments/assisted",
                assistedRequest(openCall(), guardianId, newPlayerDocument(), evidence), coordinator.token())
                .andExpect(status().isCreated()));
        String playerId = receipt.get("playerId").asString();

        // El acudiente fija su contraseña con el enlace, queda con el correo confirmado y ve a su jugador.
        String token = pendingToken("PASSWORD_RESET", email);
        postJson("/auth/password-reset/confirm", Map.of("token", token, "newPassword", NEW_PASSWORD), null)
                .andExpect(status().isNoContent());
        String guardianToken = loginToken(email, NEW_PASSWORD);
        getJson("/players/" + playerId, guardianToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.enrollments[0].filingCode").value(receipt.get("filingCode").asString()));
    }

    @Test
    void provisioningReportsInvalidAndDuplicatedDataAndIsOnlyForTheCoordinator() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Guardian existing = selfRegisteredGuardian();
        String number = randomDigits();
        postJson("/guardians/assisted", newGuardianRequest("uno-" + UUID.randomUUID() + "@club.test", number), coordinator.token())
                .andExpect(status().isCreated());

        postJson("/guardians/assisted", newGuardianRequest(existing.email().toUpperCase(), randomDigits()), coordinator.token())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'email')]").isNotEmpty());
        postJson("/guardians/assisted", newGuardianRequest("otro-" + UUID.randomUUID() + "@club.test", number), coordinator.token())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'documentNumber')]").isNotEmpty());

        Map<String, Object> invalid = newGuardianRequest("no-es-correo", "1");
        invalid.put("documentType", "TI");
        postJson("/guardians/assisted", invalid, coordinator.token()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'email')]").isNotEmpty())
                .andExpect(jsonPath("$.errors[?(@.field == 'documentType')]").isNotEmpty())
                .andExpect(jsonPath("$.errors[?(@.field == 'documentNumber')]").isNotEmpty());

        Map<String, Object> request = newGuardianRequest("x-" + UUID.randomUUID() + "@club.test", randomDigits());
        postJson("/guardians/assisted", request, existing.token()).andExpect(status().isForbidden());
        postJson("/guardians/assisted", request, staff("COACH").token()).andExpect(status().isForbidden());
        postJson("/guardians/assisted", request, null).andExpect(status().isUnauthorized());
    }

    @Test
    void lookupFindsAGuardianByExactDocumentAndIsOnlyForTheCoordinator() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Guardian guardian = selfRegisteredGuardian();

        getJson("/guardians/lookup?documentType=CC&documentNumber=" + guardian.documentNumber(), coordinator.token())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(guardian.guardianId().toString()))
                .andExpect(jsonPath("$.userId").value(guardian.userId().toString()))
                .andExpect(jsonPath("$.email").value(guardian.email()))
                .andExpect(jsonPath("$.fullName").value("Ana Acudiente"))
                .andExpect(jsonPath("$.documentNumber").value(guardian.documentNumber()))
                .andExpect(jsonPath("$.password").doesNotExist());

        getJson("/guardians/lookup?documentType=CC&documentNumber=" + randomDigits(), coordinator.token())
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        getJson("/guardians/lookup?documentType=TI&documentNumber=1", coordinator.token())
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'documentType')]").isNotEmpty());
        getJson("/guardians/lookup?documentType=CC&documentNumber=" + guardian.documentNumber(), guardian.token())
                .andExpect(status().isForbidden());
        getJson("/guardians/lookup?documentType=CC&documentNumber=" + guardian.documentNumber(), null)
                .andExpect(status().isUnauthorized());
    }

    // ---------- inscripción asistida ----------

    @Test
    void theCoordinatorFilesAnEnrollmentRecordingTheSignedFormAsEvidenceForBothConsents() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Guardian guardian = selfRegisteredGuardian();
        UUID call = openCall();
        UUID evidence = storedFile(coordinator.userId());
        String document = newPlayerDocument();

        JsonNode receipt = body(postJson("/enrollments/assisted", assistedRequest(call, guardian.guardianId(), document, evidence),
                coordinator.token())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.filingCode").value(org.hamcrest.Matchers.startsWith("RAD-")))
                .andExpect(jsonPath("$.playerCode").value(org.hamcrest.Matchers.startsWith("JG-")))
                .andExpect(jsonPath("$.playerStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$.viaException").value(false)));
        UUID playerId = UUID.fromString(receipt.get("playerId").asString());

        assertThat(jdbc.queryForObject("SELECT is_primary FROM player_guardians WHERE player_id = ? AND guardian_id = ?",
                Boolean.class, playerId, guardian.guardianId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT guardian_id FROM enrollments WHERE player_id = ? AND call_id = ?",
                UUID.class, playerId, call)).isEqualTo(guardian.guardianId());
        assertThat(jdbc.queryForObject("SELECT created_by FROM enrollments WHERE player_id = ? AND call_id = ?",
                UUID.class, playerId, call)).isEqualTo(coordinator.userId());
        List<Map<String, Object>> consents = jdbc.queryForList("""
                SELECT kind, method, evidence_file_id, created_by, guardian_id FROM consents
                WHERE player_id = ? ORDER BY kind
                """, playerId);
        assertThat(consents).extracting(row -> row.get("kind")).containsExactly("DATA_PROCESSING", "PARTICIPATION");
        assertThat(consents).allSatisfy(row -> {
            assertThat(row.get("method")).isEqualTo("UPLOADED_EVIDENCE");
            assertThat(row.get("evidence_file_id")).isEqualTo(evidence);
            assertThat(row.get("created_by")).isEqualTo(coordinator.userId());
            assertThat(row.get("guardian_id")).isEqualTo(guardian.guardianId());
        });
        assertThat(countAudit("ENROLLMENT_SUBMITTED_ASSISTED", coordinator.userId(), null)).isEqualTo(1L);
        assertThat(countAudit("ENROLLMENT_SUBMITTED", coordinator.userId(), null)).isZero();

        // El acudiente ve al jugador inscrito a su nombre; otro acudiente no.
        getJson("/players/" + playerId, guardian.token()).andExpect(status().isOk());
        getJson("/players/" + playerId, selfRegisteredGuardian().token()).andExpect(status().isNotFound());
    }

    @Test
    void theGuardiansOwnPathKeepsWorkingAndNeverUsesEvidence() throws Exception {
        Guardian guardian = selfRegisteredGuardian();
        Map<String, Object> request = assistedRequest(openCall(), guardian.guardianId(), newPlayerDocument(), UUID.randomUUID());
        request.remove("guardianId");
        request.remove("consentEvidenceFileId");
        request.put("acceptDataProcessing", true);
        request.put("acceptParticipation", true);

        JsonNode receipt = body(postJson("/enrollments", request, guardian.token()).andExpect(status().isCreated()));

        assertThat(jdbc.queryForList("SELECT DISTINCT method FROM consents WHERE player_id = ?", String.class,
                UUID.fromString(receipt.get("playerId").asString()))).containsExactly("AUTHENTICATED_ACCEPTANCE");
    }

    @Test
    void onlyTheCoordinatorCanFileAnAssistedEnrollment() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Guardian guardian = selfRegisteredGuardian();
        Map<String, Object> request = assistedRequest(openCall(), guardian.guardianId(), newPlayerDocument(),
                storedFile(coordinator.userId()));

        postJson("/enrollments/assisted", request, guardian.token()).andExpect(status().isForbidden());
        postJson("/enrollments/assisted", request, staff("COMMITTEE").token()).andExpect(status().isForbidden());
        postJson("/enrollments/assisted", request, null).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM players WHERE document_number = ?", Long.class,
                ((Map<?, ?>) request.get("player")).get("documentNumber"))).isZero();
    }

    @Test
    void theSignedFormGuardianAndShapeAreValidatedAndNothingIsPersisted() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Staff otherStaff = staff("COORDINATOR");
        Guardian guardian = selfRegisteredGuardian();
        UUID call = openCall();

        // sin formulario firmado
        Map<String, Object> noEvidence = assistedRequest(call, guardian.guardianId(), newPlayerDocument(), null);
        postJson("/enrollments/assisted", noEvidence, coordinator.token()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'consentEvidenceFileId')]").isNotEmpty());
        // un archivo que subió otra persona responde igual que uno inexistente
        postJson("/enrollments/assisted",
                assistedRequest(call, guardian.guardianId(), newPlayerDocument(), storedFile(otherStaff.userId())),
                coordinator.token()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'consentEvidenceFileId')]").isNotEmpty());
        postJson("/enrollments/assisted",
                assistedRequest(call, guardian.guardianId(), newPlayerDocument(), UUID.randomUUID()),
                coordinator.token()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'consentEvidenceFileId')]").isNotEmpty());
        // acudiente inexistente
        postJson("/enrollments/assisted",
                assistedRequest(call, UUID.randomUUID(), newPlayerDocument(), storedFile(coordinator.userId())),
                coordinator.token()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'guardianId')]").isNotEmpty());
        // el mismo archivo no puede ser la autorización y un documento adjunto a la vez
        UUID evidence = storedFile(coordinator.userId());
        Map<String, Object> reused = assistedRequest(call, guardian.guardianId(), newPlayerDocument(), evidence);
        reused.put("documents", List.of(Map.of("documentTypeId", UUID.randomUUID(), "fileId", evidence)));
        postJson("/enrollments/assisted", reused, coordinator.token()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[?(@.field == 'consentEvidenceFileId')]").isNotEmpty());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM enrollments WHERE call_id = ?", Long.class, call)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM consents WHERE guardian_id = ?", Long.class,
                guardian.guardianId())).isZero();
    }

    @Test
    void aClosedCallRejectsTheAssistedFilingAndLeavesTheCoordinatorsTrace() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Guardian guardian = selfRegisteredGuardian();
        UUID closed = newCall("-3 days", "-1 day");
        String document = newPlayerDocument();

        postJson("/enrollments/assisted",
                assistedRequest(closed, guardian.guardianId(), document, storedFile(coordinator.userId())), coordinator.token())
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ENROLLMENT_CLOSED"));

        assertThat(countAudit("ENROLLMENT_REJECTED", coordinator.userId(), "CALL_CLOSED")).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM players WHERE document_number = ?", Long.class, document)).isZero();
        postJson("/enrollments/assisted",
                assistedRequest(UUID.randomUUID(), guardian.guardianId(), newPlayerDocument(), storedFile(coordinator.userId())),
                coordinator.token()).andExpect(status().isNotFound());
    }

    @Test
    void aPlayerAlreadyLinkedToAnotherFamilyIsAGenericConflict() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Guardian owner = selfRegisteredGuardian();
        Guardian other = selfRegisteredGuardian();
        String document = newPlayerDocument();
        postJson("/enrollments/assisted", assistedRequest(openCall(), owner.guardianId(), document, storedFile(coordinator.userId())),
                coordinator.token()).andExpect(status().isCreated());

        postJson("/enrollments/assisted", assistedRequest(openCall(), other.guardianId(), document, storedFile(coordinator.userId())),
                coordinator.token()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAYER_STATE_CONFLICT"));

        assertThat(countAudit("ENROLLMENT_REJECTED", coordinator.userId(), "PLAYER_NOT_LINKED")).isEqualTo(1L);
    }
}
