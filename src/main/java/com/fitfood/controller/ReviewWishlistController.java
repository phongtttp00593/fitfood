package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.community.ReviewWishlistService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ReviewWishlistController {

    private final ReviewWishlistService service;
    private final AppUserRepository users;

    public ReviewWishlistController(ReviewWishlistService service, AppUserRepository users) {
        this.service = service;
        this.users = users;
    }

    @PostMapping("/reviews")
    public String submitReview(
            @AuthenticationPrincipal UserDetails principal,
            @RequestParam long productId,
            @RequestParam int rating,
            @RequestParam String comment,
            @RequestParam(value = "returnTo", required = false) String returnTo,
            RedirectAttributes redirect) {
        if (principal == null) {
            return "redirect:/dang-nhap";
        }
        AppUser user = users.findByEmailIgnoreCase(principal.getUsername()).orElse(null);
        if (user == null) {
            return "redirect:/dang-nhap";
        }
        boolean fromOrders = "orders".equalsIgnoreCase(returnTo);
        try {
            service.saveReview(user.getId(), productId, rating, comment);
            redirect.addFlashAttribute(fromOrders ? "orderSuccess" : "reviewSuccess", "Cảm ơn bạn đã gửi đánh giá món ăn!");
        } catch (Exception ex) {
            redirect.addFlashAttribute(fromOrders ? "orderError" : "reviewError", ex.getMessage());
        }
        return fromOrders ? "redirect:/tai-khoan/don-hang" : "redirect:/product?id=" + productId + "#reviews";
    }

    @PostMapping("/wishlist/toggle")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> toggleWishlist(
            @AuthenticationPrincipal UserDetails principal,
            @RequestParam long productId) {
        if (principal == null) {
            return ResponseEntity.status(401)
                    .body(Map.of("ok", false, "message", "Vui lòng đăng nhập để lưu món yêu thích."));
        }
        AppUser user = users.findByEmailIgnoreCase(principal.getUsername()).orElse(null);
        if (user == null) {
            return ResponseEntity.status(401)
                    .body(Map.of("ok", false, "message", "Vui lòng đăng nhập."));
        }
        boolean liked = service.toggleWishlist(user.getId(), productId);
        int count = service.wishlistProductIds(user.getId()).size();
        return ResponseEntity.ok(Map.of("ok", true, "liked", liked, "count", count));
    }
}
