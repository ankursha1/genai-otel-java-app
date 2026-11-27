package com.travelplanner.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Maps the existing {@code travel_plans} table (see backend/app/models/travel_plan.py). */
@Entity
@Table(name = "travel_plans", indexes = {
        @Index(name = "ix_travel_plans_user_id", columnList = "user_id"),
        @Index(name = "ix_travel_plans_location", columnList = "location"),
        @Index(name = "ix_travel_plans_status", columnList = "status")
})
public class TravelPlan {

    @Id
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    // Input data
    @Column(nullable = false, length = 200)
    private String location;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "group_size", nullable = false)
    private Integer groupSize;

    @Column(nullable = false, length = 50)
    private String budget;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private Map<String, Object> preferences = new LinkedHashMap<>();

    // Status tracking
    // Native PostgreSQL enum "planstatus" created by schema.sql. Deliberately NOT mapped with Hibernate's
    // NAMED_ENUM type: its schema update drops and re-creates the type with CASCADE, which would delete the
    // status column (and its data) on every startup. The pgjdbc option stringtype=unspecified lets the
    // enum be written and compared as a plain string.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "planstatus")
    private PlanStatus status = PlanStatus.PENDING;

    @Column(name = "current_agent", length = 50)
    private String currentAgent;

    @Column(name = "progress_percentage")
    private Integer progressPercentage = 0;

    @Column(name = "progress_message", length = 500)
    private String progressMessage;

    // Agent outputs
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "exploration_data", columnDefinition = "json")
    private Map<String, Object> explorationData;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "organized_options", columnDefinition = "json")
    private List<Map<String, Object>> organizedOptions;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "final_recommendations", columnDefinition = "json")
    private List<Map<String, Object>> finalRecommendations;

    // Metadata
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    protected TravelPlan() {
    }

    public TravelPlan(String id, User user, String location, LocalDate startDate, LocalDate endDate,
                      int groupSize, String budget, Map<String, Object> preferences, PlanStatus status) {
        this.id = id;
        this.user = user;
        this.location = location;
        this.startDate = startDate;
        this.endDate = endDate;
        this.groupSize = groupSize;
        this.budget = budget;
        this.preferences = preferences;
        this.status = status;
    }

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public String getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public String getLocation() {
        return location;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public Integer getGroupSize() {
        return groupSize;
    }

    public String getBudget() {
        return budget;
    }

    public Map<String, Object> getPreferences() {
        return preferences;
    }

    public void setPreferences(Map<String, Object> preferences) {
        this.preferences = preferences;
    }

    public PlanStatus getStatus() {
        return status;
    }

    public void setStatus(PlanStatus status) {
        this.status = status;
    }

    public String getCurrentAgent() {
        return currentAgent;
    }

    public void setCurrentAgent(String currentAgent) {
        this.currentAgent = currentAgent;
    }

    public Integer getProgressPercentage() {
        return progressPercentage;
    }

    public void setProgressPercentage(Integer progressPercentage) {
        this.progressPercentage = progressPercentage;
    }

    public String getProgressMessage() {
        return progressMessage;
    }

    public void setProgressMessage(String progressMessage) {
        this.progressMessage = progressMessage;
    }

    public Map<String, Object> getExplorationData() {
        return explorationData;
    }

    public void setExplorationData(Map<String, Object> explorationData) {
        this.explorationData = explorationData;
    }

    public List<Map<String, Object>> getOrganizedOptions() {
        return organizedOptions;
    }

    public void setOrganizedOptions(List<Map<String, Object>> organizedOptions) {
        this.organizedOptions = organizedOptions;
    }

    public List<Map<String, Object>> getFinalRecommendations() {
        return finalRecommendations;
    }

    public void setFinalRecommendations(List<Map<String, Object>> finalRecommendations) {
        this.finalRecommendations = finalRecommendations;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** Sets {@code updated_at} to now (the select endpoint of the Python backend does this explicitly). */
    public void touch() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
