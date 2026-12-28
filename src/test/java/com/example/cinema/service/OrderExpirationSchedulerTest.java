package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.example.cinema.exception.ServiceUnavailableException;

@DisplayName("逾時訂單排程故障處理")
class OrderExpirationSchedulerTest {

    @Test
    @DisplayName("資料庫不可用時排程應記錄並結束，不得把例外拋出排程執行緒")
    void shouldContainDatabaseFailure() {
        OrderMaintenanceService maintenanceService = mock(OrderMaintenanceService.class);
        doThrow(new ServiceUnavailableException("逾時訂單檢查暫時無法執行。"))
                .when(maintenanceService).expireTimedOutPendingOrdersAndCount();
        OrderExpirationScheduler scheduler = new OrderExpirationScheduler(maintenanceService);

        assertDoesNotThrow(scheduler::expireTimedOutOrders);
        verify(maintenanceService).expireTimedOutPendingOrdersAndCount();
    }
}
