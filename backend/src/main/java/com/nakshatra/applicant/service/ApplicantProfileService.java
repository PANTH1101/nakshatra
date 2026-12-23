package com.nakshatra.applicant.service;

import com.nakshatra.applicant.dto.ProfileData;
import com.nakshatra.applicant.dto.ProfileReviewChanges;
import com.nakshatra.applicant.entity.ApplicantProfile;
import com.nakshatra.applicant.repository.ApplicantProfileRepository;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.common.exception.ConflictException;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApplicantProfileService {
    private final ApplicantProfileRepository profiles;
    private final Validator validator;

    public ApplicantProfileService(ApplicantProfileRepository profiles, Validator validator) {
        this.profiles = profiles;
        this.validator = validator;
    }

    @Transactional
    public void initialize(UUID owner) {
        profiles.initialize(owner);
    }

    // Lazy collections and the profile row must reflect the same committed revision.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ProfileData get(UUID owner) {
        return profiles.findById(owner).orElseThrow(this::missingProfile).data();
    }

    @Transactional
    public ProfileData replace(UUID owner, ProfileData data) {
        ApplicantProfile profile = profiles.findForUpdate(owner).orElseThrow(this::missingProfile);
        profile.replace(data);
        return profile.data();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long revisionForReview(UUID owner) {
        return profiles.findForUpdate(owner).orElseThrow(this::missingProfile).revision();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ProfileData applyReview(UUID owner, long expectedRevision, ProfileReviewChanges changes) {
        ApplicantProfile profile = profiles.findForUpdate(owner).orElseThrow(this::missingProfile);
        if (profile.revision() != expectedRevision) {
            throw new ConflictException("Applicant profile changed after this draft was prepared");
        }
        ProfileData merged = changes.mergeInto(profile.data());
        var violations = validator.validate(merged);
        if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
        profile.applyReview(changes.selectedFields(), merged);
        return profile.data();
    }

    private ResourceNotFoundException missingProfile() {
        return new ResourceNotFoundException("Applicant profile has not been initialized");
    }
}
