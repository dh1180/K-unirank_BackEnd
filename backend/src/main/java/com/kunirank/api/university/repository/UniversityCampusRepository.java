package com.kunirank.api.university.repository;

import com.kunirank.api.university.entity.UniversityCampus;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UniversityCampusRepository extends JpaRepository<UniversityCampus,Long> {
    List<UniversityCampus> findByUniversityIdIn(Collection<Long> ids);
}
