package co.edu.unipamplona.canchatrack.players;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import co.edu.unipamplona.canchatrack.TestcontainersConfiguration;

/**
 * Corrección y retiro de jugadores, y entrenador titular por categoría, contra PostgreSQL real: validación, conflictos,
 * rastro en {@code state_history} y auditoría, y la propagación del entrenador a los jugadores digitalizados.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class PlayerMaintenanceIT {

    private static final String PASSWORD = "Clave-Segura-123";
    private static final String API = "/api/v1";
    /** Años propios de esta clase para no cruzar rangos con otras categorías activas. */
    private static final AtomicInteger NEXT_YEAR = new AtomicInteger(11000);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private ObjectMapper json;

    private ResultActions send(MockHttpServletRequestBuilder request,
                               Object body, String bearer) throws Exception {
        var builder = request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (bearer != null) {
            builder = builder.header("Authorization", "Bearer " + bearer);
        }
        return mvc.perform(builder);
    }

    private JsonNode body(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private record Staff(String token, UUID userId) {
    }

    private Staff staff(String roleCode) throws Exception {
        String email = "maint-" + UUID.randomUUID() + "@club.test";
        UUID id = jdbc.queryForObject("INSERT INTO users (email, full_name, password_hash) VALUES (?, ?, ?) RETURNING id",
                UUID.class, email, "Personal " + roleCode, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = ?", id, roleCode);
        String token = body(send(post(API + "/auth/login"), Map.of("email", email, "password", PASSWORD), null)
                .andExpect(status().isOk())).get("accessToken").asString();
        return new Staff(token, id);
    }

    private UUID newCategory() {
        int first = NEXT_YEAR.getAndAdd(3);
        return jdbc.queryForObject("""
                INSERT INTO categories (name, birth_year_min, birth_year_max, capacity) VALUES (?, ?, ?, 20) RETURNING id
                """, UUID.class, "Mantenimiento " + UUID.randomUUID(), first, first + 1);
    }

    private static String document() {
        return "TI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private UUID player(String status, String document) {
        return jdbc.queryForObject("""
                INSERT INTO players (first_name, last_name, document_type, document_number, birth_date, status)
                VALUES ('Mateo', 'Original', 'TI', ?, DATE '2013-05-20', ?) RETURNING id
                """, UUID.class, document, status);
    }

    private Map<String, Object> edit(String first, String last, String document) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("firstName", first);
        request.put("lastName", last);
        request.put("documentType", "TI");
        request.put("documentNumber", document);
        request.put("birthDate", "2013-05-20");
        return request;
    }

    private String playerStatus(UUID player) {
        return jdbc.queryForObject("SELECT status FROM players WHERE id = ?", String.class, player);
    }

    private int count(String sql, Object... args) {
        Integer total = jdbc.queryForObject(sql, Integer.class, args);
        return total == null ? 0 : total;
    }

    // ---------- corrección ----------

    @Test
    void correctsThePlayerDataAuditingOnlyTheChangedFieldNames() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        String document = document();
        UUID player = player("ACTIVE", document);

        JsonNode updated = body(send(patch(API + "/players/" + player), edit("Mateo Andrés", "Original", document),
                coordinator.token()).andExpect(status().isOk()));
        assertThat(updated.get("firstName").asString()).isEqualTo("Mateo Andrés");
        assertThat(updated.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT first_name FROM players WHERE id = ?", String.class, player))
                .isEqualTo("Mateo Andrés");
        assertThat(count("""
                SELECT count(*) FROM audit_events WHERE action = 'PLAYER_UPDATED' AND entity_id = ?
                  AND after_state::text LIKE '%firstName%' AND after_state::text NOT LIKE '%Andrés%'
                """, player)).isEqualTo(1);

        // sin cambios: responde igual y no audita de nuevo
        send(patch(API + "/players/" + player), edit("Mateo Andrés", "Original", document), coordinator.token())
                .andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'PLAYER_UPDATED' AND entity_id = ?", player))
                .isEqualTo(1);
    }

    @Test
    void rejectsInvalidDataDuplicateDocumentsAndWithdrawnPlayers() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        String document = document();
        UUID player = player("ACTIVE", document);
        String otherDocument = document();
        player("ACTIVE", otherDocument);

        send(patch(API + "/players/" + player), edit("", "Original", document), coordinator.token())
                .andExpect(status().isUnprocessableEntity());
        send(patch(API + "/players/" + player), edit("Mateo", "Original", otherDocument), coordinator.token())
                .andExpect(status().isConflict());
        send(patch(API + "/players/" + UUID.randomUUID()), edit("Mateo", "Original", document()), coordinator.token())
                .andExpect(status().isNotFound());

        UUID withdrawn = player("WITHDRAWN", document());
        send(patch(API + "/players/" + withdrawn), edit("Otro", "Nombre", document()), coordinator.token())
                .andExpect(status().isConflict());

        Staff coach = staff("COACH");
        send(patch(API + "/players/" + player), edit("Mateo", "Original", document), coach.token())
                .andExpect(status().isForbidden());
        send(patch(API + "/players/" + player), edit("Mateo", "Original", document), null)
                .andExpect(status().isUnauthorized());
    }

    // ---------- retiro ----------

    @Test
    void withdrawsAPlayerFreeingTheSlotWithHistoryAndAudit() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID category = newCategory();
        UUID player = player("ACTIVE", document());
        jdbc.update("INSERT INTO category_assignments (player_id, category_id, kind, created_by) VALUES (?, ?, 'DIGITIZED', ?)",
                player, category, coordinator.userId());
        assertThat(count("SELECT count(*) FROM category_assignments WHERE category_id = ? AND valid_to IS NULL", category))
                .isEqualTo(1);

        JsonNode result = body(send(post(API + "/players/" + player + "/withdrawal"), Map.of("reason", "Se mudó de ciudad"),
                coordinator.token()).andExpect(status().isOk()));
        assertThat(result.get("previousStatus").asString()).isEqualTo("ACTIVE");
        assertThat(result.get("status").asString()).isEqualTo("WITHDRAWN");
        assertThat(playerStatus(player)).isEqualTo("WITHDRAWN");
        assertThat(count("""
                SELECT count(*) FROM state_history WHERE entity_id = ? AND transition_code = 'WITHDRAW'
                  AND to_state = 'WITHDRAWN' AND reason = 'Se mudó de ciudad'
                """, player)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'PLAYER_WITHDRAWN' AND entity_id = ?", player))
                .isEqualTo(1);

        // el cupo se libera: la categoría ya no cuenta al retirado
        JsonNode categoryView = body(mvc.perform(get(API + "/categories/" + category)
                .header("Authorization", "Bearer " + coordinator.token())).andExpect(status().isOk()));
        assertThat(categoryView.get("occupied").asInt()).isZero();

        // es estado final
        send(post(API + "/players/" + player + "/withdrawal"), Map.of("reason", "Otra vez"), coordinator.token())
                .andExpect(status().isConflict());
    }

    @Test
    void validatesTheWithdrawalReasonTargetAndRole() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID player = player("ACTIVE", document());
        send(post(API + "/players/" + player + "/withdrawal"), Map.of(), coordinator.token())
                .andExpect(status().isUnprocessableEntity());
        send(post(API + "/players/" + player + "/withdrawal"), Map.of("reason", "x".repeat(501)), coordinator.token())
                .andExpect(status().isUnprocessableEntity());
        send(post(API + "/players/" + UUID.randomUUID() + "/withdrawal"), Map.of("reason", "No existe"), coordinator.token())
                .andExpect(status().isNotFound());
        send(post(API + "/players/" + player + "/withdrawal"), Map.of("reason", "Sin permiso"), staff("COACH").token())
                .andExpect(status().isForbidden());
        assertThat(playerStatus(player)).isEqualTo("ACTIVE");
        UUID rejected = player("REJECTED", document());
        send(post(API + "/players/" + rejected + "/withdrawal"), Map.of("reason", "Ya rechazado"), coordinator.token())
                .andExpect(status().isConflict());
    }

    // ---------- entrenador por categoría ----------

    @Test
    void assignsTheCategoryCoachAndPropagatesItToDigitizedPlayersOnly() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        Staff coach = staff("COACH");
        UUID category = newCategory();
        UUID digitized = player("ACTIVE", document());
        UUID committee = player("ACTIVE", document());
        UUID originalCoach = staff("COACH").userId();
        jdbc.update("INSERT INTO category_assignments (player_id, category_id, kind, created_by) VALUES (?, ?, 'DIGITIZED', ?)",
                digitized, category, coordinator.userId());
        UUID file = jdbc.queryForObject("""
                INSERT INTO stored_files (storage_key, original_name, content_type, size_bytes, sha256)
                VALUES (?, 'acta.pdf', 'application/pdf', 10, repeat('a', 64)) RETURNING id
                """, UUID.class, "maint-it/" + UUID.randomUUID());
        UUID minute = jdbc.queryForObject("""
                INSERT INTO committee_minutes (minute_number, meeting_date, player_id, decision, file_id)
                VALUES (?, current_date, ?, 'ASSIGNED', ?) RETURNING id
                """, UUID.class, "MT-" + UUID.randomUUID().toString().substring(0, 8), committee, file);
        jdbc.update("INSERT INTO category_assignments (player_id, category_id, head_coach_id, kind, minute_id) VALUES (?, ?, ?, 'COMMITTEE', ?)",
                committee, category, originalCoach, minute);

        JsonNode result = body(send(put(API + "/categories/" + category + "/head-coach"),
                Map.of("coachId", coach.userId()), coordinator.token()).andExpect(status().isOk()));
        assertThat(result.get("headCoachId").asString()).isEqualTo(coach.userId().toString());
        assertThat(result.get("playersUpdated").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT head_coach_id FROM categories WHERE id = ?", UUID.class, category))
                .isEqualTo(coach.userId());
        assertThat(jdbc.queryForObject("SELECT head_coach_id FROM category_assignments WHERE player_id = ?", UUID.class,
                digitized)).isEqualTo(coach.userId());
        assertThat(jdbc.queryForObject("SELECT head_coach_id FROM category_assignments WHERE player_id = ?", UUID.class,
                committee)).isEqualTo(originalCoach);
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'CATEGORY_COACH_ASSIGNED' AND entity_id = ?",
                category)).isEqualTo(1);

        // quitar el entrenador deja la categoría y a los digitalizados sin titular
        JsonNode cleared = body(send(put(API + "/categories/" + category + "/head-coach"), Map.of(), coordinator.token())
                .andExpect(status().isOk()));
        assertThat(cleared.path("headCoachId").isNull() || cleared.path("headCoachId").isMissingNode()).isTrue();
        assertThat(jdbc.queryForObject("SELECT head_coach_id FROM categories WHERE id = ?", UUID.class, category)).isNull();
    }

    @Test
    void anEntrenadorNeedsAnActiveCoachAccountAndANewDigitizedPlayerInheritsIt() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID category = newCategory();
        // un evaluador no es entrenador; una cuenta inexistente tampoco
        send(put(API + "/categories/" + category + "/head-coach"), Map.of("coachId", staff("EVALUATOR").userId()),
                coordinator.token()).andExpect(status().isUnprocessableEntity());
        send(put(API + "/categories/" + category + "/head-coach"), Map.of("coachId", UUID.randomUUID()),
                coordinator.token()).andExpect(status().isUnprocessableEntity());
        send(put(API + "/categories/" + UUID.randomUUID() + "/head-coach"), Map.of(), coordinator.token())
                .andExpect(status().isNotFound());
        send(put(API + "/categories/" + category + "/head-coach"), Map.of(), staff("COACH").token())
                .andExpect(status().isForbidden());

        Staff coach = staff("COACH");
        send(put(API + "/categories/" + category + "/head-coach"), Map.of("coachId", coach.userId()), coordinator.token())
                .andExpect(status().isOk());

        // un jugador digitalizado después toma el entrenador de la categoría
        Map<String, Object> guardian = new LinkedHashMap<>();
        guardian.put("email", "maint-g-" + UUID.randomUUID() + "@club.test");
        guardian.put("fullName", "Rosa Acudiente");
        guardian.put("documentType", "CC");
        guardian.put("documentNumber", String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L)));
        UUID guardianId = UUID.fromString(body(send(post(API + "/guardians/assisted"), guardian, coordinator.token())
                .andExpect(status().isCreated())).get("id").asString());
        Map<String, Object> playerData = new LinkedHashMap<>();
        playerData.put("firstName", "Juan");
        playerData.put("lastName", "Pérez");
        playerData.put("documentType", "TI");
        playerData.put("documentNumber", document());
        playerData.put("birthDate", "2014-03-09");
        Map<String, Object> digitize = new LinkedHashMap<>();
        digitize.put("guardianId", guardianId);
        digitize.put("categoryId", category);
        digitize.put("player", playerData);
        UUID digitized = UUID.fromString(body(send(post(API + "/players/digitized"), digitize, coordinator.token())
                .andExpect(status().isCreated())).get("playerId").asString());
        assertThat(jdbc.queryForObject("SELECT head_coach_id FROM category_assignments WHERE player_id = ?", UUID.class,
                digitized)).isEqualTo(coach.userId());
    }
}
