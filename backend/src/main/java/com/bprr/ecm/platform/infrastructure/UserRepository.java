package com.bprr.ecm.platform.infrastructure;

import com.bprr.ecm.platform.domain.User;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {
  @Query("select u from User u where lower(u.username) = lower(?1)")
  Optional<User> findByUsernameIgnoreCase(String username);

  Optional<User> findByExternalId(String externalId);
}
