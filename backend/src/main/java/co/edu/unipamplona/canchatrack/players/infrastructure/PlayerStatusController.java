package co.edu.unipamplona.canchatrack.players.infrastructure;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import co.edu.unipamplona.canchatrack.players.application.PlayerMaintenanceService;
import co.edu.unipamplona.canchatrack.players.application.PlayerStatusService;
import co.edu.unipamplona.canchatrack.players.application.UpdatePlayerCommand;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.PlayerProfileResponse;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.UpdatePlayerRequest;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.PlayerStatusRequest;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.PlayerStatusResponse;
import co.edu.unipamplona.canchatrack.shared.web.ApiPaths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/** Deshabilitar, rehabilitar, corregir y retirar jugadores (solo coordinación). */
@RestController
@RequestMapping(ApiPaths.V1 + "/players/{playerId}")
public class PlayerStatusController {

    private final PlayerStatusService statuses;
    private final PlayerMaintenanceService maintenance;

    public PlayerStatusController(PlayerStatusService statuses, PlayerMaintenanceService maintenance) {
        this.statuses = statuses;
        this.maintenance = maintenance;
    }

    /** Corrige nombre, documento y fecha de nacimiento; un jugador retirado es de solo lectura. */
    @PatchMapping
    @PreAuthorize("hasRole('COORDINATOR')")
    public PlayerProfileResponse update(@PathVariable UUID playerId, @Valid @RequestBody UpdatePlayerRequest request,
                                        HttpServletRequest http) {
        return PlayerProfileResponse.from(maintenance.update(RequestOrigins.adminActor(http), playerId,
                new UpdatePlayerCommand(request.firstName(), request.lastName(), request.documentType(),
                        request.documentNumber(), request.birthDate())));
    }

    /** Retiro del jugador (estado final) con motivo obligatorio. */
    @PostMapping("/withdrawal")
    @PreAuthorize("hasRole('COORDINATOR')")
    public PlayerStatusResponse withdraw(@PathVariable UUID playerId, @RequestBody PlayerStatusRequest request,
                                         HttpServletRequest http) {
        return PlayerStatusResponse.from(maintenance.withdraw(RequestOrigins.adminActor(http), playerId, request.reason()));
    }

    /** T-13: ACTIVE → SUSPENDED con motivo obligatorio. */
    @PostMapping("/suspension")
    @PreAuthorize("hasRole('COORDINATOR')")
    public PlayerStatusResponse suspend(@PathVariable UUID playerId, @RequestBody PlayerStatusRequest request,
                                        HttpServletRequest http) {
        return PlayerStatusResponse.from(statuses.suspend(RequestOrigins.adminActor(http), playerId, request.reason()));
    }

    /** T-14: SUSPENDED → ACTIVE; el motivo es opcional. */
    @PostMapping("/reinstatement")
    @PreAuthorize("hasRole('COORDINATOR')")
    public PlayerStatusResponse reinstate(@PathVariable UUID playerId, @RequestBody(required = false) PlayerStatusRequest request,
                                          HttpServletRequest http) {
        return PlayerStatusResponse.from(statuses.reinstate(RequestOrigins.adminActor(http), playerId,
                request == null ? null : request.reason()));
    }
}
