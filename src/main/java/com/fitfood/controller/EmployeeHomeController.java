package com.fitfood.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class EmployeeHomeController {
    @GetMapping("/nhan-vien")
    @PreAuthorize("hasRole('EMPLOYEE')")
    public String home() {
        return "redirect:/admin";
    }
}
