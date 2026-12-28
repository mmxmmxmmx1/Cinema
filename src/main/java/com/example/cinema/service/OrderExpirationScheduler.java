package com.example.cinema.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OrderExpirationScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrderExpirationScheduler.class);

    private final OrderMaintenanceService maintenanceService;

    public OrderExpirationScheduler(OrderMaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @Scheduled(fixedDelayString = "${app.order.expire-check-ms:60000}")
    public void expireTimedOutOrders() {
        try {
            maintenanceService.expireTimedOutPendingOrdersAndCount();
        } catch (RuntimeException ex) {
            // A temporary database outage must not escape the scheduler thread as an ERROR.
            log.warn("Skip pending-order expiration sweep: {}", safeMessage(ex));
        }
    }

    private static String safeMessage(RuntimeException ex) {
        if (ex == null || ex.getMessage() == null || ex.getMessage().isBlank()) {
            return "database unavailable";
        }
        String message = ex.getMessage().trim();
        return message.length() <= 300 ? message : message.substring(0, 300);
    }
}
