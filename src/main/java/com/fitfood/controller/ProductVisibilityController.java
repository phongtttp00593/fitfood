package com.fitfood.controller;

import com.fitfood.category.Product;
import com.fitfood.category.ProductRepository;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ProductVisibilityController {

    private final ProductRepository productRepository;

    public ProductVisibilityController(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @PostMapping("/admin/products/{id}/toggle-hidden")
    @Transactional
    public String toggleHidden(@PathVariable Long id,
                               @RequestParam boolean hidden,
                               RedirectAttributes redirectAttributes) {
        Product product = productRepository.findById(id).orElse(null);
        if (product == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy sản phẩm.");
            return "redirect:/admin/products";
        }

        product.setActive(!hidden);
        productRepository.saveAndFlush(product);

        if (hidden) {
            redirectAttributes.addFlashAttribute("warningMessage", "Đã tạm ẩn sản phẩm.");
        } else {
            redirectAttributes.addFlashAttribute("successMessage", "Đã bật lại sản phẩm.");
        }
        return "redirect:/admin/products";
    }
}