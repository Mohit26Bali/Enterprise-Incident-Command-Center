package com.icc.majorincident.repository;

import com.icc.majorincident.entity.MajorIncidentRef;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MajorIncidentRefRepository extends JpaRepository<MajorIncidentRef, Long> {

    Optional<MajorIncidentRef> findBySysId(String sysId);

    List<MajorIncidentRef> findBySysIdIn(Collection<String> sysIds);
}
