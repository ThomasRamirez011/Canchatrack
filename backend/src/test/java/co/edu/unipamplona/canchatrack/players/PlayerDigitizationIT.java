package co.edu.unipamplona.canchatrack.players;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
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
 * Digitalización de jugadores ya inscritos de forma presencial contra PostgreSQL real: el coordinador los registra
 * directamente en su categoría y quedan activos, sin convocatoria ni comité. No es transaccional a propósito.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class PlayerDigitizationIT {

    private static final String PASSWORD = "Clave-Segura-123";
    private static final String API = "/api/v1";
    /** Años de nacimiento propios de esta clase para no cruzar rangos con otras categorías activas. */
    private static final AtomicInteger NEXT_YEAR = new AtomicInteger(3300);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private ObjectMapper json;

    // ---------- utilidades ----------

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

    private record Staff(String token, UUID userId) {
    }

    private Staff staff(String roleCode) throws Exception {
        String email = "staff-" + UUID.randomUUID() + "@club.test";
        UUID id = jdbc.queryForObject("INSERT INTO users (email, full_name, password_hash) VALUES (?, ?, ?) RETURNING id",
                UUID.class, email, "Personal de prueba", encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = ?", id, roleCode);
        String token = body(postJson("/auth/login", Map.of("email", email, "password", PASSWORD), null)
                .andExpect(status().isOk())).get("accessToken").asString();
        return new Staff(token, id);
    }

    private UUID newCategory(int capacity) {
        int first = NEXT_YEAR.getAndAdd(3);
        return jdbc.queryForObject("""
                INSERT INTO categories (name, birth_year_min, birth_year_max, capacity)
                VALUES (?, ?, ?, ?) RETURNING id
                """, UUID.class, "Digitalizada " + UUID.randomUUID(), first, first + 1, capacity);
    }

    /** Acudiente con ficha creado por la coordinación (el camino real de la pantalla). */
    private UUID guardianOf(Staff coordinator) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("email", "dig-" + UUID.randomUUID() + "@club.test");
        request.put("fullName", "Rosa Acudiente");
        request.put("documentType", "CC");
        request.put("documentNumber", String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L)));
        return UUID.fromString(body(postJson("/guardians/assisted", request, coordinator.token())
                .andExpect(status().isCreated())).get("id").asString());
    }

    private static String newPlayerDocument() {
        return "TI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private Map<String, Object> request(UUID guardianId, UUID categoryId, String playerDocument) {
        Map<String, Object> player = new LinkedHashMap<>();
        player.put("firstName", "Juan");
        player.put("lastName", "Pérez");
        player.put("documentType", "TI");
        player.put("documentNumber", playerDocument);
        player.put("birthDate", "2014-03-09");
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("guardianId", guardianId);
        request.put("categoryId", categoryId);
        request.put("player", player);
        request.put("relationship", "Madre");
        return request;
    }

    private int count(String sql, Object... args) {
        Integer total = jdbc.queryForObject(sql, Integer.class, args);
        return total == null ? 0 : total;
    }

    // ---------- casos ----------

    @Test
    void digitizingCreatesAnActivePlayerInTheCategoryLinkedToTheGuardianWithoutCoachOrMinute() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID guardianId = guardianOf(coordinator);
        UUID categoryId = newCategory(10);
        String document = newPlayerDocument();

        JsonNode created = body(postJson("/players/digitized", request(guardianId, categoryId, document), coordinator.token())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.playerStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.categoryId").value(categoryId.toString())));
        UUID playerId = UUID.fromString(created.get("playerId").asString());

        assertThat(jdbc.queryForObject("SELECT status FROM players WHERE id = ?", String.class, playerId)).isEqualTo("ACTIVE");
        Map<String, Object> assignment = jdbc.queryForMap(
                "SELECT category_id, head_coach_id, kind, minute_id FROM category_assignments WHERE player_id = ? AND valid_to IS NULL",
                playerId);
        assertThat(assignment.get("category_id")).isEqualTo(categoryId);
        assertThat(assignment.get("kind")).isEqualTo("DIGITIZED");
        assertThat(assignment.get("head_coach_id")).isNull();
        assertThat(assignment.get("minute_id")).isNull();
        assertThat(count("SELECT count(*) FROM player_guardians WHERE player_id = ? AND guardian_id = ? AND is_primary",
                playerId, guardianId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM state_history WHERE entity_id = ? AND transition_code = 'DIGITIZE' AND to_state = 'ACTIVE'",
                playerId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'PLAYER_DIGITIZED' AND entity_id = ? AND actor_id = ?",
                playerId, coordinator.userId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM enrollments WHERE player_id = ?", playerId)).isZero();

        // Sin entrenador titular, el jugador sigue apareciendo en la plantilla exportada.
        String csv = getJson("/reports/roster/export?categoryId=" + categoryId, coordinator.token())
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(csv).contains(created.get("playerCode").asString());

        // El jugador es visible para la coordinación y su asignación se consulta sin acta ni entrenador.
        getJson("/players/" + playerId + "/assignment", coordinator.token()).andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryId").value(categoryId.toString()))
                .andExpect(jsonPath("$.headCoachId").doesNotExist())
                .andExpect(jsonPath("$.minuteNumber").doesNotExist());
    }

    @Test
    void aCategoryWithoutCapacityIsRefusedAndNothingIsWritten() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID guardianId = guardianOf(coordinator);
        UUID categoryId = newCategory(1);
        postJson("/players/digitized", request(guardianId, categoryId, newPlayerDocument()), coordinator.token())
                .andExpect(status().isCreated());
        String second = newPlayerDocument();

        postJson("/players/digitized", request(guardianId, categoryId, second), coordinator.token())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATEGORY_FULL"));

        assertThat(count("SELECT count(*) FROM players WHERE document_number = ?", second)).isZero();
    }

    @Test
    void anExistingDocumentIsAConflictAndTheRecordIsNotReused() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID guardianId = guardianOf(coordinator);
        UUID categoryId = newCategory(10);
        String document = newPlayerDocument();
        postJson("/players/digitized", request(guardianId, categoryId, document), coordinator.token()).andExpect(status().isCreated());

        postJson("/players/digitized", request(guardianId, categoryId, document), coordinator.token())
                .andExpect(status().isConflict());

        assertThat(count("SELECT count(*) FROM players WHERE document_number = ?", document)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM category_assignments ca JOIN players p ON p.id = ca.player_id WHERE p.document_number = ?",
                document)).isEqualTo(1);
    }

    @Test
    void validationErrorsAreReportedTogetherAndNothingIsWritten() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Map<String, Object> bad = request(UUID.randomUUID(), UUID.randomUUID(), "1");
        @SuppressWarnings("unchecked")
        Map<String, Object> player = (Map<String, Object>) bad.get("player");
        player.put("firstName", "");
        int before = count("SELECT count(*) FROM players");

        postJson("/players/digitized", bad, coordinator.token()).andExpect(status().isUnprocessableEntity());

        assertThat(count("SELECT count(*) FROM players")).isEqualTo(before);
    }

    @Test
    void onlyTheCoordinatorMayDigitize() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Map<String, Object> request = request(guardianOf(coordinator), newCategory(10), newPlayerDocument());

        postJson("/players/digitized", request, null).andExpect(status().isUnauthorized());
        for (String role : new String[] {"COACH", "COMMITTEE", "EVALUATOR", "GUARDIAN"}) {
            String token = role.equals("GUARDIAN") ? guardianToken() : staff(role).token();
            postJson("/players/digitized", request, token).andExpect(status().isForbidden());
        }
        assertThat(count("SELECT count(*) FROM players WHERE document_number = ?",
                ((Map<?, ?>) request.get("player")).get("documentNumber"))).isZero();
    }

    private String guardianToken() throws Exception {
        String email = "g-" + UUID.randomUUID() + "@club.test";
        Map<String, Object> register = new LinkedHashMap<>();
        register.put("email", email);
        register.put("fullName", "Ana Acudiente");
        register.put("password", PASSWORD);
        register.put("documentType", "CC");
        register.put("documentNumber", String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L)));
        postJson("/guardians", register, null).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now() WHERE email = ?", email);
        return body(postJson("/auth/login", Map.of("email", email, "password", PASSWORD), null)
                .andExpect(status().isOk())).get("accessToken").asString();
    }
}
