package com.icc.incident.repository;

import com.icc.incident.entity.IncidentRef;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IncidentRefRepository extends JpaRepository<IncidentRef, Long> {

    Optional<IncidentRef> findBySysId(String sysId);

    List<IncidentRef> findBySysIdIn(Collection<String> sysIds);
}
