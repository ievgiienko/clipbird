package com.secureclipboard.config;

import com.secureclipboard.domain.User;
import com.secureclipboard.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminInitializerTest {

    @Test
    void shouldCreateBuiltInAdminWhenNoneExists() {
        UserRepository userRepository = mock(UserRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

        when(userRepository.findByBuiltInAdminTrue())
                .thenReturn(Optional.empty());
        when(userRepository.existsByEmail("admin@example.com"))
                .thenReturn(false);
        when(passwordEncoder.encode("strong-password"))
                .thenReturn("encoded-password");

        AdminInitializer initializer = new AdminInitializer(
                userRepository,
                passwordEncoder,
                " Admin@Example.com ",
                "strong-password"
        );

        initializer.run(new DefaultApplicationArguments(new String[0]));

        var captor = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());

        User savedAdmin = captor.getValue();

        assertEquals("admin@example.com", savedAdmin.getEmail());
        assertEquals("encoded-password", savedAdmin.getPasswordHash());
        assertEquals("ADMIN", savedAdmin.getRole());
        assertTrue(savedAdmin.isBuiltInAdmin());

        verify(passwordEncoder).encode("strong-password");
    }

    @Test
    void shouldNotCreateAnotherAdminWhenInitializerRunsAgain() {
        UserRepository userRepository = mock(UserRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

        User existingAdmin = new User();
        existingAdmin.setEmail("admin@example.com");
        existingAdmin.setRole("ADMIN");
        existingAdmin.setBuiltInAdmin(true);

        when(userRepository.findByBuiltInAdminTrue())
                .thenReturn(Optional.empty(), Optional.of(existingAdmin));
        when(userRepository.existsByEmail("admin@example.com"))
                .thenReturn(false);
        when(passwordEncoder.encode("strong-password"))
                .thenReturn("encoded-password");

        AdminInitializer initializer = new AdminInitializer(
                userRepository,
                passwordEncoder,
                "admin@example.com",
                "strong-password"
        );

        var args = new DefaultApplicationArguments(new String[0]);

        initializer.run(args);
        initializer.run(args);

        verify(userRepository, times(2)).findByBuiltInAdminTrue();
        verify(userRepository, times(1)).save(any(User.class));
        verify(passwordEncoder, times(1)).encode("strong-password");
    }
}
