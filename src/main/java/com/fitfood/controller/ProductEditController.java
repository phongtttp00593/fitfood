package com.fitfood.controller;

import com.fitfood.category.FoodCategory;
import com.fitfood.category.FoodCategoryRepository;
import com.fitfood.category.Product;
import com.fitfood.category.ProductForm;
import com.fitfood.category.ProductRepository;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/products")
@PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
public class ProductEditController {

    private final ProductRepository productRepository;
    private final FoodCategoryRepository categoryRepository;
    private final JdbcTemplate jdbcTemplate;
    private final String uploadDir;

    public ProductEditController(
            ProductRepository productRepository,
            FoodCategoryRepository categoryRepository,
            JdbcTemplate jdbcTemplate,
            @Value("${app.upload.dir:uploads/products}") String uploadDir) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.uploadDir = uploadDir;
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(
            @PathVariable Long id,
            Model model,
            RedirectAttributes redirectAttributes) {

        Product product = productRepository.findById(id).orElse(null);

        if (product == null) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "Không tìm thấy món ăn!"
            );
            return "redirect:/admin/products";
        }

        ProductForm form = new ProductForm();
        form.setId(product.getId());
        form.setCategoryId(product.getCategoryId());
        form.setName(product.getName());
        form.setDescription(product.getDescription());
        form.setPrice(product.getPrice());
        form.setStock(product.getStock());
        form.setImageUrl(product.getImageUrl());
        form.setActive(product.isActive());

        model.addAttribute("productId", product.getId());
        model.addAttribute("productForm", form);
        addCategoriesToModel(model);

        return "admin-product-edit";
    }

    @PostMapping("/edit/{id}")
    public String processEdit(
            @PathVariable Long id,
            @Valid @ModelAttribute("productForm") ProductForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {

        Product product = productRepository.findById(id).orElse(null);

        if (product == null) {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    "Không tìm thấy món ăn!"
            );
            return "redirect:/admin/products";
        }

        if (bindingResult.hasErrors()) {
            form.setId(product.getId());
            form.setImageUrl(product.getImageUrl());
            model.addAttribute("productId", product.getId());
            addCategoriesToModel(model);
            return "admin-product-edit";
        }

        product.setName(form.getName().trim());
        product.setCategoryId(form.getCategoryId());
        product.setDescription(
                form.getDescription() != null
                        ? form.getDescription().trim() : null
        );
        product.setPrice(form.getPrice());
        int newStock = form.getStock() != null ? Math.max(0, form.getStock()) : 0;
        product.setStock(newStock);
        product.setActive(form.isActive());

        MultipartFile file = form.getImageFile();

        if (file != null && !file.isEmpty()) {
            try {
                String filename = saveImage(file);
                product.setImageUrl("/uploads/products/" + filename);
                form.setImageUrl(product.getImageUrl());
            } catch (IOException e) {
                bindingResult.rejectValue(
                        "imageFile",
                        "upload.failed",
                        "Không thể lưu tệp ảnh, vui lòng thử lại."
                );
                form.setId(product.getId());
                form.setImageUrl(product.getImageUrl());
                model.addAttribute("productId", product.getId());
                addCategoriesToModel(model);
                return "admin-product-edit";
            }
        }

        Product saved = productRepository.save(product);
        syncInventoryStock(saved.getId(), saved.getStock());

        redirectAttributes.addFlashAttribute(
                "successMessage",
                "Đã cập nhật sản phẩm thành công!"
        );

        return "redirect:/admin/products";
    }

    private void syncInventoryStock(Long productId, int newStock) {
        int safeStock = Math.max(0, newStock);

        // Giữ ràng buộc CHECK của FITFOOD.sql: reserved_quantity <= stock_quantity
        int updated = jdbcTemplate.update("""
            UPDATE dbo.fitfood_inventory
            SET stock_quantity = ?,
                reserved_quantity = CASE
                    WHEN reserved_quantity > ? THEN ?
                    ELSE reserved_quantity
                END,
                updated_at = SYSDATETIME()
            WHERE product_id = ?
            """, safeStock, safeStock, safeStock, productId);

        if (updated == 0) {
            jdbcTemplate.update("""
                INSERT INTO dbo.fitfood_inventory
                    (product_id, stock_quantity, reserved_quantity, reorder_level, updated_at)
                VALUES (?, ?, 0, 10, SYSDATETIME())
                """, productId, safeStock);
        }
    }

    private void addCategoriesToModel(Model model) {
        List<FoodCategory> categories = categoryRepository.findAll();
        model.addAttribute("categories", categories);
    }

    private String saveImage(MultipartFile file) throws IOException {
        Path uploadPath = Paths.get(uploadDir);

        if (!Files.exists(uploadPath)) {
            Files.createDirectories(uploadPath);
        }

        String originalName = file.getOriginalFilename();
        String extension = "";

        if (originalName != null && originalName.contains(".")) {
            extension = originalName.substring(
                    originalName.lastIndexOf(".")
            );
        }

        String filename = UUID.randomUUID() + extension;
        Path filePath = uploadPath.resolve(filename);

        Files.copy(
                file.getInputStream(),
                filePath,
                StandardCopyOption.REPLACE_EXISTING
        );

        return filename;
    }
}