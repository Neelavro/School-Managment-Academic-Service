package com.example.academic_service.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "student_status")
@Getter
@Setter
public class StudentStatus {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "status_name", nullable = false, unique = true, length = 50)
    private String statusName;

    /** Inactive statuses can't be picked for new students or fee packages (set in Institute Setup). */
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;
}
