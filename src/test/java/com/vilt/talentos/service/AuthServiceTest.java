package com.vilt.talentos.service;

import com.vilt.talentos.config.AppProperties;
import com.vilt.talentos.dto.AuthRequest;
import com.vilt.talentos.dto.PasswordResetRequest;
import com.vilt.talentos.dto.RefreshTokenRequest;
import com.vilt.talentos.dto.RegisterRequest;
import com.vilt.talentos.entity.DomainStatus;
import com.vilt.talentos.entity.Profile;
import com.vilt.talentos.entity.User;
import com.vilt.talentos.entity.UserRole;
import com.vilt.talentos.exception.BadRequestException;
import com.vilt.talentos.exception.ForbiddenException;
import com.vilt.talentos.mapper.UserMapper;
import com.vilt.talentos.repository.GroupRepository;
import com.vilt.talentos.repository.ProfileRepository;
import com.vilt.talentos.repository.UserRepository;
import com.vilt.talentos.security.JwtService;
import com.vilt.talentos.entity.AuditOperation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.web.util.UriComponentsBuilder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepo;
    @Mock
    private ProfileRepository profileRepo;
    @Mock
    private GroupRepository groupRepo;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;
    @Mock
    private EmailService emailService;
    @Mock
    private AppProperties appProperties;
    @Mock
    private UserMapper userMapper;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private AuthService authService;

    @Test
    void register_ResourceRole_ThrowsBadRequestException() {
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");

        RegisterRequest request = new RegisterRequest(
                "Test User",
                "test@vilt-group.com",
                "Password123!",
                UserRole.RESOURCE,
                UUID.randomUUID()
        );

        BadRequestException ex = assertThrows(BadRequestException.class, () -> authService.register(request));
        assertEquals("Recursos devem ser cadastrados por um administrador.", ex.getMessage());
        verify(userRepo, never()).save(any(User.class));
    }

    @Test
    void login_UserWithProfile_ReturnsHasProfileTrue() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .name("Test User")
                .password("encoded")
                .emailVerified(true)
                .mustChangePassword(true)
                .status(DomainStatus.ACTIVE)
                .build();

        when(userRepo.findByEmailIgnoreCase("test@vilt-group.com")).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");
        when(passwordEncoder.matches("password123", "encoded")).thenReturn(true);
        when(profileRepo.existsByUserId(userId)).thenReturn(true);
        when(jwtService.generate(eq(userId.toString()), anyMap())).thenReturn("jwt-token");

        var response = authService.login(new AuthRequest("test@vilt-group.com", "password123"));

        assertTrue(response.hasProfile());
        assertTrue(response.mustChangePassword());
        assertEquals("jwt-token", response.token());
        assertTrue(response.refreshToken() != null && !response.refreshToken().isBlank());

        verify(userRepo).save(any(User.class));
        verify(userRepo).save(user);
        verifyNoInteractions(auditLogService);
    }

    @Test
    void login_UserWithProfile_IsInactive_shouldFail() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .name("Test User")
                .password("encoded")
                .emailVerified(true)
                .mustChangePassword(true)
                .status(DomainStatus.ACTIVE)
                .build();

        Profile profile = Profile.builder()
                .id(UUID.randomUUID())
                .user(user)
                .status(DomainStatus.INACTIVE)
                .build();
        when(userRepo.findByEmailIgnoreCase("test@vilt-group.com")).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));

        ForbiddenException exception = assertThrows(
                ForbiddenException.class,
                () -> authService.login(new AuthRequest("test@vilt-group.com", "password123"))
        );
        assertEquals(
                "Usuário inativo do sistema. Favor entrar em contato com administrador em caso de dúvidas.",
                exception.getMessage()
        );
    }

    @Test
    void login_UserWithoutProfile_ReturnsHasProfileFalse() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .name("Test User")
                .password("encoded")
                .emailVerified(true)
                .status(DomainStatus.ACTIVE)
                .build();

        when(userRepo.findByEmailIgnoreCase("test@vilt-group.com")).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");
        when(passwordEncoder.matches("password123", "encoded")).thenReturn(true);
        when(profileRepo.existsByUserId(userId)).thenReturn(false);
        when(jwtService.generate(eq(userId.toString()), anyMap())).thenReturn("jwt-token");

        var response = authService.login(new AuthRequest("test@vilt-group.com", "password123"));
        assertTrue(response.refreshToken() != null && !response.refreshToken().isBlank());

        verify(userRepo).save(any(User.class));
        verify(userRepo).save(user);
        assertFalse(response.hasProfile());
        assertFalse(response.mustChangePassword());
    }

    @Test
    void refreshToken_ValidToken_ReturnsNewTokens() {
        String oldRefreshToken = "old-refresh-token";
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .name("Test User")
                .refreshToken(oldRefreshToken)
                .refreshTokenExpires(Instant.now().plus(7, ChronoUnit.DAYS))
                .build();

        RefreshTokenRequest req = new RefreshTokenRequest(oldRefreshToken);

        when(userRepo.findByRefreshToken(oldRefreshToken)).thenReturn(Optional.of(user));
        when(jwtService.generate(eq(userId.toString()), anyMap())).thenReturn("new-jwt-token");
        when(profileRepo.existsByUserId(userId)).thenReturn(true);

        var response = authService.refreshToken(req);

        assertEquals("new-jwt-token", response.token());
        assertTrue(response.refreshToken() != null && !response.refreshToken().isEmpty());
        assertTrue(response.refreshToken() != null && !response.refreshToken().isBlank());

        verify(userRepo).save(any(User.class));
        verify(userRepo).save(user);
        verifyNoInteractions(auditLogService);
    }

    @Test
    void refreshToken_ExpiredToken_ThrowsUnauthorizedAndClearsToken() {
        String expiredToken = "expired-refresh-token";
        User user = User.builder()
                .email("test@vilt-group.com")
                .refreshToken(expiredToken)
                .refreshTokenExpires(Instant.now().minus(1, ChronoUnit.DAYS))
                .build();

        RefreshTokenRequest req = new RefreshTokenRequest(expiredToken);

        when(userRepo.findByRefreshToken(expiredToken)).thenReturn(Optional.of(user));

        assertThrows(com.vilt.talentos.exception.UnauthorizedException.class, () -> authService.refreshToken(req));

        verify(userRepo).save(user);
        assertTrue(user.getRefreshToken() == null);
        assertTrue(user.getRefreshTokenExpires() == null);
    }

    @Test
    void refreshToken_InvalidToken_ThrowsUnauthorized() {
        String invalidToken = "invalid-token";
        RefreshTokenRequest req = new RefreshTokenRequest(invalidToken);

        when(userRepo.findByRefreshToken(invalidToken)).thenReturn(Optional.empty());

        assertThrows(com.vilt.talentos.exception.UnauthorizedException.class, () -> authService.refreshToken(req));
    }

    @Test
    void logout_ValidToken_ClearsUserTokens() {
        String validToken = "valid-refresh-token";
        User user = User.builder()
                .email("test@vilt-group.com")
                .refreshToken(validToken)
                .refreshTokenExpires(Instant.now().plus(1, ChronoUnit.DAYS))
                .build();

        RefreshTokenRequest req = new RefreshTokenRequest(validToken);

        when(userRepo.findByRefreshToken(validToken)).thenReturn(Optional.of(user));

        authService.logout(req);

        verify(userRepo).save(user);
        assertTrue(user.getRefreshToken() == null);
        assertTrue(user.getRefreshTokenExpires() == null);
    }

    @Test
    void logout_InvalidToken_ThrowsUnauthorized() {
        String invalidToken = "invalid-token";
        RefreshTokenRequest req = new RefreshTokenRequest(invalidToken);

        when(userRepo.findByRefreshToken(invalidToken)).thenReturn(Optional.empty());

        assertThrows(com.vilt.talentos.exception.UnauthorizedException.class, () -> authService.logout(req));
    }

    @Test
    void resetPassword_ValidToken_UpdatesPassword() {
        String token = "valid-token";
        String email = "test@vilt-group.com";
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email(email)
                .password("old-encoded-password")
                .mustChangePassword(true)
                .resetToken(token)
                .resetTokenExpires(Instant.now().plus(1, ChronoUnit.HOURS))
                .refreshToken("active-refresh-token")
                .refreshTokenExpires(Instant.now().plus(7, ChronoUnit.DAYS))
                .tokenVersion(0)
                .build();

        PasswordResetRequest req = new PasswordResetRequest(email, token, "new-password");

        when(userRepo.findByResetToken(token)).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");
        when(passwordEncoder.matches("new-password", "old-encoded-password")).thenReturn(false);
        when(passwordEncoder.encode("new-password")).thenReturn("encoded-password");

        authService.resetPassword(req);

        verify(passwordEncoder).encode("new-password");
        verify(userRepo).save(user);
        assertEquals("encoded-password", user.getPassword());
        assertFalse(user.isMustChangePassword());
        assertNull(user.getRefreshToken());
        assertNull(user.getRefreshTokenExpires());
        assertEquals(1, user.getTokenVersion());
        verify(auditLogService).recordUserChange(
                AuditOperation.UPDATE,
                userId,
                null,
                java.util.Map.of("Senha", "alterada"));
    }

    @Test
    void generateTokenForFirstPasswordReset() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .mustChangePassword(true)
                .build();

        when(userRepo.findById(userId)).thenReturn(Optional.of(user));
        when(appProperties.getUrl()).thenReturn("https://app.example.com/");

        String resetUrl = authService.generateTokenForFirstPasswordReset(userId);

        assertTrue(resetUrl.startsWith("https://app.example.com/reset-password?token="));
        var resetParams = UriComponentsBuilder.fromUriString(resetUrl).build().getQueryParams();
        assertEquals(user.getEmail(), resetParams.getFirst("email"));
        assertEquals(user.getResetToken(), resetParams.getFirst("token"));
        assertTrue(user.getResetToken() != null && !user.getResetToken().isBlank());
        verify(userRepo).save(user);
    }

    @Test
    void generateTokenForFirstPasswordReset_WhenPasswordChangeIsNotRequired_LogsAndDoesNotGenerateToken() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .mustChangePassword(false)
                .build();

        when(userRepo.findById(userId)).thenReturn(Optional.of(user));

        assertThrows(BadRequestException.class, () -> authService.generateTokenForFirstPasswordReset(userId));

        assertNull(user.getResetToken());
        verify(userRepo, never()).save(any(User.class));
    }

    @Test
    void resetPassword_InvalidatesActiveSessions() {
        String token = "valid-token";
        String email = "test@vilt-group.com";
        User user = User.builder()
                .email(email)
                .password("old-encoded-password")
                .resetToken(token)
                .resetTokenExpires(Instant.now().plus(1, ChronoUnit.HOURS))
                .refreshToken("browser-a-refresh-token")
                .refreshTokenExpires(Instant.now().plus(7, ChronoUnit.DAYS))
                .tokenVersion(2)
                .build();

        PasswordResetRequest req = new PasswordResetRequest(email, token, "new-password");

        when(userRepo.findByResetToken(token)).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");
        when(passwordEncoder.matches("new-password", "old-encoded-password")).thenReturn(false);
        when(passwordEncoder.encode("new-password")).thenReturn("encoded-password");

        authService.resetPassword(req);

        assertNull(user.getRefreshToken());
        assertNull(user.getRefreshTokenExpires());
        assertEquals(3, user.getTokenVersion());
        assertNull(user.getResetToken());
        assertNull(user.getResetTokenExpires());
    }

    @Test
    void resetPassword_ExpiredToken_ThrowsBadRequestException() {
        String token = "expired-token";
        String email = "test@vilt-group.com";
        User user = User.builder()
                .email(email)
                .resetToken(token)
                .resetTokenExpires(Instant.now().minus(1, ChronoUnit.HOURS))
                .build();

        PasswordResetRequest req = new PasswordResetRequest(email, token, "new-password");

        when(userRepo.findByResetToken(token)).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");

        assertThrows(BadRequestException.class, () -> authService.resetPassword(req));
    }

    @Test
    void resetPassword_InvalidToken_ThrowsBadRequestException() {
        String token = "invalid-token";
        PasswordResetRequest req = new PasswordResetRequest("test@vilt-group.com", token, "new-password");

        when(userRepo.findByResetToken(token)).thenReturn(Optional.empty());
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");

        assertThrows(BadRequestException.class, () -> authService.resetPassword(req));
    }

    @Test
    void validateResetToken_ValidToken_DoesNotThrow() {
        String token = "valid-token";
        String email = "test@vilt-group.com";
        User user = User.builder()
                .email(email)
                .resetToken(token)
                .resetTokenExpires(Instant.now().plus(1, ChronoUnit.HOURS))
                .build();

        when(userRepo.findByResetToken(token)).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");

        authService.validateResetToken(email, token);
    }

    @Test
    void validateResetToken_ExpiredToken_ThrowsBadRequestException() {
        String token = "expired-token";
        String email = "test@vilt-group.com";
        User user = User.builder()
                .email(email)
                .resetToken(token)
                .resetTokenExpires(Instant.now().minus(1, ChronoUnit.HOURS))
                .build();

        when(userRepo.findByResetToken(token)).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");

        assertThrows(BadRequestException.class, () -> authService.validateResetToken(email, token));
    }

    @Test
    void validateResetToken_EmailMismatch_ThrowsBadRequestException() {
        String token = "valid-token";
        User user = User.builder()
                .email("owner@vilt-group.com")
                .resetToken(token)
                .resetTokenExpires(Instant.now().plus(1, ChronoUnit.HOURS))
                .build();

        when(userRepo.findByResetToken(token)).thenReturn(Optional.of(user));
        when(appProperties.getAllowedEmailDomain()).thenReturn("vilt-group.com");

        assertThrows(BadRequestException.class, () -> authService.validateResetToken("other@vilt-group.com", token));
    }
}
