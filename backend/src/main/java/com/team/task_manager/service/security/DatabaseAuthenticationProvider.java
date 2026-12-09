package com.team.task_manager.service.security;

import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.credentials.UserCredentialsRepository;
import com.team.task_manager.repository.user.credentials.entity.UserCredentialsDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class DatabaseAuthenticationProvider implements AuthenticationProvider {
    private final UserRepository userRepository;
    private final UserCredentialsRepository userCredentialsRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional(readOnly = true)
    public Authentication authenticate(
            Authentication authentication
    ) throws AuthenticationException {
        UserDto user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new BadCredentialsException("Invalid username or password"));
        UserCredentialsDto credentials = userCredentialsRepository.findByUserId(user.id())
                .orElseThrow(() -> new BadCredentialsException("Invalid username or password"));

        String password = authentication.getCredentials()
                .toString();
        if (!passwordEncoder.matches(password, credentials.passwordHash())) {
            throw new BadCredentialsException("Invalid username or password");
        }

        AuthenticatedUser principal = new AuthenticatedUser(
                user.id(),
                user.username(),
                user.role()
        );
        return UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(
                        new SimpleGrantedAuthority(
                                "ROLE_" + user.role()
                                        .name()
                        )
                )
        );
    }

    @Override
    public boolean supports(
            Class<?> authentication
    ) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
