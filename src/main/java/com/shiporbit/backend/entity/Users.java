package com.shiporbit.backend.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "SO_USERS")
@Getter
@Setter
@NoArgsConstructor
public class Users {


    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "ID")
    private UUID id;

    @Column(name = "EMAIL", length = 140)
    @NotBlank
    @Email
    private String email;

    @Column(name = "PASSWORD_HASH", length = 256, nullable = false)
    private String passwordHash;

    @Column(name = "FULL_NAME", nullable = false, length = 120)
    private String fullName;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "ROLE_ID",
            nullable = false,
            foreignKey = @ForeignKey(name = "SO_FK_USERS_ROLE_ID")
    )
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name="STATUS", nullable = false,length = 25)
    private UserStatus status;

    @Column(name="MOBILE", length=15)
    private String mobile;

    @Column(name = "COMPANY_NAME", length = 150)
    private String companyName;

    @Column(name = "CREATED_AT", updatable = false, nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "UPDATED_AT", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name="EMAIL_VERIFIED_AT")
    private LocalDateTime emailVerifiedAt;

    @Column(name="LAST_LOGIN_AT")
    private LocalDateTime lastLoginAt;

    @Column(name="LOCKED_UNTIL")
    private LocalDateTime lockedUntil;

    @Column(name="FAILED_LOGIN_ATTEMPTS", nullable = false)
    private int failedLoginAttempts;

//    @PrePersist
//    public void prePersist() {}

    @PrePersist
    void prePersisit() {
        LocalDateTime now  = LocalDateTime.now();

        if(createdAt == null){
            createdAt = now;
        }

        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
