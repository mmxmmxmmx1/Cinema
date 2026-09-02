package com.example.cinema.service;

public record NotificationCommand(
        String eventKey,
        long memberId,
        String category,
        String title,
        String message) {
}
