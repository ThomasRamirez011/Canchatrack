package co.edu.unipamplona.canchatrack.players;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * Panel de evaluadores asignado por la coordinación a un jugador digitalizado, contra PostgreSQL real: validaciones,
 * historial de paneles, auditoría y el recorrido completo hasta el ascenso aprobado con ese panel.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class EvaluatorPanelIT {

    private static final String PASSWORD = "Clave-Segura-123";
    private static final String API = "/api/v1";
    /** Rango propio de esta clase para no cruzar años con otras categorías activas. */
    private static final AtomicInteger NEXT_YEAR = new AtomicInteger(12000);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private ObjectMapper json;

    private record Staff(String token, UUID userId) {
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Object body, String bearer) throws Exception {
        var builder = request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (bearer != null) {
            builder = builder.header("Authorization", "Bearer " + bearer);
        }
        return mvc.perform(builder);
    }

    private JsonNode body(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private Staff staff(String roleCode) throws Exception {
        String email = "panel-" + UUID.randomUUID() + "@club.test";
        UUID id = jdbc.queryForObject("INSERT INTO users (email, full_name, password_hash) VALUES (?, ?, ?) RETURNING id",
                UUID.class, email, "Personal " + roleCode, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = ?", id, roleCode);
        String token = body(send(post(API + "/auth/login"), Map.of("email", email, "password", PASSWORD), null)
                .andExpect(status().isOk())).get("accessToken").asString();
        return new Staff(token, id);
    }

    private UUID activePlayerInACategory() {
        int first = NEXT_YEAR.getAndAdd(3);
        UUID category = jdbc.queryForObject("""
                INSERT INTO categories (name, birth_year_min, birth_year_max, capacity) VALUES (?, ?, ?, 20) RETURNING id
                """, UUID.class, "Panel " + UUID.randomUUID(), first, first + 1);
        UUID player = jdbc.queryForObject("""
                INSERT INTO players (first_name, last_name, document_type, document_number, birth_date, status)
                VALUES ('Luis', 'Panel', 'TI', ?, DATE '2013-05-20', 'ACTIVE') RETURNING id
                """, UUID.class, "TI-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        jdbc.update("INSERT INTO category_assignments (player_id, category_id, kind) VALUES (?, ?, 'DIGITIZED')", player, category);
        return player;
    }

    private Map<String, Object> panel(List<Staff> members) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("evaluatorIds", members.stream().map(Staff::userId).toList());
        return request;
    }

    private List<Staff> evaluators(int count) throws Exception {
        List<Staff> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            result.add(staff("EVALUATOR"));
        }
        return result;
    }

    private int count(String sql, Object... args) {
        Integer total = jdbc.queryForObject(sql, Integer.class, args);
        return total == null ? 0 : total;
    }

    @Test
    void coordinatorAssignsReplacesAndAuditsThePanelWithoutAMinute() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID player = activePlayerInACategory();
        List<Staff> first = evaluators(3);

        JsonNode assigned = body(send(put(API + "/players/" + player + "/evaluator-panel"), panel(first), coordinator.token())
                .andExpect(status().isOk()));
        assertThat(assigned.get("evaluatorIds")).hasSize(3);
        assertThat(count("SELECT count(*) FROM evaluator_assignments WHERE player_id = ? AND valid_to IS NULL AND minute_id IS NULL",
                player)).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'EVALUATOR_PANEL_ASSIGNED' AND entity_id = ?", player))
                .isEqualTo(1);

        // Reenviar el mismo panel no cambia nada.
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(first), coordinator.token()).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'EVALUATOR_PANEL_ASSIGNED' AND entity_id = ?", player))
                .isEqualTo(1);

        // Un panel nuevo cierra el anterior y conserva el historial.
        List<Staff> second = evaluators(3);
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(second), coordinator.token()).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM evaluator_assignments WHERE player_id = ? AND valid_to IS NULL", player)).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM evaluator_assignments WHERE player_id = ? AND valid_to IS NOT NULL", player)).isEqualTo(3);
    }

    @Test
    void rejectsInvalidPanelsAndNonCoordinators() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID player = activePlayerInACategory();
        List<Staff> three = evaluators(3);

        assertThat(body(send(put(API + "/players/" + player + "/evaluator-panel"), panel(three.subList(0, 2)), coordinator.token())
                .andExpect(status().isUnprocessableEntity())).path("errors").get(0).path("field").asString())
                .isEqualTo("evaluatorIds");
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(List.of(three.get(0), three.get(0), three.get(1))),
                coordinator.token()).andExpect(status().isUnprocessableEntity());
        // Una cuenta sin rol admitido en el panel (el coordinador no lo es) no puede integrarlo.
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(List.of(three.get(0), three.get(1), staff("COORDINATOR"))),
                coordinator.token()).andExpect(status().isUnprocessableEntity());
        // Solo la coordinación asigna el panel.
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(three), three.get(0).token()).andExpect(status().isForbidden());
        assertThat(count("SELECT count(*) FROM evaluator_assignments WHERE player_id = ?", player)).isZero();
    }

    @Test
    void theAssignedPanelCanDriveARoundUpToTheApprovedPromotionState() throws Exception {
        Staff coordinator = staff("COORDINATOR");
        UUID player = activePlayerInACategory();
        List<Staff> panel = evaluators(3);
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(panel), coordinator.token()).andExpect(status().isOk());

        Map<String, Object> open = new LinkedHashMap<>();
        open.put("periodStart", LocalDate.now().minusDays(30).toString());
        open.put("periodEnd", LocalDate.now().toString());
        open.put("dueAt", OffsetDateTime.now().plusDays(10).toString());
        UUID round = UUID.fromString(body(send(post(API + "/players/" + player + "/evaluation-rounds"), open, coordinator.token())
                .andExpect(status().isCreated())).get("id").asString());

        // Con la ronda abierta el panel ya no cambia.
        send(put(API + "/players/" + player + "/evaluator-panel"), panel(evaluators(3)), coordinator.token())
                .andExpect(status().isConflict());

        for (Staff evaluator : panel) {
            send(put(API + "/evaluation-rounds/" + round + "/decision"), Map.of("verdict", "FAVORABLE"), evaluator.token())
                    .andExpect(status().isOk());
        }
        send(post(API + "/evaluation-rounds/" + round + "/close"), Map.of(), coordinator.token()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM players WHERE id = ?", String.class, player)).isEqualTo("PROMOTION_APPROVED");

        // El jugador con ascenso aprobado sigue en el tablero: desde ahí la coordinación puede ejecutar el ascenso.
        JsonNode overview = body(mvc.perform(get(API + "/dashboard/club").header("Authorization", "Bearer " + coordinator.token()))
                .andExpect(status().isOk()));
        String shown = null;
        for (JsonNode row : overview.get("players")) {
            if (player.toString().equals(row.get("playerId").asString())) {
                shown = row.get("status").asString();
            }
        }
        assertThat(shown).isEqualTo("PROMOTION_APPROVED");
    }
}
