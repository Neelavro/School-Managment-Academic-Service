package com.example.academic_service.repository;

import com.example.academic_service.entity.StudentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface StudentStatusRepository extends JpaRepository<StudentStatus, Integer> {

    boolean existsByStatusNameIgnoreCase(String statusName);

    Optional<StudentStatus> findFirstByStatusNameIgnoreCase(String statusName);

    /** [statusId, number of students with that status]. */
    @Query("SELECT s.studentStatus.id, COUNT(s) FROM Student s WHERE s.studentStatus IS NOT NULL GROUP BY s.studentStatus.id")
    List<Object[]> countStudentsByStatus();
}
