package co.edu.unipamplona.canchatrack.identity.infrastructure;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import co.edu.unipamplona.canchatrack.identity.application.ClientOrigin;
import co.edu.unipamplona.canchatrack.identity.application.CreateAssistedGuardianCommand;
import co.edu.unipamplona.canchatrack.identity.application.GuardianAdministrationService;
import co.edu.unipamplona.canchatrack.identity.application.GuardianRegistrationService;
import co.edu.unipamplona.canchatrack.identity.application.RateLimiter;
import co.edu.unipamplona.canchatrack.identity.application.RegisterGuardianCommand;
import co.edu.unipamplona.canchatrack.identity.domain.RateLimitBucket;
import co.edu.unipamplona.canchatrack.identity.infrastructure.AuthDtos.AssistedGuardianRequest;
import co.edu.unipamplona.canchatrack.identity.infrastructure.AuthDtos.GuardianProfileResponse;
import co.edu.unipamplona.canchatrack.identity.infrastructure.AuthDtos.RegisterGuardianRequest;
import co.edu.unipamplona.canchatrack.identity.infrastructure.AuthDtos.SetupLinkResponse;
import co.edu.unipamplona.canchatrack.identity.infrastructure.AuthDtos.UserResponse;
import co.edu.unipamplona.canchatrack.shared.domain.DomainException;
import co.edu.unipamplona.canchatrack.shared.domain.ErrorCode;
import co.edu.unipamplona.canchatrack.shared.security.CurrentUser;
import co.edu.unipamplona.canchatrack.shared.web.ApiPaths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@RestController
@RequestMapping(ApiPaths.V1 + "/guardians")
public class GuardianController {

    private final GuardianRegistrationService registration;
    private final GuardianAdministrationService administration;
    private final RateLimiter rateLimiter;

    public GuardianController(GuardianRegistrationService registration, GuardianAdministrationService administration,
                              RateLimiter rateLimiter) {
        this.registration = registration;
        this.administration = administration;
        this.rateLimiter = rateLimiter;
    }

    /** Autorregistro público de acudientes: da la cuenta con la que luego se radica la inscripción. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterGuardianRequest request, HttpServletRequest http) {
        ClientOrigin origin = ClientOrigins.from(http);
        rateLimiter.checkIp(RateLimitBucket.REGISTER_IP, origin);
        RegisterGuardianCommand command = new RegisterGuardianCommand(request.email(), request.fullName(),
                request.password(), request.documentType(), request.documentNumber(), request.phone());
        return UserResponse.from(registration.register(command, origin));
    }

    /** Búsqueda exacta por documento para la inscripción asistida (solo el coordinador). */
    @GetMapping("/lookup")
    @PreAuthorize("hasRole('COORDINATOR')")
    public GuardianProfileResponse lookup(@RequestParam String documentType, @RequestParam String documentNumber) {
        return administration.lookup(documentType, documentNumber)
                .map(GuardianProfileResponse::from)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND,
                        "No hay un acudiente registrado con ese documento."));
    }

    /**
     * Alta de un acudiente por la coordinación (inscripción asistida). La cuenta no tiene contraseña conocida: el
     * acudiente recibe un enlace para fijarla.
     */
    @PostMapping("/assisted")
    @PreAuthorize("hasRole('COORDINATOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public GuardianProfileResponse createAssisted(@Valid @RequestBody AssistedGuardianRequest request,
                                                  HttpServletRequest http) {
        CreateAssistedGuardianCommand command = new CreateAssistedGuardianCommand(request.email(), request.fullName(),
                request.documentType(), request.documentNumber(), request.phone());
        return GuardianProfileResponse.from(administration.provision(command, CurrentUser.require().id(),
                ClientOrigins.from(http)));
    }

    /**
     * Enlace de primera contraseña para un acudiente que aún no activó su cuenta (el correo puede no llegar). Un solo uso;
     * se audita quién lo pidió. A una cuenta ya activa responde 409.
     */
    @PostMapping("/{guardianId}/setup-link")
    @PreAuthorize("hasRole('COORDINATOR')")
    public SetupLinkResponse issueSetupLink(@PathVariable UUID guardianId, HttpServletRequest http) {
        return SetupLinkResponse.from(administration.issueSetupLink(guardianId, CurrentUser.require().id(),
                ClientOrigins.from(http)));
    }
}
