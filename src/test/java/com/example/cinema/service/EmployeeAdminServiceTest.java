package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.cinema.dao.EmployeeAdminDao;

@ExtendWith(MockitoExtension.class)
@DisplayName("員工角色管理服務")
class EmployeeAdminServiceTest {

    @Mock
    private EmployeeAdminDao employeeAdminDao;

    @Test
    @DisplayName("角色變更稽核應記錄真正操作者")
    void shouldAuditActualActor() {
        when(employeeAdminDao.lockRoleId("ADMIN")).thenReturn(Optional.of(4L));
        when(employeeAdminDao.findRoleId("IT")).thenReturn(Optional.of(2L));
        when(employeeAdminDao.findEmployeeRoleForUpdate("emp01")).thenReturn(Optional.of("EMPLOYEE"));
        when(employeeAdminDao.updateEmployeeRole("emp01", 2L)).thenReturn(1);
        EmployeeAdminService service = new EmployeeAdminService(employeeAdminDao);

        assertTrue(service.updateEmployeeRole("emp01", "it", "admin01"));

        verify(employeeAdminDao).insertRoleUpdateAudit("admin01", "emp01", "IT");
    }

    @Test
    @DisplayName("不得降權最後一名 ADMIN")
    void shouldRejectDemotingLastAdmin() {
        when(employeeAdminDao.lockRoleId("ADMIN")).thenReturn(Optional.of(4L));
        when(employeeAdminDao.findRoleId("EMPLOYEE")).thenReturn(Optional.of(1L));
        when(employeeAdminDao.findEmployeeRoleForUpdate("admin01")).thenReturn(Optional.of("ADMIN"));
        when(employeeAdminDao.countEmployeesByRole("ADMIN")).thenReturn(1);
        EmployeeAdminService service = new EmployeeAdminService(employeeAdminDao);

        assertThrows(IllegalArgumentException.class,
                () -> service.updateEmployeeRole("admin01", "EMPLOYEE", "admin01"));

        verify(employeeAdminDao, never()).updateEmployeeRole("admin01", 1L);
        verify(employeeAdminDao, never()).insertRoleUpdateAudit("admin01", "admin01", "EMPLOYEE");
    }

    @Test
    @DisplayName("應拒絕不存在的角色代碼")
    void shouldRejectUnknownRole() {
        when(employeeAdminDao.lockRoleId("ADMIN")).thenReturn(Optional.of(4L));
        when(employeeAdminDao.findRoleId("ROOT")).thenReturn(Optional.empty());
        EmployeeAdminService service = new EmployeeAdminService(employeeAdminDao);

        assertThrows(IllegalArgumentException.class,
                () -> service.updateEmployeeRole("admin01", "ROOT", "admin01"));
    }
}
