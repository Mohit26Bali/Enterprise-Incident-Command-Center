package com.icc.assignment.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.icc.assignment.entity.AppUser;
import java.util.Collection;
import java.util.List;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    Optional<AppUser> findByUsername(String username);

    List<AppUser> findByExternalIdIn(Collection<String> externalIds);
}
