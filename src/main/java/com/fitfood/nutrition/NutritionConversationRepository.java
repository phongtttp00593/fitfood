package com.fitfood.nutrition;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NutritionConversationRepository extends JpaRepository<NutritionConversation, Long> {
    List<NutritionConversation> findByUserIdOrderByIdAsc(Long userId);
}
