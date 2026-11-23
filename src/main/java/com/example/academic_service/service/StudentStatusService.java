package com.example.academic_service.service;

import com.example.academic_service.entity.StudentStatus;
import com.example.academic_service.repository.StudentStatusRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/**
 * Student statuses (e.g. Residential, Day-care, Non-resident), set up in Institute Setup → Student Status.
 * Fee packages can be limited to some of them. A status in use is deactivated, never deleted.
 */
@Service
@RequiredArgsConstructor
public class StudentStatusService {

    private final StudentStatusRepository repo;

    public record StatusRow(Integer id, String statusName, Boolean isActive, long studentCount) {}

    public List<StatusRow> list() {
        Map<Integer, Long> counts = counts();
        return repo.findAll().stream()
                .sorted(Comparator.comparing(StudentStatus::getStatusName, String.CASE_INSENSITIVE_ORDER))
                .map(s -> new StatusRow(s.getId(), s.getStatusName(), !Boolean.FALSE.equals(s.getIsActive()),
                        counts.getOrDefault(s.getId(), 0L)))
                .toList();
    }

    @Transactional
    public StudentStatus create(String name) {
        String n = clean(name);
        if (repo.existsByStatusNameIgnoreCase(n)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "“" + n + "” already exists");
        }
        StudentStatus s = new StudentStatus();
        s.setStatusName(n);
        s.setIsActive(true);
        return repo.save(s);
    }

    @Transactional
    public StudentStatus update(Integer id, String name, Boolean isActive) {
        StudentStatus s = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Student status not found"));
        if (name != null) {
            String n = clean(name);
            repo.findFirstByStatusNameIgnoreCase(n).filter(o -> !o.getId().equals(id)).ifPresent(o -> {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "“" + n + "” already exists");
            });
            s.setStatusName(n);
        }
        if (isActive != null) s.setIsActive(isActive);
        return repo.save(s);
    }

    /** Only a status no student has can be deleted; otherwise it is deactivated instead. */
    @Transactional
    public void delete(Integer id) {
        StudentStatus s = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Student status not found"));
        if (counts().getOrDefault(id, 0L) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Students have the status “" + s.getStatusName() + "”. Deactivate it instead.");
        }
        try {
            repo.delete(s);
            repo.flush();
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "“" + s.getStatusName() + "” is still in use. Deactivate it instead.");
        }
    }

    private Map<Integer, Long> counts() {
        Map<Integer, Long> out = new HashMap<>();
        for (Object[] r : repo.countStudentsByStatus()) out.put(((Number) r[0]).intValue(), ((Number) r[1]).longValue());
        return out;
    }

    private static String clean(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is required");
        if (n.length() > 50) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is too long (50 characters at most)");
        return n;
    }
}
