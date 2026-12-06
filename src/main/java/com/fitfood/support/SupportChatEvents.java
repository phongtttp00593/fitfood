package com.fitfood.support;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class SupportChatEvents {
    private final JdbcTemplate jdbc;
    private final Set<SseEmitter> admins = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Set<SseEmitter>> customers = new ConcurrentHashMap<>();

    public SupportChatEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public SseEmitter subscribeAdmin() {
        return subscribe(admins);
    }

    public SseEmitter subscribeCustomer(long userId) {
        return subscribe(customers.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet()));
    }

    private SseEmitter subscribe(Set<SseEmitter> subscribers) {
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        subscribers.add(emitter);
        emitter.onCompletion(() -> subscribers.remove(emitter));
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> subscribers.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("connected").data("ok"));
        } catch (IOException | IllegalStateException ex) {
            subscribers.remove(emitter);
            emitter.completeWithError(ex);
        }
        return emitter;
    }

    public void customerChanged(long userId) {
        notifySubscribers(admins);
        notifySubscribers(customers.get(userId));
    }

    public void ticketChanged(long ticketId) {
        jdbc.query("SELECT user_id FROM dbo.fitfood_support_tickets WHERE id = ?",
                (rs, row) -> rs.getLong(1), ticketId).forEach(this::customerChanged);
    }

    private void notifySubscribers(Set<SseEmitter> subscribers) {
        if (subscribers == null) return;
        for (SseEmitter emitter : subscribers) {
            try {
                emitter.send(SseEmitter.event().name("chat-update").data("changed"));
            } catch (IOException | IllegalStateException ex) {
                subscribers.remove(emitter);
                emitter.completeWithError(ex);
            }
        }
    }
}
