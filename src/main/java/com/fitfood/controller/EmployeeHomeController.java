package com.fitfood.controller;

import com.fitfood.permission.PermissionService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class EmployeeHomeController {
    private final PermissionService permissions;

    public EmployeeHomeController(PermissionService permissions) { this.permissions = permissions; }

    @GetMapping("/nhan-vien")
    @PreAuthorize("hasRole('EMPLOYEE')")
    public String home(Authentication auth, Model model) {
        model.addAttribute("modules", permissions.assignedEmployeeModules(auth.getName()));
        return "employee-home";
    }
}
