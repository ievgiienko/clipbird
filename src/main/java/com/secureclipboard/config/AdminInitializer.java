package com.secureclipboard.config;

import com.secureclipboard.domain.User;
import com.secureclipboard.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Component
@ConditionalOnProperty(
        prefix = "app.admin",
        name = "initializer-enabled",
        havingValue = "true"
)
public class AdminInitializer implements ApplicationRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String adminEmail;
    private final String adminPassword;

    public AdminInitializer(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${app.admin.email:}") String adminEmail,
            @Value("${app.admin.password:}") String adminPassword
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var existingAdmin = userRepository.findByBuiltInAdminTrue();

        if (existingAdmin.isPresent()) {
            if (adminEmail != null && !adminEmail.isBlank()) {
                String normalizedEmail =
                        adminEmail.trim().toLowerCase(Locale.ROOT);

                if (!existingAdmin.get().getEmail().equals(normalizedEmail)) {
                    throw new IllegalStateException(
                            "A built-in administrator already exists with a different email"
                    );
                }
            }

            return;
        }

        if (adminEmail == null || adminEmail.isBlank()
                || adminPassword == null || adminPassword.isBlank()) {
            throw new IllegalStateException(
                    "ADMIN_EMAIL and ADMIN_PASSWORD must be configured "
                            + "to create the built-in administrator"
            );
        }

        String normalizedEmail = adminEmail.trim().toLowerCase(Locale.ROOT);

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new IllegalStateException(
                    "ADMIN_EMAIL is already registered as a regular user"
            );
        }

        User admin = new User();
        admin.setEmail(normalizedEmail);
        admin.setPasswordHash(passwordEncoder.encode(adminPassword));
        admin.setRole("ADMIN");
        admin.setBuiltInAdmin(true);

        userRepository.save(admin);
    }
}
