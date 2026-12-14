package com.fitfood.controller;

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.UserRole;
import com.fitfood.auth.repository.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.server.ResponseStatusException;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;

import static com.fitfood.controller.RewardReportController.*;
import static com.fitfood.controller.RewardReportService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RewardReportTest {
    private final LocalDate start = LocalDate.of(2026, 12, 1);
    private final LocalDate end = LocalDate.of(2026, 12, 14);
    private final RewardReportService reports = mock(RewardReportService.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final AppUser member = mock(AppUser.class);
    private final UserDetails principal = mock(UserDetails.class);
    private final ExtendedModelMap model = new ExtendedModelMap();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final RewardReportController controller = new RewardReportController(users, reports);
    private final Options options = new Options(start, end, null, null, null, false, 0, false);

    @BeforeEach
    void prepare() {
        when(principal.getUsername()).thenReturn("member@example.com");
        when(users.findByEmailIgnoreCase("member@example.com")).thenReturn(Optional.of(member));
        when(member.getId()).thenReturn(15L);
        when(member.isEnabled()).thenReturn(true);
        when(member.getRole()).thenReturn(UserRole.USER);
    }

    private String render() throws Exception {
        String html = Files.readString(Path.of("src/main/resources/templates/reward-report.html"));
        String main = html.substring(html.indexOf("<main"), html.indexOf("</main>") + 7);
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(new StringTemplateResolver());
        var context = new Context();
        context.setVariables(model);
        context.setVariable("route", "~" + model.get("route"));
        return engine.process(main.replace("@{/", "@{~/"), context);
    }

    private Report populated() {
        return new Report(
                new Totals(30, 1, 100, 9, 100, 9, 0, 0),
                RewardReportService.scale(List.of(
                        new Period(start, 100, 0),
                        new Period(end, 0, 9))),
                List.of(
                        new Breakdown(RewardFilter.Kind.EARN, 29, 100),
                        new Breakdown(RewardFilter.Kind.VOUCHER, 1, -9)),
                List.of(
                        new Event(2, 15, null, RewardFilter.Kind.VOUCHER, -9, end.atStartOfDay()),
                        new Event(1, 15, 49L, RewardFilter.Kind.EARN, 100, start.atStartOfDay())),
                true);
    }

    @Test
    void personalReportScopesQueryToAuthenticatedMember() throws Exception {
        when(reports.report(15L, options.filter())).thenReturn(populated());
        assertEquals("reward-report", controller.personal(principal, options, model, response));
        assertEquals(PERSONAL, model.get("route"));
        assertEquals("private, no-store", response.getHeader("Cache-Control"));
        String html = render();
        assertTrue(html.contains("Biến động điểm của tôi"));
        assertTrue(html.contains("Đơn #49"));
        assertTrue(html.contains("Voucher #2"));
        assertTrue(html.contains("Trang 1 / 2"));
        assertTrue(html.contains("Biến động theo ngày"));
        assertFalse(html.contains("/admin/points"));
    }

    @Test
    void adminReportIncludesCustomerLinks() throws Exception {
        when(member.getRole()).thenReturn(UserRole.ADMIN);
        when(reports.report(null, options.filter())).thenReturn(populated());
        controller.administration(principal, options, model, response);
        assertEquals(ADMIN, model.get("route"));
        String html = render();
        assertTrue(html.contains("Báo cáo điểm khách hàng"));
        assertTrue(html.contains("/admin/points/15"));
    }

    @Test
    void noMatches() throws Exception {
        var empty = new Report(new Totals(0, 0, 0, 0, 0, 0, 0, 0),
                List.of(), List.of(), List.of(), false);
        when(reports.report(15L, options.filter())).thenReturn(empty);
        controller.personal(principal, options, model, response);
        assertTrue(render().contains("Không có giao dịch phù hợp"));
    }

    @Test
    void missingPrincipalCannotReadHistory() throws Exception {
        assertEquals("redirect:/dang-nhap", controller.personal(null, options, model, response));
        verifyNoInteractions(reports);
    }

    @Test
    void disabledUserCannotReadHistory() {
        when(member.isEnabled()).thenReturn(false);
        assertThrows(ResponseStatusException.class, () ->
                controller.personal(principal, options, model, response));
        verifyNoInteractions(reports);
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"USER", "EMPLOYEE"})
    void ordinaryAccountsCannotGetAdminReport(UserRole role) {
        when(member.getRole()).thenReturn(role);
        assertThrows(ResponseStatusException.class, () ->
                controller.administration(principal, options, model, response));
        verifyNoInteractions(reports);
    }

    @Test
    void invalidRangeDoesNotExportUnfilteredData() throws Exception {
        var invalid = new Options(end, start, null, null, null, false, 0, true);
        controller.personal(principal, invalid, model, response);
        assertTrue(render().contains("Ngày kết thúc"));
        assertNull(response.getHeader("Content-Disposition"));
        verifyNoInteractions(reports);
    }

    @Test
    void downloadsAllFilteredRowsForCurrentMember() throws Exception {
        var csv = new Options(start, end, null, null, null, true, 1, true);
        assertNull(controller.personal(principal, csv, model, response));
        verify(reports).export(eq(15L), eq(csv.filter()), any());
        assertTrue(response.getHeader("Content-Disposition").contains("fitfood-diem.csv"));
    }

    @Test
    void csvHidesMemberIdInPersonalExport() throws Exception {
        var event = new Event(12, 987, null, RewardFilter.Kind.RETURN, 9, end.atStartOfDay());
        var personal = new StringWriter();
        var admin = new StringWriter();
        writeEvent(personal, event, false);
        writeEvent(admin, event, true);
        assertFalse(personal.toString().contains("987"));
        assertEquals("987," + personal, admin.toString());
        assertTrue(personal.toString().contains("Voucher #12,9"));
    }
}
