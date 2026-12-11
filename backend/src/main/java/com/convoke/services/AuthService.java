package com.convoke.services;

import com.convoke.models.LoginRequestDTO;
import com.convoke.models.LoginResponseDTO;
import com.convoke.security.GroupPrincipal;
import com.convoke.security.JwtService;
import com.convoke.security.LoginThrottle;
import com.convoke.security.LoginThrottledException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final LoginThrottle loginThrottle;

    public AuthService(AuthenticationManager authenticationManager,
                       JwtService jwtService,
                       LoginThrottle loginThrottle) {
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.loginThrottle = loginThrottle;
    }

    public LoginResponseDTO login(LoginRequestDTO loginRequestDTO) {
        validateLoginRequest(loginRequestDTO);

        String groupName = loginRequestDTO.getGroupName().trim();
        String password = loginRequestDTO.getPassword();

        // Reserve the attempt up front so parallel requests cannot all slip through
        // before a failure is recorded. A successful authentication clears it again.
        LoginThrottle.Decision decision = loginThrottle.acquire(groupName);
        if (!decision.allowed()) {
            throw new LoginThrottledException(decision.retryAfterSeconds());
        }

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(groupName, password)
            );
        } catch (AuthenticationException exception) {
            // Generic 401 to avoid revealing whether the group name exists
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid group name or password");
        }

        GroupPrincipal principal = (GroupPrincipal) authentication.getPrincipal();
        String token = jwtService.issue(principal.getId(), principal.getName(), principal.getSessionVersion());
        loginThrottle.recordSuccess(groupName);

        LoginResponseDTO response = new LoginResponseDTO();
        response.setToken(token);
        response.setGroupId(principal.getId());
        response.setGroupName(principal.getName());
        return response;
    }

    private void validateLoginRequest(LoginRequestDTO dto) {
        if (dto == null || dto.getGroupName() == null || dto.getGroupName().trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Group name is required");
        }
        if (dto.getPassword() == null || dto.getPassword().trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is required");
        }
    }
}
