package com.team.task_manager.service.user;

import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.controller.error.exception.user.UserNotFoundException;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.security.auth.AuthService;
import com.team.task_manager.service.security.auth.entity.CredentialsDto;
import com.team.task_manager.service.algorithm.search.KMPMatcher;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {
    private final UserRepository userRepository;
    private final AuthService authService;

    @Transactional(readOnly = true)
    public long count() {
        return userRepository.count();
    }

    @Transactional(readOnly = true)
    public List<UserDto> findAll() {
        return userRepository.findAll();
    }

    @Transactional(readOnly = true)
    public UserDto findById(
            Long userId
    ) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException(userId));
    }

    @Transactional
    public UserDto create(
            CredentialsDto credentials
    ) {
        return authService.register(credentials);
    }

    @Transactional
    public void updateRole(
            Long userId,
            UserRole role
    ) {
        if (!userRepository.updateRole(userId, role)) {
            throw new UserNotFoundException(userId);
        }
    }

    @Transactional
    public void delete(
            Long userId
    ) {
        userRepository.deleteById(userId);
    }

    @Transactional(readOnly = true)
    public List<UserDto> searchUsers(
            String query
    ) {
        List<UserDto> allUsers = userRepository.findAll();

        KMPMatcher matcher = new KMPMatcher(query);

        return allUsers.stream()
                .filter(user -> matcher.contains(user.username()))
                .limit(10)
                .toList();
    }
}
