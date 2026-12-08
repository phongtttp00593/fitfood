package com.fitfood.nutrition;

import jakarta.persistence.*;

@Entity
@Table(name = "fitfood_nutrition_conversations", indexes = @Index(name = "ix_nutrition_user", columnList = "user_id"))
public class NutritionConversation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "question", nullable = false, columnDefinition = "nvarchar(max)")
    private String question;
    @Column(name = "answer", nullable = false, columnDefinition = "nvarchar(max)")
    private String answer;

    protected NutritionConversation() { }
    public NutritionConversation(Long userId, String question, String answer) {
        this.userId = userId;
        this.question = question;
        this.answer = answer;
    }
    public String getQuestion() { return question; }
    public String getAnswer() { return answer; }
}
