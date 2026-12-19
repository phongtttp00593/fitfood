package com.fitfood.combo;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.CartItemRepository;
import com.fitfood.auth.repository.CartRepository;
import com.fitfood.controller.ToppingStock;
import com.fitfood.category.Cart;
import com.fitfood.category.CartItem;
import com.fitfood.category.ProductRepository;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

@Service
public class ComboCartService {
    private final ComboService combos;
    private final ToppingStock toppingStock;
    private final ProductRepository products;
    private final CartRepository carts;
    private final CartItemRepository items;

    public ComboCartService(ComboService combos, ProductRepository products, CartRepository carts, CartItemRepository items,
                            ToppingStock toppingStock) {
        this.toppingStock = toppingStock;
        this.combos = combos;
        this.products = products;
        this.carts = carts;
        this.items = items;
    }

    public void add(AppUser user, long id, int quantity, List<Long> options) {
        if (quantity > 50) {
            throw new IllegalArgumentException("Mỗi lần chỉ được thêm tối đa 50 sản phẩm.");
        }
        if (options != null && options.stream().distinct().count() != options.size()) {
            throw new IllegalArgumentException("Mỗi loại topping chỉ được chọn một lần cho mỗi suất.");
        }
        var offer = combos.find(id);
        Cart cart = carts.findByUserId(user.getId()).orElseGet(Cart::new);
        var selection = combos.select(offer, options == null ? List.of() : options);
        var lines = cart.getItems().stream().filter(i -> Objects.equals(id, i.getComboId())).toList();
        CartItem item = lines.stream().filter(i -> selection.ids().equals(i.getComboOptions()))
                .findFirst().orElseGet(CartItem::new);
        long requestedCount = (long) quantity + (item.getId() == null ? 0 : item.getQuantity());
        if (requestedCount > 50) {
            throw new IllegalArgumentException("Mỗi sản phẩm tối đa 50 phần. Nếu muốn đặt nhiều hơn, vui lòng liên hệ admin.");
        }
        int count = (int) requestedCount;
        var needed = new java.util.TreeMap<Long,Integer>();
        selection.toppings().forEach((optionId, portions) -> needed.put(optionId, portions * count));
        String warning = toppingStock.warning(needed);
        if (warning != null) throw new IllegalArgumentException(warning);
        int total = quantity + lines.stream().mapToInt(CartItem::getQuantity).sum();
        if (quantity < 1 || count < 1 || total < 1 || !offer.allows(total)) {
            throw new IllegalArgumentException("Combo không còn đủ suất trong giỏ.");
        }
        if (cart.getId() == null) {
            cart.setUser(user);
            cart = carts.save(cart);
        }
        item.setCart(cart);
        item.setProduct(products.getReferenceById(offer.dishes().get(0).id()));
        item.setCombo(id, offer.label());
        item.setQuantity(count);
        item.setComboOptions(selection.ids());
        item.setVariantName(selection.name());
        item.setExtraCalories("0".equals(selection.ids()) ? null : selection.calories());
        item.setUnitPrice(selection.price());
        if (item.getId() == null) cart.getItems().add(item);
        items.save(item);
    }
}
