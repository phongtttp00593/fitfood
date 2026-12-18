package com.fitfood.combo;

import com.fitfood.auth.repository.*;
import com.fitfood.category.*;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ComboController {
    private static final String MANAGE = "@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')";
    private final ComboService combos;
    private final ProductRepository products;
    private final CartRepository carts;
    private final CartItemRepository items;
    private final AppUserRepository users;

    public ComboController(ComboService combos, ProductRepository products, CartRepository carts,
                           CartItemRepository items, AppUserRepository users) {
        this.combos = combos;
        this.products = products;
        this.carts = carts;
        this.items = items;
        this.users = users;
    }

    @GetMapping("/admin/combos")
    @PreAuthorize(MANAGE)
    public String manage(Model model) {
        var now = LocalDateTime.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        model.addAttribute("offers", combos.list(null).stream()
                .sorted(Comparator.comparing(o -> !o.end().isAfter(now))).toList());
        return "admin-combos";
    }

    @GetMapping("/admin/combos/add")
    @PreAuthorize(MANAGE)
    public String addForm(Model model) {
        model.addAttribute("dishes", products.findAll().stream().filter(Product::isActive)
                .sorted(Comparator.comparing(Product::getName)).toList());
        return "admin-combo-form";
    }

    @GetMapping("/admin/combos/edit/{id}")
    @PreAuthorize(MANAGE)
    public String editForm(@PathVariable long id, Model model, RedirectAttributes flash) {
        var offer = combos.list(id).stream().findFirst();
        if (offer.isEmpty()) {
            flash.addFlashAttribute("notice", "Không tìm thấy combo.");
            return "redirect:/admin/combos";
        }
        model.addAttribute("offer", offer.get());
        Map<Long,Integer> selected = new HashMap<>();
        offer.get().dishes().forEach(d -> selected.put(d.id(), d.portions()));
        model.addAttribute("selected", selected);
        model.addAttribute("dishes", products.findAll().stream()
                .filter(p -> p.isActive() || selected.containsKey(p.getId()))
                .sorted(Comparator.comparing((Product p) -> !selected.containsKey(p.getId()))
                        .thenComparing(Product::getName)).toList());
        return "admin-combo-form";
    }

    @GetMapping("/images/combos/{id}")
    public ResponseEntity<byte[]> cover(@PathVariable long id) {
        return combos.cover(id)
                .map(bytes -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                        .cacheControl(CacheControl.noCache()).body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/admin/combos")
    @PreAuthorize(MANAGE)
    public String save(@RequestParam(required=false) Long id, @RequestParam(defaultValue="") String title,
                       @RequestParam int percent, @RequestParam int quota,
                       @RequestParam LocalDateTime start, @RequestParam LocalDateTime end,
                       @RequestParam(defaultValue="false") boolean enabled,
                       @RequestParam(required=false) MultipartFile imageFile,
                       @RequestParam(defaultValue="false") boolean removeCover,
                       @RequestParam Map<String,String> fields, RedirectAttributes flash) {
        try {
            byte[] cover = ComboImage.read(imageFile);
            Map<Long,Integer> portions = new TreeMap<>();
            fields.forEach((key,value) -> {
                if (key.startsWith("dish_") && !value.isBlank() && !value.equals("0"))
                    portions.put(Long.parseLong(key.substring(5)), Integer.parseInt(value));
            });
            if (id == null) {
                combos.create(title.strip(),percent,start,end,quota,portions,cover);
            } else {
                combos.configure(id,percent,start,end,quota,enabled,cover,removeCover,portions);
            }
            flash.addFlashAttribute("notice","Đã lưu combo.");
        } catch (IllegalArgumentException ex) {
            flash.addFlashAttribute("notice",ex instanceof NumberFormatException ? "Số phần không hợp lệ." : ex.getMessage());
            Map<String,String> draft = new HashMap<>();
            Set<String> inputs = Set.of("title", "percent", "quota", "start", "end", "enabled");
            fields.forEach((key, value) -> {
                if (inputs.contains(key) || key.startsWith("dish_")) draft.put(key, value);
            });
            flash.addFlashAttribute("draft", draft);
            return id == null ? "redirect:/admin/combos/add" : "redirect:/admin/combos/edit/" + id;
        }
        return "redirect:/admin/combos";
    }

    @PostMapping("/admin/combos/delete/{id}")
    @PreAuthorize(MANAGE)
    public String delete(@PathVariable long id, RedirectAttributes flash) {
        flash.addFlashAttribute("notice", combos.delete(id) ? "Đã xóa combo." : "Không tìm thấy combo.");
        return "redirect:/admin/combos";
    }

    @GetMapping("/combos")
    public String catalog() {
        return "redirect:/menu?category=Combo#menuApp";
    }

    @PostMapping(value = "/cart/combo", headers = "X-Requested-With=XMLHttpRequest")
    @Transactional
    public org.springframework.http.ResponseEntity<Map<String, Object>> addAjax(
            @AuthenticationPrincipal UserDetails principal,
            @RequestParam long id,
            @RequestParam int quantity,
            @RequestParam(required = false) List<Long> options) {
        if (principal == null) {
            return org.springframework.http.ResponseEntity.status(401)
                    .body(Map.of("message", "Vui lòng đăng nhập để thêm vào giỏ hàng."));
        }
        ComboAddResult res = processComboAdd(principal, id, quantity, options);
        if (res.statusCode == 204) {
            return org.springframework.http.ResponseEntity.noContent().build();
        }
        return org.springframework.http.ResponseEntity.status(res.statusCode)
                .body(Map.of("message", res.message));
    }

    @PostMapping("/cart/combo")
    @Transactional
    public String add(@AuthenticationPrincipal UserDetails principal, @RequestParam long id,
                      @RequestParam int quantity, @RequestParam(required=false) List<Long> options, RedirectAttributes flash) {
        if (principal == null) return "redirect:/dang-nhap";
        ComboAddResult res = processComboAdd(principal, id, quantity, options);
        if (res.statusCode == 204) {
            return "redirect:/cart";
        }
        if (res.statusCode == 409) {
            flash.addFlashAttribute("warningMessage", res.message);
            return "redirect:/cart";
        }
        flash.addFlashAttribute("notice", res.message);
        return "redirect:/menu?category=Combo#menuApp";
    }

    private record ComboAddResult(int statusCode, String message) {}

    private ComboAddResult processComboAdd(UserDetails principal, long id, int quantity, List<Long> options) {
        if (quantity > 50) {
            return new ComboAddResult(400, "Mỗi lần chỉ được thêm tối đa 50 sản phẩm.");
        }
        var user = users.findByEmailIgnoreCase(principal.getUsername()).orElseThrow();
        var offer = combos.list(id).stream().findFirst().orElse(null);
        Cart cart = carts.findByUserId(user.getId()).orElseGet(Cart::new);
        ComboService.Selection selection;
        try {
            if (offer == null) throw new IllegalArgumentException("Combo không còn bán.");
            selection = combos.select(offer, options == null ? List.of() : options);
        } catch (IllegalArgumentException ex) {
            return new ComboAddResult(400, ex.getMessage());
        }
        var lines = cart.getItems().stream().filter(i -> Objects.equals(id, i.getComboId())).toList();
        CartItem item = lines.stream().filter(i -> selection.ids().equals(i.getComboOptions()))
                .findFirst().orElseGet(CartItem::new);
        long requestedCount = (long) quantity + (item.getId() == null ? 0 : item.getQuantity());
        if (requestedCount > 50) {
            return new ComboAddResult(400, "Mỗi sản phẩm tối đa 50 phần. Nếu muốn đặt nhiều hơn, vui lòng liên hệ admin.");
        }
        int count = (int) requestedCount;
        int total = quantity + lines.stream().mapToInt(CartItem::getQuantity).sum();
        if (quantity < 1 || count < 1 || total < 1 || !offer.allows(total)) {
            return new ComboAddResult(400, "Combo không còn đủ suất trong giỏ.");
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
        item.setUnitPrice(selection.price());
        items.save(item);
        return new ComboAddResult(204, "");
    }
}
