package com.example.academic_service.config;

import com.example.academic_service.security.AccessGuard;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

@Aspect
@Component
@RequiredArgsConstructor
public class FbacPermissionAspect {

    private final AccessGuard accessGuard;

    @Around("@annotation(requirePermission)")
    public Object check(ProceedingJoinPoint pjp, RequirePermission requirePermission) throws Throwable {
        accessGuard.requirePermission(requirePermission.submodule(), requirePermission.action());
        return pjp.proceed();
    }
}
