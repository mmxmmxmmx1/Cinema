package com.example.cinema.service;

public record OrderRepairSummary(
        int pendingToPaid,
        int paidToCancelled,
        int pendingToExpired,
        int releasedTickets) {
}
