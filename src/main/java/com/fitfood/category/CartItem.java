package com.fitfood.category;

import jakarta.persistence.*;
import java.math.BigDecimal;
import org.hibernate.annotations.Nationalized;

@Entity
@Table(name = "fitfood_cart_items")
public class CartItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cart_id", nullable = false)
    private Cart cart;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false)
    private int quantity = 1;

    @Column(name = "unit_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitPrice;

    @Nationalized
    @Column(name = "meal_plan_name", length = 180)
    private String mealPlanName;

    @Nationalized
    @Column(name = "variant_name", length = 200)
    private String variantName;

    @Column(name = "variant_options", length = 500)
    private String variantOptions;

    @Column(name = "extra_calories")
    private Long extraCalories;

    public String getVariantOptions() { return variantOptions; }
    public void setVariantOptions(String value) { variantOptions = value; }
    public Long getExtraCalories() { return extraCalories; }
    public void setExtraCalories(Long value) { extraCalories = value; }

    @Nationalized
    @Column(name = "food_note", length = 500)
    private String foodNote;

    @Column(name="combo_id")
    private Long comboId;
    @Column(name="combo_options", length=500)
    private String comboOptions;
    public String getComboOptions() { return comboOptions; }
    public void setComboOptions(String value) { comboOptions = value; }
    @Nationalized
    @Column(name="combo_label", length=150)
    private String comboLabel;

    public Long getComboId() { return comboId; }
    public String getComboLabel() { return comboLabel; }
    public void setCombo(Long id, String label) { comboId = id; comboLabel = label; }
    public String getDisplayName() { return comboId == null ? product.getName() : comboLabel; }

    public CartItem() {
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Cart getCart() { return cart; }
    public void setCart(Cart cart) { this.cart = cart; }

    public Product getProduct() { return product; }
    public void setProduct(Product product) { this.product = product; }

    public int getQuantity() { return quantity; }
    public void setQuantity(int quantity) { this.quantity = quantity; }

    @Transient
    private com.fitfood.promotion.CampaignService.Deal deal;
    public void setDeal(com.fitfood.promotion.CampaignService.Deal deal) { this.deal = deal; }
    public com.fitfood.promotion.CampaignService.Deal getDeal() { return deal; }
    public BigDecimal getUnitPrice() {
        return deal == null || unitPrice == null ? unitPrice : deal.apply(unitPrice);
    }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }

    public String getMealPlanName() { return mealPlanName; }
    public void setMealPlanName(String mealPlanName) { this.mealPlanName = mealPlanName; }

    public String getVariantName() { return variantName; }
    public void setVariantName(String variantName) { this.variantName = variantName; }

    public String getFoodNote() { return foodNote; }
    public void setFoodNote(String foodNote) { this.foodNote = foodNote; }
}
