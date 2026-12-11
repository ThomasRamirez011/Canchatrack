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
import java.util.concurrent.atomic.AtomicInteger;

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
 * Alta de acudientes por la coordinación contra PostgreSQL real: cuenta sin contraseña conocida y enlace de
 * restablecimiento, búsqueda por documento y visibilidad del jugador digitalizado para su acudiente. No es
 * transaccional a propósito: se verifica lo que cada caso de uso confirma (o revierte).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class GuardianProvisioningIT {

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

    private static final AtomicInteger NEXT_YEAR = new AtomicInteger(9800);

    private UUID newCategory() {
        int first = NEXT_YEAR.getAndAdd(3);
        return jdbc.queryForObject("""
                INSERT INTO categories (name, birth_year_min, birth_year_max, capacity)
                VALUES (?, ?, ?, 20) RETURNING id
                """, UUID.class, "Acudientes " + UUID.randomUUID(), first, first + 1);
    }

    private static String newPlayerDocument() {
        return "TI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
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
    void theCoordinatorProvisionsAGuardianWithoutAKnownPasswordWhoThenSetsItAndSeesTheDigitizedPlayer() throws Exception {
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

        // La coordinación digitaliza al jugador a su nombre.
        Map<String, Object> player = new LinkedHashMap<>();
        player.put("firstName", "Juan");
        player.put("lastName", "Pérez");
        player.put("documentType", "TI");
        player.put("documentNumber", newPlayerDocument());
        player.put("birthDate", "2014-03-09");
        Map<String, Object> digitize = new LinkedHashMap<>();
        digitize.put("guardianId", guardianId);
        digitize.put("categoryId", newCategory());
        digitize.put("player", player);
        digitize.put("relationship", "Madre");
        String playerId = body(postJson("/players/digitized", digitize, coordinator.token())
                .andExpect(status().isCreated())).get("playerId").asString();

        // El acudiente fija su contraseña con el enlace, queda con el correo confirmado y ve a su jugador.
        String token = pendingToken("PASSWORD_RESET", email);
        postJson("/auth/password-reset/confirm", Map.of("token", token, "newPassword", NEW_PASSWORD), null)
                .andExpect(status().isNoContent());
        String guardianToken = loginToken(email, NEW_PASSWORD);
        getJson("/players/" + playerId, guardianToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void theCoordinatorHandsOverAOneTimeSetupLinkWhenTheEmailCannotBeDelivered() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        String email = "enlace-" + UUID.randomUUID() + "@club.test";
        JsonNode created = body(postJson("/guardians/assisted", newGuardianRequest(email, randomDigits()), coordinator.token())
                .andExpect(status().isCreated()));
        String guardianId = created.get("id").asString();
        UUID userId = UUID.fromString(created.get("userId").asString());

        JsonNode link = body(postJson("/guardians/" + guardianId + "/setup-link", Map.of(), coordinator.token())
                .andExpect(status().isOk()));
        String token = link.get("token").asString();
        assertThat(token).isNotBlank();
        assertThat(link.get("expiresAt").asString()).isNotBlank();
        assertThat(countAudit("GUARDIAN_SETUP_LINK_ISSUED", coordinator.userId(), null)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'GUARDIAN_SETUP_LINK_ISSUED' "
                + "AND (after_state::text LIKE '%' || CAST(? AS text) || '%' OR coalesce(reason, '') LIKE '%' || CAST(? AS text) || '%')",
                Integer.class, token, token)).isZero();

        // Un enlace nuevo revoca el anterior: solo el último sirve.
        String latest = body(postJson("/guardians/" + guardianId + "/setup-link", Map.of(), coordinator.token())
                .andExpect(status().isOk())).get("token").asString();
        postJson("/auth/password-reset/confirm", Map.of("token", token, "newPassword", NEW_PASSWORD), null)
                .andExpect(status().is4xxClientError());
        postJson("/auth/password-reset/confirm", Map.of("token", latest, "newPassword", NEW_PASSWORD), null)
                .andExpect(status().isNoContent());
        login(email, NEW_PASSWORD).andExpect(status().isOk());

        // Ya activada, no se vuelve a emitir (evita tomar una cuenta en uso).
        postJson("/guardians/" + guardianId + "/setup-link", Map.of(), coordinator.token()).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE id = ?", Boolean.class, userId)).isTrue();
    }

    @Test
    void theSetupLinkIsOnlyForTheCoordinatorAndExistingGuardians() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        postJson("/guardians/" + UUID.randomUUID() + "/setup-link", Map.of(), coordinator.token()).andExpect(status().isNotFound());
        Guardian guardian = selfRegisteredGuardian();
        postJson("/guardians/" + guardian.guardianId() + "/setup-link", Map.of(), guardian.token()).andExpect(status().isForbidden());
        postJson("/guardians/" + guardian.guardianId() + "/setup-link", Map.of(), staff("COACH").token()).andExpect(status().isForbidden());
        postJson("/guardians/" + guardian.guardianId() + "/setup-link", Map.of(), null).andExpect(status().isUnauthorized());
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
}
