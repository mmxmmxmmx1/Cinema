package com.example.cinema.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OrderExpirationScheduler {

    private final OrderMaintenanceService maintenanceService;

    public OrderExpirationScheduler(OrderMaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @Scheduled(fixedDelayString = "${app.order.expire-check-ms:60000}")
    public void expireTimedOutOrders() {
        maintenanceService.expireTimedOutPendingOrders();
    }
}
