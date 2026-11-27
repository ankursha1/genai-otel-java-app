package com.travelplanner.repository;

import com.travelplanner.domain.PlanStatus;
import com.travelplanner.domain.TravelPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TravelPlanRepository extends JpaRepository<TravelPlan, String> {

    Optional<TravelPlan> findByIdAndUserId(String id, Integer userId);

    List<TravelPlan> findByUserIdOrderByCreatedAtDesc(Integer userId);

    List<TravelPlan> findByUserIdAndStatusOrderByCreatedAtDesc(Integer userId, PlanStatus status);
}
