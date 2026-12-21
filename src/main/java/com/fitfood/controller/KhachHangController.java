package com.fitfood.controller;

import com.fitfood.auth.model.KhachHangForm;
import com.fitfood.auth.service.KhachHangService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

// Mọi thao tác bên dưới dùng chung đường dẫn quản lý khách hàng và yêu cầu quyền tương ứng.
@Controller
@RequestMapping("/admin/customers")
@PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_KHACH_HANG')")
public class KhachHangController {

    private final KhachHangService khachHangService;

    public KhachHangController(KhachHangService khachHangService) {
        this.khachHangService = khachHangService;
    }

    // Mở danh sách hoặc tìm khách hàng khi admin bấm Tìm khách hàng.
    @GetMapping
    public String danhSach(@RequestParam(defaultValue = "") String keyword,
                           @RequestParam(defaultValue = "all") String status,
                           Model model) {
        String normalizedStatus = switch (status) {
            case "active", "inactive" -> status;
            default -> "all";
        };
        // Đưa kết quả tìm kiếm vào biến customers để admin-customers.html hiển thị.
        model.addAttribute("customers", khachHangService.timKiemKhachHang(keyword, normalizedStatus));
        model.addAttribute("keyword", keyword);
        model.addAttribute("status", normalizedStatus);
        // Đếm tổng số tài khoản, số đang hoạt động và số bị khóa.
        model.addAttribute("total", khachHangService.demKhachHang("all"));
        model.addAttribute("activeCount", khachHangService.demKhachHang("active"));
        model.addAttribute("inactiveCount", khachHangService.demKhachHang("inactive"));
        return "admin-customers";
    }

    // Bấm Sửa hồ sơ để lấy thông tin theo ID và điền vào form.
    @GetMapping("/{id}/edit")
    public String suaHoSo(@PathVariable Long id, Model model) {
        var customer = khachHangService.timKhachHang(id);
        KhachHangForm form = new KhachHangForm();
        form.setHoTen(customer.getAccount().getFullName());
        if (customer.getProfile() != null) {
            form.setSoDienThoai(customer.getProfile().getPhone());
            form.setDiaChi(customer.getProfile().getAddress());
            form.setNgaySinh(customer.getProfile().getBirthday());
            form.setGioiTinh(customer.getProfile().getGender());
        }
        model.addAttribute("customer", customer);
        model.addAttribute("customerForm", form);
        return "admin-customer-form";
    }

    // Bấm Lưu thay đổi để kiểm tra dữ liệu rồi cập nhật hồ sơ.
    @PostMapping("/{id}/edit")
    public String capNhatHoSo(@PathVariable Long id,
                              @Valid @ModelAttribute("customerForm") KhachHangForm form,
                              BindingResult errors,
                              Model model,
                              RedirectAttributes redirect) {
        var customer = khachHangService.timKhachHang(id);
        if (errors.hasErrors()) {
            model.addAttribute("customer", customer);
            return "admin-customer-form";
        }
        khachHangService.capNhatHoSo(id, form.getHoTen(), form.getSoDienThoai(),
                form.getDiaChi(), form.getNgaySinh(), form.getGioiTinh());
        redirect.addFlashAttribute("success", "Đã cập nhật hồ sơ khách hàng.");
        return "redirect:/admin/customers";
    }

    // Bấm Khóa hoặc Mở tài khoản để đảo trạng thái của khách được chọn.
    @PostMapping("/{id}/toggle")
    public String doiTrangThai(@PathVariable Long id, RedirectAttributes redirect) {
        boolean active = khachHangService.doiTrangThaiTaiKhoan(id);
        redirect.addFlashAttribute("success", active
                ? "Đã mở lại tài khoản khách hàng."
                : "Đã khóa tài khoản khách hàng.");
        return "redirect:/admin/customers";
    }

    // Xử lý xóa khi trình duyệt gửi form thông thường.
    @PostMapping("/{id}/delete")
    public String xoaTaiKhoan(@PathVariable Long id, RedirectAttributes redirect) {
        try {
            String deletedName = khachHangService.xoaTaiKhoan(id);
            redirect.addFlashAttribute("success", "Đã xóa tài khoản khách hàng \"" + deletedName + "\".");
        } catch (IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/admin/customers";
    }

    // Xử lý xóa bằng JavaScript và trả kết quả để giao diện cập nhật ngay.
    @PostMapping(value = "/{id}/delete", headers = "X-Requested-With=XMLHttpRequest")
    public ResponseEntity<Map<String, Object>> xoaTaiKhoanAjax(@PathVariable Long id) {
        try {
            String deletedName = khachHangService.xoaTaiKhoan(id);
            return ResponseEntity.ok(Map.of("ok", true,
                    "message", "Đã xóa tài khoản khách hàng \"" + deletedName + "\"."));
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", ex.getMessage()));
        }
    }
}
