package co.edu.unipamplona.canchatrack.identity.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import co.edu.unipamplona.canchatrack.identity.application.GuardianProfile;
import co.edu.unipamplona.canchatrack.identity.application.PasswordRecoveryService.SetupLink;
import co.edu.unipamplona.canchatrack.identity.application.StaffAccountView;
import co.edu.unipamplona.canchatrack.identity.application.TokenPair;
import co.edu.unipamplona.canchatrack.identity.application.UserView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** Contratos JSON de autenticación y usuarios (ver openapi.yaml (raíz del repositorio)). */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "El correo es obligatorio.") @Size(max = 254, message = "El correo es demasiado largo.") String email,
            @NotBlank(message = "La contraseña es obligatoria.") @Size(max = 128, message = "La contraseña es demasiado larga.") String password) {

        @Override
        public String toString() {
            return "LoginRequest[email=" + email + ", password=***]";
        }
    }

    public record RefreshRequest(
            @NotBlank(message = "El refresh token es obligatorio.") @Size(max = 256, message = "El refresh token es demasiado largo.") String refreshToken) {

        @Override
        public String toString() {
            return "RefreshRequest[refreshToken=***]";
        }
    }

    public record CreateUserRequest(
            @NotBlank(message = "El correo es obligatorio.") @Size(max = 254, message = "El correo es demasiado largo.") String email,
            @NotBlank(message = "El nombre es obligatorio.") @Size(max = 200, message = "El nombre es demasiado largo.") String fullName,
            @NotBlank(message = "La contraseña es obligatoria.") @Size(max = 128, message = "La contraseña es demasiado larga.") String password,
            @NotEmpty(message = "Debe indicar al menos un rol.") @Size(max = 10, message = "Demasiados roles.") List<@NotBlank String> roles) {

        @Override
        public String toString() {
            return "CreateUserRequest[email=" + email + ", fullName=" + fullName + ", password=***, roles=" + roles + "]";
        }
    }

    /** Cuenta del personal en el listado de la coordinación. */
    public record StaffAccountResponse(UUID id, String email, String fullName, List<String> roles, String status,
                                       boolean emailVerified, Instant lastLoginAt) {

        static StaffAccountResponse from(StaffAccountView view) {
            return new StaffAccountResponse(view.id(), view.email(), view.fullName(), view.roles(), view.status(),
                    view.emailVerified(), view.lastLoginAt());
        }
    }

    public record ChangeUserStatusRequest(
            @NotBlank(message = "El estado es obligatorio.") @Size(max = 20, message = "Estado no válido.") String status) {
    }

    public record RegisterGuardianRequest(
            @NotBlank(message = "El correo es obligatorio.") @Size(max = 254, message = "El correo es demasiado largo.") String email,
            @NotBlank(message = "El nombre es obligatorio.") @Size(max = 200, message = "El nombre es demasiado largo.") String fullName,
            @NotBlank(message = "La contraseña es obligatoria.") @Size(max = 128, message = "La contraseña es demasiado larga.") String password,
            @NotBlank(message = "El tipo de documento es obligatorio.") @Size(max = 10, message = "Tipo de documento no válido.") String documentType,
            @NotBlank(message = "El número de documento es obligatorio.") @Size(max = 30, message = "El número de documento es demasiado largo.") String documentNumber,
            @Size(max = 30, message = "El teléfono es demasiado largo.") String phone) {

        @Override
        public String toString() {
            return "RegisterGuardianRequest[email=" + email + ", password=***]";
        }
    }

    /** Alta de un acudiente por la coordinación: sin contraseña, el acudiente la fija con el enlace que recibe. */
    public record AssistedGuardianRequest(
            @NotBlank(message = "El correo es obligatorio.") @Size(max = 254, message = "El correo es demasiado largo.") String email,
            @NotBlank(message = "El nombre es obligatorio.") @Size(max = 200, message = "El nombre es demasiado largo.") String fullName,
            @NotBlank(message = "El tipo de documento es obligatorio.") @Size(max = 10, message = "Tipo de documento no válido.") String documentType,
            @NotBlank(message = "El número de documento es obligatorio.") @Size(max = 30, message = "El número de documento es demasiado largo.") String documentNumber,
            @Size(max = 30, message = "El teléfono es demasiado largo.") String phone) {
    }

    public record GuardianProfileResponse(UUID id, UUID userId, String fullName, String email, String documentType,
                                          String documentNumber, String phone, boolean emailVerified) {

        public static GuardianProfileResponse from(GuardianProfile profile) {
            return new GuardianProfileResponse(profile.id(), profile.userId(), profile.fullName(), profile.email(),
                    profile.documentType(), profile.documentNumber(), profile.phone(), profile.emailVerified());
        }
    }

    /** Enlace de primera contraseña para un acudiente (un solo uso). {@code url} es nulo si el servidor no conoce la dirección del front. */
    public record SetupLinkResponse(String token, String url, Instant expiresAt) {

        static SetupLinkResponse from(SetupLink link) {
            return new SetupLinkResponse(link.token(), link.url().isEmpty() ? null : link.url(), link.expiresAt());
        }

        @Override
        public String toString() {
            return "SetupLinkResponse[expiresAt=" + expiresAt + "]";
        }
    }

    public record UserResponse(UUID id, String email, String fullName, List<String> roles, boolean emailVerified) {

        public static UserResponse from(UserView view) {
            return new UserResponse(view.id(), view.email(), view.fullName(), view.roles(), view.emailVerified());
        }
    }

    public record EmailRequest(
            @NotBlank(message = "El correo es obligatorio.") @Size(max = 254, message = "El correo es demasiado largo.") String email) {
    }

    public record TokenRequest(
            @NotBlank(message = "El token es obligatorio.") @Size(max = 256, message = "El token es demasiado largo.") String token) {

        @Override
        public String toString() {
            return "TokenRequest[token=***]";
        }
    }

    public record ResetPasswordRequest(
            @NotBlank(message = "El token es obligatorio.") @Size(max = 256, message = "El token es demasiado largo.") String token,
            @NotBlank(message = "La contraseña nueva es obligatoria.") @Size(max = 128, message = "La contraseña es demasiado larga.") String newPassword) {

        @Override
        public String toString() {
            return "ResetPasswordRequest[token=***, newPassword=***]";
        }
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "La contraseña actual es obligatoria.") @Size(max = 128, message = "La contraseña es demasiado larga.") String currentPassword,
            @NotBlank(message = "La contraseña nueva es obligatoria.") @Size(max = 128, message = "La contraseña es demasiado larga.") String newPassword) {

        @Override
        public String toString() {
            return "ChangePasswordRequest[currentPassword=***, newPassword=***]";
        }
    }

    public record SessionResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            String refreshToken,
            Instant refreshTokenExpiresAt,
            UserResponse user) {

        public static SessionResponse from(TokenPair tokens, UserView user, Instant now) {
            long expiresIn = Math.max(0, tokens.accessExpiresAt().getEpochSecond() - now.getEpochSecond());
            return new SessionResponse(tokens.accessToken(), "Bearer", expiresIn, tokens.refreshToken(),
                    tokens.refreshExpiresAt(), UserResponse.from(user));
        }

        @Override
        public String toString() {
            return "SessionResponse[user=" + user + "]";
        }
    }

    /** Respuesta de {@code POST /auth/login} cuando falta el segundo factor: todavía no hay sesión. */
    public record MfaChallengeResponse(boolean mfaRequired, String step, String challengeToken, long expiresIn) {

        public static MfaChallengeResponse from(co.edu.unipamplona.canchatrack.identity.application.SessionResult.MfaRequired challenge,
                                                Instant now) {
            long expiresIn = Math.max(0, challenge.expiresAt().getEpochSecond() - now.getEpochSecond());
            return new MfaChallengeResponse(true, challenge.step().name(), challenge.challengeToken(), expiresIn);
        }

        @Override
        public String toString() {
            return "MfaChallengeResponse[step=" + step + ", challengeToken=***]";
        }
    }

    public record MfaVerifyRequest(
            @NotBlank(message = "El desafío es obligatorio.") @Size(max = 256, message = "El desafío es demasiado largo.") String challengeToken,
            @NotBlank(message = "El código es obligatorio.") @Size(max = 32, message = "El código es demasiado largo.") String code) {

        @Override
        public String toString() {
            return "MfaVerifyRequest[challengeToken=***, code=***]";
        }
    }

    public record MfaChallengeRequest(
            @NotBlank(message = "El desafío es obligatorio.") @Size(max = 256, message = "El desafío es demasiado largo.") String challengeToken) {

        @Override
        public String toString() {
            return "MfaChallengeRequest[challengeToken=***]";
        }
    }

    public record MfaCodeRequest(
            @NotBlank(message = "El código es obligatorio.") @Size(max = 32, message = "El código es demasiado largo.") String code) {

        @Override
        public String toString() {
            return "MfaCodeRequest[code=***]";
        }
    }

    public record MfaEnrollmentResponse(String secret, String otpauthUri, String issuer, String accountName) {

        @Override
        public String toString() {
            return "MfaEnrollmentResponse[accountName=" + accountName + ", secret=***]";
        }
    }

    public record MfaEnrolledResponse(SessionResponse session, List<String> backupCodes) {

        @Override
        public String toString() {
            return "MfaEnrolledResponse[session=" + session + ", backupCodes=***]";
        }
    }

    public record MfaStatusResponse(boolean required, boolean enrolled, int backupCodesRemaining) {
    }

    public record BackupCodesResponse(List<String> backupCodes) {

        @Override
        public String toString() {
            return "BackupCodesResponse[backupCodes=***]";
        }
    }
}
