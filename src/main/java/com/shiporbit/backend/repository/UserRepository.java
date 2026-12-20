package com.shiporbit.backend.repository;

import com.shiporbit.backend.entity.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<Users, UUID> {

    boolean existsByEmailIgnoreCase(String email);

    Optional<Users> findByEmailIgnoreCase(String email);

    boolean existsByMobile(String mobile);

    /**
     * One wrong password. In a single atomic statement:
     * - below the limit: FAILED_LOGIN_ATTEMPTS + 1
     * - this failure reaches the limit: LOCKED_UNTIL = lockUntil and the counter goes back to 0
     * The CASE conditions read the OLD row values. Unknown email -> 0 rows, nothing happens.
     */
    @Modifying
    @Query("UPDATE Users u SET " +
            "u.lockedUntil = CASE WHEN u.failedLoginAttempts + 1 >= :max THEN :lockUntil ELSE u.lockedUntil END, " +
            "u.failedLoginAttempts = CASE WHEN u.failedLoginAttempts + 1 >= :max THEN 0 ELSE u.failedLoginAttempts + 1 END, " +
            "u.updatedAt = :now " +
            "WHERE LOWER(u.email) = :email")
    int recordFailedLogin(@Param("email") String email, @Param("max") int max,
                          @Param("lockUntil") LocalDateTime lockUntil, @Param("now") LocalDateTime now);

    /** Successful login: clear counter and lock, set last login time. */
    @Modifying
    @Query("UPDATE Users u SET u.failedLoginAttempts = 0, u.lockedUntil = NULL, " +
            "u.lastLoginAt = :now, u.updatedAt = :now WHERE u.id = :id")
    int recordSuccessfulLogin(@Param("id") UUID id, @Param("now") LocalDateTime now);
}
