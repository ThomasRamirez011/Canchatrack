package co.edu.unipamplona.canchatrack.players.infrastructure;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import co.edu.unipamplona.canchatrack.players.application.EvaluatorPanelService;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.AssignEvaluatorPanelRequest;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.EvaluatorPanelResponse;
import co.edu.unipamplona.canchatrack.shared.web.ApiPaths;
import jakarta.servlet.http.HttpServletRequest;

/** Panel de evaluadores de un jugador asignado por la coordinación (jugadores digitalizados). */
@RestController
@RequestMapping(ApiPaths.V1 + "/players/{playerId}")
public class EvaluatorPanelController {

    private final EvaluatorPanelService panels;

    public EvaluatorPanelController(EvaluatorPanelService panels) {
        this.panels = panels;
    }

    @PutMapping("/evaluator-panel")
    @PreAuthorize("hasRole('COORDINATOR')")
    public EvaluatorPanelResponse assign(@PathVariable UUID playerId, @RequestBody AssignEvaluatorPanelRequest request,
                                         HttpServletRequest http) {
        return new EvaluatorPanelResponse(playerId,
                panels.assign(RequestOrigins.adminActor(http), playerId, request.evaluatorIds()));
    }
}
