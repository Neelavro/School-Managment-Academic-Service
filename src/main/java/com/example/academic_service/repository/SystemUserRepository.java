package com.example.academic_service.repository;

import com.example.academic_service.entity.SystemUser;
import com.example.academic_service.entity.UserType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SystemUserRepository extends JpaRepository<SystemUser, Long> {
    Optional<SystemUser> findByPhone(String phone);
    Optional<SystemUser> findByStaffId(Long staffId);
    boolean existsByPhone(String phone);

    /** Checked on every request, so suspending or deactivating somebody works at once. */
    @Query("SELECT COUNT(u) > 0 FROM SystemUser u WHERE u.id = :id AND u.isActive = true AND (u.isSuspended IS NULL OR u.isSuspended = false)")
    boolean mayUseSystem(@Param("id") Long id);
    boolean existsByUserType(UserType userType);
    List<SystemUser> findByIsActiveAndIsSuspended(Boolean isActive, Boolean isSuspended);

    /** Office rights only count for logins with the admin portal. */
    boolean existsByIdAndHasAdminPortalTrue(Long id);
}
