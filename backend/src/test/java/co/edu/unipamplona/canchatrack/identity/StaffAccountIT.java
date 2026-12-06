package co.edu.unipamplona.canchatrack.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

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

/** Listado y habilitación de cuentas del personal contra PostgreSQL real. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class StaffAccountIT {

    private static final String PASSWORD = "Clave-Segura-123";
    private static final String API = "/api/v1";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private ObjectMapper json;

    private record Account(String email, UUID id) {
    }

    private Account account(String roleCode) {
        String email = "staffacc-" + UUID.randomUUID() + "@club.test";
        UUID id = jdbc.queryForObject("INSERT INTO users (email, full_name, password_hash) VALUES (?, ?, ?) RETURNING id",
                UUID.class, email, "Cuenta " + roleCode, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE code = ?", id, roleCode);
        return new Account(email, id);
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post(API + "/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private String token(Account account) throws Exception {
        return json.readTree(login(account.email(), PASSWORD).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString()).get("accessToken").asString();
    }

    private ResultActions setStatus(UUID user, String status, String bearer) throws Exception {
        return mvc.perform(post(API + "/users/" + user + "/status").header("Authorization", "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("status", status))));
    }

    private int count(String sql, Object... args) {
        Integer total = jdbc.queryForObject(sql, Integer.class, args);
        return total == null ? 0 : total;
    }

    @Test
    void listsStaffAccountsWithoutGuardiansOrPasswords() throws Exception {
        String bearer = token(account("COORDINATOR"));
        Account coach = account("COACH");
        Account guardian = account("GUARDIAN");

        String raw = mvc.perform(get(API + "/users").header("Authorization", "Bearer " + bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode rows = json.readTree(raw);
        assertThat(StreamSupport.stream(rows.spliterator(), false).map(n -> n.get("id").asString()))
                .contains(coach.id().toString()).doesNotContain(guardian.id().toString());
        JsonNode coachRow = StreamSupport.stream(rows.spliterator(), false)
                .filter(n -> coach.id().toString().equals(n.get("id").asString())).findFirst().orElseThrow();
        assertThat(coachRow.get("roles").get(0).asString()).isEqualTo("COACH");
        assertThat(coachRow.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(raw).doesNotContain("password");

        mvc.perform(get(API + "/users").header("Authorization", "Bearer " + token(account("COACH"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(API + "/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void disablingBlocksLoginRevokesSessionsAndEnablingRestoresIt() throws Exception {
        String bearer = token(account("COORDINATOR"));
        Account coach = account("COACH");
        String refresh = json.readTree(login(coach.email(), PASSWORD).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString()).get("refreshToken").asString();

        JsonNode disabled = json.readTree(setStatus(coach.id(), "DISABLED", bearer).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(disabled.get("status").asString()).isEqualTo("DISABLED");
        login(coach.email(), PASSWORD).andExpect(status().isUnauthorized());
        mvc.perform(post(API + "/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("refreshToken", refresh)))).andExpect(status().isUnauthorized());
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'USER_DISABLED' AND entity_id = ?", coach.id()))
                .isEqualTo(1);

        // repetir no cambia nada ni vuelve a auditar
        setStatus(coach.id(), "DISABLED", bearer).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'USER_DISABLED' AND entity_id = ?", coach.id()))
                .isEqualTo(1);

        setStatus(coach.id(), "ACTIVE", bearer).andExpect(status().isOk());
        login(coach.email(), PASSWORD).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'USER_ENABLED' AND entity_id = ?", coach.id()))
                .isEqualTo(1);
    }

    @Test
    void protectsTheOwnAccountTheLastCoordinatorAndRejectsBadTargets() throws Exception {
        Account me = account("COORDINATOR");
        String bearer = token(me);
        setStatus(me.id(), "DISABLED", bearer).andExpect(status().isConflict());

        // con otro coordinador activo en el club, deshabilitar a un segundo coordinador sí procede
        Account other = account("COORDINATOR");
        setStatus(other.id(), "DISABLED", bearer).andExpect(status().isOk());

        setStatus(UUID.randomUUID(), "DISABLED", bearer).andExpect(status().isNotFound());
        setStatus(account("GUARDIAN").id(), "DISABLED", bearer).andExpect(status().isNotFound());
        setStatus(account("COACH").id(), "LOCKED", bearer).andExpect(status().isUnprocessableEntity());
        setStatus(account("COACH").id(), "DISABLED", token(account("COACH"))).andExpect(status().isForbidden());
    }
}
