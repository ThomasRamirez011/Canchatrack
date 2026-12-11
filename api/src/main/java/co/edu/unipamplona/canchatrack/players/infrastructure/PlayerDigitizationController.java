package co.edu.unipamplona.canchatrack.players.infrastructure;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import co.edu.unipamplona.canchatrack.players.application.DigitizePlayerCommand;
import co.edu.unipamplona.canchatrack.players.application.PlayerDigitizationService;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.DigitizePlayerRequest;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.DigitizedPlayerResponse;
import co.edu.unipamplona.canchatrack.players.infrastructure.PlayersDtos.PlayerData;
import co.edu.unipamplona.canchatrack.shared.web.ApiPaths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/** Digitalización de jugadores ya inscritos de forma presencial (solo coordinación). */
@RestController
@RequestMapping(ApiPaths.V1 + "/players")
public class PlayerDigitizationController {

    private final PlayerDigitizationService digitization;

    public PlayerDigitizationController(PlayerDigitizationService digitization) {
        this.digitization = digitization;
    }

    /** Crea el jugador activo en su categoría y lo vincula a su acudiente; sin convocatoria ni acta del comité. */
    @PostMapping("/digitized")
    @PreAuthorize("hasRole('COORDINATOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public DigitizedPlayerResponse digitize(@Valid @RequestBody DigitizePlayerRequest request, HttpServletRequest http) {
        PlayerData player = request.player();
        return DigitizedPlayerResponse.from(digitization.digitize(RequestOrigins.adminActor(http),
                new DigitizePlayerCommand(player.firstName(), player.lastName(), player.documentType(),
                        player.documentNumber(), player.birthDate(), request.guardianId(), request.relationship(),
                        request.categoryId())));
    }
}
