
package com.fitfood.controller;

import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.support.ChatMessageMutationService;
import com.fitfood.support.SupportChatService;
import com.fitfood.support.SupportChatEvents;
import com.fitfood.support.SupportMessageReceipts;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class SupportChatController {

    private final SupportChatService chat;
    private final AppUserRepository users;
    private final ChatMessageMutationService mutation;
    private final SupportChatEvents events;
    private final SupportMessageReceipts receipts;

    public SupportChatController(
            SupportChatService chat,
            AppUserRepository users,
            ChatMessageMutationService mutation,
            SupportChatEvents events,
            SupportMessageReceipts receipts) {

        this.chat = chat;
        this.users = users;
        this.mutation = mutation;
        this.events = events;
        this.receipts = receipts;
    }

    public record ReceiptRequest(long throughId, boolean seen) {}

    @PreAuthorize("hasRole('USER')")
    @PostMapping("/api/support/receipts")
    @ResponseBody
    public Map<String, Boolean> receipt(Authentication authentication, @RequestBody ReceiptRequest request) {
        long userId = currentUserId(authentication);
        if (receipts.customerReceived(userId, request.throughId(), request.seen()) > 0) events.customerChanged(userId);
        return Map.of("ok", true);
    }

    @PreAuthorize("hasRole('USER')")
    @GetMapping(value = "/api/support/events", produces = "text/event-stream")
    @ResponseBody
    public SseEmitter events(Authentication authentication) {
        return events.subscribeCustomer(currentUserId(authentication));
    }

    @PreAuthorize("hasRole('USER')")
    @GetMapping("/ho-tro")
    public String supportPage(Model model) {
        model.addAttribute("supportFullPage", true);
        return "support-chat";
    }

    @PreAuthorize("hasRole('USER')")
    @GetMapping("/api/support/messages")
    @ResponseBody
    public SupportChatService.ChatHistory getMessages(
            Authentication authentication) {

        return chat.history(
                currentUserId(authentication)
        );
    }

    @PreAuthorize("hasRole('USER')")
    @PostMapping("/api/support/messages")
    @ResponseBody
    public SupportChatService.ChatHistory sendMessage(
            Authentication authentication,
            @RequestBody Map<String, String> body) {

        long userId = currentUserId(authentication);
        SupportChatService.ChatHistory result = chat.send(userId, body.get("content"));
        events.customerChanged(userId);
        return result;
    }

    // USER CHINH SUA TIN NHAN
    @PreAuthorize("hasRole('USER')")
    @PostMapping("/api/support/messages/{messageId}/edit")
    @ResponseBody
    public SupportChatService.ChatHistory edit(
            @PathVariable long messageId,
            Authentication authentication,
            @RequestBody Map<String, String> body) {

        long userId = currentUserId(authentication);

        mutation.change(
                messageId,
                userId,
                "USER",
                body == null ? null : body.get("content"),
                false
        );

        events.customerChanged(userId);
        return chat.history(userId);
    }

    // USER THU HOI TIN NHAN
    @PreAuthorize("hasRole('USER')")
    @PostMapping("/api/support/messages/{messageId}/recall")
    @ResponseBody
    public SupportChatService.ChatHistory recall(
            @PathVariable long messageId,
            Authentication authentication) {

        long userId = currentUserId(authentication);

        mutation.change(
                messageId,
                userId,
                "USER",
                null,
                true
        );

        events.customerChanged(userId);
        return chat.history(userId);
    }

    private long currentUserId(
            Authentication authentication) {

        if (authentication == null
                || !authentication.isAuthenticated()) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Vui lòng đăng nhập."
            );
        }

        return users.findByEmailIgnoreCase(
                authentication.getName()
        )
        .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Tài khoản không tồn tại."
        ))
        .getId();
    }
}
